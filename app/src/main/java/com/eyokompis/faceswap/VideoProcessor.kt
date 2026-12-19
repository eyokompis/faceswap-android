package com.eyokompis.faceswap

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Reads frames from a video, swaps the face in each one, and writes an H.264 MP4 with the
 * original audio copied over. Everything runs on-device.
 */
class VideoProcessor(private val ctx: Context) {

    class Cancelled : Exception("Cancelled")

    /**
     * @param startSec where in the source video to begin
     * @param lengthSec how many seconds to process
     * @param fps output frame rate (frames are sampled from the source at this rate)
     */
    fun process(
        uri: Uri,
        startSec: Float,
        lengthSec: Float,
        fps: Int,
        engine: SwapEngine,
        latent: FloatArray,
        mode: SwapMode,
        outFile: File,
        isCancelled: () -> Boolean,
        onProgress: (done: Int, total: Int, msPerFrame: Long) -> Unit,
    ) {
        val mmr = MediaMetadataRetriever()
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            mmr.setDataSource(ctx, uri)
            val durationSec = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000f
            val endSec = min(startSec + lengthSec, durationSec)
            val total = max(1, ((endSec - startSec) * fps).toInt())

            val startUs = (startSec * 1_000_000).toLong()
            val firstBmp = mmr.getFrameAtTime(startUs, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: throw IllegalStateException("Could not read the first frame")
            val firstImg = Img.fromBitmap(firstBmp, 1280)
            val w = firstImg.w and 1.inv()
            val h = firstImg.h and 1.inv()

            val audioFormat = aacTrackFormat(uri)

            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, (w.toLong() * h * fps / 8).toInt().coerceIn(2_000_000, 16_000_000))
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder = enc
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            val mux = MediaMuxer(outFile.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux

            var videoTrack = -1
            var audioTrack = -1
            val info = MediaCodec.BufferInfo()

            fun drain(endOfStream: Boolean) {
                var idleTries = 0
                while (true) {
                    val idx = enc.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                    when {
                        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) return
                            if (++idleTries > 500) throw IllegalStateException("Encoder did not finish")
                        }
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            videoTrack = mux.addTrack(enc.outputFormat)
                            if (audioFormat != null) audioTrack = mux.addTrack(audioFormat)
                            mux.start()
                            muxerStarted = true
                        }
                        idx >= 0 -> {
                            val buf = enc.getOutputBuffer(idx)!!
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0 && muxerStarted) {
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                mux.writeSampleData(videoTrack, buf, info)
                            }
                            enc.releaseOutputBuffer(idx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        }
                    }
                }
            }

            fun feed(img: Img, ptsUs: Long, last: Boolean) {
                var idx = enc.dequeueInputBuffer(100_000)
                var guard = 0
                while (idx < 0) {
                    drain(false)
                    idx = enc.dequeueInputBuffer(100_000)
                    if (++guard > 200) throw IllegalStateException("Encoder is stuck")
                }
                if (last) {
                    enc.queueInputBuffer(idx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                } else {
                    val image = enc.getInputImage(idx) ?: throw IllegalStateException("Encoder gave no input image")
                    fillYuv(image, img, w, h)
                    enc.queueInputBuffer(idx, 0, w * h * 3 / 2, ptsUs, 0)
                }
            }

            engine.resetTracking()
            engine.tracking = true
            val t0 = System.nanoTime()

            // Decoding and encoding run on their own threads so the CPU is not idle between frames.
            val decoded = java.util.concurrent.ArrayBlockingQueue<Img>(3)
            val encoded = java.util.concurrent.ArrayBlockingQueue<Pair<Img, Long>>(3)
            val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
            val stop = java.util.concurrent.atomic.AtomicBoolean(false)

            fun <T : Any> takeFrom(q: java.util.concurrent.BlockingQueue<T>): T {
                while (true) {
                    q.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS)?.let { return it }
                    failure.get()?.let { throw it }
                    if (isCancelled()) throw Cancelled()
                }
            }

            fun <T : Any> putInto(q: java.util.concurrent.BlockingQueue<T>, v: T): Boolean {
                while (!stop.get()) {
                    if (q.offer(v, 200, java.util.concurrent.TimeUnit.MILLISECONDS)) return true
                }
                return false
            }

            val reader = Thread {
                try {
                    var lastBmp: Bitmap = firstBmp
                    for (i in 0 until total) {
                        if (stop.get()) break
                        val bmp = if (i == 0) firstBmp else {
                            val tUs = startUs + i * 1_000_000L / fps
                            mmr.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST) ?: lastBmp
                        }
                        lastBmp = bmp
                        if (!putInto(decoded, Img.fromBitmap(bmp, 1280))) break
                    }
                } catch (t: Throwable) { failure.compareAndSet(null, t) }
            }
            val writer = Thread {
                try {
                    var n = 0
                    while (n < total && !stop.get()) {
                        val item = encoded.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                        feed(item.first, item.second, false)
                        drain(false)
                        n++
                    }
                    if (!stop.get()) {
                        feed(firstImg, total * 1_000_000L / fps, true)
                        drain(true)
                    }
                } catch (t: Throwable) { failure.compareAndSet(null, t) }
            }
            reader.start()
            writer.start()
            try {
                for (i in 0 until total) {
                    if (isCancelled()) throw Cancelled()
                    val img = takeFrom(decoded)
                    val out = engine.swap(img, latent, mode) ?: img // no face found: keep the original frame
                    if (!putInto(encoded, out to (i * 1_000_000L / fps))) throw Cancelled()
                    val perFrame = (System.nanoTime() - t0) / 1_000_000 / (i + 1)
                    onProgress(i + 1, total, perFrame)
                }
                writer.join()
                failure.get()?.let { throw it }
            } finally {
                stop.set(true)
                reader.join(5000)
                writer.join(5000)
            }

            if (audioTrack >= 0) {
                try {
                    copyAudio(uri, mux, audioTrack, startUs, (endSec * 1_000_000).toLong())
                } catch (e: Exception) {
                    // Video is still valid without sound.
                }
            }
        } finally {
            engine.tracking = false
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            mmr.release()
        }
    }

    /** Writes an ARGB image into the encoder's flexible YUV420 input image (BT.601, limited range). */
    private fun fillYuv(image: android.media.Image, img: Img, w: Int, h: Int) {
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val px = img.px
        for (y in 0 until h) {
            val row = y * img.w
            for (x in 0 until w) {
                val p = px[row + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val yy = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yBuf.put(y * yPlane.rowStride + x * yPlane.pixelStride, yy.coerceIn(16, 235).toByte())
            }
        }
        for (y in 0 until h / 2) {
            for (x in 0 until w / 2) {
                var r = 0; var g = 0; var b = 0
                for (dy in 0..1) for (dx in 0..1) {
                    val p = px[(2 * y + dy) * img.w + 2 * x + dx]
                    r += (p shr 16) and 0xFF
                    g += (p shr 8) and 0xFF
                    b += p and 0xFF
                }
                r /= 4; g /= 4; b /= 4
                val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                uBuf.put(y * uPlane.rowStride + x * uPlane.pixelStride, u.coerceIn(16, 240).toByte())
                vBuf.put(y * vPlane.rowStride + x * vPlane.pixelStride, v.coerceIn(16, 240).toByte())
            }
        }
    }

    /** Format of the first AAC audio track, or null if there is none (other codecs are skipped). */
    private fun aacTrackFormat(uri: Uri): MediaFormat? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(ctx, uri, null)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC) return f
            }
            return null
        } catch (e: Exception) {
            return null
        } finally {
            ex.release()
        }
    }

    private fun copyAudio(uri: Uri, muxer: MediaMuxer, track: Int, startUs: Long, endUs: Long) {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(ctx, uri, null)
            var audioIdx = -1
            for (i in 0 until ex.trackCount) {
                if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC) { audioIdx = i; break }
            }
            if (audioIdx < 0) return
            ex.selectTrack(audioIdx)
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val buf = ByteBuffer.allocate(1 shl 20)
            val info = MediaCodec.BufferInfo()
            while (true) {
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                val t = ex.sampleTime
                if (t > endUs) break
                val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, n, max(0L, t - startUs), flags)
                muxer.writeSampleData(track, buf, info)
                ex.advance()
            }
        } finally {
            ex.release()
        }
    }
}
