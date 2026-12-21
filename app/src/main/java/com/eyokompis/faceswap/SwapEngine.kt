package com.eyokompis.faceswap

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import kotlin.math.pow
import kotlin.math.sqrt

enum class SwapMode { STANDARD, HD }

/**
 * Pipeline: SCRFD detect -> align -> ArcFace identity -> swap -> colour-matched soft paste-back.
 * STANDARD = inswapper_128, HD = HyperSwap 1b (256 px).
 * No mesh/landmark mask: the blend is a feathered superellipse in the aligned crop.
 */
class SwapEngine(private val ctx: Context) {

    private val env = OrtEnvironment.getEnvironment()

    var config: ExecConfig = ExecConfig.load(ctx)
        private set

    private fun opts() = config.options()

    private var detector = FaceDetector(env, Models.file(ctx, Models.DET).path, opts())
    private var arc = env.createSession(Models.file(ctx, Models.ARC).path, opts())

    /** Switches execution provider / thread count; all sessions are rebuilt with it. */
    fun applyConfig(c: ExecConfig) {
        val old = config
        stdSession?.close(); stdSession = null
        hdSession?.close(); hdSession = null
        occSession?.close(); occSession = null
        enhSession?.close(); enhSession = null
        detector.close(); arc.close()
        config = c
        try {
            detector = FaceDetector(env, Models.file(ctx, Models.DET).path, opts())
            arc = env.createSession(Models.file(ctx, Models.ARC).path, opts())
        } catch (e: Throwable) {
            config = old
            detector = FaceDetector(env, Models.file(ctx, Models.DET).path, opts())
            arc = env.createSession(Models.file(ctx, Models.ARC).path, opts())
            throw e
        }
    }

    private var stdSession: OrtSession? = null
    private var hdSession: OrtSession? = null
    private var emap: FloatArray? = null
    private var occSession: OrtSession? = null
    private var enhSession: OrtSession? = null

    /** Sharpen the generated face with GPEN when its model has been downloaded. */
    var useEnhancer = true

    /** Runs GPEN on a generated 256 px face (CHW, 0..1) and blends the result back. */
    private fun enhance(fake256: FloatArray): FloatArray {
        val sess = enhSession ?: env.createSession(Models.file(ctx, Models.ENH).path, opts()).also { enhSession = it }
        val blob = FloatArray(fake256.size) { fake256[it] * 2f - 1f }
        val out = FloatArray(fake256.size)
        tensor(env, blob, longArrayOf(1, 3, 256, 256)).use { input ->
            sess.run(mapOf(sess.inputNames.first() to input)).use { res ->
                val fb = (res[0] as OnnxTensor).floatBuffer
                require(fb.remaining() == out.size) { "Unexpected enhancer output size ${fb.remaining()}" }
                fb.get(out)
            }
        }
        for (i in out.indices) {
            val e = (out[i].coerceIn(-1f, 1f) + 1f) / 2f
            out[i] = fake256[i] * (1f - ENH_BLEND) + e * ENH_BLEND
        }
        return out
    }

    /** Bilinear 2x upscale of a 128 px CHW face to 256 px. */
    private fun upscale2x(src: FloatArray): FloatArray {
        val n = 128
        val out = FloatArray(3 * 256 * 256)
        for (c in 0 until 3) for (y in 0 until 256) for (x in 0 until 256) {
            val fx = ((x + 0.5f) / 2f - 0.5f).coerceIn(0f, (n - 1).toFloat())
            val fy = ((y + 0.5f) / 2f - 0.5f).coerceIn(0f, (n - 1).toFloat())
            val x0 = fx.toInt().coerceAtMost(n - 2); val y0 = fy.toInt().coerceAtMost(n - 2)
            val ax = fx - x0; val ay = fy - y0
            val b = c * n * n
            val a = src[b + y0 * n + x0]; val bb = src[b + y0 * n + x0 + 1]
            val cc = src[b + (y0 + 1) * n + x0]; val d = src[b + (y0 + 1) * n + x0 + 1]
            val top = a + (bb - a) * ax; val bot = cc + (d - cc) * ax
            out[c * 256 * 256 + y * 256 + x] = top + (bot - top) * ay
        }
        return out
    }

