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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppViewModel(private val app: Application) : AndroidViewModel(app) {

    var sourceBitmap by mutableStateOf<Bitmap?>(null); private set
    var frameBitmap by mutableStateOf<Bitmap?>(null); private set
    var resultBitmap by mutableStateOf<Bitmap?>(null); private set
    var resultInfo by mutableStateOf(""); private set

    var modelsReady by mutableStateOf(Models.allPresent(app)); private set
    var hdReady by mutableStateOf(Models.present(app, Models.HYPER)); private set
    var occReady by mutableStateOf(Models.present(app, Models.OCC)); private set
    var useOcclusion by mutableStateOf(true)
    var enhReady by mutableStateOf(Models.present(app, Models.ENH)); private set
    var useEnhancer by mutableStateOf(true)

    // Preview frame scrubber and before/after
    var previewSec by mutableStateOf(0f)
    var resultOriginal by mutableStateOf<Bitmap?>(null); private set
    var resultUri by mutableStateOf<Uri?>(null); private set
    var mode by mutableStateOf(if (Models.present(app, Models.HYPER)) SwapMode.HD else SwapMode.STANDARD)
        private set

    /** 0..1 while downloading, null otherwise. */
    var downloadProgress by mutableStateOf<Float?>(null); private set
    var downloadLabel by mutableStateOf(""); private set

    var working by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    val details = mutableStateListOf<String>()

    // Video processing
    var videoDurationSec by mutableStateOf(0f); private set
    var startSec by mutableStateOf(0f)
    var lengthSec by mutableStateOf(5f)
    var fps by mutableStateOf(15)
    /** Frame rate of the loaded video, capped at 30. */
    var sourceFps by mutableStateOf(30); private set
    /** 0 in [fps] means "same as the video". */
    val outFps get() = if (fps <= 0) sourceFps else fps
    /** Keep the screen on while processing (can be faster than background mode on some phones). */
    var keepScreenOn by mutableStateOf(false)
    /** 0..1 while a video is being processed, null otherwise. */
    var videoProgress by mutableStateOf<Float?>(null); private set
    var videoStatus by mutableStateOf(""); private set
    var videoResult by mutableStateOf<Uri?>(null); private set
    var videoUri by mutableStateOf<Uri?>(null); private set
    @Volatile private var cancelRequested = false

    // Face choice in the video
    var faceChoices by mutableStateOf<List<Bitmap>>(emptyList()); private set
    var selectedFace by mutableStateOf(0); private set
    var scanning by mutableStateOf(false); private set
    /** Small frames spread over the video, shown as a timeline strip. */
    var thumbs by mutableStateOf<List<Bitmap?>>(emptyList()); private set
    /** The part of the video shown in the timeline strip (zoom / pan for long videos). */
    var viewStart by mutableStateOf(0f); private set
    var viewLen by mutableStateOf(0f); private set
    private var thumbJob: kotlinx.coroutines.Job? = null
    var scanStatus by mutableStateOf(""); private set
    private class Person(val thumb: Bitmap, val gallery: MutableList<FloatArray>, var count: Int, var bestArea: Float)
    private var people: List<Person> = emptyList()

    // Faces in the frame the user is looking at
    var frameFaces by mutableStateOf<List<Bitmap>>(emptyList()); private set
    /** Index in [frameFaces] of the chosen person, or -1 if the chosen person is not in this frame. */
    var frameFaceSel by mutableStateOf(-1); private set
    var frameChecked by mutableStateOf(false); private set
    private var frameFaceData: List<Triple<FloatArray, Int, Float>> = emptyList()
    private var userPicked = false
    private var lockAtStart = false
    private var frameFaceJob: kotlinx.coroutines.Job? = null

    // Speed test
    var benchRunning by mutableStateOf(false); private set
    val benchLines = mutableStateListOf<String>()
    var execLabel by mutableStateOf(ExecConfig.load(app).label); private set

    private var sourceImg: Img? = null
    private var frameImg: Img? = null
    private var engine: SwapEngine? = null

    val canSwap get() = modelsReady && sourceBitmap != null && frameBitmap != null && !working && !downloading && !scanning
    val processingVideo get() = videoProgress != null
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
            sourceFps = readSourceFps(uri)
            videoUri = uri
            videoDurationSec = secs.toFloat()
            startSec = 0f
            previewSec = 0f
            lengthSec = minOf(5f, secs.toFloat()).coerceAtLeast(1f)
            videoResult = null
            error = null
            log("Video ${frame.width}x${frame.height}, ${secs}s")
            setView(0f, minOf(secs.toFloat(), 120f).coerceAtLeast(1f))
            faceChoices = emptyList(); people = emptyList(); selectedFace = 0
            frameFaces = emptyList(); frameFaceData = emptyList(); frameFaceSel = -1; frameChecked = false; userPicked = false
            engine?.setTarget(null)
            scanFaces()
        } catch (e: Exception) {
            error = "Could not read that video."
            log("Video error: ${e.message}")
        } finally {
            mmr.release()
        }
    }

    private fun readSourceFps(uri: Uri): Int {
        val ex = android.media.MediaExtractor()
        return try {
            ex.setDataSource(app, uri, null)
            var r = 0
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if ((f.getString(android.media.MediaFormat.KEY_MIME) ?: "").startsWith("video/") && f.containsKey(android.media.MediaFormat.KEY_FRAME_RATE)) {
                    r = Math.round(f.getNumber(android.media.MediaFormat.KEY_FRAME_RATE)?.toFloat() ?: 0f)
                    break
                }
            }
            (if (r in 5..240) r else 30).coerceAtMost(30)
        } catch (e: Throwable) { 30 } finally { ex.release() }
    }

    private fun loadThumbs(uri: Uri) {
        thumbJob?.cancel()
        val vs = viewStart
        val vl = viewLen
        val n = 10
        thumbs = List(n) { null }
        thumbJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val mmr = MediaMetadataRetriever()
                    val out = arrayOfNulls<Bitmap>(n)
                    try {
                        mmr.setDataSource(app, uri)
                        val w0 = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 16
                        val h0 = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 9
                        val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                        val aspect = if (rot == 90 || rot == 270) h0.toFloat() / w0 else w0.toFloat() / h0
                        val th = 128
                        val tw = (th * aspect).toInt().coerceIn(48, 256)
                        for (k in 0 until n) {
                            kotlinx.coroutines.currentCoroutineContext().let { if (!it.isActive) return@withContext }
                            val t = ((vs + vl * (2 * k + 1) / (2f * n)) * 1_000_000).toLong()
                            out[k] = mmr.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, tw, th)
                            if (videoUri == uri) thumbs = out.toList()
                        }
                    } finally { mmr.release() }
                }
            } catch (_: Throwable) {}
        }
    }

    fun setView(start: Float, len: Float = viewLen) {
        val dur = videoDurationSec
        val l = len.coerceIn(minOf(5f, dur), maxOf(dur, 1f))
        viewLen = l
        viewStart = start.coerceIn(0f, (dur - l).coerceAtLeast(0f))
    }

    fun refreshThumbs() { videoUri?.let { loadThumbs(it) } }

    /** Zooms the timeline strip in or out around the preview position. */
    fun zoom(inward: Boolean) {
        val dur = videoDurationSec
        val levels = listOf(10f, 30f, 60f, 120f, 300f, 900f, 3600f)
        val cur = viewLen
        val next = if (inward) levels.lastOrNull { it < cur - 0.5f } ?: return
        else (levels.firstOrNull { it > cur + 0.5f } ?: dur).coerceAtMost(dur)
        val centre = if (previewSec in viewStart..(viewStart + viewLen)) previewSec else viewStart + viewLen / 2
        setView(centre - next / 2, next)
        refreshThumbs()
    }

    /**
     * Samples frames across the whole video, finds the faces in them and groups them by identity,
     * so any person who appears at any point in the clip can be chosen.
     */
    fun scanFaces() {
        val uri = videoUri ?: return
        if (!modelsReady || scanning) return
        scanning = true
        scanStatus = "Looking for people in the video…"
        viewModelScope.launch {
            try {
                val found = withContext(Dispatchers.Default) {
                    val e = engine ?: SwapEngine(app).also { engine = it }
                    val mmr = MediaMetadataRetriever()
                    val list = mutableListOf<Person>()
                    try {
                        mmr.setDataSource(app, uri)
                        val durUs = ((mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000)
                        val n = (durUs / 1_000_000).toInt().coerceIn(4, 16)
                        for (k in 0 until n) {
                            scanStatus = "Looking for people… ${k + 1} of $n"
                            val bmp = mmr.getFrameAtTime(durUs * k / n, MediaMetadataRetriever.OPTION_CLOSEST) ?: continue
                            val img = Img.fromBitmap(bmp, 1280)
                            val full = img.toBitmap()
                            for (f in e.detectFaces(img)) {
                                val emb = e.embedFace(img, f)
                                val hit = list.firstOrNull { p -> p.gallery.maxOf { g -> dotp(g, emb) } > 0.45f }
                                val area = f.area
                                if (hit == null) {
                                    list.add(Person(cropFace(full, f), mutableListOf(emb), 1, area))
                                } else {
                                    hit.count++
                                    if (hit.gallery.size < 8 && hit.gallery.maxOf { g -> dotp(g, emb) } < 0.8f) hit.gallery.add(emb)
                                    if (area > hit.bestArea) {
                                        hit.bestArea = area
                                        list[list.indexOf(hit)] = Person(cropFace(full, f), hit.gallery, hit.count, area)
                                    }
                                }
                            }
                            if (full !== bmp) full.recycle()
                        }
                    } finally { mmr.release() }
                    // Keep people seen more than once, unless that leaves nobody.
                    val sorted = list.sortedByDescending { it.count }
                    val keep = sorted.filter { it.count >= 2 }.ifEmpty { sorted }
                    keep.take(6)
                }
                people = found
                faceChoices = found.map { it.thumb }
                selectedFace = 0
                engine?.setTarget(found.firstOrNull()?.gallery)
                log("People found in the video: ${found.size}")
            } catch (t: Throwable) {
                log("Face scan: ${t.message}")
            } finally {
                scanning = false
                scanStatus = ""
                detectFrameFaces()
            }
        }
    }

    /** Finds the faces in the frame being previewed, so the person can be picked right there. */
    private fun detectFrameFaces() {
        val bmp = frameBitmap ?: return
        if (!modelsReady || scanning || working) return
        frameFaceJob?.cancel()
        frameFaceJob = viewModelScope.launch {
            try {
                val found = withContext(Dispatchers.Default) {
                    val e = engine ?: SwapEngine(app).also { engine = it }
                    val img = Img.fromBitmap(bmp, 1280)
                    val full = img.toBitmap()
                    val out = e.detectFaces(img).map { f -> Triple(cropFace(full, f), e.embedFace(img, f), f.area) }
                    if (full !== bmp) full.recycle()
                    out
                }
                val data = found.map { (_, emb, _) ->
                    var best = -1; var bestSim = 0.4f
                    people.forEachIndexed { idx, p ->
                        val sim = p.gallery.maxOf { g -> dotp(g, emb) }
                        if (sim > bestSim) { bestSim = sim; best = idx }
                    }
                    Triple(emb, best, bestSim)
                }
                frameFaces = found.map { it.first }
                frameFaceData = data
                frameChecked = true
                val inFrame = data.indexOfFirst { it.second == selectedFace }
                if (inFrame >= 0) frameFaceSel = inFrame
                else { frameFaceSel = -1; if (!userPicked && data.isNotEmpty()) applyFramePick(0) }
                if (lockAtStart) { lockAtStart = false; userPicked = true }
            } catch (t: Throwable) {
                log("Frame faces: ${t.message}")
            }
        }
    }

    private fun applyFramePick(i: Int) {
        val (emb, m, sim) = frameFaceData.getOrNull(i) ?: return
        if (m >= 0 && sim >= 0.5f) {
            // Clearly the same person as one already found: reuse them and learn this look too.
            val g = people[m].gallery
            if (g.size < 10 && g.maxOf { dotp(it, emb) } < 0.85f) g.add(emb)
            selectFaceInternal(m)
        } else {
            // Otherwise the face that was tapped IS the target, built from its own look.
            val np = Person(frameFaces[i], mutableListOf(emb), 1, 0f)
            people = people + np
            faceChoices = people.map { it.thumb }
            frameFaceData = frameFaceData.toMutableList().also { it[i] = Triple(emb, people.lastIndex, 1f) }
            selectFaceInternal(people.lastIndex)
        }
        frameFaceSel = i
    }

    /** The user tapped a face in the current frame. */
    fun pickFrameFace(i: Int) { userPicked = true; applyFramePick(i) }

    private fun dotp(a: FloatArray, b: FloatArray): Float {
        var d = 0f
        for (i in a.indices) d += a[i] * b[i]
        return d
    }

    private fun cropFace(bmp: Bitmap, f: Face): Bitmap {
        val bw = f.box[2] - f.box[0]; val bh = f.box[3] - f.box[1]
        val x0 = (f.box[0] - bw * 0.4f).toInt().coerceIn(0, bmp.width - 2)
        val y0 = (f.box[1] - bh * 0.4f).toInt().coerceIn(0, bmp.height - 2)
        val x1 = (f.box[2] + bw * 0.4f).toInt().coerceIn(x0 + 1, bmp.width)
        val y1 = (f.box[3] + bh * 0.4f).toInt().coerceIn(y0 + 1, bmp.height)
        return Bitmap.createBitmap(bmp, x0, y0, x1 - x0, y1 - y0)
    }

    fun selectFace(i: Int) {
        userPicked = true
        selectFaceInternal(i)
        frameFaceSel = frameFaceData.indexOfFirst { it.second == i }
    }

    private fun selectFaceInternal(i: Int) {
        val p = people.getOrNull(i) ?: return
        selectedFace = i
        engine?.setTarget(p.gallery)
    }

    fun downloadModels() {
        if (downloading || modelsReady) return
        runDownload(Models.BASE, "Downloading models") { modelsReady = Models.allPresent(app); scanFaces() }
    }

    fun downloadHd() {
        if (downloading || hdReady) return
        runDownload(listOf(Models.HYPER)) {
            hdReady = Models.present(app, Models.HYPER)
            if (hdReady) mode = SwapMode.HD
        }
    }

    fun downloadOcc() {
        if (downloading || occReady) return
        runDownload(listOf(Models.OCC), "Downloading occlusion model") {
            occReady = Models.present(app, Models.OCC)
        }
    }

    fun downloadEnh() {
        if (downloading || enhReady) return
        runDownload(listOf(Models.ENH), "Downloading face enhancer") {
            enhReady = Models.present(app, Models.ENH)
        }
    }

    /** Loads the video frame at [previewSec] for the preview. */
    private var previewJob: kotlinx.coroutines.Job? = null

    fun loadPreviewFrame() {
        val uri = videoUri ?: return
        val t = previewSec
        if (working) return
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            try {
                val bmp = withContext(Dispatchers.IO) {
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(app, uri)
                        mmr.getFrameAtTime((t * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST)
                    } finally { mmr.release() }
                } ?: return@launch
                frameImg = Img.fromBitmap(bmp)
                frameBitmap = bmp
                error = null
                detectFrameFaces()
            } catch (e: Throwable) {
                error = "Could not read that frame."
            }
        }
    }

    /** Sets the moment used by Swap preview (and Start/End here) and loads that frame. */
    fun setPreview(t: Float, load: Boolean = true) {
        previewSec = t.coerceIn(0f, videoDurationSec)
        if (load) loadPreviewFrame()
    }

    /** Jumps the preview to [t] seconds, moving the timeline view if needed. */
    fun jumpTo(t: Float) {
        val dur = videoDurationSec
        previewSec = t.coerceIn(0f, dur)
        if (previewSec < viewStart || previewSec > viewStart + viewLen) {
            setView(previewSec - viewLen / 2)
            refreshThumbs()
        }
        loadPreviewFrame()
    }

    /** Makes the previewed moment the start of the part to process. */
    fun startHere() {
        val dur = videoDurationSec
        if (dur < 2f) return
        lockAtStart = true
        val s = previewSec.coerceIn(0f, dur - 1f)
        val e = startSec + lengthSec
        startSec = s
        lengthSec = (if (e - s >= 1f) minOf(e - s, 60f) else minOf(5f, dur - s)).coerceAtLeast(1f)
    }

    /** Makes the previewed moment the end of the part to process. */
    fun endHere() {
        val dur = videoDurationSec
        if (dur < 2f) return
        val e = previewSec.coerceIn(1f, dur)
        if (e - startSec >= 1f) {
            lengthSec = minOf(e - startSec, 60f)
        } else {
            val ns = (e - 5f).coerceAtLeast(0f)
            startSec = ns
            lengthSec = (e - ns).coerceAtLeast(1f)
        }
    }

    fun useAsStart() { startSec = previewSec.coerceAtMost((videoDurationSec - 1f).coerceAtLeast(0f)) }

    private fun runDownload(files: List<ModelFile>, label: String = "Downloading HD model", onDone: () -> Unit) {
        error = null
        viewModelScope.launch {
            try {
                downloadProgress = 0f
                for ((i, m) in files.withIndex()) {
                    downloadLabel = if (files.size > 1) "Downloading ${i + 1} of ${files.size}" else label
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
                engine?.useOcclusion = useOcclusion
                val outcome = withContext(Dispatchers.Default) {
                    val e = engine ?: SwapEngine(app).also { engine = it }
                    e.useOcclusion = useOcclusion
                    e.useEnhancer = useEnhancer
                    val latent = e.sourceLatent(src, chosen)
                    var timing = ""
                    val out = e.swap(frame, latent, chosen) { timing = it }
                    out to timing
                }
                val (img, timing) = outcome
                if (img == null) {
                    error = if (engine?.hasTarget == true) "The chosen person is not in this frame. Move the preview to a frame where they are visible." else "No face found in the video frame."
                } else {
                    val bmp = img.toBitmap()
                    resultOriginal = frame.toBitmap()
                    resultBitmap = bmp
                    resultInfo = (if (chosen == SwapMode.HD) "HD · " else "Standard · ") + timing
                    log(resultInfo)
                    resultUri = withContext(Dispatchers.IO) { saveToGallery(bmp, chosen) }
                }
            } catch (e: Throwable) {
                error = "Swap failed: ${e.message ?: e::class.java.simpleName}"
                log("Swap error: ${e::class.java.simpleName}: ${e.message}")
            } finally {
                working = false
            }
        }
    }

    private fun saveToGallery(bmp: Bitmap, m: SwapMode): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "doppel_${m.name.lowercase()}_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Doppel")
        }
        val uri = app.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        app.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return uri
    }

    // Presets: quality / speed combinations in one tap.
    enum class Preset(val label: String, val hd: Boolean, val fps: Int, val occ: Boolean, val enh: Boolean, val hint: String) {
        FAST("Fast", false, 10, false, false, "Standard quality, 10 fps. Quickest, good for tests."),
        BALANCED("Balanced", true, 15, true, false, "HD if installed, occlusion on, 15 fps."),
        BEST("Best", true, 0, true, true, "HD, occlusion, face enhancer, same frame rate as the video (up to 30 fps). Slowest, smoothest."),
    }

    fun applyPreset(p: Preset) {
        mode = if (p.hd && hdReady) SwapMode.HD else SwapMode.STANDARD
        fps = p.fps
        useOcclusion = p.occ
        useEnhancer = p.enh
    }

    fun isPreset(p: Preset): Boolean =
        mode == (if (p.hd && hdReady) SwapMode.HD else SwapMode.STANDARD) &&
            fps == p.fps && useOcclusion == p.occ && useEnhancer == p.enh

    fun benchmark() {
        val src = sourceImg ?: return
        val frame = frameImg ?: return
        if (!canSwap) return
        val chosen = mode
        benchRunning = true
        working = true
        benchLines.clear()
        error = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) {
                    val e = engine ?: SwapEngine(app).also { engine = it }
                    e.useOcclusion = useOcclusion
                    e.useEnhancer = useEnhancer
                    val candidates = listOf(
                        ExecConfig("CPU", 4), ExecConfig("CPU", 3), ExecConfig("CPU", 5),
                        ExecConfig("XNNPACK", 4), ExecConfig("XNNPACK", 3), ExecConfig("NNAPI", 4),
                    )
                    var baseline: Img? = null
                    var best: Pair<ExecConfig, Long>? = null
                    for (c in candidates) {
                        benchLines.add("${c.label}: testing…")
                        val idx = benchLines.size - 1
                        try {
                            e.applyConfig(c)
                            val latent = e.sourceLatent(src, chosen)
                            e.swap(frame, latent, chosen) // warm-up (includes model compile)
                            val t0 = System.nanoTime()
                            var out: Img? = null
                            repeat(2) { out = e.swap(frame, latent, chosen) }
                            val ms = (System.nanoTime() - t0) / 2_000_000
                            val o = out ?: throw IllegalStateException("no face in test frame")
                            if (baseline == null) baseline = o
                            val diff = meanDiff(baseline!!, o)
                            val ok = diff < 4.0
                            benchLines[idx] = "${c.label}: $ms ms/frame" + if (ok) "" else " (output differs, skipped)"
                            if (ok && (best == null || ms < best!!.second)) best = c to ms
                        } catch (t: Throwable) {
                            benchLines[idx] = "${c.label}: not usable (${t.message?.take(60) ?: t::class.java.simpleName})"
                        }
                    }
                    val pick = best?.first ?: ExecConfig.DEFAULT
                    e.applyConfig(pick)
                    ExecConfig.save(app, pick)
                    execLabel = pick.label
                    benchLines.add("Using: ${pick.label}" + (best?.let { " (${it.second} ms/frame)" } ?: ""))
                }
            } catch (t: Throwable) {
                error = "Speed test failed: ${t.message ?: t::class.java.simpleName}"
            } finally {
                benchRunning = false
                working = false
            }
        }
    }

    private fun meanDiff(a: Img, b: Img): Double {
        if (a.w != b.w || a.h != b.h) return 255.0
        var sum = 0L
        for (i in a.px.indices) {
            val p = a.px[i]; val q = b.px[i]
            sum += kotlin.math.abs(((p shr 16) and 255) - ((q shr 16) and 255)) +
                kotlin.math.abs(((p shr 8) and 255) - ((q shr 8) and 255)) +
                kotlin.math.abs((p and 255) - (q and 255))
        }
        return sum / (3.0 * a.px.size)
    }

    fun cancelVideo() { cancelRequested = true }

    fun processVideo() {
        val src = sourceImg ?: return
        val uri = videoUri ?: return
        if (!canSwap) return
        val chosen = mode
        val start = startSec
        val length = lengthSec
        val rate = outFps
        error = null
        videoResult = null
        cancelRequested = false
        working = true
        videoProgress = 0f
        videoStatus = "Preparing…"
        try { ProcessingService.start(app) } catch (e: Throwable) { log("Service: ${e.message}") }
        viewModelScope.launch {
            val outFile = java.io.File(app.cacheDir, "doppel_out.mp4")
            try {
                withContext(Dispatchers.Default) {
                    val e = engine ?: SwapEngine(app).also { engine = it }
                    e.useOcclusion = useOcclusion
                    e.useEnhancer = useEnhancer
                    val latent = e.sourceLatent(src, chosen)
                    VideoProcessor(app).process(
                        uri, start, length, rate, e, latent, chosen, outFile,
                        isCancelled = { cancelRequested },
                    ) { done, total, msPerFrame ->
                        val remainingSec = (total - done) * msPerFrame / 1000
                        videoProgress = done.toFloat() / total
                        videoStatus = "Frame $done of $total · about ${formatDuration(remainingSec)} left"
                        ProcessingService.update(app, videoStatus, (done * 100 / total))
                    }
                }
                videoStatus = "Saving…"
                val saved = withContext(Dispatchers.IO) { saveVideoToGallery(outFile, chosen) }
                videoResult = saved
                log("Video saved (${chosen.name.lowercase()}, ${length.toInt()} s at $rate fps)")
                ProcessingService.done(app, "Video finished. Saved to Movies/Doppel.")
            } catch (e: VideoProcessor.Cancelled) {
                error = "Video processing cancelled."
            } catch (e: Throwable) {
                error = "Video failed: ${e.message ?: e::class.java.simpleName}"
                ProcessingService.done(app, "Video failed.")
                log("Video error: ${e::class.java.simpleName}: ${e.message}")
            } finally {
                outFile.delete()
                ProcessingService.stop(app)
                videoProgress = null
                videoStatus = ""
                working = false
            }
        }
    }

    private fun formatDuration(totalSec: Long): String {
        val m = totalSec / 60
        val s = totalSec % 60
        return if (m > 0) "${m} min ${s} s" else "${s} s"
    }

    private fun saveVideoToGallery(file: java.io.File, m: SwapMode): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "doppel_${m.name.lowercase()}_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Doppel")
        }
        val uri = app.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        app.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
        return uri
    }
}
