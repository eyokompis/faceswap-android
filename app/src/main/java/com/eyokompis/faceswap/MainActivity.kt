package com.eyokompis.faceswap

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eyokompis.faceswap.ui.DoppelTheme
import com.eyokompis.faceswap.ui.Palette

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            val keepOn = vm.keepScreenOn && vm.processingVideo
            androidx.compose.runtime.LaunchedEffect(keepOn) {
                if (keepOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            DoppelTheme {
                val pickFace = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                    uri?.let(vm::setSource)
                }
                val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                    uri?.let(vm::setVideo)
                }
                MainScreen(
                    vm = vm,
                    onPickFace = { pickFace.launch("image/*") },
                    onPickVideo = { pickVideo.launch("video/*") },
                )
            }
        }
    }
}

@Composable
private fun MainScreen(vm: AppViewModel, onPickFace: () -> Unit, onPickVideo: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        var showGuide by remember { mutableStateOf(false) }
        Header { showGuide = true }
        if (showGuide) GuideDialog { showGuide = false }
        ModelsCard(vm)
        if (vm.modelsReady && !vm.downloading) QualityCard(vm)

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PickTile("Face", "Clear, front-facing photo", vm.sourceBitmap, onPickFace, Modifier.weight(1f))
            PickTile("Video", "The clip to edit", vm.frameBitmap, onPickVideo, Modifier.weight(1f))
        }

        if (vm.videoDurationSec > 1f && vm.frameBitmap != null) PreviewScrubber(vm)

        if (vm.faceChoices.size > 1 || vm.scanning) FaceChooser(vm)

        Button(
            onClick = vm::swap,
            enabled = vm.canSwap,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Palette.Violet,
                contentColor = Color.White,
                disabledContainerColor = Palette.Surface2,
                disabledContentColor = Palette.TextLo,
            ),
        ) {
            if (vm.working) {
                CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                Text("  Working…", fontWeight = FontWeight.SemiBold)
            } else {
                Text("Swap preview", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            }
        }

        vm.error?.let {
            Text(it, color = Palette.Error, fontSize = 14.sp)
        }

        vm.resultBitmap?.let { ResultCard(it, vm.resultOriginal, vm.resultInfo, vm.resultUri) }

        if (vm.frameBitmap != null && vm.modelsReady) VideoCard(vm)

        Details(vm.details)
    }
}

@Composable
private fun PreviewScrubber(vm: AppViewModel) {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Preview frame: ${"%.1f".format(vm.previewSec)} s", fontWeight = FontWeight.SemiBold, color = Palette.TextHi)
            Slider(
                value = vm.previewSec.coerceIn(0f, vm.videoDurationSec),
                onValueChange = { vm.previewSec = it },
                onValueChangeFinished = vm::loadPreviewFrame,
                valueRange = 0f..vm.videoDurationSec,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = vm::useAsStart,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Palette.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
                ) { Text("Use as start") }
                Text("Test the swap on any moment before processing.", fontSize = 12.sp, color = Palette.TextLo, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun FaceChooser(vm: AppViewModel) {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Who to swap in the video", fontWeight = FontWeight.SemiBold, color = Palette.TextHi)
            if (vm.scanning) Text(vm.scanStatus.ifEmpty { "Please wait…" }, fontSize = 12.sp, color = Palette.TextLo)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                vm.faceChoices.forEachIndexed { i, bmp ->
                    val sel = vm.selectedFace == i
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Face ${i + 1}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(if (sel) 3.dp else 1.dp, if (sel) Palette.Teal else Palette.Outline, RoundedCornerShape(14.dp))
                            .clickable(enabled = !vm.working) { vm.selectFace(i) },
                    )
                }
            }
            Text("People from the whole clip, not just the first second. Tap one. The app follows them and leaves everyone else alone.", fontSize = 12.sp, color = Palette.TextLo)
        }
    }
}

@Composable
private fun Header(onGuide: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Logo(Modifier.size(40.dp))
        Column(Modifier.weight(1f)) {
            Text("Doppel", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Palette.TextHi, letterSpacing = 0.5.sp)
            Text("On-device face swap", fontSize = 13.sp, color = Palette.TextLo)
        }
        OutlinedButton(
            onClick = onGuide,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Palette.Outline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
        ) { Text("Guide") }
    }
}

