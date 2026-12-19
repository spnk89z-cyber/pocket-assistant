@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.pocket.assistant

import android.graphics.BitmapFactory
import android.os.Build
import android.util.Base64
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Calendar

// ---------------------------------------------------------------- Icons (drawn in code, no extra libraries)

private fun vector(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

private val MicIcon by lazy { vector("mic", "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3zM17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z") }
private val SendIcon by lazy { vector("send", "M2.01,21L23,12 2.01,3 2,10l15,2 -15,2z") }
private val StopIcon by lazy { vector("stop", "M7,7h10v10H7z") }
private val AttachIcon by lazy { vector("attach", "M16.5,6v11.5c0,2.21 -1.79,4 -4,4s-4,-1.79 -4,-4V5c0,-1.38 1.12,-2.5 2.5,-2.5s2.5,1.12 2.5,2.5v10.5c0,0.55 -0.45,1 -1,1s-1,-0.45 -1,-1V6H10v9.5c0,1.38 1.12,2.5 2.5,2.5s2.5,-1.12 2.5,-2.5V5c0,-2.21 -1.79,-4 -4,-4S7,2.79 7,5v12.5c0,3.04 2.46,5.5 5.5,5.5s5.5,-2.46 5.5,-5.5V6h-1.5z") }
private val CopyIcon by lazy { vector("copy", "M16,1L4,1c-1.1,0 -2,0.9 -2,2v14h2L4,3h12L16,1zM19,5L8,5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2L21,7c0,-1.1 -0.9,-2 -2,-2zM19,21L8,21L8,7h11v14z") }
private val SpeakerIcon by lazy { vector("speaker", "M3,9v6h4l5,5L12,4L7,9L3,9zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z") }
private val GridIcon by lazy { vector("grid", "M4,4h4v4H4zM10,4h4v4h-4zM16,4h4v4h-4zM4,10h4v4H4zM10,10h4v4h-4zM16,10h4v4h-4zM4,16h4v4H4zM10,16h4v4h-4zM16,16h4v4h-4z") }
private val EditIcon by lazy { vector("edit", "M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25zM20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.83,1.83 3.75,3.75 1.83,-1.83z") }
private val WaveIcon by lazy { vector("wave", "M7,18h2V6H7v12zM11,22h2V2h-2v20zM3,14h2v-4H3v4zM15,18h2V6h-2v12zM19,10v4h2v-4h-2z") }

// ---------------------------------------------------------------- Theme

private val Indigo = Color(0xFF5B5BF7)
private val Violet = Color(0xFF9B4DFF)

@Composable
fun PocketTheme(pref: String = "system", content: @Composable () -> Unit) {
    val dark = when (pref) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme(
            primary = Color(0xFFB4B6FF), onPrimary = Color(0xFF1A1B5C), primaryContainer = Color(0xFF2E2F7A),
            onPrimaryContainer = Color(0xFFE0E0FF), secondary = Color(0xFFCDBEFF), tertiary = Color(0xFFE5B5FF),
            tertiaryContainer = Color(0xFF4A2A6E), onTertiaryContainer = Color(0xFFF5DDFF),
            background = Color(0xFF0B0C16), surface = Color(0xFF0B0C16), surfaceContainerHigh = Color(0xFF1C1D2E),
            secondaryContainer = Color(0xFF2C2A48), onSecondaryContainer = Color(0xFFE6DEFF)
        )
        else -> lightColorScheme(
            primary = Indigo, onPrimary = Color.White, primaryContainer = Color(0xFFE2E1FF),
            onPrimaryContainer = Color(0xFF14146B), secondary = Color(0xFF6A5AE0), tertiary = Violet,
            tertiaryContainer = Color(0xFFF1DBFF), onTertiaryContainer = Color(0xFF34005E),
            background = Color(0xFFF7F7FC), surface = Color(0xFFF7F7FC), surfaceContainerHigh = Color(0xFFECECF7),
            secondaryContainer = Color(0xFFE6E2FF), onSecondaryContainer = Color(0xFF221A5C)
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

// ---------------------------------------------------------------- App

@Composable
fun PocketApp(vm: MainActivity) {
    PocketTheme(vm.theme) {
        val cs = MaterialTheme.colorScheme
        LaunchedEffect(vm.dataTick) { try { Widgets.refresh(vm) } catch (e: Exception) { } }
        if (vm.locked) {
            LockScreen(vm)
        } else if (vm.needsSetup) {
            SetupScreen(vm)
        } else {
            Box(Modifier.fillMaxSize().background(cs.background)) {
                AuroraBackground()
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                    TopBar(vm)
                    AnimatedVisibility(visible = vm.update != null && !vm.updateDismissed, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                        UpdateBanner(vm)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (vm.messages.isEmpty()) EmptyState(vm) else ChatList(vm)
                    }
                    BottomArea(vm)
                }
                AnimatedVisibility(visible = vm.voice != VoiceState.Off, enter = fadeIn(tween(250)), exit = fadeOut(tween(250))) {
                    VoiceOverlay(vm)
                }
                AnimatedVisibility(visible = vm.translatorOpen, enter = fadeIn(), exit = fadeOut()) { TranslatorOverlay(vm) }
                vm.quiz?.let { q -> QuizOverlay(vm, q) }
                AnimatedVisibility(visible = vm.driving && vm.voice == VoiceState.Off, enter = fadeIn(), exit = fadeOut()) { DrivingOverlay(vm) }
            }
            Sheets(vm)
        }
    }
}

@Composable
private fun UpdateBanner(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.primaryContainer, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("✨ A new version is ready", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = cs.onPrimaryContainer)
                Text("Build ${vm.update?.build ?: ""} · tap Update, then open the file", style = MaterialTheme.typography.labelMedium, color = cs.onPrimaryContainer)
            }
            Button(onClick = { vm.installUpdate() }, shape = RoundedCornerShape(14.dp)) { Text("Update") }
            IconButton(onClick = { vm.updateDismissed = true }) { Icon(Icons.Default.Close, "Dismiss", tint = cs.onPrimaryContainer) }
        }
    }
}

