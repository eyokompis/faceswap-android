package com.eyokompis.faceswap

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import ai.onnxruntime.OrtEnvironment

/**
 * Milestone 1: prove the build + install works on the device, pick the two inputs,
 * and report which ONNX Runtime execution providers this phone offers.
 * The swap pipeline (detect -> align -> embed -> swap -> blend) comes next.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var sourceView: ImageView
    private lateinit var videoView: ImageView

    private var sourcePhoto: Uri? = null
    private var video: Uri? = null

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        sourcePhoto = uri
        contentResolver.openInputStream(uri)?.use {
            sourceView.setImageBitmap(BitmapFactory.decodeStream(it))
        }
        log("Source photo set")
    }

    private val pickVideo = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        video = uri
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(this, uri)
            val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val ms = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val frame: Bitmap? = mmr.getFrameAtTime(0)
            videoView.setImageBitmap(frame)
            log("Video ${w}x$h, ${(ms?.toLongOrNull() ?: 0) / 1000}s")
        } catch (e: Exception) {
            log("Could not read video: ${e.message}")
        } finally {
            mmr.release()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

        button("1. Pick source face photo") { pickPhoto.launch("image/*") }
        sourceView = ImageView(this).apply { adjustViewBounds = true; maxHeight = pad * 12 }
        root.addView(sourceView, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        button("2. Pick target video") { pickVideo.launch("video/*") }
        videoView = ImageView(this).apply { adjustViewBounds = true; maxHeight = pad * 12 }
        root.addView(videoView, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        button("3. Check ONNX Runtime on this phone") { checkRuntime() }

        status = TextView(this).apply { setTextIsSelectable(true) }
        root.addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        setContentView(ScrollView(this).apply { addView(root) })
        log("Ready.")
    }

    private fun checkRuntime() {
        try {
            val providers = OrtEnvironment.getAvailableProviders()
            log("ONNX Runtime providers: $providers")
        } catch (e: Throwable) {
            log("ONNX Runtime failed: ${e.message}")
        }
    }

    private fun log(line: String) {
        status.append(line + "\n")
    }
}
