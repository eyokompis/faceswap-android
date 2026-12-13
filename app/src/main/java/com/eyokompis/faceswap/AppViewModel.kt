package com.eyokompis.faceswap

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppViewModel(private val app: Application) : AndroidViewModel(app) {

    var sourceBitmap by mutableStateOf<Bitmap?>(null); private set
    var frameBitmap by mutableStateOf<Bitmap?>(null); private set
    var resultBitmap by mutableStateOf<Bitmap?>(null); private set
    var resultInfo by mutableStateOf(""); private set

    var modelsReady by mutableStateOf(Models.allPresent(app)); private set
    var hdReady by mutableStateOf(Models.present(app, Models.HYPER)); private set
    var mode by mutableStateOf(if (Models.present(app, Models.HYPER)) SwapMode.HD else SwapMode.STANDARD)
        private set

    /** 0..1 while downloading, null otherwise. */
    var downloadProgress by mutableStateOf<Float?>(null); private set
    var downloadLabel by mutableStateOf(""); private set

    var working by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    val details = mutableStateListOf<String>()

    private var sourceImg: Img? = null
    private var frameImg: Img? = null
    private var engine: SwapEngine? = null

    val canSwap get() = modelsReady && sourceBitmap != null && frameBitmap != null && !working && !downloading
    val downloading get() = downloadProgress != null

    private fun log(line: String) { details.add(line) }

    fun selectMode(m: SwapMode) {
        if (m == SwapMode.HD && !hdReady) return
        mode = m
    }

    fun setSource(uri: Uri) {
        try {
            val src = ImageDecoder.createSource(app.contentResolver, uri)
            // ImageDecoder applies the EXIF rotation, so portrait photos are not sideways.
            val bmp = ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            sourceImg = Img.fromBitmap(bmp)
            sourceBitmap = bmp
            error = null
            log("Face photo ${bmp.width}x${bmp.height}")
        } catch (e: Exception) {
            error = "Could not read that photo."
            log("Photo error: ${e.message}")
        }
    }

    fun setVideo(uri: Uri) {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(app, uri)
            val secs = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000
            val frame = mmr.getFrameAtTime(0) ?: throw IllegalStateException("no frame")
            frameImg = Img.fromBitmap(frame)
            frameBitmap = frame
            error = null
            log("Video ${frame.width}x${frame.height}, ${secs}s")
        } catch (e: Exception) {
            error = "Could not read that video."
            log("Video error: ${e.message}")
        } finally {
            mmr.release()
        }
    }

    fun downloadModels() {
        if (downloading || modelsReady) return
        runDownload(Models.BASE) { modelsReady = Models.allPresent(app) }
    }

    fun downloadHd() {
        if (downloading || hdReady) return
        runDownload(listOf(Models.HYPER)) {
            hdReady = Models.present(app, Models.HYPER)
            if (hdReady) mode = SwapMode.HD
        }
    }

    private fun runDownload(files: List<ModelFile>, onDone: () -> Unit) {
        error = null
        viewModelScope.launch {
            try {
                downloadProgress = 0f
                for ((i, m) in files.withIndex()) {
                    downloadLabel = if (files.size > 1) "Downloading ${i + 1} of ${files.size}" else "Downloading HD model"
                    withContext(Dispatchers.IO) {
                        Models.download(app, m) { done, total ->
                            val frac = if (total > 0) done.toFloat() / total else 0f
                            downloadProgress = (i + frac) / files.size
                        }
                    }
                }
                onDone()
                log("Download finished")
            } catch (e: Throwable) {
                error = "Download failed. Check your connection and try again."
                log("Download error: ${e.message}")
            } finally {
                downloadProgress = null
            }
        }
    }

    fun swap() {
        val src = sourceImg ?: return
        val frame = frameImg ?: return
        if (!canSwap) return
        val chosen = mode
        error = null
        working = true
        viewModelScope.launch {
            try {
                val outcome = withContext(Dispatchers.Default) {
                    val e = engine ?: SwapEngine(app).also { engine = it }
                    val latent = e.sourceLatent(src, chosen)
                    var timing = ""
                    val out = e.swap(frame, latent, chosen) { timing = it }
                    out to timing
                }
                val (img, timing) = outcome
                if (img == null) {
                    error = "No face found in the video frame."
                } else {
                    val bmp = img.toBitmap()
                    resultBitmap = bmp
                    resultInfo = (if (chosen == SwapMode.HD) "HD · " else "Standard · ") + timing
                    log(resultInfo)
                    withContext(Dispatchers.IO) { saveToGallery(bmp, chosen) }
                }
            } catch (e: Throwable) {
                error = "Swap failed: ${e.message ?: e::class.java.simpleName}"
                log("Swap error: ${e::class.java.simpleName}: ${e.message}")
            } finally {
                working = false
            }
        }
    }

    private fun saveToGallery(bmp: Bitmap, m: SwapMode) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "doppel_${m.name.lowercase()}_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Doppel")
        }
        val uri = app.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
        app.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