/** Soft, slowly drifting colour glows behind everything. */
@Composable
private fun AuroraBackground() {
    val cs = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val t = rememberInfiniteTransition(label = "aurora")
    val a by t.animateFloat(0f, 1f, infiniteRepeatable(tween(16000, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val strength = if (dark) 0.20f else 0.13f
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val c1 = Offset(w * (0.1f + 0.35f * a), h * 0.08f)
        val c2 = Offset(w * (0.95f - 0.3f * a), h * (0.5f + 0.12f * a))
        drawCircle(Brush.radialGradient(listOf(cs.primary.copy(alpha = strength), Color.Transparent), center = c1, radius = w * 0.85f), radius = w * 0.85f, center = c1)
        drawCircle(Brush.radialGradient(listOf(cs.tertiary.copy(alpha = strength), Color.Transparent), center = c2, radius = w * 0.75f), radius = w * 0.75f, center = c2)
    }
}

/** The assistant's animated orb. Spins faster and pulses while working; grows with your voice. */
@Composable
fun Orb(diameter: Dp, active: Boolean, level: Float = 0f, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val t = rememberInfiniteTransition(label = "orb")
    val rot by t.animateFloat(0f, 360f, infiniteRepeatable(tween(if (active) 2200 else 9000, easing = LinearEasing)), label = "rot")
    val breathe by t.animateFloat(0.95f, 1.04f, infiniteRepeatable(tween(if (active) 650 else 2600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe")
    val lv by animateFloatAsState(((level + 2f) / 12f).coerceIn(0f, 1f), label = "level")
    val scale = breathe + lv * 0.22f
    Box(modifier.size(diameter).graphicsLayer { scaleX = scale; scaleY = scale }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = rot }) {
            drawCircle(Brush.sweepGradient(listOf(cs.primary, cs.tertiary, cs.secondary, cs.primary)))
        }
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.55f), Color.Transparent),
                    center = Offset(size.width * 0.35f, size.height * 0.3f),
                    radius = size.minDimension * 0.6f
                )
            )
        }
    }
}

// ---------------------------------------------------------------- Top bar

@Composable
private fun TopBar(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Orb(36.dp, vm.busy)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(vm.assistantName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = cs.onBackground, maxLines = 1)
            val line = when {
                vm.busy -> vm.status
                vm.voice != VoiceState.Off -> "Voice chat"
                vm.wakeListening -> "👂 Listening for “Hey ${vm.assistantName}”"
                else -> if (vm.fast) "Online · fast mode" else "Online · smart mode"
            }
            AnimatedContent(targetState = line, label = "status") { s ->
                Text(s, style = MaterialTheme.typography.labelMedium, color = if (vm.busy) cs.primary else cs.onSurfaceVariant, maxLines = 1)
            }
        }
        SpeedPill(vm)
        IconButton(onClick = { vm.startVoice() }) { Icon(WaveIcon, "Voice chat", tint = cs.primary) }
        IconButton(onClick = { vm.showHub = true }) { Icon(GridIcon, "Hub", tint = cs.onSurfaceVariant) }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu", tint = cs.onSurfaceVariant) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(Icons.Default.Settings, null) },
                    onClick = { menu = false; vm.showSettings = true })
                DropdownMenuItem(text = { Text("Chat history") }, leadingIcon = { Text("🕘") },
                    onClick = { menu = false; vm.showChats = true })
                DropdownMenuItem(text = { Text("Live translator") }, leadingIcon = { Text("🌐") },
                    onClick = { menu = false; vm.translatorOpen = true })
                DropdownMenuItem(text = { Text("Driving mode") }, leadingIcon = { Text("🚗") },
                    onClick = { menu = false; vm.startDriving() })
                DropdownMenuItem(text = { Text("Hands-free “Hey ${vm.assistantName}”") }, leadingIcon = { Text("👂") },
                    trailingIcon = { if (vm.wakeOn) Icon(Icons.Default.Check, null) },
                    onClick = { menu = false; vm.setWake(!vm.wakeOn) })
                DropdownMenuItem(text = { Text("Memory") }, leadingIcon = { Text("🧠") },
                    onClick = { menu = false; vm.loadMemory(); vm.showMemory = true })
                DropdownMenuItem(text = { Text("Read replies aloud") }, leadingIcon = { Icon(SpeakerIcon, null) },
                    trailingIcon = { if (vm.speakReplies) Icon(Icons.Default.Check, null) },
                    onClick = { menu = false; vm.toggleSpeakReplies() })
                DropdownMenuItem(text = { Text("New chat") }, leadingIcon = { Icon(Icons.Default.Refresh, null) },
                    onClick = { menu = false; vm.clearChat() })
            }
        }
    }
}