@Composable
private fun GuideDialog(onClose: () -> Unit) {
    @Composable
    fun H(t: String) = Text(t, fontWeight = FontWeight.SemiBold, color = Palette.Teal, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
    @Composable
    fun P(t: String) = Text(t, color = Palette.TextHi, fontSize = 13.sp, lineHeight = 18.sp)

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        containerColor = Palette.Surface,
        title = { Text("Guide", color = Palette.TextHi, fontWeight = FontWeight.Bold) },
        confirmButton = { TextButton(onClick = onClose) { Text("Close", color = Palette.Teal) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                P("Doppel puts the face from a photo onto a person in a video. Everything runs on your phone. Only the one-time model download uses the internet. Nothing is uploaded.")

                H("How to use it")
                P("1. Download the models (first time only).\n2. Pick a Face photo: clear, front-facing, good light.\n3. Pick a Video.\n4. Swap preview shows the first frame.\n5. Process video makes the finished clip.")

                H("Quality")
                P("Standard 128 px: faster, a bit softer.\nHD 256 px: sharper but slower. Needs an extra 400 MB download, and its licence is research-only.")
                P("Occlusion model: keeps things in front of the face (hand, food, microphone) on top of the new face. About 70 MB.")
                P("Face enhancer: sharpens the new face with a small extra model (about 80 MB, non-commercial licence). Adds some time per frame.")
                P("Speed test: tries different ways of running the models and saves the fastest. Needs a face photo and a video loaded. Takes a few minutes.")

                H("Preview")
                P("Preview frame: drag the slider to any moment in the video and press Swap preview to test the result there. Press and hold the result to compare with the original. Use as start sets where processing begins.")

                H("Who to swap")
                P("If the video has several people, tap the one to swap. All people from the whole clip are listed. The app follows that person and leaves the others alone.")

                H("Process video")
                P("Start and Length: which part of the clip to process.\nFrame rate: more fps looks smoother but takes longer. Each frame takes several seconds, so try a short clip first.\nKeep screen on: off = it keeps working in the background and shows progress in a notification. On = may be faster, but keep Doppel open.\nCancel stops it at any time.")

                H("Presets")
                P("Fast, Balanced and Best set quality, frame rate and the extras in one tap. You can still change each setting afterwards.")

                H("Share")
                P("Share on a finished picture or video sends it to any app. Files are also in your gallery.")

                H("Where files go")
                P("Photos: Pictures/Doppel\nVideos: Movies/Doppel\nThe original audio is kept. If it is not AAC it is converted automatically.")

                H("If something goes wrong")
                P("Open Details at the bottom. It shows what the app did and where it failed. No face found: use a sharper, closer photo or a different clip start.")

                H("Please note")
                P("Only use faces of people who agreed to it, and say clearly when a video is edited.")
            }
        },
    )
}

@Composable
private fun Logo(modifier: Modifier) {
    Canvas(modifier) {
        val r = size.minDimension * 0.30f
        val left = Offset(size.width * 0.37f, size.height / 2)
        val right = Offset(size.width * 0.63f, size.height / 2)
        drawCircle(Palette.Violet, r, left)
        drawCircle(Palette.Teal, r, right)
        val leftPath = Path().apply {
            addOval(androidx.compose.ui.geometry.Rect(left, r))
        }
        clipPath(leftPath, ClipOp.Intersect) {
            drawCircle(Color(0xFFF4F6FF), r, right)
        }
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = Palette.Surface,
        border = BorderStroke(1.dp, Palette.Outline),
        content = content,
    )
}

@Composable
private fun ModelsCard(vm: AppViewModel) {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                vm.downloading -> {
                    Text(vm.downloadLabel, fontWeight = FontWeight.SemiBold, color = Palette.TextHi)
                    LinearProgressIndicator(
                        progress = { vm.downloadProgress ?: 0f },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = Palette.Teal,
                        trackColor = Palette.Surface2,
                    )
                    Text("Keep the app open. Wi-Fi recommended.", fontSize = 13.sp, color = Palette.TextLo)
                }

                vm.modelsReady -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(Palette.Teal.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Check, null, tint = Palette.Teal, modifier = Modifier.size(18.dp))
                    }
                    Column {
                        Text("Models ready", fontWeight = FontWeight.SemiBold, color = Palette.TextHi)
                        Text("Everything runs on this phone", fontSize = 13.sp, color = Palette.TextLo)
                    }
                }

                else -> {
                    Text("Download models", fontWeight = FontWeight.SemiBold, color = Palette.TextHi)
                    Text(
                        "One-time download, about 750 MB. After this it works offline.",
                        fontSize = 13.sp, color = Palette.TextLo,
                    )
                    OutlinedButton(
                        onClick = vm::downloadModels,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Palette.Teal),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
                    ) { Text("Download") }
                }
            }
        }
    }
}

