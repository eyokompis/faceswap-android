package com.eyokompis.faceswap

import android.graphics.Bitmap
import kotlin.math.min

/** Simple ARGB pixel buffer with bilinear sampling. */
class Img(val w: Int, val h: Int, val px: IntArray) {

    /** Bilinear sample at (x, y); writes R,G,B (0..255) into out[0..2]. Border pixels are clamped. */
    fun sample(x: Float, y: Float, out: FloatArray) {
        val xf = x.coerceIn(0f, (w - 1).toFloat())
        val yf = y.coerceIn(0f, (h - 1).toFloat())
        val x0 = xf.toInt()
        val y0 = yf.toInt()
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val fx = xf - x0
        val fy = yf - y0
        val p00 = px[y0 * w + x0]
        val p10 = px[y0 * w + x1]
        val p01 = px[y1 * w + x0]
        val p11 = px[y1 * w + x1]
        for (c in 0 until 3) {
            val shift = 16 - 8 * c
            val a = (p00 shr shift) and 0xFF
            val b = (p10 shr shift) and 0xFF
            val cc = (p01 shr shift) and 0xFF
            val d = (p11 shr shift) and 0xFF
            val top = a + (b - a) * fx
            val bot = cc + (d - cc) * fx
            out[c] = top + (bot - top) * fy
        }
    }

    fun toBitmap(): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        return bmp
    }

    fun copy() = Img(w, h, px.copyOf())

    companion object {
        /** Converts a bitmap, downscaling so the long side is at most [maxSide]. */
        fun fromBitmap(src: Bitmap, maxSide: Int = 1280): Img {
            var bmp = src
            if (bmp.config != Bitmap.Config.ARGB_8888) bmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
            val longSide = maxOf(bmp.width, bmp.height)
            if (longSide > maxSide) {
                val s = maxSide.toFloat() / longSide
                bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true)
            }
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            return Img(bmp.width, bmp.height, px)
        }
    }
}