@Composable
private fun SpeedPill(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (vm.fast) cs.primaryContainer else cs.tertiaryContainer, label = "speedBg")
    Surface(onClick = { vm.toggleFast() }, shape = RoundedCornerShape(50), color = bg) {
        AnimatedContent(targetState = vm.fast, label = "speed") { f ->
            Text(
                if (f) "⚡ Fast" else "✦ Smart",
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge,
                color = if (f) cs.onPrimaryContainer else cs.onTertiaryContainer
            )
        }
    }
}

// ---------------------------------------------------------------- Empty state

private val SUGGESTIONS = listOf(
    "🗓" to "What's on my calendar today?",
    "🌦" to "What's the weather here today?",
    "🛒" to "Add milk, eggs and bread to my shopping list",
    "💪" to "Help me build a habit of drinking 8 glasses of water",
    "🔁" to "Remind me every day at 9 pm to take my medicine",
    "📰" to "Top 5 news headlines today"
)

@Composable
private fun EmptyState(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val greet = when (hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(24.dp))
        Orb(96.dp, active = false)
        Spacer(Modifier.height(22.dp))
        Text("$greet 👋", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = cs.onBackground)
        Spacer(Modifier.height(6.dp))
        Text("I'm ${vm.assistantName}. How can I help today?", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        SUGGESTIONS.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (emoji, text) ->
                    Surface(
                        onClick = { vm.send(text, text) },
                        shape = RoundedCornerShape(22.dp),
                        color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.weight(1f).height(108.dp)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(emoji, fontSize = 22.sp)
                            Spacer(Modifier.height(8.dp))
                            Text(text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Tip: Share → “Ask Pocket Assistant” from any app · add the widget or the “Pocket voice” tile",
            style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
    }
}

// ---------------------------------------------------------------- Chat

@Composable
private fun ChatList(vm: MainActivity) {
    val state = rememberLazyListState()
    val last = vm.messages.lastOrNull()
    val lastLen = last?.text?.length ?: 0
    LaunchedEffect(vm.messages.size) {
        if (vm.messages.isNotEmpty()) state.animateScrollToItem(vm.messages.size - 1)
    }
    LaunchedEffect(lastLen, last?.chips?.size, last?.streaming) {
        if (vm.messages.isNotEmpty()) state.scrollToItem(vm.messages.size - 1, 100_000)
    }
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(vm.messages, key = { it.id }) { m ->
            Box(Modifier.animateItem()) {
                if (m.role == "user") UserBubble(vm, m) else AssistantBubble(vm, m, isLast = m === vm.messages.lastOrNull())
            }
        }
    }
}

@Composable
private fun UserBubble(vm: MainActivity, m: Msg) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        if (m.files.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { m.files.forEach { AttachmentThumb(it, 116.dp) } }
            Spacer(Modifier.height(6.dp))
        }
        Box(
            Modifier.widthIn(max = 300.dp)
                .clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                .background(Brush.linearGradient(listOf(cs.primary, cs.tertiary)))
                .combinedClickable(onClick = {}, onLongClick = { vm.sheetFor = m })
                .padding(horizontal = 16.dp, vertical = 11.dp)
        ) {
            Text(m.text, color = cs.onPrimary, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun AssistantBubble(vm: MainActivity, m: Msg, isLast: Boolean) {
    val cs = MaterialTheme.colorScheme
    val body = remember(m.text, cs.primary) { Markdown.render(m.text, cs.primary, cs.surfaceVariant) }
    val blink by rememberInfiniteTransition(label = "cursor")
        .animateFloat(0.15f, 1f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "blink")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Orb(28.dp, active = m.streaming, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Surface(
                shape = RoundedCornerShape(6.dp, 22.dp, 22.dp, 22.dp),
                color = cs.surfaceContainerHigh,
                modifier = Modifier.combinedClickable(onClick = {}, onLongClick = { vm.sheetFor = m })
            ) {
                Box(Modifier.animateContentSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    if (m.text.isBlank() && m.streaming) {
                        TypingDots(vm.status)
                    } else {
                        val shown = if (m.streaming) buildAnnotatedString {
                            append(body)
                            withStyle(SpanStyle(color = cs.primary.copy(alpha = blink))) { append(" ▍") }
                        } else body
                        Text(shown, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp), color = cs.onSurface)
                    }
                }
            }
            if (m.chips.isNotEmpty()) {
                FlowRow(
                    Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    m.chips.forEach { c ->
                        Surface(shape = RoundedCornerShape(50), color = cs.secondaryContainer) {
                            Text(c, Modifier.padding(horizontal = 12.dp, vertical = 7.dp), style = MaterialTheme.typography.labelLarge, color = cs.onSecondaryContainer)
                        }
                    }
                }
            }
            m.error?.let { e ->
                Surface(color = cs.errorContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("⚠ $e", Modifier.weight(1f, fill = false), color = cs.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                        if (isLast) TextButton(onClick = { vm.retry(m) }) { Text("Retry") }
                    }
                }
            }
            if (isLast && !m.streaming && m.suggestions.isNotEmpty()) {
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    m.suggestions.forEach { q ->
                        Surface(onClick = { vm.send(q, q) }, shape = RoundedCornerShape(50), color = Color.Transparent,
                            border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.6f))) {
                            Text("↳ $q", Modifier.padding(horizontal = 12.dp, vertical = 7.dp), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        }
                    }
                }
            }
            AnimatedVisibility(visible = !m.streaming && m.text.isNotBlank(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Row(Modifier.padding(top = 2.dp)) {
                    SmallIcon(CopyIcon, "Copy") { vm.copy(m.text) }
                    SmallIcon(SpeakerIcon, "Read aloud") { vm.readAloud(m.text) }
                    SmallIcon(Icons.Default.Share, "Share") { vm.share(m.text) }
                    if (isLast) SmallIcon(Icons.Default.Refresh, "Try again") { vm.retry(m) }
                }
            }
        }
    }
}

