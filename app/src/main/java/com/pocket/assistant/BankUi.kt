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
        Text("Why not read SMS automatically? Play Protect blocks SMS access for apps installed outside the Play Store, and your work profile can't turn that off.",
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
