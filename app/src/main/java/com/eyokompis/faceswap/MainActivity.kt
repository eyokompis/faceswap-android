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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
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

// ---------------------------------------------------------------------------------------------
// Shell: top bar, content, bottom navigation
// ---------------------------------------------------------------------------------------------

@Composable
private fun MainScreen(vm: AppViewModel, onPickFace: () -> Unit, onPickVideo: () -> Unit) {
    var tab by remember { mutableStateOf(0) }
    var page by rememberSaveable { mutableStateOf(0) }
    val scroll = rememberScrollState()
    LaunchedEffect(page, tab) { scroll.scrollTo(0) }
    var showGuide by remember { mutableStateOf(false) }
    if (showGuide) GuideDialog { showGuide = false }

    Column(Modifier.fillMaxSize().background(Palette.Bg).systemBarsPadding()) {
        TopBar { showGuide = true }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(scroll)
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (vm.downloading) DownloadBanner(vm)
            if (tab == 0) CreateTab(vm, page, { page = it }, onPickFace, onPickVideo) else SettingsTab(vm)
            Box(Modifier.height(8.dp))
        }
        NavigationBar(containerColor = Palette.Surface, tonalElevation = 0.dp) {
            val colors = NavigationBarItemDefaults.colors(
                selectedIconColor = Palette.TextHi,
                selectedTextColor = Palette.TextHi,
                indicatorColor = Palette.Violet.copy(alpha = 0.30f),
                unselectedIconColor = Palette.TextLo,
                unselectedTextColor = Palette.TextLo,
            )
            NavigationBarItem(
                selected = tab == 0, onClick = { tab = 0 }, colors = colors,
                icon = { Icon(Icons.Filled.Face, null) }, label = { Text("Create") },
            )
            NavigationBarItem(
                selected = tab == 1, onClick = { tab = 1 }, colors = colors,
                icon = { Icon(Icons.Filled.Settings, null) }, label = { Text("Settings") },
            )
        }
    }
}


@Composable
private fun TopBar(onGuide: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Logo(Modifier.size(36.dp))
        Column(Modifier.weight(1f)) {
            Text("Doppel", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Palette.TextHi, letterSpacing = 0.4.sp)
            Text("On-device face swap", fontSize = 12.sp, color = Palette.TextLo)
        }
        androidx.compose.material3.IconButton(onClick = onGuide) {
            Icon(Icons.Filled.Info, contentDescription = "Guide", tint = Palette.TextHi)
        }
    }
}


// ---------------------------------------------------------------------------------------------
// Create tab
// ---------------------------------------------------------------------------------------------

@Composable
private fun CreateTab(vm: AppViewModel, page: Int, setPage: (Int) -> Unit, onPickFace: () -> Unit, onPickVideo: () -> Unit) {
    if (!vm.modelsReady) {
        SetupCard(vm)
        return
    }

    val ready = vm.sourceBitmap != null && vm.frameBitmap != null
    val pg = if (ready) page.coerceIn(0, 2) else 0
    Stepper(pg, ready, setPage)

    if (pg == 0) {
        Section(step = "1", title = "Pick a face and a video") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PickTile("Face", "A clear, front-facing photo", vm.sourceBitmap, onPickFace, Modifier.weight(1f))
                PickTile("Video", "The clip to edit", vm.frameBitmap, onPickVideo, Modifier.weight(1f))
            }
            PresetRow(vm)
        }
        if (!ready) {
            Text("Pick a face photo and a video to continue.", fontSize = 13.sp, color = Palette.TextLo)
            vm.error?.let { Text(it, color = Palette.Error, fontSize = 14.sp) }
        }
        NavRow(null, "Next: choose the moment", ready) { setPage(1) }
    }

    if (pg == 1) {
        Section(step = "2", title = "Choose the moment and the person") {
            if (vm.videoDurationSec > 1f) VideoPicker(vm)
            if (vm.faceChoices.isNotEmpty() || vm.scanning) FaceChooser(vm)
        }
        NavRow({ setPage(0) }, "Next: swap", true) { setPage(2) }
    }

    if (pg == 2) {
        Section(step = "3", title = "Preview") {
            PrimaryButton(
                text = if (vm.working && !vm.processingVideo && !vm.benchRunning) "Working…" else "Swap preview",
                enabled = vm.canSwap,
                busy = vm.working && !vm.processingVideo && !vm.benchRunning,
                onClick = vm::swap,
            )
            vm.error?.let { Text(it, color = Palette.Error, fontSize = 14.sp) }
            vm.resultBitmap?.let { ResultCard(it, vm.resultOriginal, vm.resultInfo, vm.resultUri) }
        }
        Section(step = "4", title = "Video") { VideoCard(vm) }
        NavRow({ setPage(1) }, null, true) {}
    }
}