@Composable
private fun SmallIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(icon, label, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TypingDots(label: String) {
    val cs = MaterialTheme.colorScheme
    val t = rememberInfiniteTransition(label = "dots")
    Row(verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val a by t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(520, delayMillis = i * 170), RepeatMode.Reverse), label = "dot$i")
            Box(
                Modifier.padding(end = 5.dp).size(8.dp)
                    .graphicsLayer { alpha = a; translationY = (1f - a) * 6f }
                    .background(cs.primary, CircleShape)
            )
        }
        Spacer(Modifier.width(8.dp))
        AnimatedContent(targetState = label, label = "dotsLabel") { s ->
            Text(s, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun AttachmentThumb(a: Attachment, size: Dp, onRemove: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    val bmp = remember(a) {
        if (!a.mime.startsWith("image/")) null else try {
            val bytes = Base64.decode(a.base64, Base64.NO_WRAP)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap()
        } catch (e: Exception) { null }
    }
    Box {
        if (bmp != null) {
            Image(bmp, a.label, contentScale = ContentScale.Crop, modifier = Modifier.size(size).clip(RoundedCornerShape(18.dp)))
        } else {
            Surface(shape = RoundedCornerShape(18.dp), color = cs.secondaryContainer, modifier = Modifier.size(size)) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(8.dp)) {
                    Text(a.label, style = MaterialTheme.typography.labelMedium, color = cs.onSecondaryContainer, textAlign = TextAlign.Center, maxLines = 3)
                }
            }
        }
        if (onRemove != null) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp).clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onRemove),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.Close, "Remove", tint = Color.White, modifier = Modifier.size(14.dp)) }
        }
    }
}

// ---------------------------------------------------------------- Bottom area

private val QUICK = listOf(
    "🏦 Add to transactions" to "",
    "Summarise" to "Summarise this in a few short bullet points.",
    "Explain simply" to "Explain this to me simply, like I'm new to the topic.",
    "Draft a reply" to "Draft a short, polite reply I can send to this. Give just the reply text.",
    "Translate to Hindi" to "Translate this into simple Hindi.",
    "Key details" to "Pull out the key details: names, amounts, dates, deadlines and anything I must do.",
    "Is this a scam?" to "Is this a scam, fraud or phishing attempt? Explain the warning signs and what I should do."
)

@Composable
private fun BottomArea(vm: MainActivity) {
    val hasAttach = vm.pending.isNotEmpty() || vm.shared != null
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        AnimatedVisibility(visible = hasAttach, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column {
                AttachmentStrip(vm)
                LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                    items(QUICK) { (label, instruction) -> Pill(label, highlight = true, onClick = { vm.quick(label, instruction) }) }
                }
            }
        }
        AnimatedVisibility(visible = !hasAttach, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                itemsIndexed(vm.agents) { i, a -> Pill("▶  ${a.name}", onClick = { vm.runAgent(a) }, onLongClick = { vm.editAgent = i }) }
                item { Pill("＋  Agent", onClick = { vm.editAgent = -1 }) }
            }
        }
        InputBar(vm)
    }
}

