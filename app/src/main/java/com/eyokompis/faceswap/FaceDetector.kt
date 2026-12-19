package com.eyokompis.faceswap

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

class Face(val box: FloatArray, val kps: FloatArray, val score: Float) {
    val area get() = (box[2] - box[0]) * (box[3] - box[1])
}

/** SCRFD (InsightFace det_10g) face detector with 5 landmarks. */
class FaceDetector(private val env: OrtEnvironment, modelPath: String, opts: OrtSession.SessionOptions) {

    private val session: OrtSession = env.createSession(modelPath, opts)
    private val inputName = session.inputNames.first()
    private val size = 640
    private val strides = intArrayOf(8, 16, 32)

    /** Highest raw face score seen by the last detect() call, for diagnostics. */
    var lastBestScore = 0f
        private set

    fun close() { session.close() }

    fun detect(img: Img, threshold: Float = 0.5f): List<Face> {
        val imRatio = img.h.toFloat() / img.w
        val nw: Int
        val nh: Int
        if (imRatio > 1f) {
            nh = size; nw = (size / imRatio).toInt()
        } else {
            nw = size; nh = (size * imRatio).toInt()
        }
        val scale = nh.toFloat() / img.h

        val plane = size * size
        val blob = FloatArray(3 * plane) { (0f - 127.5f) / 128f }
        val rgb = FloatArray(3)
        for (y in 0 until nh) {
            for (x in 0 until nw) {
                img.sample(x / scale, y / scale, rgb)
                val o = y * size + x
                blob[o] = (rgb[0] - 127.5f) / 128f
                blob[plane + o] = (rgb[1] - 127.5f) / 128f
                blob[2 * plane + o] = (rgb[2] - 127.5f) / 128f
            }
        }

        val input = tensor(env, blob, longArrayOf(1, 3, size.toLong(), size.toLong()))
        val scores = ArrayList<FloatArray>()
        val boxes = ArrayList<FloatArray>()
        val kpss = ArrayList<FloatArray>()
        input.use {
            session.run(mapOf(inputName to input)).use { result ->
                for (entry in result) {
                    val t = entry.value as OnnxTensor
                    val last = t.info.shape.last().toInt()
                    val fb = t.floatBuffer
                    val arr = FloatArray(fb.remaining())
                    fb.get(arr)
                    when (last) {
                        1 -> scores.add(arr)
                        4 -> boxes.add(arr)
                        10 -> kpss.add(arr)
                    }
                }
            }
        }
        // Stride 8 has the most anchors, then 16, then 32.
        scores.sortByDescending { it.size }
        boxes.sortByDescending { it.size }
        kpss.sortByDescending { it.size }
        require(scores.size == 3 && boxes.size == 3 && kpss.size == 3) {
            "Unexpected detector outputs: ${scores.size}/${boxes.size}/${kpss.size}"
        }

        lastBestScore = scores.maxOfOrNull { arr -> arr.maxOrNull() ?: 0f } ?: 0f
        val found = ArrayList<Face>()
        for (k in 0 until 3) {
            val s = strides[k]
            val fw = size / s
            val sc = scores[k]
            val bb = boxes[k]
            val kp = kpss[k]
            for (idx in sc.indices) {
                if (sc[idx] < threshold) continue
                val loc = idx / 2 // two anchors per location
                val cx = ((loc % fw) * s).toFloat()
                val cy = ((loc / fw) * s).toFloat()
                val box = floatArrayOf(
                    (cx - bb[idx * 4] * s) / scale,
                    (cy - bb[idx * 4 + 1] * s) / scale,
                    (cx + bb[idx * 4 + 2] * s) / scale,
                    (cy + bb[idx * 4 + 3] * s) / scale,
                )
                val pts = FloatArray(10)
                for (p in 0 until 5) {
                    pts[2 * p] = (cx + kp[idx * 10 + 2 * p] * s) / scale
                    pts[2 * p + 1] = (cy + kp[idx * 10 + 2 * p + 1] * s) / scale
                }
                found.add(Face(box, pts, sc[idx]))
            }
        }
        return nms(found, 0.4f)
    }

    private fun nms(faces: List<Face>, iouThr: Float): List<Face> {
        val sorted = faces.sortedByDescending { it.score }
        val keep = ArrayList<Face>()
        for (f in sorted) {
            if (keep.none { iou(it.box, f.box) > iouThr }) keep.add(f)
        }
        return keep
    }

    private fun iou(a: FloatArray, b: FloatArray): Float {
        val x1 = max(a[0], b[0]); val y1 = max(a[1], b[1])
        val x2 = min(a[2], b[2]); val y2 = min(a[3], b[3])
        val inter = max(0f, x2 - x1) * max(0f, y2 - y1)
        val ua = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter
        return if (ua <= 0f) 0f else inter / ua
    }
}

/** Creates a float tensor backed by a direct buffer. */
fun tensor(env: OrtEnvironment, data: FloatArray, shape: LongArray): OnnxTensor {
    val bb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder())
    val fb = bb.asFloatBuffer()
    fb.put(data)
    fb.rewind()
    return OnnxTensor.createTensor(env, fb, shape)
}
