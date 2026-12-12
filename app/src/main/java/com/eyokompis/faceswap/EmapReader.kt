package com.eyokompis.faceswap

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * inswapper_128.onnx stores its 512x512 identity projection matrix ("emap") as the last
 * initializer of the graph. There is no ONNX library on Android, so this walks the protobuf
 * wire format directly and seeks past everything large.
 */
object EmapReader {

    fun read(file: File): FloatArray {
        RandomAccessFile(file, "r").use { f ->
            val total = f.length()

            // ModelProto: find field 7 (graph).
            var graphStart = -1L
            var graphLen = -1L
            var pos = 0L
            while (pos < total) {
                f.seek(pos)
                val tag = varint(f)
                val field = (tag ushr 3).toInt()
                when ((tag and 7).toInt()) {
                    0 -> varint(f)
                    1 -> f.skipBytes(8)
                    5 -> f.skipBytes(4)
                    2 -> {
                        val len = varint(f)
                        val start = f.filePointer
                        if (field == 7) { graphStart = start; graphLen = len }
                        f.seek(start + len)
                    }
                    else -> error("Unsupported protobuf wire type")
                }
                pos = f.filePointer
            }
            require(graphStart >= 0) { "Graph not found in model" }

            // GraphProto: remember the last field 5 (initializer).
            var lastStart = -1L
            var lastLen = -1L
            pos = graphStart
            val graphEnd = graphStart + graphLen
            while (pos < graphEnd) {
                f.seek(pos)
                val tag = varint(f)
                val field = (tag ushr 3).toInt()
                when ((tag and 7).toInt()) {
                    0 -> varint(f)
                    1 -> f.skipBytes(8)
                    5 -> f.skipBytes(4)
                    2 -> {
                        val len = varint(f)
                        val start = f.filePointer
                        if (field == 5) { lastStart = start; lastLen = len }
                        f.seek(start + len)
                    }
                    else -> error("Unsupported protobuf wire type")
                }
                pos = f.filePointer
            }
            require(lastStart >= 0) { "No initializers found" }
            require(lastLen in 1_048_576L..1_048_576L + 1024L) { "Last initializer has unexpected size $lastLen" }

            // TensorProto: field 9 = raw_data.
            val tensor = ByteArray(lastLen.toInt())
            f.seek(lastStart)
            f.readFully(tensor)
            val bb = ByteBuffer.wrap(tensor)
            var rawStart = -1
            var rawLen = -1
            val seen = StringBuilder()
            while (bb.hasRemaining()) {
                val tag = varint(bb)
                val field = (tag ushr 3).toInt()
                when ((tag and 7).toInt()) {
                    0 -> varint(bb)
                    1 -> bb.position(bb.position() + 8)
                    5 -> bb.position(bb.position() + 4)
                    2 -> {
                        val len = varint(bb).toInt()
                        seen.append(" f$field:$len")
                        // Field 9 = raw_data, field 4 = float_data (packed). Both are little-endian float32.
                        if ((field == 9 || field == 4) && len == 512 * 512 * 4) { rawStart = bb.position(); rawLen = len }
                        bb.position(bb.position() + len)
                    }
                    else -> error("Unsupported protobuf wire type")
                }
            }
            require(rawLen == 512 * 512 * 4) { "emap layout not recognised (fields:$seen, size $lastLen)" }
            val out = FloatArray(512 * 512)
            ByteBuffer.wrap(tensor, rawStart, rawLen).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(out)
            return out
        }
    }

    private fun varint(f: RandomAccessFile): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val b = f.read()
            require(b >= 0) { "Unexpected end of file" }
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
    }

    private fun varint(bb: ByteBuffer): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val b = bb.get().toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
    }
}