@Composable
private fun QualityCard(vm: AppViewModel) {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Quality", fontWeight = FontWeight.SemiBold, color = Palette.TextHi)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in AppViewModel.Preset.values()) {
                    FilterChip(
                        selected = vm.isPreset(p),
                        onClick = { vm.applyPreset(p) },
                        enabled = !vm.working,
                        label = { Text(p.label) },
                    )
                }
            }
            AppViewModel.Preset.values().firstOrNull { vm.isPreset(it) }?.let {
                Text(it.hint, fontSize = 12.sp, color = Palette.TextLo)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = vm.mode == SwapMode.STANDARD,
                    onClick = { vm.selectMode(SwapMode.STANDARD) },
                    label = { Text("Standard · 128 px") },
                )
                FilterChip(
                    selected = vm.mode == SwapMode.HD,
                    onClick = { vm.selectMode(SwapMode.HD) },
                    enabled = vm.hdReady,
                    label = { Text("HD · 256 px") },
                )
            }
            if (!vm.hdReady) {
                Text(
                    "HD needs one extra download, about 400 MB. Its licence is research-only, so read it before using results for anything but your own tests.",
                    fontSize = 12.sp, color = Palette.TextLo,
                )
                OutlinedButton(
                    onClick = vm::downloadHd,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Palette.Teal),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
                ) { Text("Download HD model") }
            }
            Text("Speed: ${vm.execLabel}", fontSize = 12.sp, color = Palette.TextLo)
            OutlinedButton(
                onClick = vm::benchmark,
                enabled = vm.canSwap,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Palette.Outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
            ) { Text(if (vm.benchRunning) "Testing…" else "Run speed test") }
            for (line in vm.benchLines) Text(line, fontSize = 12.sp, color = Palette.TextLo)
            Text(
                "Needs a face photo and a video loaded. Takes a few minutes; the fastest setting is saved.",
                fontSize = 11.sp, color = Palette.TextLo,
            )
            if (!vm.enhReady) {
                Text(
                    "Face enhancer: restores fine detail so the new face looks sharper. About 80 MB, adds some time per frame. Licence: non-commercial.",
                    fontSize = 12.sp, color = Palette.TextLo,
                )
                OutlinedButton(
                    onClick = vm::downloadEnh,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Palette.Teal),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
                ) { Text("Download face enhancer") }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Switch(checked = vm.useEnhancer, onCheckedChange = { vm.useEnhancer = it })
                    Text("Sharpen the new face", fontSize = 13.sp, color = Palette.TextHi)
                }
            }
            if (!vm.occReady) {
                Text(
                    "Things in front of the face (a hand, food, a mic) can end up behind the new face. A small extra model, about 70 MB, fixes that. Licence: GPL-3.0.",
                    fontSize = 12.sp, color = Palette.TextLo,
                )
                OutlinedButton(
                    onClick = vm::downloadOcc,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Palette.Teal),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
                ) { Text("Download occlusion model") }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Switch(checked = vm.useOcclusion, onCheckedChange = { vm.useOcclusion = it })
                    Text("Keep objects in front of the face", fontSize = 13.sp, color = Palette.TextHi)
                }
            }
        }
    }
}

@Composable
private fun PickTile(title: String, hint: String, bitmap: Bitmap?, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        modifier = modifier.aspectRatio(0.85f).clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = Palette.Surface,
        border = BorderStroke(1.dp, Palette.Outline),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().background(Color.Black),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(0xCC0B0D12))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text("$title · tap to change", fontSize = 13.sp, color = Palette.TextHi)
                }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(12.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(Palette.Surface2),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Add, null, tint = Palette.Violet)
                    }
                    Text(title, fontWeight = FontWeight.SemiBold, color = Palette.TextHi, modifier = Modifier.padding(top = 10.dp))
                    Text(hint, fontSize = 12.sp, color = Palette.TextLo, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun KeepScreenRow(vm: AppViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        androidx.compose.material3.Switch(checked = vm.keepScreenOn, onCheckedChange = { vm.keepScreenOn = it })
        Column {
            Text("Keep screen on", fontSize = 13.sp, color = Palette.TextHi)
            Text("Off: runs in the background. On: may be faster.", fontSize = 11.sp, color = Palette.TextLo)
        }
    }
}