@Composable
private fun Stepper(page: Int, ready: Boolean, onSelect: (Int) -> Unit) {
    val labels = listOf("Pick", "Moment", "Swap")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, l ->
            val on = i == page
            val enabled = i == 0 || ready
            Surface(
                modifier = Modifier.weight(1f).height(40.dp).clickable(enabled = enabled) { onSelect(i) },
                shape = RoundedCornerShape(12.dp),
                color = if (on) Palette.Violet.copy(alpha = 0.30f) else Palette.Surface,
                border = BorderStroke(1.dp, if (on) Palette.Violet else Palette.Outline),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("${i + 1}  $l", fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (enabled) Palette.TextHi else Palette.TextLo)
                }
            }
        }
    }
}

@Composable
private fun NavRow(onBack: (() -> Unit)?, nextLabel: String?, nextEnabled: Boolean, onNext: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        if (onBack != null) {
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.weight(1f).height(54.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Palette.Outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
            ) { Text("Back") }
        }
        if (nextLabel != null) {
            Button(
                onClick = onNext,
                enabled = nextEnabled,
                modifier = Modifier.weight(if (onBack != null) 2f else 1f).height(54.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.Violet, contentColor = Color.White,
                    disabledContainerColor = Palette.Surface2, disabledContentColor = Palette.TextLo,
                ),
            ) { Text(nextLabel, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
        }
    }
}

@Composable
private fun Section(step: String, title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.size(22.dp).clip(CircleShape).background(Palette.Violet.copy(alpha = 0.25f)),
                contentAlignment = Alignment.Center,
            ) { Text(step, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Palette.TextHi) }
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextHi)
        }
        content()
    }
}

@Composable
private fun SetupCard(vm: AppViewModel) {
    Card {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Set up Doppel", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Palette.TextHi)
            Text(
                "Doppel needs its face models once, about 750 MB. After that everything works offline and nothing leaves your phone.",
                fontSize = 14.sp, color = Palette.TextLo, lineHeight = 20.sp,
            )
            if (!vm.downloading) {
                TealButton("Download models", enabled = true, onClick = vm::downloadModels)
                Text("Wi-Fi recommended.", fontSize = 12.sp, color = Palette.TextLo)
            }
            vm.error?.let { Text(it, color = Palette.Error, fontSize = 14.sp) }
        }
    }
}

@Composable
private fun DownloadBanner(vm: AppViewModel) {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(vm.downloadLabel, fontWeight = FontWeight.SemiBold, color = Palette.TextHi)
            LinearProgressIndicator(
                progress = { vm.downloadProgress ?: 0f },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = Palette.Teal,
                trackColor = Palette.Surface2,
            )
            Text("Keep the app open.", fontSize = 12.sp, color = Palette.TextLo)
        }
    }
}

@Composable
private fun PresetRow(vm: AppViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Quality", fontSize = 13.sp, color = Palette.TextLo, modifier = Modifier.padding(end = 4.dp))
            for (p in AppViewModel.Preset.values()) {
                FilterChip(
                    selected = vm.isPreset(p),
                    onClick = { vm.applyPreset(p) },
                    enabled = !vm.working,
                    label = { Text(p.label) },
                    colors = chipColors(),
                )
            }
        }
        val active = AppViewModel.Preset.values().firstOrNull { vm.isPreset(it) }
        Text(
            active?.hint ?: "Custom settings. Change them in Settings.",
            fontSize = 12.sp, color = Palette.TextLo,
        )
    }
}

