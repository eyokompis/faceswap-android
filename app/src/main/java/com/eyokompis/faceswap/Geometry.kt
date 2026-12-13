package com.eyokompis.faceswap

/**
 * 2D similarity transform: x' = a*x - b*y + tx ; y' = b*x + a*y + ty
 * (rotation + uniform scale + translation, no reflection).
 */
class Sim(val a: Float, val b: Float, val tx: Float, val ty: Float) {
    fun x(px: Float, py: Float) = a * px - b * py + tx
    fun y(px: Float, py: Float) = b * px + a * py + ty

    fun inverse(): Sim {
        val det = a * a + b * b
        val ia = a / det
        val ib = -b / det
        val itx = -(ia * tx - ib * ty)
        val ity = -(ib * tx + ia * ty)
        return Sim(ia, ib, itx, ity)
    }

    companion object {
        /** Least-squares similarity mapping 5 source points to 5 destination points (x0,y0,x1,y1,...). */
        fun estimate(src: FloatArray, dst: FloatArray): Sim {
            val n = src.size / 2
            var msx = 0f; var msy = 0f; var mdx = 0f; var mdy = 0f
            for (i in 0 until n) {
                msx += src[2 * i]; msy += src[2 * i + 1]
                mdx += dst[2 * i]; mdy += dst[2 * i + 1]
            }
            msx /= n; msy /= n; mdx /= n; mdy /= n
            var num1 = 0f; var num2 = 0f; var den = 0f
            for (i in 0 until n) {
                val xs = src[2 * i] - msx
                val ys = src[2 * i + 1] - msy
                val xd = dst[2 * i] - mdx
                val yd = dst[2 * i + 1] - mdy
                num1 += xs * xd + ys * yd
                num2 += xs * yd - ys * xd
                den += xs * xs + ys * ys
            }
            val a = num1 / den
            val b = num2 / den
            val tx = mdx - (a * msx - b * msy)
            val ty = mdy - (b * msx + a * msy)
            return Sim(a, b, tx, ty)
        }
    }
}

object Align {
    /** ArcFace 5-point template for a 112x112 crop. */
    private val ARC112 = floatArrayOf(
        38.2946f, 51.6963f,
        73.5318f, 51.5014f,
        56.0252f, 71.7366f,
        41.5493f, 92.3655f,
        70.7299f, 92.2041f,
    )

    /**
     * Alignment template for a crop of [size] pixels.
     * 112 is the plain ArcFace template (used by the identity model). Swapper crops (128, 256)
     * use the "arcface_128" layout: the 112 template shifted 8 px right in a 128 grid, then scaled.
     * (Scaling the 112 template directly, as an earlier build did, makes the face too large.)
     */
    fun template(size: Int): FloatArray {
        if (size == 112) return ARC112.copyOf()
        val s = size / 128f
        return FloatArray(10) { i -> (ARC112[i] + if (i % 2 == 0) 8f else 0f) * s }
    }

    /** Transform from frame coordinates to the aligned crop of [size] pixels. */
    fun frameToCrop(kps: FloatArray, size: Int): Sim = Sim.estimate(kps, template(size))

    /**
     * Warps an aligned crop out of [img] and returns it as CHW floats, RGB,
     * each channel computed as (value - mean) / std.
     */
    fun crop(img: Img, frameToCrop: Sim, size: Int, mean: Float, std: Float): FloatArray {
        val inv = frameToCrop.inverse()
        val out = FloatArray(3 * size * size)
        val rgb = FloatArray(3)
        val plane = size * size
        for (v in 0 until size) {
            for (u in 0 until size) {
                val sx = inv.x(u.toFloat(), v.toFloat())
                val sy = inv.y(u.toFloat(), v.toFloat())
                img.sample(sx, sy, rgb)
                val o = v * size + u
                out[o] = (rgb[0] - mean) / std
                out[plane + o] = (rgb[1] - mean) / std
                out[2 * plane + o] = (rgb[2] - mean) / std
            }
        }
        return out
    }
}
