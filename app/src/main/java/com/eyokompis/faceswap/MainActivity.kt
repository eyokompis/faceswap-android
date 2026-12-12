package com.eyokompis.faceswap

import ai.onnxruntime.OrtEnvironment
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Milestone 2: download models, then swap the face in the first frame of the chosen video
 * with the face from the chosen photo, so we can judge quality before building the video loop.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var sourceView: ImageView
    private lateinit var videoView: ImageView
    private lateinit var resultView: ImageView

    private var sourceImg: Img? = null
    private var frameImg: Img? = null
    private var engine: SwapEngine? = null
    private var busy = false

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        try {
            val bmp = decodeUpright(uri)
            sourceImg = Img.fromBitmap(bmp)
            sourceView.setImageBitmap(bmp)
            log("Source photo ${bmp.width}x${bmp.height}")
        } catch (e: Exception) {
            log("Could not read photo: ${e.message}")
        }
    }

    private val pickVideo = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(this, uri)
            val ms = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val frame: Bitmap = mmr.getFrameAtTime(0) ?: error("no frame")
            frameImg = Img.fromBitmap(frame)
            videoView.setImageBitmap(frame)
            log("Video frame ${frame.width}x${frame.height}, ${(ms?.toLongOrNull() ?: 0) / 1000}s")
        } catch (e: Exception) {
            log("Could not read video: ${e.message}")
        } finally {
            mmr.release()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        fun button(text: String, onClick: () -> Unit) = Button(this).apply {
            this.text = text
            setOnClickListener { onClick() }
            root.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        fun preview(maxHeightPx: Int) = ImageView(this).apply {
            adjustViewBounds = true
            maxHeight = maxHeightPx
            root.addView(this, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }

        button("1. Pick source face photo") { pickPhoto.launch("image/*") }
        sourceView = preview(pad * 12)
        button("2. Pick target video") { pickVideo.launch("video/*") }
        videoView = preview(pad * 12)
        button("3. Download models (~750 MB, use wifi)") { downloadModels() }
        button("4. Swap first frame") { swapFirstFrame() }
        resultView = preview(pad * 40)
        button("Check ONNX Runtime providers") {
            log("Providers: ${OrtEnvironment.getAvailableProviders()}")
        }

        status = TextView(this).apply { setTextIsSelectable(true) }
        root.addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        setContentView(ScrollView(this).apply { addView(root) })
        log(if (Models.allPresent(this)) "Models already downloaded." else "Models not downloaded yet.")
    }

    private fun downloadModels() {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            try {
                for (m in Models.ALL) {
                    log("Downloading ${m.name} (~${m.approxMb} MB)...")
                    var lastPct = -1
                    withContext(Dispatchers.IO) {
                        Models.download(this@MainActivity, m) { done, total ->
                            val pct = if (total > 0) (done * 100 / total).toInt() else -1
                            if (pct / 10 != lastPct / 10) {
                                lastPct = pct
                                runOnUiThread { log("  ${m.name}: $pct%") }
                            }
                        }
                    }
                }
                log("All models downloaded.")
            } catch (e: Throwable) {
                log("Download failed: ${e.message}")
            } finally {
                busy = false
            }
        }
    }

    private fun swapFirstFrame() {
        if (busy) return
        val src = sourceImg
        val frame = frameImg
        if (src == null || frame == null) { log("Pick a photo and a video first."); return }
        if (!Models.allPresent(this)) { log("Download the models first."); return }
        busy = true
        lifecycleScope.launch {
            try {
                log("Loading models (first time takes a while)...")
                val result = withContext(Dispatchers.Default) {
                    val e = engine ?: SwapEngine(this@MainActivity).also { engine = it }
                    val t0 = System.nanoTime()
                    val latent = e.sourceLatent(src)
                    val t1 = System.nanoTime()
                    val out = e.swap(frame, latent) { line -> runOnUiThread { log(line) } }
                    runOnUiThread { log("source identity ${(t1 - t0) / 1_000_000} ms") }
                    out
                }
                if (result == null) {
                    log("No face found in the video frame.")
                } else {
                    val bmp = result.toBitmap()
                    resultView.setImageBitmap(bmp)
                    saveToGallery(bmp)
                }
            } catch (e: Throwable) {
                log("Swap failed: ${e::class.java.simpleName}: ${e.message}")
            } finally {
                busy = false
            }
        }
    }

    private fun decodeUpright(uri: Uri): Bitmap {
        // ImageDecoder applies the EXIF rotation, so portrait photos are not sideways.
        val source = ImageDecoder.createSource(contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    private fun saveToGallery(bmp: Bitmap) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "swap_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FaceSwap")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            log("Saved to Pictures/FaceSwap")
        }
    }

    private fun log(line: String) {
        status.append(line + "\n")
    }
}