@Composable
private fun VideoPicker(vm: AppViewModel) {
    val uri = vm.videoUri ?: return
    val dur = vm.videoDurationSec.coerceAtLeast(2f)
    var pos by remember(uri) { mutableStateOf(vm.startSec) }
    var playing by remember(uri) { mutableStateOf(false) }
    var playerOk by remember(uri) { mutableStateOf(true) }
    var stopAt by remember(uri) { mutableStateOf<Float?>(null) }
    var showGoto by remember { mutableStateOf(false) }
    val viewRef = remember(uri) { arrayOfNulls<android.widget.VideoView>(1) }
    val start = vm.startSec.coerceIn(0f, dur - 1f)
    val end = (start + vm.lengthSec).coerceIn(start + 1f, dur)
    val ar = vm.frameBitmap?.let { it.width.toFloat() / it.height.toFloat() } ?: 1.78f

    fun seek(t: Float, settle: Boolean) {
        val n = t.coerceIn(0f, dur)
        pos = n
        viewRef[0]?.seekTo((n * 1000).toInt())
        if (settle) vm.setPreview(n)
    }

    fun pause() {
        viewRef[0]?.pause()
        playing = false
        stopAt = null
        vm.setPreview(pos)
    }

    if (showGoto) GotoDialog(onDismiss = { showGoto = false }) { t -> seek(t, !playing); showGoto = false }

    LaunchedEffect(uri, playing) {
        while (playing) {
            val v = viewRef[0]
            if (v != null) {
                pos = v.currentPosition / 1000f
                val s = stopAt
                if (s != null && pos >= s) pause()
            }
            kotlinx.coroutines.delay(150)
        }
    }

    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Play the video and mark the part to swap", fontWeight = FontWeight.SemiBold, color = Palette.TextHi)

            Box(
                Modifier.fillMaxWidth().aspectRatio(ar.coerceIn(0.6f, 2.2f))
                    .clip(RoundedCornerShape(12.dp)).background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (playerOk) {
                    androidx.compose.ui.viewinterop.AndroidView(
                        factory = { ctx ->
                            android.widget.VideoView(ctx).apply {
                                setOnPreparedListener { seekTo((pos * 1000).toInt()) }
                                setOnCompletionListener { playing = false; stopAt = null }
                                setOnErrorListener { _, _, _ -> playerOk = false; playing = false; true }
                                setVideoURI(uri)
                                viewRef[0] = this
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                        onRelease = { it.stopPlayback(); viewRef[0] = null },
                    )
                } else {
                    vm.frameBitmap?.let {
                        Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    }
                }
            }
            if (!playerOk) {
                Text("This video can't be played here, but you can still pick a moment with the slider.", fontSize = 12.sp, color = Palette.TextLo)
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        if (playing) pause() else {
                            stopAt = null
                            if (pos >= dur - 0.5f) seek(0f, false)
                            viewRef[0]?.start(); playing = true
                        }
                    },
                    enabled = playerOk,
                    modifier = Modifier.width(110.dp).height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Teal, contentColor = Palette.Bg),
                ) { Text(if (playing) "Pause" else "Play", fontWeight = FontWeight.SemiBold) }
                Text("${mmss(pos)} / ${mmss(dur)}", color = Palette.TextHi, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }

            Slider(
                value = pos.coerceIn(0f, dur),
                onValueChange = { seek(it, false) },
                onValueChangeFinished = { if (!playing) vm.setPreview(pos) },
                valueRange = 0f..dur,
                colors = sliderColors(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((label, d) in listOf("−10 s" to -10f, "−1 s" to -1f, "+1 s" to 1f, "+10 s" to 10f)) {
                    OutlinedButton(
                        onClick = { seek(pos + d, !playing) },
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Palette.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    ) { Text(label, fontSize = 13.sp) }
                }
                if (dur > 60f) {
                    OutlinedButton(
                        onClick = { showGoto = true },
                        modifier = Modifier.weight(1.2f).height(40.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Palette.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    ) { Text("Go to…", fontSize = 13.sp) }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { if (playing) pause() else vm.setPreview(pos); vm.startHere() },
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.5.dp, Palette.Teal),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
                ) { Text("Set start", fontWeight = FontWeight.SemiBold) }
                OutlinedButton(
                    onClick = { vm.setPreview(pos, false); vm.endHere() },
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.5.dp, Palette.Teal),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
                ) { Text("Set end", fontWeight = FontWeight.SemiBold) }
            }

            Surface(shape = RoundedCornerShape(12.dp), color = Palette.Surface2) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Will be swapped", fontSize = 11.sp, color = Palette.TextLo)
                        Text("${mmss(start)} → ${mmss(end)}  ·  ${(end - start).toInt()} s", color = Palette.TextHi, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = {
                        seek(start, false)
                        viewRef[0]?.start(); playing = true; stopAt = end
                    }, enabled = playerOk) { Text("Play part", color = Palette.Teal) }
                }
            }
            Text(
                "Pause on the moment you want, then press Set start. Play on and press Set end. The person you swap is the one in the start frame. The part can be up to 60 s. The paused frame is the one used by Swap preview.",
                fontSize = 12.sp, color = Palette.TextLo,
            )
        }
    }
}

