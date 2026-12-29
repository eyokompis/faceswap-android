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
    var showGuide by remember { mutableStateOf(false) }
    if (showGuide) GuideDialog { showGuide = false }

    Column(Modifier.fillMaxSize().background(Palette.Bg).systemBarsPadding()) {
        TopBar { showGuide = true }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (vm.downloading) DownloadBanner(vm)
            if (tab == 0) CreateTab(vm, onPickFace, onPickVideo) else SettingsTab(vm)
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
private fun CreateTab(vm: AppViewModel, onPickFace: () -> Unit, onPickVideo: () -> Unit) {
    if (!vm.modelsReady) {
        SetupCard(vm)
        return
    }

    Section(step = "1", title = "Pick") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PickTile("Face", "A clear, front-facing photo", vm.sourceBitmap, onPickFace, Modifier.weight(1f))
            PickTile("Video", "The clip to edit", vm.frameBitmap, onPickVideo, Modifier.weight(1f))
        }
        PresetRow(vm)
    }

    val ready = vm.sourceBitmap != null && vm.frameBitmap != null
    if (!ready) {
        Text(
            "Pick a face photo and a video to continue.",
            fontSize = 13.sp, color = Palette.TextLo,
        )
        vm.error?.let { Text(it, color = Palette.Error, fontSize = 14.sp) }
        return
    }

    Section(step = "2", title = "Choose the moment") {
        if (vm.videoDurationSec > 1f) Timeline(vm)
        if (vm.faceChoices.size > 1 || vm.scanning) FaceChooser(vm)
    }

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
private fun Timeline(vm: AppViewModel) {
    val dur = vm.videoDurationSec.coerceAtLeast(2f)
    val vl = vm.viewLen.coerceIn(1f, dur)
    val density = LocalDensity.current
    val grab = with(density) { 44.dp.toPx() }
    var showGoto by remember { mutableStateOf(false) }
    if (showGoto) GotoDialog(onDismiss = { showGoto = false }) { t -> vm.jumpTo(t); showGoto = false }
    val start = vm.startSec.coerceIn(0f, dur - 1f)
    val end = (start + vm.lengthSec).coerceIn(start + 1f, dur)
    val zoomed = vl < dur - 0.5f

    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Timeline", fontWeight = FontWeight.SemiBold, color = Palette.TextHi)
                    Text("Video ${mmss(dur)} · showing ${mmss(vm.viewStart)}–${mmss(vm.viewStart + vl)}", fontSize = 12.sp, color = Palette.TextLo)
                }
                if (dur > 20f) {
                    OutlinedButton(
                        onClick = { vm.zoom(false) },
                        enabled = zoomed,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Palette.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
                        modifier = Modifier.size(width = 52.dp, height = 36.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    ) { Text("−", fontSize = 18.sp) }
                    Box(Modifier.size(8.dp))
                    OutlinedButton(
                        onClick = { vm.zoom(true) },
                        enabled = vl > 10.5f,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Palette.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
                        modifier = Modifier.size(width = 52.dp, height = 36.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    ) { Text("+", fontSize = 18.sp) }
                }
            }

            // Overview of the whole video: drag to move the strip below to another part.
            if (zoomed) {
                BoxWithConstraints(
                    Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Surface2),
                ) {
                    val w = maxWidth
                    Box(
                        Modifier.offset(x = w * (vm.viewStart / dur)).width((w * (vl / dur)).coerceAtLeast(6.dp)).fillMaxHeight()
                            .background(Palette.Violet.copy(alpha = 0.35f))
                            .border(1.5.dp, Palette.Violet, RoundedCornerShape(6.dp)),
                    )
                    Box(
                        Modifier.offset(x = w * (start / dur)).width((w * ((end - start) / dur)).coerceAtLeast(3.dp))
                            .fillMaxHeight().padding(vertical = 14.dp).background(Palette.Teal),
                    )
                    Box(Modifier.offset(x = (w * (vm.previewSec / dur) - 1.dp).coerceIn(0.dp, w - 2.dp)).width(2.dp).fillMaxHeight().background(Color.White))
                    Box(
                        Modifier.fillMaxSize()
                            .pointerInput(dur, vl) {
                                detectTapGestures(onTap = { o ->
                                    vm.setView(o.x / size.width * dur - vm.viewLen / 2)
                                    vm.refreshThumbs()
                                })
                            }
                            .pointerInput(dur, vl) {
                                detectHorizontalDragGestures(
                                    onHorizontalDrag = { change, _ ->
                                        vm.setView(change.position.x / size.width * dur - vm.viewLen / 2)
                                    },
                                    onDragEnd = { vm.refreshThumbs() },
                                    onDragCancel = { vm.refreshThumbs() },
                                )
                            },
                    ) {}
                }
            }

            BoxWithConstraints(
                Modifier.fillMaxWidth().height(84.dp).clip(RoundedCornerShape(12.dp)).background(Palette.Surface2),
            ) {
                val w = maxWidth
                val vs = vm.viewStart
                fun frac(t: Float) = ((t - vs) / vl)
                // Thumbnails
                Row(Modifier.fillMaxSize()) {
                    for (t in vm.thumbs) {
                        if (t != null) {
                            Image(
                                bitmap = t.asImageBitmap(), contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        } else Box(Modifier.weight(1f).fillMaxHeight())
                    }
                }
                val sf = frac(start)
                val ef = frac(end)
                val sx = w * sf.coerceIn(0f, 1f)
                val ex = w * ef.coerceIn(0f, 1f)
                // Dim everything outside the part that will be processed
                Box(Modifier.width(sx).fillMaxHeight().background(Color(0xAA0B0D12)))
                Box(Modifier.offset(x = ex).width(w - ex).fillMaxHeight().background(Color(0xAA0B0D12)))
                // Selected part
                if (ex > sx) Box(Modifier.offset(x = sx).width(ex - sx).fillMaxHeight().border(2.dp, Palette.Teal))
                if (sf in 0f..1f) Box(Modifier.offset(x = (sx - 8.dp).coerceAtLeast(0.dp)).width(16.dp).fillMaxHeight().background(Palette.Teal, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) { Box(Modifier.width(3.dp).height(26.dp).background(Palette.Bg, RoundedCornerShape(2.dp))) }
                if (ef in 0f..1f) Box(Modifier.offset(x = (ex - 8.dp).coerceAtMost(w - 16.dp)).width(16.dp).fillMaxHeight().background(Palette.Teal, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) { Box(Modifier.width(3.dp).height(26.dp).background(Palette.Bg, RoundedCornerShape(2.dp))) }
                // Preview position
                val pf = frac(vm.previewSec)
                if (pf in 0f..1f) Box(Modifier.offset(x = (w * pf - 1.dp).coerceIn(0.dp, w - 2.dp)).width(2.dp).fillMaxHeight().background(Color.White))

                // Touch layer: drag the teal ends to choose the part, drag inside it to move it,
                // anywhere else to move the preview.
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(dur, vl) {
                            detectTapGestures(onTap = { o ->
                                vm.previewSec = (vm.viewStart + o.x / size.width * vm.viewLen).coerceIn(0f, dur)
                                vm.loadPreviewFrame()
                            })
                        }
                        .pointerInput(dur, vl) {
                            var mode = 0 // 0 preview, 1 start, 2 end, 3 move the whole part
                            var grabDx = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { o ->
                                    val vs0 = vm.viewStart
                                    val s0 = vm.startSec.coerceIn(0f, dur - 1f)
                                    val e0 = (s0 + vm.lengthSec).coerceIn(s0 + 1f, dur)
                                    val sPx = (s0 - vs0) / vm.viewLen * size.width
                                    val ePx = (e0 - vs0) / vm.viewLen * size.width
                                    val ds = if (s0 in vs0..(vs0 + vm.viewLen)) kotlin.math.abs(o.x - sPx) else Float.MAX_VALUE
                                    val de = if (e0 in vs0..(vs0 + vm.viewLen)) kotlin.math.abs(o.x - ePx) else Float.MAX_VALUE
                                    mode = when {
                                        ds < grab && ds <= de -> 1
                                        de < grab -> 2
                                        o.x > sPx && o.x < ePx -> 3
                                        else -> 0
                                    }
                                    grabDx = when (mode) { 1 -> o.x - sPx; 2 -> o.x - ePx; else -> 0f }
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    val x = change.position.x - grabDx
                                    val t = (vm.viewStart + x / size.width * vm.viewLen).coerceIn(0f, dur)
                                    when (mode) {
                                        1 -> {
                                            val e0 = vm.startSec + vm.lengthSec
                                            val s = t.coerceIn(maxOf(0f, e0 - 60f), maxOf(0f, e0 - 1f))
                                            vm.startSec = s
                                            vm.lengthSec = e0 - s
                                        }
                                        2 -> {
                                            val s0 = vm.startSec
                                            val e = t.coerceIn(s0 + 1f, maxOf(s0 + 1f, minOf(dur, s0 + 60f)))
                                            vm.lengthSec = e - s0
                                        }
                                        3 -> {
                                            val len = vm.lengthSec
                                            vm.startSec = (vm.startSec + dragAmount / size.width * vm.viewLen)
                                                .coerceIn(0f, maxOf(0f, dur - len))
                                        }
                                        else -> vm.previewSec = t
                                    }
                                },
                                onDragEnd = { if (mode == 0) vm.loadPreviewFrame() },
                                onDragCancel = { if (mode == 0) vm.loadPreviewFrame() },
                            )
                        },
                ) {}
            }

            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(Color.White))
                    Text("Preview ${mmss(vm.previewSec)}", fontSize = 12.sp, color = Palette.TextHi)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(Palette.Teal))
                    Text("Process ${mmss(start)}–${mmss(end)} · ${(end - start).toInt()} s", fontSize = 12.sp, color = Palette.TextHi)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, d) in listOf("−1 min" to -60f, "−10 s" to -10f, "+10 s" to 10f, "+1 min" to 60f)) {
                    OutlinedButton(
                        onClick = { vm.jumpTo(vm.previewSec + d) },
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Palette.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp),
                    ) { Text(label, fontSize = 12.sp, maxLines = 1) }
                }
            }
            OutlinedButton(
                onClick = { showGoto = true },
                modifier = Modifier.fillMaxWidth().height(42.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Palette.Outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.TextHi),
            ) { Text("Go to a time…") }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = vm::startHere,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Palette.Teal),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
                ) { Text("Start here") }
                OutlinedButton(
                    onClick = vm::endHere,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Palette.Teal),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Teal),
                ) { Text("End here") }
            }
            Text(
                if (dur > 20f) "Tap the strip to preview a frame, then press Start here or End here. Use − and + to zoom, drag the bar on top, or use the jump buttons and Go to a time. The part to process can be up to 60 s."
                else "Tap the strip to preview a frame, then press Start here or End here. You can also drag the green ends, or the green part itself.",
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
                }
                val frames = (vm.lengthSec.toInt().coerceAtLeast(1)) * vm.fps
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
                P("Create tab:\n1. Download the models (first time only).\n2. Pick a Face photo: clear, front-facing, good light.\n3. Pick a Video.\n4. Preview: test the swap on any frame.\n5. Video: choose the part to process and tap Process video.\nSettings tab: extra models, speed and diagnostics.")

                H("Quality")
                P("Standard 128 px: faster, a bit softer.\nHD 256 px: sharper but slower. Needs an extra 400 MB download, and its licence is research-only.")
                P("Occlusion model: keeps things in front of the face (hand, food, microphone) on top of the new face. About 70 MB.")
                P("Face enhancer: sharpens the new face with a small extra model (about 80 MB, non-commercial licence). Adds some time per frame.")
                P("Speed test: tries different ways of running the models and saves the fastest. Needs a face photo and a video loaded. Takes a few minutes.")

                H("Preview")
                P("Timeline: a strip of frames from your video. For long videos use − and + to zoom and drag the bar on top to move around. Tap or drag on it to pick a frame, then press Swap preview to test the result there. Press Start here / End here, or drag the green ends (or the green part itself), to choose what to process. Press and hold the result to compare with the original.")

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
