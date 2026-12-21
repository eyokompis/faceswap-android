package com.eyokompis.faceswap

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class ModelFile(val name: String, val url: String, val approxMb: Int)

object Models {
    val DET = ModelFile(
        "det_10g.onnx",
        "https://huggingface.co/public-data/insightface/resolve/main/models/buffalo_l/det_10g.onnx",
        17,
    )
    val ARC = ModelFile(
        "w600k_r50.onnx",
        "https://huggingface.co/public-data/insightface/resolve/main/models/buffalo_l/w600k_r50.onnx",
        174,
    )
    val SWAP = ModelFile(
        "inswapper_128.onnx",
        "https://huggingface.co/ezioruan/inswapper_128.onnx/resolve/main/inswapper_128.onnx",
        554,
    )
    /** Optional 256 px swapper (FaceFusion HyperSwap 1b). */
    val HYPER = ModelFile(
        "hyperswap_1b_256.onnx",
        "https://huggingface.co/facefusion/models-3.3.0/resolve/main/hyperswap_1b_256.onnx",
        403,
    )

    /** Optional occlusion model (xseg_1, DeepFaceLab, GPL-3.0): keeps mouth objects, hands and glasses in front of the face. */
    val OCC = ModelFile(
        "xseg_1.onnx",
        "https://huggingface.co/facefusion/models-3.1.0/resolve/main/xseg_1.onnx",
        70,
    )

    /** Optional face enhancer (GPEN-BFR 256, non-commercial licence): restores detail in the new face. */
    val ENH = ModelFile(
        "gpen_bfr_256.onnx",
        "https://huggingface.co/facefusion/models-3.0.0/resolve/main/gpen_bfr_256.onnx",
        80,
    )

    val BASE = listOf(DET, ARC, SWAP)

    fun dir(ctx: Context): File = File(ctx.filesDir, "models").apply { mkdirs() }
    fun file(ctx: Context, m: ModelFile) = File(dir(ctx), m.name)
    fun present(ctx: Context, m: ModelFile) = file(ctx, m).length() > 1_000_000
    fun allPresent(ctx: Context) = BASE.all { present(ctx, it) }

    /** Downloads [m] unless already present. Progress callback gets (bytesDone, bytesTotal). */
    fun download(ctx: Context, m: ModelFile, onProgress: (Long, Long) -> Unit) {
        val dest = file(ctx, m)
        if (dest.length() > 1_000_000) return
        val part = File(dest.path + ".part")
        part.delete()

        val conn = URL(m.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 30_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("User-Agent", "Doppel/0.3")
        try {
            val code = conn.responseCode
            require(code == 200) { "HTTP $code for ${m.name}" }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (done - lastReport > 2_000_000) {
                            onProgress(done, total)
                            lastReport = done
                        }
                    }
                    onProgress(done, total)
                    require(total <= 0 || done == total) { "Download of ${m.name} was cut off ($done of $total bytes)" }
                }
            }
            require(part.renameTo(dest)) { "Could not save ${m.name}" }
        } finally {
            conn.disconnect()
            if (part.exists()) part.delete()
        }
    }
}