@Composable
private fun GotoDialog(onDismiss: () -> Unit, onGo: (Float) -> Unit) {
    var text by remember { mutableStateOf("") }
    val parsed = parseTime(text)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Surface,
        title = { Text("Go to a time", color = Palette.TextHi, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter { c -> c.isDigit() || c == ':' || c == '.' } },
                    singleLine = true,
                    placeholder = { Text("1:22:30 or 22:04 or 90") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Text("Hours:minutes:seconds, minutes:seconds, or just seconds.", fontSize = 12.sp, color = Palette.TextLo)
            }
        },
        confirmButton = { TextButton(onClick = { parsed?.let(onGo) }, enabled = parsed != null) { Text("Go", color = Palette.Teal) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.TextLo) } },
    )
}

private fun parseTime(s: String): Float? {
    if (s.isBlank()) return null
    val parts = s.split(":")
    if (parts.size > 3) return null
    var total = 0f
    for (p in parts) {
        val v = p.toFloatOrNull() ?: return null
        total = total * 60f + v
    }
    return total
}

@Composable
private fun FaceChooser(vm: AppViewModel) {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Who to swap in the video", fontWeight = FontWeight.SemiBold, color = Palette.TextHi)
            if (vm.scanning) Text(vm.scanStatus.ifEmpty { "Please wait…" }, fontSize = 12.sp, color = Palette.TextLo)
            if (!vm.scanning && vm.frameChecked) {
                Text("In the frame you are looking at", fontSize = 12.sp, color = Palette.TextLo)
                if (vm.frameFaces.isEmpty()) {
                    Text("No face found in this frame. Move the video to a moment where the person is visible.", fontSize = 12.sp, color = Palette.TextLo)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        vm.frameFaces.forEachIndexed { i, bmp ->
                            val sel = vm.frameFaceSel == i
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Face in this frame ${i + 1}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(if (sel) 3.dp else 1.dp, if (sel) Palette.Teal else Palette.Outline, RoundedCornerShape(14.dp))
                                    .clickable(enabled = !vm.working) { vm.pickFrameFace(i) },
                            )
                        }
                    }
                    if (vm.frameFaceSel < 0) Text("The chosen person is not in this frame. Tap a face here to swap them instead.", fontSize = 12.sp, color = Palette.TextLo)
                }
                Text("People found in the whole clip", fontSize = 12.sp, color = Palette.TextLo)
            }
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
            Text("People found in the whole clip, not just the first second. Tap the one to swap. The app follows them and leaves everyone else alone.", fontSize = 12.sp, color = Palette.TextLo)
        }
    }
}