@Composable
private fun VideoCard(vm: AppViewModel) {
    val context = LocalContext.current
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Process video", fontWeight = FontWeight.SemiBold, color = Palette.TextHi)

            if (vm.processingVideo) {
                LinearProgressIndicator(
                    progress = { vm.videoProgress ?: 0f },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = Palette.Violet,
                    trackColor = Palette.Surface2,
                )
                Text(vm.videoStatus, fontSize = 13.sp, color = Palette.TextLo)
                Text(
                    if (vm.keepScreenOn) "Screen stays on. Keep Doppel open."
                    else "You can leave the app or turn the screen off. Progress shows in the notification.",
                    fontSize = 12.sp, color = Palette.TextLo,
                )
                KeepScreenRow(vm)
                OutlinedButton(
                    onClick = vm::cancelVideo,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Palette.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
                ) { Text("Cancel") }
            } else {
                val dur = vm.videoDurationSec
                val maxStart = (dur - 1f).coerceAtLeast(0f)
                Text("Start: ${vm.startSec.toInt()} s", fontSize = 13.sp, color = Palette.TextLo)
                Slider(
                    value = vm.startSec.coerceIn(0f, maxStart),
                    onValueChange = { vm.startSec = it },
                    valueRange = 0f..maxOf(maxStart, 0.01f),
                    enabled = maxStart > 0f,
                )
                val maxLen = (dur - vm.startSec).coerceIn(1f, 60f)
                Text("Length: ${vm.lengthSec.toInt().coerceAtLeast(1)} s", fontSize = 13.sp, color = Palette.TextLo)
                Slider(
                    value = vm.lengthSec.coerceIn(1f, maxLen),
                    onValueChange = { vm.lengthSec = it },
                    valueRange = 1f..maxOf(maxLen, 1.01f),
                    enabled = maxLen > 1f,
                )
                Text("Frame rate", fontSize = 13.sp, color = Palette.TextLo)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (f in listOf(10, 15, 24)) {
                        FilterChip(selected = vm.fps == f, onClick = { vm.fps = f }, label = { Text("$f fps") })
                    }
                }
                KeepScreenRow(vm)
                val frames = (vm.lengthSec.toInt().coerceAtLeast(1)) * vm.fps
                Text(
                    "$frames frames. Each one takes several seconds on this phone, so start with a short clip.",
                    fontSize = 12.sp, color = Palette.TextLo,
                )
                Button(
                    onClick = vm::processVideo,
                    enabled = vm.canSwap,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.Teal,
                        contentColor = Palette.Bg,
                        disabledContainerColor = Palette.Surface2,
                        disabledContentColor = Palette.TextLo,
                    ),
                ) { Text("Process video", fontWeight = FontWeight.SemiBold) }
            }

            vm.videoResult?.let { uri ->
                Text("Saved to Movies/Doppel", fontSize = 13.sp, color = Palette.TextHi)
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(intent)
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Palette.Teal),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
                ) { Text("Play") }
                ShareButton(context, uri, "video/mp4")
            }
        }
    }
}

@Composable
private fun ShareButton(context: android.content.Context, uri: android.net.Uri, mime: String) {
    OutlinedButton(
        onClick = {
            val send = Intent(Intent.ACTION_SEND).setType(mime)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        },
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Palette.Teal),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
    ) { Text("Share") }
}

@Composable
private fun ResultCard(bitmap: Bitmap, original: Bitmap?, info: String, uri: android.net.Uri?) {
    val context = LocalContext.current
    var showOriginal by remember { mutableStateOf(false) }
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box {
                Image(
                    bitmap = (if (showOriginal && original != null) original else bitmap).asImageBitmap(),
                    contentDescription = "Result",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .pointerInput(original) {
                            detectTapGestures(onPress = {
                                showOriginal = true
                                tryAwaitRelease()
                                showOriginal = false
                            })
                        },
                )
                Text(
                    if (showOriginal) "Original" else "Swapped",
                    fontSize = 11.sp,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                        .background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            if (original != null) Text("Press and hold the picture to see the original.", fontSize = 12.sp, color = Palette.TextLo)
            Text("Saved to Pictures/Doppel", fontSize = 13.sp, color = Palette.TextHi)
            if (uri != null) ShareButton(context, uri, "image/png")
            if (info.isNotBlank()) Text(info, fontSize = 12.sp, color = Palette.TextLo)
        }
    }
}

@Composable
private fun Details(lines: List<String>) {
    if (lines.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Column {
        TextButton(onClick = { open = !open }) {
            Text(if (open) "Hide details" else "Details", color = Palette.TextLo, fontSize = 13.sp)
        }
        if (open) {
            Text(
                lines.joinToString("\n"),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