    /** Use the occlusion model when it has been downloaded. */
    var useOcclusion = true

    /** 256x256 mask in the aligned crop: 1 = visible face, 0 = something in front of it. */
    private fun occlusionMask(frame: Img, face: Face): FloatArray {
        val sess = occSession ?: env.createSession(Models.file(ctx, Models.OCC).path, opts()).also { occSession = it }
        val n = 256
        val plane = n * n
        val m = Align.frameToCrop(face.kps, n)
        val chw = Align.crop(frame, m, n, 0f, 255f) // RGB, 0..1
        val nhwc = FloatArray(plane * 3)
        for (o in 0 until plane) { // the model expects BGR
            nhwc[o * 3] = chw[2 * plane + o]
            nhwc[o * 3 + 1] = chw[plane + o]
            nhwc[o * 3 + 2] = chw[o]
        }
        val raw = FloatArray(plane)
        tensor(env, nhwc, longArrayOf(1, n.toLong(), n.toLong(), 3)).use { input ->
            sess.run(mapOf(sess.inputNames.first() to input)).use { res ->
                val fb = (res[0] as OnnxTensor).floatBuffer
                require(fb.remaining() == plane) { "Unexpected occluder output size ${fb.remaining()}" }
                fb.get(raw)
            }
        }
        for (i in raw.indices) raw[i] = raw[i].coerceIn(0f, 1f)
        // Gaussian blur (sigma 5), then stretch 0.5..1 to 0..1 so edges are soft but the core stays solid.
        val r = 15
        val k = FloatArray(2 * r + 1) { i -> kotlin.math.exp(-((i - r) * (i - r)) / (2f * 25f)) }
        val ks = k.sum()
        for (i in k.indices) k[i] /= ks
        val tmp = FloatArray(plane)
        for (y in 0 until n) for (x in 0 until n) {
            var a = 0f
            for (i in -r..r) a += raw[y * n + (x + i).coerceIn(0, n - 1)] * k[i + r]
            tmp[y * n + x] = a
        }
        for (y in 0 until n) for (x in 0 until n) {
            var a = 0f
            for (i in -r..r) a += tmp[(y + i).coerceIn(0, n - 1) * n + x] * k[i + r]
            raw[y * n + x] = (a.coerceIn(0.5f, 1f) - 0.5f) * 2f
        }
        return raw
    }

    private fun occAt(occ: FloatArray, u: Float, v: Float, size: Int): Float {
        val s = 256f / size
        val x = (u * s).toInt().coerceIn(0, 255)
        val y = (v * s).toInt().coerceIn(0, 255)
        return occ[y * 256 + x]
    }

    /** Only one swapper is kept in memory at a time. */
    private fun session(mode: SwapMode): OrtSession = when (mode) {
        SwapMode.STANDARD -> {
            hdSession?.close(); hdSession = null
            stdSession ?: env.createSession(Models.file(ctx, Models.SWAP).path, opts()).also { stdSession = it }
        }
        SwapMode.HD -> {
            stdSession?.close(); stdSession = null
            hdSession ?: env.createSession(Models.file(ctx, Models.HYPER).path, opts()).also { hdSession = it }
        }
    }

    /** Best raw detector scores from the last detectRobust() call, shown when no face is found. */
    private var lastScores = ""

    private fun largest(faces: List<Face>) = faces.maxByOrNull { it.area }