@Composable
private fun PickTile(title: String, hint: String, bitmap: Bitmap?, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        modifier = modifier.aspectRatio(0.82f).clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        color = Palette.Surface,
        border = BorderStroke(1.dp, if (bitmap != null) Palette.Teal.copy(alpha = 0.5f) else Palette.Outline),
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
                    Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp).clip(CircleShape).background(Palette.Teal),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Check, null, tint = Palette.Bg, modifier = Modifier.size(16.dp)) }
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Color(0xCC0B0D12)).padding(horizontal = 12.dp, vertical = 8.dp),
                ) { Text("$title · tap to change", fontSize = 12.sp, color = Palette.TextHi) }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(12.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(Palette.Violet.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Add, null, tint = Palette.Violet) }
                    Text(title, fontWeight = FontWeight.SemiBold, color = Palette.TextHi, modifier = Modifier.padding(top = 12.dp))
                    Text(hint, fontSize = 12.sp, color = Palette.TextLo, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoCard(vm: AppViewModel) {
    val context = LocalContext.current
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (vm.processingVideo) {
                Text("Processing…", fontWeight = FontWeight.SemiBold, color = Palette.TextHi)
                LinearProgressIndicator(
                    progress = { vm.videoProgress ?: 0f },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = Palette.Teal,
                    trackColor = Palette.Surface2,
                )
                Text(vm.videoStatus, fontSize = 13.sp, color = Palette.TextLo)
                Text(
                    if (vm.keepScreenOn) "Screen stays on. Keep Doppel open."
                    else "You can leave the app or turn the screen off. Progress shows in the notification.",
                    fontSize = 12.sp, color = Palette.TextLo,
                )
                SecondaryButton("Cancel", onClick = vm::cancelVideo)
            } else {
                Text(
                    "Part: ${mmss(vm.startSec)} – ${mmss(vm.startSec + vm.lengthSec)}  ·  ${vm.lengthSec.toInt().coerceAtLeast(1)} s. Change it in the timeline above.",
                    fontSize = 13.sp, color = Palette.TextHi,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Frame rate", fontSize = 13.sp, color = Palette.TextLo, modifier = Modifier.padding(end = 4.dp))
                    for (f in listOf(10, 15, 24)) {
                        FilterChip(selected = vm.fps == f, onClick = { vm.fps = f }, label = { Text("$f fps") }, colors = chipColors())
                    }
                    FilterChip(selected = vm.fps <= 0, onClick = { vm.fps = 0 }, label = { Text("Video · ${vm.sourceFps}") }, colors = chipColors())
                }
                val frames = (vm.lengthSec.toInt().coerceAtLeast(1)) * vm.outFps
                Text(
                    "$frames frames. Each takes a few seconds, so start with a short part.",
                    fontSize = 12.sp, color = Palette.TextLo,
                )
                TealButton("Process video", enabled = vm.canSwap, onClick = vm::processVideo)
            }

            vm.videoResult?.let { uri ->
                if (!vm.processingVideo) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                Modifier.size(24.dp).clip(CircleShape).background(Palette.Teal.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Check, null, tint = Palette.Teal, modifier = Modifier.size(16.dp)) }
                            Text("Done. Saved to Movies/Doppel", fontSize = 13.sp, color = Palette.TextHi)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    context.startActivity(intent)
                                },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Palette.Teal),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
                            ) {
                                Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                                Text(" Play")
                            }
                            ShareButton(context, uri, "video/mp4")
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Settings tab
// ---------------------------------------------------------------------------------------------

