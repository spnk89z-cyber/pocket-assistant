@file:OptIn(ExperimentalMaterial3Api::class)

package com.pocket.assistant

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------- First-run setup: get the free key in a few taps

@Composable
fun SetupScreen(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    var manual by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize().background(cs.background)) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(24.dp))
            Orb(96.dp, active = vm.setupStatus.startsWith("Checking"))
            Spacer(Modifier.height(20.dp))
            Text("Welcome! Let's get you set up", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text("Pocket runs on Google's free Gemini AI. You need a free key from your Google account. It takes about a minute.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Step(1, "Tap the button below", "Google's key page opens, already signed in with your Google account.")
            Step(2, "Tap “Create API key”, then “Copy”", "If asked, pick any project or let Google create one. It's free.")
            Step(3, "Come back here", "I'll find the key you copied and fill it in automatically.")
            Spacer(Modifier.height(20.dp))
            Button(onClick = { vm.openKeyPage() }, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp)) {
                Text("🔑  Get my free key from Google", fontSize = 16.sp)
            }
            if (vm.setupStatus.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Surface(shape = RoundedCornerShape(14.dp), color = cs.secondaryContainer) {
                    Text(vm.setupStatus, Modifier.padding(12.dp), color = cs.onSecondaryContainer, textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.height(28.dp))
            Text("Already have a key? Paste it here:", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = manual, onValueChange = { manual = it.trim() }, singleLine = true, placeholder = { Text("AIza…") },
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
            TextButton(onClick = { vm.tryKey(manual) }, enabled = manual.length > 20) { Text("Use this key") }
            Spacer(Modifier.height(12.dp))
            Text("Why not automatic? Google only lets verified Cloud apps create keys for you. Your key stays on this phone and is only sent to Google.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
            Text("On a work profile, sign in with a personal Google account if your work account can't create keys.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun Step(n: Int, title: String, sub: String) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(Brush.linearGradient(listOf(cs.primary, cs.tertiary))), contentAlignment = Alignment.Center) {
            Text("$n", color = cs.onPrimary, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- Driving mode

@Composable
fun DrivingOverlay(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }
    val noRipple = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize().background(cs.background).clickable(interactionSource = noRipple, indication = null) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(SimpleDateFormat("h:mm", Locale.ENGLISH).format(Date(now)), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
                    Text("🚗 Driving mode · replies are read aloud" + (Data.deviceStatus(vm).takeIf { it.isNotBlank() }?.let { "\n" + it.removePrefix("Phone status: ") } ?: ""),
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
                IconButton(onClick = { vm.stopDriving() }, modifier = Modifier.size(56.dp)) { Icon(Icons.Default.Close, "Exit driving mode", Modifier.size(32.dp)) }
            }
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().weight(1.3f).clip(RoundedCornerShape(32.dp)).background(Brush.linearGradient(listOf(cs.primary, cs.tertiary)))
                .clickable { vm.startVoice() }, contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("🎤", fontSize = 64.sp)
                    Text("Tap and talk", style = MaterialTheme.typography.headlineSmall, color = cs.onPrimary, fontWeight = FontWeight.Bold)
                    Text("Call, message, navigate, play music, ask anything", color = cs.onPrimary, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DriveTile("🏠", "Home", Modifier.weight(1f)) { vm.navigate("Home") }
                DriveTile("💼", "Work", Modifier.weight(1f)) { vm.navigate("Work") }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DriveTile("🎵", "Music", Modifier.weight(1f)) { vm.playMusic() }
                DriveTile("📍", "Share location", Modifier.weight(1f)) { vm.shareLocation() }
            }
        }
    }
}

@Composable
private fun DriveTile(emoji: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier.fillMaxSize()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(emoji, fontSize = 40.sp)
            Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

// ---------------------------------------------------------------- Vault

@Composable
fun VaultSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    val items = remember(tick) { Vault.items(vm) }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("🔐 Vault", "Encrypted on this phone. Never sent to the AI unless you tap Ask.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { adding = true }, shape = RoundedCornerShape(16.dp)) { Text("＋ Add") }
            OutlinedButton(onClick = { vm.showVault = false; vm.startScan() }, shape = RoundedCornerShape(16.dp)) { Text("📷 Scan a document") }
        }
        items.forEach { it ->
            val img = remember(it.optLong("id")) {
                it.optString("image").takeIf { s -> s.isNotBlank() }?.let { b -> try { val bytes = Base64.decode(b, Base64.NO_WRAP); BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap() } catch (e: Exception) { null } }
            }
            Surface(shape = RoundedCornerShape(18.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (img != null) Image(img, null, contentScale = ContentScale.Crop, modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
                    else Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(cs.secondaryContainer), contentAlignment = Alignment.Center) { Text("🔐", fontSize = 24.sp) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(it.optString("title"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        if (it.optString("body").isNotBlank()) Text(it.optString("body"), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2)
                        if (it.optLong("expiry") > 0) Text("Expires " + SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date(it.optLong("expiry"))), style = MaterialTheme.typography.labelSmall, color = cs.primary)
                    }
                    TextButton(onClick = { vm.copy(it.optString("body")) }) { Text("Copy") }
                    TextButton(onClick = { vm.askAboutVaultItem(it) }) { Text("Ask") }
                    IconButton(onClick = { Vault.remove(vm, it.optLong("id")); vm.dataTick++ }) { Icon(Icons.Default.Delete, "Delete", tint = cs.onSurfaceVariant) }
                }
            }
        }
        if (items.isEmpty()) Text("Keep ID numbers, policy details and important papers here. Add an expiry date and I'll remind you a week before.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp))
        Text("The vault isn't included in backups: its key can't leave this phone.", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(28.dp))
    }
    if (adding) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        var months by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add to vault") },
            text = {
                Column {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title (e.g. Car insurance)") }, singleLine = true)
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Details") }, minLines = 3)
                    OutlinedTextField(value = months, onValueChange = { months = it.filter { c -> c.isDigit() } }, label = { Text("Expires in how many months? (optional)") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = {
                val exp = months.toIntOrNull()?.let { m -> Calendar.getInstance().apply { add(Calendar.MONTH, m) }.timeInMillis } ?: 0L
                if (title.isNotBlank()) { Vault.add(vm, title, body, exp); vm.dataTick++ }
                adding = false
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------- Recorder

@Composable
fun RecorderSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(vm.recording) { while (vm.recording) { elapsed = (System.currentTimeMillis() - Recorder.startedAt) / 1000; delay(500) } }
    val hasFile = !vm.recording && (Recorder.file?.exists() == true) && (Recorder.file?.length() ?: 0) > 2000
    Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.fillMaxWidth()) { SheetTitle("🎙 Meeting & lecture recorder", "Record, then get a summary, key points, action items and a transcript") }
        Spacer(Modifier.height(10.dp))
        Text("%02d:%02d".format(elapsed / 60, elapsed % 60), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
        Text(if (vm.recording) "Recording… keep the phone near the speaker" else if (hasFile) "Recording ready" else "Up to ${Recorder.MAX_MINUTES} minutes",
            color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(18.dp))
        Box(Modifier.size(96.dp).clip(CircleShape).background(if (vm.recording) Brush.linearGradient(listOf(cs.error, cs.tertiary)) else Brush.linearGradient(listOf(cs.primary, cs.tertiary)))
            .clickable { if (vm.recording) vm.stopRecording() else { elapsed = 0; vm.startRecording() } }, contentAlignment = Alignment.Center) {
            Text(if (vm.recording) "■" else "●", fontSize = 40.sp, color = cs.onPrimary)
        }
        Spacer(Modifier.height(18.dp))
        if (hasFile) {
            Text("Summarise it as a…", style = MaterialTheme.typography.labelLarge, color = cs.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                Button(onClick = { vm.summariseRecording("meeting") }, shape = RoundedCornerShape(16.dp)) { Text("Meeting") }
                Button(onClick = { vm.summariseRecording("lecture") }, shape = RoundedCornerShape(16.dp)) { Text("Lecture") }
                OutlinedButton(onClick = { vm.summariseRecording("voice note") }, shape = RoundedCornerShape(16.dp)) { Text("Voice note") }
            }
        }
        Text("Ask people before recording them. The audio goes to Google's Gemini for transcription.", style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp))
        Spacer(Modifier.height(28.dp))
    }
}

// ---------------------------------------------------------------- Scan result

@Composable
fun ScanResultDialog(vm: MainActivity) {
    var vaultTitle by remember { mutableStateOf<String?>(null) }
    if (vaultTitle == null) {
        AlertDialog(
            onDismissRequest = { vm.scanPdf = null; vm.scanPages = emptyList() },
            title = { Text("📄 Scanned ${vm.scanPages.size} page(s)") },
            text = {
                Column {
                    TextButton(onClick = { vm.saveScanPdf() }) { Text("💾  Save as PDF") }
                    TextButton(onClick = { vm.askAboutScan("Summarise this document and pull out key details, amounts and dates.") }) { Text("✨  Summarise it") }
                    TextButton(onClick = { vm.askAboutScan("Extract all the text from this document, keeping its structure.") }) { Text("🔤  Extract the text") }
                    TextButton(onClick = { vm.askAboutScan("Is anything in this document important, due, or risky? Tell me what to do.") }) { Text("❓  What should I do about it?") }
                    TextButton(onClick = { vaultTitle = "" }) { Text("🔐  Save to vault") }
                }
            },
            confirmButton = { TextButton(onClick = { vm.scanPdf = null; vm.scanPages = emptyList() }) { Text("Done") } }
        )
    } else {
        AlertDialog(
            onDismissRequest = { vaultTitle = null },
            title = { Text("Name it") },
            text = { OutlinedTextField(value = vaultTitle ?: "", onValueChange = { vaultTitle = it }, singleLine = true, placeholder = { Text("e.g. Aadhaar card") }) },
            confirmButton = { TextButton(onClick = { vm.scanToVault(vaultTitle?.ifBlank { "Scanned document" } ?: "Scanned document") }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { vaultTitle = null }) { Text("Back") } }
        )
    }
}