@Composable
private fun Pill(label: String, highlight: Boolean = false, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.clip(shape)
            .background(if (highlight) cs.secondaryContainer else cs.surfaceContainerHigh.copy(alpha = 0.9f))
            .border(1.dp, cs.outlineVariant.copy(alpha = 0.6f), shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (highlight) cs.onSecondaryContainer else cs.onSurface)
    }
}

@Composable
private fun AttachmentStrip(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        items(vm.pending.toList()) { a -> AttachmentThumb(a, 64.dp, onRemove = { vm.pending.remove(a) }) }
        vm.shared?.let { s ->
            item {
                Surface(shape = RoundedCornerShape(16.dp), color = cs.secondaryContainer) {
                    Text("📝 “${s.take(40).replace('\n', ' ')}…”", Modifier.padding(12.dp).widthIn(max = 220.dp),
                        style = MaterialTheme.typography.labelMedium, color = cs.onSecondaryContainer, maxLines = 2)
                }
            }
        }
        item { TextButton(onClick = { vm.clearAttachments() }) { Text("Clear") } }
    }
}

@Composable
private fun InputBar(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(vm.focusTick) { if (vm.focusTick > 0) { focus.requestFocus(); keyboard?.show() } }
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(30.dp),
        color = cs.surfaceContainerHigh,
        shadowElevation = 6.dp
    ) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.Bottom) {
            IconButton(onClick = { vm.showAttach = true }, modifier = Modifier.padding(bottom = 4.dp)) {
                Icon(AttachIcon, "Attach", tint = cs.onSurfaceVariant)
            }
            TextField(
                value = vm.input,
                onValueChange = { vm.input = it },
                modifier = Modifier.weight(1f).focusRequester(focus),
                placeholder = { Text(if (vm.dictating) "Listening…" else "Ask Pocket anything…") },
                maxLines = 6,
                textStyle = MaterialTheme.typography.bodyLarge,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent
                )
            )
            val mode = when {
                vm.busy -> 2
                vm.input.isNotBlank() || vm.pending.isNotEmpty() || vm.shared != null -> 1
                else -> 0
            }
            ActionButton(mode, vm.dictating, vm.level) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (mode == 0) vm.dictate() else vm.sendInput()
            }
        }
    }
}

/** Mic ➜ Send ➜ Stop, morphing smoothly, with a pulsing ring while listening. */
@Composable
private fun ActionButton(mode: Int, listening: Boolean, level: Float, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val pulse by rememberInfiniteTransition(label = "pulse")
        .animateFloat(1f, 1.2f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "p")
    val lv by animateFloatAsState(((level + 2f) / 12f).coerceIn(0f, 1f), label = "lv")
    Box(Modifier.padding(4.dp).size(48.dp), contentAlignment = Alignment.Center) {
        if (listening) {
            Box(
                Modifier.size(48.dp)
                    .graphicsLayer { val s = pulse + lv * 0.35f; scaleX = s; scaleY = s }
                    .background(cs.primary.copy(alpha = 0.25f), CircleShape)
            )
        }
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(Brush.linearGradient(listOf(cs.primary, cs.tertiary)))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = if (listening) 3 else mode,
                transitionSpec = { (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut()) },
                label = "action"
            ) { md ->
                Icon(
                    when (md) { 1 -> SendIcon; 2, 3 -> StopIcon; else -> MicIcon },
                    contentDescription = when (md) { 1 -> "Send"; 2 -> "Stop"; 3 -> "Done talking"; else -> "Speak" },
                    tint = cs.onPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

// ---------------------------------------------------------------- Voice overlay

@Composable
private fun VoiceOverlay(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val noRipple = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(cs.background.copy(alpha = 0.98f), cs.primaryContainer.copy(alpha = 0.98f))))
            .clickable(interactionSource = noRipple, indication = null) {}
    ) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Voice chat", style = MaterialTheme.typography.titleMedium, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.endVoice() }) { Icon(Icons.Default.Close, "Close", tint = cs.onSurfaceVariant) }
            }
            Spacer(Modifier.weight(0.5f))
            AnimatedContent(targetState = vm.voice, label = "voiceState") { s ->
                Text(
                    when (s) { VoiceState.Listening -> "Listening…"; VoiceState.Thinking -> "Thinking…"; VoiceState.Speaking -> "Speaking…"; else -> "" },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = cs.primary
                )
            }
            Spacer(Modifier.height(24.dp))
            Box(
                Modifier.size(260.dp).clickable(interactionSource = noRipple, indication = null) { vm.tapOrb() },
                contentAlignment = Alignment.Center
            ) {
                Ripples(active = vm.voice == VoiceState.Listening)
                Orb(168.dp, active = vm.voice != VoiceState.Listening, level = if (vm.voice == VoiceState.Listening) vm.level else 0f)
            }
            Spacer(Modifier.height(24.dp))
            val heard = vm.transcript
            Text(
                if (heard.isBlank()) (if (vm.voice == VoiceState.Listening) "Say something…" else "") else "“$heard”",
                style = MaterialTheme.typography.headlineSmall, color = cs.onBackground, textAlign = TextAlign.Center,
                maxLines = 4, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(14.dp))
            val reply = vm.messages.lastOrNull { it.role == "assistant" }
            if (vm.voice != VoiceState.Listening && reply != null && reply.text.isNotBlank()) {
                Text(
                    reply.text, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center, maxLines = 6, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                when (vm.voice) {
                    VoiceState.Speaking -> "Tap the orb to interrupt"
                    VoiceState.Listening -> "Tap the orb when you're done · say “stop” to end"
                    else -> ""
                },
                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(cs.error).clickable { vm.endVoice() },
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.Close, "End voice chat", tint = cs.onError, modifier = Modifier.size(28.dp)) }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun Ripples(active: Boolean) {
    val cs = MaterialTheme.colorScheme
    val t by rememberInfiniteTransition(label = "ripples")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing)), label = "r")
    Canvas(Modifier.fillMaxSize()) {
        if (active) for (i in 0..2) {
            val p = (t + i / 3f) % 1f
            drawCircle(
                color = cs.primary.copy(alpha = (1f - p) * 0.45f),
                radius = size.minDimension / 2f * (0.55f + 0.45f * p),
                style = Stroke(width = 3.dp.toPx())
            )
        }
    }
}