@Composable
private fun SettingsTab(vm: AppViewModel) {
    if (!vm.modelsReady) {
        SetupCard(vm)
        return
    }

    SettingsGroup("Quality") {
        Text("Face detail", fontSize = 13.sp, color = Palette.TextLo)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = vm.mode == SwapMode.STANDARD,
                onClick = { vm.selectMode(SwapMode.STANDARD) },
                label = { Text("Standard · 128 px") },
                colors = chipColors(),
            )
            FilterChip(
                selected = vm.mode == SwapMode.HD,
                onClick = { vm.selectMode(SwapMode.HD) },
                enabled = vm.hdReady,
                label = { Text("HD · 256 px") },
                colors = chipColors(),
            )
        }
        FeatureRow(
            title = "HD swapper",
            desc = "Sharper face. About 400 MB. Research-only licence.",
            installed = vm.hdReady, toggle = null, onToggle = {},
            busy = vm.downloading, onDownload = vm::downloadHd,
        )
        FeatureRow(
            title = "Keep objects in front of the face",
            desc = "Hands, food and microphones stay on top. About 70 MB. GPL-3.0.",
            installed = vm.occReady, toggle = vm.useOcclusion, onToggle = { vm.useOcclusion = it },
            busy = vm.downloading, onDownload = vm::downloadOcc,
        )
        FeatureRow(
            title = "Sharpen the new face",
            desc = "Restores fine detail. About 80 MB, adds time per frame. Non-commercial licence.",
            installed = vm.enhReady, toggle = vm.useEnhancer, onToggle = { vm.useEnhancer = it },
            busy = vm.downloading, onDownload = vm::downloadEnh,
        )
    }

    SettingsGroup("Performance") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Keep screen on while processing", fontSize = 14.sp, color = Palette.TextHi)
                Text("Off: keeps working in the background. On: may be faster.", fontSize = 12.sp, color = Palette.TextLo)
            }
            Switch(checked = vm.keepScreenOn, onCheckedChange = { vm.keepScreenOn = it }, colors = switchColors())
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Speed: ${vm.execLabel}", fontSize = 14.sp, color = Palette.TextHi)
            Text(
                "The speed test tries several ways of running the models and saves the fastest. Needs a face photo and a video loaded. Takes a few minutes.",
                fontSize = 12.sp, color = Palette.TextLo,
            )
            SecondaryButton(if (vm.benchRunning) "Testing…" else "Run speed test", enabled = vm.canSwap, onClick = vm::benchmark)
            for (line in vm.benchLines) Text(line, fontSize = 12.sp, color = Palette.TextLo)
        }
    }

    SettingsGroup("Diagnostics") { Details(vm.details) }

    Text(
        "Use only faces of people who agreed to it, and say clearly when a video is edited. Model licences are listed in the Guide.",
        fontSize = 12.sp, color = Palette.TextLo, lineHeight = 17.sp,
    )
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title.uppercase(), fontSize = 12.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextLo)
        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
        }
    }
}

/** One optional model: a download button until installed, then a switch (or just a check). */
@Composable
private fun FeatureRow(
    title: String,
    desc: String,
    installed: Boolean,
    toggle: Boolean?,
    onToggle: (Boolean) -> Unit,
    busy: Boolean,
    onDownload: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, color = Palette.TextHi)
            Text(desc, fontSize = 12.sp, color = Palette.TextLo, lineHeight = 16.sp)
        }
        when {
            !installed -> OutlinedButton(
                onClick = onDownload,
                enabled = !busy,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Palette.Teal),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
            ) { Text("Get") }
            toggle != null -> Switch(checked = toggle, onCheckedChange = onToggle, colors = switchColors())
            else -> Box(
                Modifier.size(26.dp).clip(CircleShape).background(Palette.Teal.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Check, null, tint = Palette.Teal, modifier = Modifier.size(16.dp)) }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Shared building blocks
// ---------------------------------------------------------------------------------------------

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
private fun PrimaryButton(text: String, enabled: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Palette.Violet,
            contentColor = Color.White,
            disabledContainerColor = Palette.Surface2,
            disabledContentColor = Palette.TextLo,
        ),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Palette.TextLo, strokeWidth = 2.dp)
            Text("  $text", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        } else {
            Text(text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
    }
}

@Composable
private fun TealButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Palette.Teal,
            contentColor = Palette.Bg,
            disabledContainerColor = Palette.Surface2,
            disabledContentColor = Palette.TextLo,
        ),
    ) { Text(text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
}

@Composable
private fun SecondaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Palette.Outline),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
    ) { Text(text) }
}

