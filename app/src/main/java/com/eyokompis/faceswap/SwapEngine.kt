package com.eyokompis.faceswap

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * inswapper_128 pipeline: SCRFD detect -> align -> ArcFace identity -> swap at 128px -> soft paste-back.
 * No mesh/landmark mask: the blend is a feathered superellipse in the aligned crop.
 */
class SwapEngine(ctx: Context) {

    private val env = OrtEnvironment.getEnvironment()

    private fun opts() = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }

    private val detector = FaceDetector(env, Models.file(ctx, Models.DET).path, opts())
    private val arc = env.createSession(Models.file(ctx, Models.ARC).path, opts())
    private val swapFile = Models.file(ctx, Models.SWAP)
    private val swapper = env.createSession(swapFile.path, opts())
    private val emap: FloatArray = EmapReader.read(swapFile)

    private fun largest(faces: List<Face>) = faces.maxByOrNull { it.area }

    /** Identity vector for the source photo, already projected through emap and normalised. */
    fun sourceLatent(photo: Img): FloatArray {
        val face = largest(detector.detect(photo)) ?: error("No face found in the source photo")
        val m = Align.frameToCrop(face.kps, 112)
        val blob = Align.crop(photo, m, 112, 127.5f, 127.5f)
        val emb = FloatArray(512)
        tensor(env, blob, longArrayOf(1, 3, 112, 112)).use { input ->
            arc.run(mapOf(arc.inputNames.first() to input)).use { res ->
                val fb = (res[0] as OnnxTensor).floatBuffer
                fb.get(emb)
            }
        }
        normalise(emb)
        val latent = FloatArray(512)
        for (i in 0 until 512) {
            val e = emb[i]
            val row = i * 512
            for (j in 0 until 512) latent[j] += e * emap[row + j]
        }
        normalise(latent)
        return latent
    }

    /** Swaps the largest face found in [frame]. Returns null if no face was detected. */
    fun swap(frame: Img, latent: FloatArray, log: (String) -> Unit = {}): Img? {
        val t0 = System.nanoTime()
        val face = largest(detector.detect(frame))
        val t1 = System.nanoTime()
        if (face == null) return null

        val m = Align.frameToCrop(face.kps, 128)
        val blob = Align.crop(frame, m, 128, 0f, 255f)
        val fake = FloatArray(3 * 128 * 128)
        tensor(env, blob, longArrayOf(1, 3, 128, 128)).use { target ->
            tensor(env, latent, longArrayOf(1, 512)).use { source ->
                swapper.run(mapOf("target" to target, "source" to source)).use { res ->
                    (res[0] as OnnxTensor).floatBuffer.get(fake)
                }
            }
        }
        val t2 = System.nanoTime()
        val out = paste(frame, fake, m)
        val t3 = System.nanoTime()
        log("detect ${(t1 - t0) / 1_000_000} ms, swap ${(t2 - t1) / 1_000_000} ms, blend ${(t3 - t2) / 1_000_000} ms")
        return out
    }

    private fun paste(frame: Img, fake: FloatArray, frameToCrop: Sim): Img {
        val out = frame.copy()
        val cropToFrame = frameToCrop.inverse()
        val size = 128
        val plane = size * size

        // Bounding box of the crop in frame space.
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for ((cx, cy) in listOf(0f to 0f, size.toFloat() to 0f, 0f to size.toFloat(), size.toFloat() to size.toFloat())) {
            val x = cropToFrame.x(cx, cy)
            val y = cropToFrame.y(cx, cy)
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
        }
        val x0 = minX.toInt().coerceAtLeast(0)
        val x1 = maxX.toInt().coerceAtMost(frame.w - 1)
        val y0 = minY.toInt().coerceAtLeast(0)
        val y1 = maxY.toInt().coerceAtMost(frame.h - 1)

        val orig = FloatArray(3)
        val last = (size - 1).toFloat()
        for (y in y0..y1) {
            for (x in x0..x1) {
                val u = frameToCrop.x(x.toFloat(), y.toFloat())
                val v = frameToCrop.y(x.toFloat(), y.toFloat())
                if (u < 0f || v < 0f || u > last || v > last) continue
                val alpha = mask(u, v, size)
                if (alpha <= 0f) continue

                // Bilinear sample of the generated face (CHW, 0..1).
                val ux = u.toInt().coerceAtMost(size - 2)
                val vy = v.toInt().coerceAtMost(size - 2)
                val fx = u - ux
                val fy = v - vy
                val px = out.px[y * frame.w + x]
                orig[0] = ((px shr 16) and 0xFF).toFloat()
                orig[1] = ((px shr 8) and 0xFF).toFloat()
                orig[2] = (px and 0xFF).toFloat()
                var packed = 0xFF shl 24
                for (c in 0 until 3) {
                    val base = c * plane
                    val a = fake[base + vy * size + ux]
                    val b = fake[base + vy * size + ux + 1]
                    val cc = fake[base + (vy + 1) * size + ux]
                    val d = fake[base + (vy + 1) * size + ux + 1]
                    val top = a + (b - a) * fx
                    val bot = cc + (d - cc) * fx
                    val gen = ((top + (bot - top) * fy) * 255f).coerceIn(0f, 255f)
                    val mixed = (orig[c] + (gen - orig[c]) * alpha).toInt().coerceIn(0, 255)
                    packed = packed or (mixed shl (16 - 8 * c))
                }
                out.px[y * frame.w + x] = packed
            }
        }
        return Img(frame.w, frame.h, out.px)
    }

    /** Feathered superellipse: 1 in the middle of the crop, fading to 0 towards the edges. */
    private fun mask(u: Float, v: Float, size: Int): Float {
        val half = size / 2f
        val px = (u - half) / half
        val py = (v - half) / half
        val r = (px.pow(4) + py.pow(4)).pow(0.25f)
        val t = ((0.92f - r) / 0.30f).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun normalise(v: FloatArray) {
        var s = 0f
        for (x in v) s += x * x
        val n = sqrt(s)
        if (n > 0f) for (i in v.indices) v[i] /= n
    }
}