// ---------------------------------------------------------------- Sheets and dialogs

@Composable
private fun Sheets(vm: MainActivity) {
    if (vm.showAttach) {
        ModalBottomSheet(onDismissRequest = { vm.showAttach = false }) { AttachSheet(vm) }
    }
    if (vm.showSettings) {
        ModalBottomSheet(
            onDismissRequest = { vm.showSettings = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) { SettingsSheet(vm) }
    }
    if (vm.showMemory) {
        ModalBottomSheet(onDismissRequest = { vm.showMemory = false }) { MemorySheet(vm) }
    }
    vm.sheetFor?.let { m ->
        ModalBottomSheet(onDismissRequest = { vm.sheetFor = null }) { MessageSheet(vm, m) }
    }
    vm.editAgent?.let { idx -> AgentDialog(vm, idx) }
    if (vm.showHub) ModalBottomSheet(onDismissRequest = { vm.showHub = false }) { HubSheet(vm) }
    FullSheet(vm.showLists, { vm.showLists = false }) { ListsSheet(vm) }
    FullSheet(vm.showExpenses, { vm.showExpenses = false }) { ExpensesSheet(vm) }
    FullSheet(vm.showNotes, { vm.showNotes = false }) { NotesSheet(vm) }
    FullSheet(vm.showToday, { vm.showToday = false }) { TodaySheet(vm) }
    FullSheet(vm.showChats, { vm.showChats = false }) { ChatsSheet(vm) }
    FullSheet(vm.showBills, { vm.showBills = false }) { BillsSheet(vm) }
    FullSheet(vm.showPeople, { vm.showPeople = false }) { PeopleSheet(vm) }
    FullSheet(vm.showGoals, { vm.showGoals = false }) { GoalsSheet(vm) }
    FullSheet(vm.showHabits, { vm.showHabits = false }) { HabitsSheet(vm) }
    FullSheet(vm.showMeds, { vm.showMeds = false }) { MedicinesSheet(vm) }
    FullSheet(vm.showCalc, { vm.showCalc = false }) { CalcSheet(vm) }
    FullSheet(vm.showBackup, { vm.showBackup = false }) { BackupSheet(vm) }
    FullSheet(vm.showVault, { vm.showVault = false }) { VaultSheet(vm) }
    FullSheet(vm.showBank, { vm.showBank = false }) { BankSheet(vm) }
    vm.tagFor?.let { e -> TagDialog(vm, e) }
    if (vm.showRecorder) ModalBottomSheet(onDismissRequest = { if (!vm.recording) vm.showRecorder = false }) { RecorderSheet(vm) }
    if (vm.scanPdf != null || vm.scanPages.isNotEmpty()) ScanResultDialog(vm)
}

@Composable
private fun FullSheet(open: Boolean, close: () -> Unit, body: @Composable () -> Unit) {
    if (open) ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { body() }
}

@Composable
private fun AttachSheet(vm: MainActivity) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        Text("Add to your message", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Bills, notes, homework, menus, screenshots, PDFs…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigOption("📷", "Camera", Modifier.weight(1f)) { vm.takePhoto() }
            BigOption("🖼", "Photos & files", Modifier.weight(1f)) { vm.pickFiles() }
        }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun BigOption(emoji: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerHigh, modifier = modifier.height(112.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(emoji, fontSize = 30.sp)
            Spacer(Modifier.height(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
}

@Composable
private fun SettingsSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    var key by remember { mutableStateOf(Prefs.apiKey(vm)) }
    var model by remember { mutableStateOf(Prefs.model(vm)) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var finding by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(Data.assistantName(vm)) }
    var persona by remember { mutableStateOf(Data.personality(vm)) }
    var address by remember { mutableStateOf(Data.addressAs(vm)) }
    var about by remember { mutableStateOf(Data.about(vm)) }
    var lang by remember { mutableStateOf(Data.language(vm)) }
    var voiceCode by remember { mutableStateOf(Data.voice(vm)) }
    var rate by remember { mutableStateOf(Data.speechRate(vm)) }
    var themeChoice by remember { mutableStateOf(vm.theme) }
    var lockOn by remember { mutableStateOf(Data.lockOn(vm)) }
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        SectionLabel("Your assistant")
        OutlinedTextField(value = name, onValueChange = { name = it.take(24) }, label = { Text("Assistant's name") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("friendly" to "😊 Friendly", "butler" to "🎩 Butler (witty, proactive)", "concise" to "⚡ Concise", "fun" to "🎉 Fun").forEach { (k, l) ->
                FilterChip(selected = persona == k, onClick = { persona = k }, label = { Text(l) })
            }
        }
        OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text("Call me… (e.g. your name, Sir, Boss)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = about, onValueChange = { about = it }, label = { Text("About me & how to reply") },
            placeholder = { Text("e.g. I'm a student in Pune, vegetarian. Keep answers short.") }, minLines = 2,
            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))

        SectionLabel("Language")
        var pickLang by remember { mutableStateOf(false) }
        OutlinedButton(onClick = { pickLang = true }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Text(Languages.APP.find { it.code == lang }?.let { if (it.native != it.name && it.code !in listOf("auto", "en", "hinglish")) "${it.name} · ${it.native}" else it.name } ?: "Auto")
        }
        Text("Type in any script, including Indian languages in English letters. Voice works in each language your phone's speech and voice packs support.",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        if (pickLang) {
            AlertDialog(
                onDismissRequest = { pickLang = false },
                title = { Text("Reply language") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Languages.APP.forEach { l ->
                            Text(if (l.native != l.name && l.code !in listOf("auto", "en", "hinglish")) "${l.name}  ·  ${l.native}" else l.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (l.code == lang) cs.primary else cs.onSurface,
                                modifier = Modifier.fillMaxWidth().clickable { lang = l.code; pickLang = false }.padding(vertical = 10.dp))
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { pickLang = false }) { Text("Close") } }
            )
        }

        SectionLabel("Voice")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("match" to "Match language", "en-IN" to "Indian English", "en-GB" to "British", "en-US" to "American").forEach { (k, l) ->
                FilterChip(selected = voiceCode == k, onClick = { voiceCode = k }, label = { Text(l) })
            }
        }
        Text("Speaking speed: ${"%.1f".format(rate)}×", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        Slider(value = rate, onValueChange = { rate = it }, valueRange = 0.6f..1.6f, steps = 9)

        SectionLabel("Appearance & privacy")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("system" to "Match phone", "light" to "Light", "dark" to "Dark").forEach { (k, l) ->
                FilterChip(selected = themeChoice == k, onClick = { themeChoice = k }, label = { Text(l) })
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("🔒 App lock")
                Text("Fingerprint or screen lock to open", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Switch(checked = lockOn, onCheckedChange = { on -> vm.setLock(on); lockOn = Data.lockOn(vm) })
        }

        SectionLabel("Gemini API key (free)")
        OutlinedTextField(
            value = key, onValueChange = { key = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            visualTransformation = PasswordVisualTransformation(), placeholder = { Text("Paste your key") },
            shape = RoundedCornerShape(16.dp)
        )
        TextButton(onClick = { vm.openUrl("https://aistudio.google.com/apikey") }) { Text("Get a free key from Google AI Studio →") }

        SectionLabel("Speed")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = vm.fast, onClick = { if (!vm.fast) vm.toggleFast() }, label = { Text("⚡ Fast") })
            FilterChip(selected = !vm.fast, onClick = { if (vm.fast) vm.toggleFast() }, label = { Text("✦ Smart") })
        }
        Text(
            "Fast answers in a second or two using Flash-Lite. Smart uses full Flash for harder questions.",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
        )

        SectionLabel("Model")
        OutlinedTextField(value = model, onValueChange = { model = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp))
        TextButton(enabled = !finding, onClick = {
            finding = true
            vm.findModels(key) { list ->
                models = list; finding = false
                if (list.isEmpty()) vm.toast("Couldn't get models. Check the key and internet.")
            }
        }) { Text(if (finding) "Searching…" else "🔎 Find newest free models") }
        if (models.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf(Prefs.DEFAULT_MODEL) + models).forEach { name ->
                    FilterChip(selected = model == name, onClick = { model = name }, label = { Text(name, style = MaterialTheme.typography.labelMedium) })
                }
            }
        }

        SectionLabel("Smart features")
        val tick = vm.dataTick
        listOf(
            Triple(Smart.EVENT_ALERTS, "📅 Event alerts", "A heads-up 15 minutes before calendar events"),
            Triple(Smart.BIRTHDAYS, "🎂 Birthday reminders", "From your contacts, with a wish ready to send"),
            Triple(Smart.AUTO_MEMORY, "🧠 Auto-memory", "Remembers lasting facts you mention in chat"),
            Triple(Smart.UPDATES, "✨ Update alerts", "Tells you when a new version is ready"),
            Triple("wake_word", "👂 Hands-free wake word", "Say “Hey ${vm.assistantName}” while the app is open (screen stays on while charging)")
        ).forEach { (k, title, sub) ->
            val on = remember(tick, k) { Smart.on(vm, k) }
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title)
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                Switch(checked = if (k == "wake_word") vm.wakeOn else on, onCheckedChange = { if (k == "wake_word") vm.setWake(it) else vm.setSmart(k, it) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.checkUpdates(true) }) { Text("Check for updates") }
        }

        SectionLabel("Usage today")
        val used = remember(tick) { Usage.todayCount(vm) }
        val byModel = remember(tick) { Usage.todayByModel(vm) }
        val limitAt = remember(tick) { Usage.limitToday(vm) }
        Surface(shape = RoundedCornerShape(18.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text("$used requests", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                byModel.forEach { (m, n) -> Text("$m · $n", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                if (limitAt != null) Text("⚠ Free limit reached at " + java.text.SimpleDateFormat("h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(limitAt)) + ". I switch models automatically; daily limits reset at 1:30 pm IST.",
                    style = MaterialTheme.typography.bodySmall, color = cs.error)
                Text("Google's free tier allows a few requests per minute and a daily cap per model. One question can use 1–2 requests; live lookups use 2.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                Text("All-time: ${Usage.total(vm)}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }

        SectionLabel("Voice")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Read replies aloud", Modifier.weight(1f))
            Switch(checked = vm.speakReplies, onCheckedChange = { vm.toggleSpeakReplies() })
        }

        SectionLabel("Permissions")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.requestBasicPermissions() }) { Text("Allow all") }
            OutlinedButton(onClick = { vm.openAppSettings() }) { Text("App settings") }
        }

        Spacer(Modifier.height(22.dp))
        Button(
            onClick = {
                vm.saveSettings(key, model)
                vm.savePersonal(about, name, persona, address, voiceCode, rate, lang, themeChoice)
                vm.showSettings = false; vm.toast("Saved ✅")
            },
            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)
        ) { Text("Save") }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun MemorySheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        Text("🧠 What I remember", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Saved on this phone and sent to Gemini with each message.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        if (vm.memory.isEmpty()) {
            Text("Nothing yet. Try “Remember my sister's name is Priya”.", color = cs.onSurfaceVariant)
        } else {
            vm.memory.forEachIndexed { i, fact ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("•  $fact", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    IconButton(onClick = { vm.forgetAt(i) }) { Icon(Icons.Default.Close, "Forget", tint = cs.onSurfaceVariant) }
                }
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            }
            TextButton(onClick = { vm.forgetAll() }) { Text("Forget everything", color = cs.error) }
        }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun MessageSheet(vm: MainActivity, m: Msg) {
    Column(Modifier.padding(bottom = 24.dp)) {
        SheetItem(CopyIcon, "Copy") { vm.copy(m.text); vm.sheetFor = null }
        SheetItem(Icons.Default.Share, "Share") { vm.share(m.text); vm.sheetFor = null }
        SheetItem(SpeakerIcon, "Read aloud") { vm.readAloud(m.text); vm.sheetFor = null }
        if (m.role == "assistant") SheetItem(Icons.Default.Refresh, "Try again") { vm.sheetFor = null; vm.retry(m) }
        if (m.role == "user") SheetItem(EditIcon, "Edit and resend") { vm.sheetFor = null; vm.editMessage(m) }
    }
}

@Composable
private fun SheetItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        leadingContent = { Icon(icon, null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Composable
private fun AgentDialog(vm: MainActivity, index: Int) {
    val cs = MaterialTheme.colorScheme
    val existing = vm.agents.getOrNull(index)
    var name by remember(index) { mutableStateOf(existing?.name ?: "") }
    var task by remember(index) { mutableStateOf(existing?.task ?: "") }
    AlertDialog(
        onDismissRequest = { vm.editAgent = null },
        title = { Text(if (existing == null) "New agent" else "Edit agent") },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name, e.g. Cricket score") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = task, onValueChange = { task = it }, label = { Text("What should it do?") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { vm.saveAgent(index, name, task); vm.editAgent = null }) { Text("Save") } },
        dismissButton = {
            Row {
                if (existing != null) TextButton(onClick = { vm.deleteAgent(index); vm.editAgent = null }) { Text("Delete", color = cs.error) }
                TextButton(onClick = { vm.editAgent = null }) { Text("Cancel") }
            }
        }
    )
}
