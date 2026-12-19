@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.pocket.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BankSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    val accounts = remember(tick) { Bank.accounts(vm) }
    val untagged = remember(tick) { Bank.untagged(vm) }
    val rules = remember(tick) { Bank.rules(vm) }
    val recent = remember(tick) { Data.expenses(vm).filter { it.optString("key").isNotBlank() }.take(25) }
    var pasting by remember { mutableStateOf(false) }
    val day = SimpleDateFormat("d MMM", Locale.ENGLISH)

    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("🏦 Bank & UPI", "Tag a UPI ID or shop once, and every past and future payment to it is tagged automatically")
        if (vm.bankStatus.isNotBlank()) {
            Surface(shape = RoundedCornerShape(14.dp), color = cs.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Text(vm.bankStatus, Modifier.padding(12.dp), color = cs.onSecondaryContainer)
            }
            Spacer(Modifier.height(8.dp))
        }
        Text("Add transactions", style = MaterialTheme.typography.labelLarge, color = cs.primary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { pasting = true }, shape = RoundedCornerShape(16.dp)) { Text("📋 Paste SMS") }
            OutlinedButton(onClick = { vm.pickStatementFile() }, shape = RoundedCornerShape(16.dp)) { Text("📄 Import statement") }
        }
        Text("Or share from any app: long-press a bank SMS → Share → Pocket (or select the text → Ask Pocket), or share a GPay/PhonePe/Paytm screenshot and tap “🏦 Add to transactions”.",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))

        Spacer(Modifier.height(12.dp))
        AutoSmsCard(vm)

        if (accounts.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("Balances", style = MaterialTheme.typography.labelLarge, color = cs.primary)
            accounts.forEach { a ->
                Surface(shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${a.optString("bank").ifBlank { "Account" }} ·· ${a.optString("acct")}", style = MaterialTheme.typography.bodyLarge)
                            Text("as of " + SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH).format(Date(a.optLong("at"))), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                        Text(Data.money(a.optDouble("balance")), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(if (untagged.isEmpty()) "All tagged ✅" else "Needs a tag (${untagged.size})", style = MaterialTheme.typography.labelLarge, color = cs.primary)
        untagged.take(30).forEach { e -> TxnRow(e, day) { vm.tagFor = e } }

        if (recent.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("Recent bank transactions", style = MaterialTheme.typography.labelLarge, color = cs.primary)
            recent.forEach { e -> TxnRow(e, day) { vm.tagFor = e } }
        }

        if (rules.length() > 0) {
            Spacer(Modifier.height(12.dp))
            Text("Your auto-tag rules (${rules.length()})", style = MaterialTheme.typography.labelLarge, color = cs.primary)
            rules.keys().asSequence().toList().forEach { k ->
                val r = rules.optJSONObject(k)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("$k → ${r?.optString("category")}" + (r?.optString("label")?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    IconButton(onClick = { Bank.removeRule(vm, k); vm.dataTick++ }) { Icon(Icons.Default.Close, "Remove rule", tint = cs.onSurfaceVariant) }
                }
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
            }
        }
        Text("Pocket can't read SMS directly: Play Protect blocks that permission for apps installed outside the Play Store. MacroDroid (from the Play Store) passes bank messages to Pocket instead.",
            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp))
        Spacer(Modifier.height(28.dp))
    }

    if (pasting) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pasting = false },
            title = { Text("Paste bank messages") },
            text = {
                Column {
                    Text("In your Messages app, copy one or more bank SMS and paste them here. Paste several at once with a blank line between them.",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    OutlinedTextField(value = text, onValueChange = { text = it }, minLines = 6, maxLines = 12, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
            },
            confirmButton = { TextButton(onClick = { pasting = false; vm.importSmsText(text) }, enabled = text.isNotBlank()) { Text("Add") } },
            dismissButton = { TextButton(onClick = { pasting = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun TxnRow(e: JSONObject, day: SimpleDateFormat, onTag: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onTag, shape = RoundedCornerShape(14.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(e.optString("merchant"), style = MaterialTheme.typography.bodyLarge)
                Text("${if (e.optBoolean("tagged")) e.optString("category") else "🏷 Tap to tag"} · ${day.format(Date(e.optLong("date")))}" +
                    (e.optString("payee").takeIf { it.contains("@") }?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall, color = if (e.optBoolean("tagged")) cs.onSurfaceVariant else cs.primary)
            }
            Text(Data.money(e.optDouble("amount")), fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Tag a transaction; by default the choice is remembered for the same UPI ID or shop. */
@Composable
fun TagDialog(vm: MainActivity, e: JSONObject) {
    val cs = MaterialTheme.colorScheme
    var cat by remember(e) { mutableStateOf(e.optString("category").takeIf { e.optBoolean("tagged") } ?: "Food") }
    var label by remember(e) { mutableStateOf(e.optString("merchant")) }
    val canRemember = e.optString("key").isNotBlank()
    var remember by remember(e) { mutableStateOf(canRemember) }
    val payee = e.optString("payee").ifBlank { e.optString("merchant") }
    val similar = remember(e) { Data.expenses(vm).count { it.optString("key") == e.optString("key") && e.optString("key").isNotBlank() } }
    AlertDialog(
        onDismissRequest = { vm.tagFor = null },
        title = { Text("Tag ${Data.money(e.optDouble("amount"))}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(payee, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Name (e.g. Irani Cafe)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                    Data.CATEGORIES.forEach { c -> FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(c) }) }
                }
                if (canRemember) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = remember, onCheckedChange = { remember = it })
                    Text("Always tag $payee like this" + if (similar > 1) " ($similar transactions)" else "", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.tagTransaction(e, cat, label, remember) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { vm.tagFor = null }) { Text("Cancel") } }
    )
}


/** Setup and status for automatic bank SMS through MacroDroid. */
@Composable
private fun AutoSmsCard(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    val code = remember(tick) { SmsBridge.code(vm) }
    val last = remember(tick) { SmsBridge.lastAt(vm) }
    val count = remember(tick) { SmsBridge.count(vm) }
    val rejected = remember(tick) { SmsBridge.rejected(vm) }
    var notify by remember(tick) { mutableStateOf(SmsBridge.notifyOn(vm)) }
    var open by remember { mutableStateOf(last == 0L) }
    Surface(shape = RoundedCornerShape(20.dp), color = cs.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("⚡ Automatic bank SMS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer)
                    Text(
                        if (last > 0) "✅ Working · $count message(s) logged · last " + SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH).format(Date(last))
                        else "Not set up yet · uses the free MacroDroid app",
                        style = MaterialTheme.typography.labelMedium, color = cs.onPrimaryContainer
                    )
                    if (rejected > 0 && last == 0L) Text("⚠ $rejected message(s) arrived with the wrong pairing code", style = MaterialTheme.typography.labelSmall, color = cs.error)
                }
                TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "Set up") }
            }
            if (open) {
                Spacer(Modifier.height(8.dp))
                Text("Your private pairing code", style = MaterialTheme.typography.labelLarge, color = cs.onPrimaryContainer)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(code, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.copy(code) }) { Text("Copy") }
                }
                val steps = listOf(
                    "Install MacroDroid from the Play Store (free) and open it.",
                    "Tap Add Macro. Under Triggers tap ＋ → Call/SMS → SMS Received → Any Number → Any Content → OK. Allow SMS access when asked.",
                    "Under Actions tap ＋ → Applications → Send Intent.",
                    "Set Target to Broadcast. Action: ${SmsBridge.ACTION}",
                    "Package: ${vm.packageName}    Class: ${SmsBridge.RECEIVER}",
                    "Add extra 1 · Name: text · Value: tap the … (magic text) button → SMS Message.",
                    "Add extra 2 · Name: token · Value: $code",
                    "Tap OK, name the macro “Pocket bank SMS”, and save it (✓).",
                    "In MacroDroid's settings, turn off battery optimisation for MacroDroid so it keeps working in the background.",
                    "Done! The next bank SMS appears here within seconds. Messages that aren't bank transactions are ignored."
                )
                steps.forEachIndexed { i, st ->
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Text("${i + 1}.", fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer, modifier = Modifier.padding(end = 8.dp))
                        Text(st, style = MaterialTheme.typography.bodyMedium, color = cs.onPrimaryContainer)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    OutlinedButton(onClick = { vm.copy("Action: ${SmsBridge.ACTION}\nPackage: ${vm.packageName}\nClass: ${SmsBridge.RECEIVER}\nExtra text = SMS message\nExtra token = $code") }, shape = RoundedCornerShape(14.dp)) { Text("Copy all settings") }
                    OutlinedButton(onClick = { vm.openUrl("https://play.google.com/store/apps/details?id=com.arlosoft.macrodroid") }, shape = RoundedCornerShape(14.dp)) { Text("Get MacroDroid") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Checkbox(checked = notify, onCheckedChange = { notify = it; SmsBridge.setNotify(vm, it) })
                    Text("Show a notification for each logged payment", style = MaterialTheme.typography.bodyMedium, color = cs.onPrimaryContainer)
                }
                Text("Privacy: messages are read on your phone only and never sent to the AI. Only messages with your pairing code are accepted.",
                    style = MaterialTheme.typography.labelSmall, color = cs.onPrimaryContainer)
                TextButton(onClick = { SmsBridge.newCode(vm); vm.dataTick++; vm.toast("New code made. Update it in your MacroDroid macro.") }) { Text("Make a new pairing code") }
            }
        }
    }
}