    /**
     * Detects faces; if none are found (typical for tight selfies where the face fills the photo),
     * retries on a copy padded with 50% border on every side and a lower threshold.
     */
    private fun detectRobust(img: Img): List<Face> {
        val first = detector.detect(img)
        lastScores = "plain ${"%.2f".format(detector.lastBestScore)}"
        if (first.isNotEmpty()) return first
        val pw = img.w / 2
        val ph = img.h / 2
        val padded = pad(img, pw, ph)
        val retry = detector.detect(padded, 0.3f)
        lastScores += ", padded ${"%.2f".format(detector.lastBestScore)}"
        return retry.map { f ->
            Face(
                floatArrayOf(f.box[0] - pw, f.box[1] - ph, f.box[2] - pw, f.box[3] - ph),
                FloatArray(10) { i -> f.kps[i] - (if (i % 2 == 0) pw else ph) },
                f.score,
            )
        }
    }

    /** Copy of [img] with [pw]/[ph] pixels of edge-replicated border on the sides / top and bottom. */
    private fun pad(img: Img, pw: Int, ph: Int): Img {
        val nw = img.w + 2 * pw
        val nh = img.h + 2 * ph
        val px = IntArray(nw * nh)
        for (y in 0 until nh) {
            val sy = (y - ph).coerceIn(0, img.h - 1)
            for (x in 0 until nw) {
                val sx = (x - pw).coerceIn(0, img.w - 1)
                px[y * nw + x] = img.px[sy * img.w + sx]
            }
        }
        return Img(nw, nh, px)
    }

    /** Normalised ArcFace identity embedding of the largest face in [photo]. */
    private fun identity(photo: Img): FloatArray {
        val face = largest(detectRobust(photo)) ?: error("No face found in the source photo (${photo.w}x${photo.h}, best score: $lastScores)")
        return embed(photo, face)
    }

    /** Normalised ArcFace embedding of [face] in [photo]. */
    private fun embed(photo: Img, face: Face): FloatArray {
        val m = Align.frameToCrop(face.kps, 112)
        val blob = Align.crop(photo, m, 112, 127.5f, 127.5f)
        val emb = FloatArray(512)
        tensor(env, blob, longArrayOf(1, 3, 112, 112)).use { input ->
            arc.run(mapOf(arc.inputNames.first() to input)).use { res ->
                (res[0] as OnnxTensor).floatBuffer.get(emb)
            }
        }
        normalise(emb)
        return emb
    }

    /** Identity vector in the form the chosen swapper expects. */
    fun sourceLatent(photo: Img, mode: SwapMode): FloatArray {
        val emb = identity(photo)
        if (mode == SwapMode.HD) return emb
        // inswapper projects the identity through its own 512x512 "emap" matrix.
        val map = emap ?: EmapReader.read(Models.file(ctx, Models.SWAP)).also { emap = it }
        val latent = FloatArray(512)
        for (i in 0 until 512) {
            val e = emb[i]
            val row = i * 512
            for (j in 0 until 512) latent[j] += e * map[row + j]
        }
        normalise(latent)
        return latent
    }

    // --- Choosing which face to swap ---

    /** Embeddings of the person to swap (several poses); null = swap the largest face. */
    private var gallery: MutableList<FloatArray>? = null
    private var sinceVerify = 0

    fun setTarget(g: List<FloatArray>?) {
        gallery = g?.toMutableList()
        sinceVerify = 0
    }

    val hasTarget get() = gallery != null

    /** All faces in [frame] (upright), largest first. */
    fun detectFaces(frame: Img): List<Face> = detectRobust(frame).sortedByDescending { it.area }.take(8)