@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = Palette.Violet.copy(alpha = 0.30f),
    selectedLabelColor = Palette.TextHi,
    containerColor = Palette.Surface,
    labelColor = Palette.TextLo,
)

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = Palette.Violet,
    activeTrackColor = Palette.Violet,
    inactiveTrackColor = Palette.Surface2,
)

@Composable
private fun switchColors() = SwitchDefaults.colors(
    checkedTrackColor = Palette.Teal,
    checkedThumbColor = Palette.Bg,
    uncheckedTrackColor = Palette.Surface2,
    uncheckedThumbColor = Palette.TextLo,
    uncheckedBorderColor = Palette.Outline,
)

private fun mmss(sec: Float): String {
    val t = sec.toInt().coerceAtLeast(0)
    return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, (t % 3600) / 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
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
                P("Create tab has three pages (tap the steps at the top, or use Next and Back):\n1. Pick: choose a face photo (clear, front-facing, good light) and a video. Models download first time only.\n2. Moment: play the video, mark the start and end, and tap the person to swap.\n3. Swap: test a preview, then process the video.\nSettings tab: extra models, speed and diagnostics.")


                H("Quality")
                P("Standard 128 px: faster, a bit softer.\nHD 256 px: sharper but slower. Needs an extra 400 MB download, and its licence is research-only.")
                P("Occlusion model: keeps things in front of the face (hand, food, microphone) on top of the new face. About 70 MB.")
                P("Face enhancer: sharpens the new face with a small extra model (about 80 MB, non-commercial licence). Adds some time per frame.")
                P("Speed test: tries different ways of running the models and saves the fastest. Needs a face photo and a video loaded. Takes a few minutes.")

                H("Preview")
                P("Video player: play your video, pause where you want the swap to begin and press Set start. Play on and press Set end (up to 60 s). Use the slider and the ±1 s / ±10 s buttons to find the spot, or Go to… for long videos. Play part replays the chosen part. The paused frame is used by Swap preview. Press and hold the result to compare with the original.")

                H("Who to swap")
                P("If the video has several people, tap the one to swap. All people from the whole clip are listed. The app follows that person and leaves the others alone.")

                H("Process video")
                P("Start and Length: which part of the clip to process.\nFrame rate: lower than the video's own rate looks choppy. "Video" matches the original for the smoothest result, but takes longest. Each frame takes several seconds, so try a short clip first.\nKeep screen on: off = it keeps working in the background and shows progress in a notification. On = may be faster, but keep Doppel open.\nCancel stops it at any time.")

                H("Presets")
                P("Fast, Balanced and Best set quality, frame rate and the extras in one tap. You can still change each setting afterwards.")

                H("Share")
                P("Share on a finished picture or video sends it to any app. Files are also in your gallery.")

                H("Where files go")
                P("Photos: Pictures/Doppel\nVideos: Movies/Doppel\nThe original audio is kept. If it is not AAC it is converted automatically.")

                H("If something goes wrong")
                P("Open Settings, then Details. It shows what the app did and where it failed. No face found: use a sharper, closer photo or a different clip start.")

                H("Model licences")
                P("Face detection and recognition models: Insightface, non-commercial.\nStandard swapper (inswapper): non-commercial.\nHD swapper (HyperSwap): research-only.\nOcclusion model (xseg): GPL-3.0.\nFace enhancer (GPEN): non-commercial.\nIn short: for personal use and tests, not for selling or publishing commercially.")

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
    ) {
        Icon(Icons.Filled.Share, null, modifier = Modifier.size(18.dp))
        Text(" Share")
    }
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
    var open by remember { mutableStateOf(false) }
    Column {
        if (lines.isEmpty()) {
            Text("Nothing to show yet. A log of what the app did appears here.", fontSize = 12.sp, color = Palette.TextLo)
            return@Column
        }
        TextButton(onClick = { open = !open }) {
            Text(if (open) "Hide log" else "Show log", color = Palette.TextHi, fontSize = 13.sp)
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