    fun embedFace(img: Img, face: Face): FloatArray = embed(img, face)

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var d = 0f
        for (i in a.indices) d += a[i] * b[i]
        return d
    }

    private fun simToTarget(e: FloatArray): Float = gallery!!.maxOf { dot(it, e) }

    private fun center(k: FloatArray) = (k[0] + k[2] + k[4] + k[6] + k[8]) / 5f to (k[1] + k[3] + k[5] + k[7] + k[9]) / 5f

    /**
     * Picks the face to swap among [faces]: the chosen person if one was selected, else the largest.
     * With two or more faces the identity of every face is checked, so the swap cannot jump to
     * someone else when people cross or stand close together.
     */
    private fun choose(img: Img, faces: List<Face>): Face? {
        if (faces.isEmpty()) return null
        val g = gallery ?: return largest(faces)
        val prev = prevKps
        val near: List<Face> = if (tracking && prev != null) {
            val eye = kotlin.math.hypot(prev[2] - prev[0], prev[3] - prev[1])
            val (px, py) = center(prev)
            faces.filter {
                val (cx, cy) = center(it.kps)
                kotlin.math.hypot(cx - px, cy - py) < eye * 1.5f
            }
        } else emptyList()

        if (faces.size == 1 && near.size == 1) {
            // Only one face and it is where the person was: check identity every few frames.
            if (++sinceVerify < 5) return faces[0]
            sinceVerify = 0
            return if (simToTarget(embed(img, faces[0])) >= VERIFY_SIM) faces[0] else null
        }

        var best: Face? = null
        var bestScore = -1f
        var bestEmb: FloatArray? = null
        var bestSim = 0f
        for (f in faces) {
            val e = embed(img, f)
            val s = simToTarget(e)
            val score = s + if (f in near) 0.08f else 0f
            if (s >= MIN_SIM && score > bestScore) { bestScore = score; best = f; bestEmb = e; bestSim = s }
        }
        // Learn new poses of the person while they are clearly recognised.
        val e = bestEmb
        if (e != null && bestSim > 0.5f && g.size < 10 && g.maxOf { dot(it, e) } < 0.85f) g.add(e)
        return best
    }

    // --- Video tracking: rotation fallback, dropout hold and landmark smoothing ---

    /** Set by the video processor so frames are treated as a sequence. */
    var tracking = false
    private var lastRot = 0
    private var prevKps: FloatArray? = null
    private var missed = 0

    fun resetTracking() {
        lastRot = 0
        prevKps = null
        missed = 0
    }

    /**
     * Swaps the largest face found in [frame]. If no face is found upright, tries the frame turned
     * 180/90/270 degrees (faces that are upside down or sideways) and turns the result back.
     * While [tracking], a briefly lost face reuses the previous position and landmarks are smoothed.
     * Returns null if no face could be found.
     */
    fun swap(frame: Img, latent: FloatArray, mode: SwapMode, log: (String) -> Unit = {}): Img? {
        val t0 = System.nanoTime()
        val order = listOf(lastRot) + listOf(0, 180, 90, 270).filter { it != lastRot }
        var face: Face? = null
        var rot = 0
        var work = frame
        for ((n, r) in order.withIndex()) {
            val img = if (r == 0) frame else rotate(frame, r)
            val f = choose(img, if (n == 0) detectRobust(img) else detector.detect(img))
            if (f != null) { face = f; rot = r; work = img; break }
        }

        if (face == null) {
            val held = prevKps
            if (!tracking || held == null || missed >= HOLD_FRAMES) return null
            missed++
            rot = lastRot
            work = if (rot == 0) frame else rotate(frame, rot)
            face = Face(floatArrayOf(0f, 0f, 0f, 0f), held, 0f)
        } else {
            missed = 0
            val held = prevKps
            var cur: Face = face
            if (tracking && held != null && rot == lastRot) {
                val nk = cur.kps
                val eye = kotlin.math.hypot(nk[2] - nk[0], nk[3] - nk[1])
                val move = kotlin.math.hypot(nk[0] - held[0], nk[1] - held[1])
                if (eye > 0f && move < eye * 0.5f) {
                    val k = FloatArray(10) { i -> held[i] + (nk[i] - held[i]) * SMOOTH }
                    cur = Face(cur.box, k, cur.score)
                }
            }
            face = cur
            prevKps = cur.kps
            lastRot = rot
        }

        val t1 = System.nanoTime()
        log("detect ${(t1 - t0) / 1_000_000} ms" + if (rot != 0) ", face turned $rot°" else "")
        val swapped = swapOn(work, face, latent, mode, log)
        return if (rot == 0) swapped else rotate(swapped, (360 - rot) % 360)
    }

    /** Rotates [img] clockwise by [deg] (90, 180 or 270). */
    private fun rotate(img: Img, deg: Int): Img {
        val w = img.w
        val h = img.h
        return when (deg) {
            180 -> {
                val px = IntArray(w * h)
                for (i in px.indices) px[i] = img.px[w * h - 1 - i]
                Img(w, h, px)
            }
            90 -> {
                val px = IntArray(w * h)
                for (y in 0 until w) for (x in 0 until h) px[y * h + x] = img.px[(h - 1 - x) * w + y]
                Img(h, w, px)
            }
            270 -> {
                val px = IntArray(w * h)
                for (y in 0 until w) for (x in 0 until h) px[y * h + x] = img.px[x * w + (w - 1 - y)]
                Img(h, w, px)
            }
            else -> img
        }
    }

    private fun swapOn(frame: Img, face: Face, latent: FloatArray, mode: SwapMode, log: (String) -> Unit): Img {
        val t1 = System.nanoTime()
        val size = if (mode == SwapMode.HD) 256 else 128
        val m = Align.frameToCrop(face.kps, size)
        val blob = if (mode == SwapMode.HD) Align.crop(frame, m, size, 127.5f, 127.5f)
        else Align.crop(frame, m, size, 0f, 255f)

        val sess = session(mode)
        val targetName = sess.inputInfo.entries.first { (it.value.info as TensorInfo).shape.size == 4 }.key
        val sourceName = sess.inputNames.first { it != targetName }

        val fake = FloatArray(3 * size * size)
        tensor(env, blob, longArrayOf(1, 3, size.toLong(), size.toLong())).use { target ->
            tensor(env, latent, longArrayOf(1, 512)).use { source ->
                sess.run(mapOf(targetName to target, sourceName to source)).use { res ->
                    val fb = (res[0] as OnnxTensor).floatBuffer
                    require(fb.remaining() == fake.size) { "Unexpected swapper output size ${fb.remaining()}" }
                    fb.get(fake)
                }
            }
        }
        if (mode == SwapMode.HD) for (i in fake.indices) fake[i] = fake[i] * 0.5f + 0.5f // -1..1 -> 0..1
        val t2 = System.nanoTime()
        var outFake = fake
        var outSize = size
        var outM = m
        if (useEnhancer && Models.present(ctx, Models.ENH)) {
            try {
                val f256 = if (size == 256) fake else upscale2x(fake)
                outFake = enhance(f256)
                outSize = 256
                if (size != 256) outM = Align.frameToCrop(face.kps, 256)
            } catch (e: Throwable) { log("enhancer: ${e.message}") }
        }
        val occ = if (useOcclusion && Models.present(ctx, Models.OCC)) {
            try { occlusionMask(frame, face) } catch (e: Throwable) { log("occluder: ${e.message}"); null }
        } else null
        val tOcc = System.nanoTime()
        val out = paste(frame, outFake, outM, outSize, occ)
        val t3 = System.nanoTime()
        log("swap ${(t2 - t1) / 1_000_000} ms, occluder ${(tOcc - t2) / 1_000_000} ms, blend ${(t3 - t2) / 1_000_000} ms")
        return out
    }

    /** Bilinear sample of the generated face (CHW, 0..1) at crop position (u, v); writes 0..255 RGB. */
    private fun sampleFake(fake: FloatArray, size: Int, u: Float, v: Float, out: FloatArray) {
        val plane = size * size
        val ux = u.toInt().coerceIn(0, size - 2)
        val vy = v.toInt().coerceIn(0, size - 2)
        val fx = u - ux
        val fy = v - vy
        for (c in 0 until 3) {
            val base = c * plane
            val a = fake[base + vy * size + ux]
            val b = fake[base + vy * size + ux + 1]
            val cc = fake[base + (vy + 1) * size + ux]
            val d = fake[base + (vy + 1) * size + ux + 1]
            val top = a + (b - a) * fx
            val bot = cc + (d - cc) * fx
            out[c] = ((top + (bot - top) * fy) * 255f).coerceIn(0f, 255f)
        }
    }

    private fun paste(frame: Img, fake: FloatArray, frameToCrop: Sim, size: Int, occ: FloatArray?): Img {
        val out = frame.copy()
        val cropToFrame = frameToCrop.inverse()

        // Bounding box of the crop in frame space.
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for ((cx, cy) in listOf(0f to 0f, size.toFloat() to 0f, 0f to size.toFloat(), size.toFloat() to size.toFloat())) {
            val x = cropToFrame.x(cx, cy)
            val y = cropToFrame.y(cx, cy)
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        val x0 = minX.toInt().coerceAtLeast(0)
        val x1 = maxX.toInt().coerceAtMost(frame.w - 1)
        val y0 = minY.toInt().coerceAtLeast(0)
        val y1 = maxY.toInt().coerceAtMost(frame.h - 1)
        val last = (size - 1).toFloat()
        val gen = FloatArray(3)

        // Pass 1: average colour of the original and of the generated face inside the mask core,
        // so the generated skin can be nudged towards the lighting of the scene.
        val sumO = DoubleArray(3)
        val sumF = DoubleArray(3)
        var count = 0
        for (y in y0..y1) {
            for (x in x0..x1) {
                val u = frameToCrop.x(x.toFloat(), y.toFloat())
                val v = frameToCrop.y(x.toFloat(), y.toFloat())
                if (u < 0f || v < 0f || u > last || v > last) continue
                if (mask(u, v, size) < 0.5f) continue
                if (occ != null && occAt(occ, u, v, size) < 0.5f) continue
                sampleFake(fake, size, u, v, gen)
                val px = frame.px[y * frame.w + x]
                for (c in 0 until 3) {
                    sumO[c] += ((px shr (16 - 8 * c)) and 0xFF).toDouble()
                    sumF[c] += gen[c].toDouble()
                }
                count++
            }
        }
        val shift = FloatArray(3)
        if (count > 100) for (c in 0 until 3) shift[c] = ((sumO[c] - sumF[c]) / count).toFloat() * COLOUR_MATCH

        // Pass 2: blend.
        for (y in y0..y1) {
            for (x in x0..x1) {
                val u = frameToCrop.x(x.toFloat(), y.toFloat())
                val v = frameToCrop.y(x.toFloat(), y.toFloat())
                if (u < 0f || v < 0f || u > last || v > last) continue
                var alpha = mask(u, v, size)
                if (alpha <= 0f) continue
                if (occ != null) alpha *= occAt(occ, u, v, size)
                if (alpha <= 0f) continue
                sampleFake(fake, size, u, v, gen)
                val px = out.px[y * frame.w + x]
                var packed = 0xFF shl 24
                for (c in 0 until 3) {
                    val o = ((px shr (16 - 8 * c)) and 0xFF).toFloat()
                    val g = (gen[c] + shift[c]).coerceIn(0f, 255f)
                    val mixed = (o + (g - o) * alpha).toInt().coerceIn(0, 255)
                    packed = packed or (mixed shl (16 - 8 * c))
                }
                out.px[y * frame.w + x] = packed
            }
        }
        return out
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

    private companion object {
        /** 0 = off, 1 = fully match the original's average colour. */
        const val COLOUR_MATCH = 0.7f
        /** How many frames in a row a lost face is carried over from the previous position. */
        const val HOLD_FRAMES = 5
        const val MIN_SIM = 0.3f
        const val ENH_BLEND = 0.8f
        const val VERIFY_SIM = 0.2f
        /** Weight of the new landmarks when smoothing (1 = no smoothing). */
        const val SMOOTH = 0.6f
    }
}
