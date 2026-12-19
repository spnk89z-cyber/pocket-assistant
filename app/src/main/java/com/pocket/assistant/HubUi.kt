@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.pocket.assistant

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------- Hub

@Composable
fun HubSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tiles = listOf(
        Triple("📋", "Lists") { vm.showHub = false; vm.showLists = true },
        Triple("💸", "Expenses") { vm.showHub = false; vm.showExpenses = true },
        Triple("🗒", "Notes") { vm.showHub = false; vm.showNotes = true },
        Triple("📅", "Calendar") { vm.showHub = false; vm.showToday = true },
        Triple("🌐", "Translator") { vm.showHub = false; vm.translatorOpen = true },
        Triple("📚", "Study") { vm.studyFromPhoto() },
        Triple("💪", "Habits") { vm.showHub = false; vm.showHabits = true },
        Triple("🏦", "Bank & UPI") { vm.showHub = false; vm.showBank = true },
        Triple("💳", "Bills") { vm.showHub = false; vm.showBills = true },
        Triple("🤝", "Lent & splits") { vm.showHub = false; vm.showPeople = true },
        Triple("🎯", "Goals") { vm.showHub = false; vm.showGoals = true },
        Triple("💊", "Medicines") { vm.showHub = false; vm.showMeds = true },
        Triple("🧮", "Calculators") { vm.showHub = false; vm.showCalc = true },
        Triple("📷", "Scan document") { vm.showHub = false; vm.startScan() },
        Triple("🔐", "Vault") { vm.openVault() },
        Triple("🎙", "Recorder") { vm.showHub = false; vm.showRecorder = true },
        Triple("🚗", "Driving") { vm.showHub = false; vm.startDriving() },
        Triple("🕘", "Chats") { vm.showHub = false; vm.showChats = true },
        Triple("💾", "Backup") { vm.showHub = false; vm.showBackup = true },
        Triple("🧠", "Memory") { vm.showHub = false; vm.loadMemory(); vm.showMemory = true },
        Triple("⚙", "Settings") { vm.showHub = false; vm.showSettings = true }
    )
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        Text("Hub", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Everything ${vm.assistantName} can manage for you", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        tiles.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (emoji, label, action) ->
                    Surface(onClick = action, shape = RoundedCornerShape(22.dp), color = cs.surfaceContainerHigh, modifier = Modifier.weight(1f).height(96.dp)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text(emoji, fontSize = 28.sp)
                            Spacer(Modifier.height(6.dp))
                            Text(label, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
fun SheetTitle(title: String, subtitle: String) {
    Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(12.dp))
}

// ---------------------------------------------------------------- Lists

@Composable
fun ListsSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    val names = remember(tick) { Data.listNames(vm) }
    var current by remember { mutableStateOf("To-do") }
    var newItem by remember { mutableStateOf("") }
    var newList by remember { mutableStateOf(false) }
    val items = remember(tick, current) { Data.todos(vm).filter { it.optString("list") == current }.sortedBy { it.optBoolean("done") } }
    val due = SimpleDateFormat("EEE d MMM, h:mm a", Locale.ENGLISH)
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("📋 Lists", "Or just say: “add milk and eggs to shopping”")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            names.forEach { n -> FilterChip(selected = n == current, onClick = { current = n }, label = { Text(n) }) }
            FilterChip(selected = false, onClick = { newList = true }, label = { Text("＋ New list") })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = newItem, onValueChange = { newItem = it }, placeholder = { Text("Add to $current…") },
                singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp))
            Spacer(Modifier.width(8.dp))
            Button(onClick = { vm.addTodo(current, newItem); newItem = "" }, shape = RoundedCornerShape(16.dp)) { Text("Add") }
        }
        Spacer(Modifier.height(8.dp))
        if (items.isEmpty()) Text("Nothing here yet.", color = cs.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
        items.forEach { t ->
            val done = t.optBoolean("done")
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Checkbox(checked = done, onCheckedChange = { vm.toggleTodo(t.optLong("id"), it) })
                Column(Modifier.weight(1f)) {
                    Text(t.optString("text"), style = MaterialTheme.typography.bodyLarge,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) cs.onSurfaceVariant else cs.onSurface)
                    if (t.optLong("due") > 0) Text("Due " + due.format(Date(t.optLong("due"))), style = MaterialTheme.typography.labelSmall, color = cs.primary)
                }
                IconButton(onClick = { vm.removeTodo(t.optLong("id")) }) { Icon(Icons.Default.Close, "Remove", tint = cs.onSurfaceVariant) }
            }
        }
        if (items.any { it.optBoolean("done") }) TextButton(onClick = { vm.clearDone(current) }) { Text("Clear ticked items") }
        Spacer(Modifier.height(28.dp))
    }
    if (newList) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newList = false },
            title = { Text("New list") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, placeholder = { Text("e.g. Packing, Gifts") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { if (name.isNotBlank()) current = Data.normaliseList(name); newList = false }) { Text("Create") } },
            dismissButton = { TextButton(onClick = { newList = false }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------- Expenses

@Composable
fun ExpensesSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    var offset by remember { mutableIntStateOf(0) }
    val (year, month) = remember(offset) {
        val c = Calendar.getInstance().apply { add(Calendar.MONTH, offset) }
        c.get(Calendar.YEAR) to c.get(Calendar.MONTH)
    }
    val items = remember(tick, year, month) { Data.monthExpenses(vm, year, month) }
    val total = items.sumOf { it.optDouble("amount") }
    val budget = remember(tick) { Data.budget(vm) }
    val cats = Data.byCategory(items)
    val label = SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(Date(Data.monthRange(year, month).first))
    var adding by remember { mutableStateOf(false) }
    var budgetDialog by remember { mutableStateOf(false) }
    val day = SimpleDateFormat("d MMM", Locale.ENGLISH)

    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("💸 Expenses", "Say “spent 250 on Swiggy”, or scan a bill")
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { offset-- }) { Text("‹") }
            Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            TextButton(onClick = { if (offset < 0) offset++ }, enabled = offset < 0) { Text("›") }
        }
        Surface(shape = RoundedCornerShape(24.dp), color = cs.primaryContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp)) {
                Text("Spent", style = MaterialTheme.typography.labelLarge, color = cs.onPrimaryContainer)
                Text(Data.money(total), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer)
                if (budget > 0) {
                    val frac = (total / budget).toFloat().coerceIn(0f, 1f)
                    val anim by animateFloatAsState(frac, tween(700), label = "budget")
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(progress = { anim }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)),
                        color = if (total > budget) cs.error else cs.primary, trackColor = cs.surface.copy(alpha = 0.5f))
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (total > budget) "Over budget by ${Data.money(total - budget)}" else "${Data.money(budget - total)} left of ${Data.money(budget)}",
                        style = MaterialTheme.typography.labelMedium, color = cs.onPrimaryContainer
                    )
                }
            }
        }
        val inc = remember(tick, year, month) { Money.monthIncome(vm, year, month) }
        var addingIncome by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("💰 Income ${Data.money(inc)}", style = MaterialTheme.typography.bodyLarge)
                if (inc > 0) Text((if (inc >= total) "Saved " else "Overspent ") + Data.money(kotlin.math.abs(inc - total)) + " this month",
                    style = MaterialTheme.typography.labelMedium, color = if (inc >= total) cs.primary else cs.error)
            }
            TextButton(onClick = { addingIncome = true }) { Text("＋ Income") }
        }
        if (addingIncome) {
            var amt by remember { mutableStateOf("") }
            var src by remember { mutableStateOf("Salary") }
            AlertDialog(
                onDismissRequest = { addingIncome = false },
                title = { Text("Add income") },
                text = {
                    Column {
                        OutlinedTextField(value = amt, onValueChange = { amt = it.filter { ch -> ch.isDigit() || ch == '.' } }, label = { Text("Amount (₹)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        OutlinedTextField(value = src, onValueChange = { src = it }, label = { Text("Source") }, singleLine = true)
                    }
                },
                confirmButton = { TextButton(onClick = { amt.toDoubleOrNull()?.let { Money.addIncome(vm, it, src, System.currentTimeMillis()); vm.dataTick++ }; addingIncome = false }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { addingIncome = false }) { Text("Cancel") } }
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.scanBill() }, shape = RoundedCornerShape(16.dp)) { Text("📷 Scan bill") }
            OutlinedButton(onClick = { adding = true }, shape = RoundedCornerShape(16.dp)) { Text("＋ Add") }
            OutlinedButton(onClick = { budgetDialog = true }, shape = RoundedCornerShape(16.dp)) { Text("🎯 Budget") }
        }
        if (cats.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text("By category", style = MaterialTheme.typography.labelLarge, color = cs.primary)
            val max = cats.first().second
            cats.forEach { (c, v) ->
                Column(Modifier.padding(vertical = 4.dp)) {
                    Row { Text(c, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(Data.money(v), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)).background(cs.surfaceContainerHigh)) {
                        Box(Modifier.fillMaxWidth((v / max).toFloat().coerceIn(0.03f, 1f)).height(8.dp).clip(RoundedCornerShape(8.dp))
                            .background(Brush.horizontalGradient(listOf(cs.primary, cs.tertiary))))
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("Transactions", style = MaterialTheme.typography.labelLarge, color = cs.primary)
        if (items.isEmpty()) Text("No expenses this month.", color = cs.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
        items.forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { vm.tagFor = e }.padding(vertical = 2.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(e.optString("merchant"), style = MaterialTheme.typography.bodyLarge)
                    Text((if (e.optString("key").isNotBlank() && !e.optBoolean("tagged")) "🏷 Tap to tag" else e.optString("category")) + " · ${day.format(Date(e.optLong("date")))}",
                        style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
                Text(Data.money(e.optDouble("amount")), fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { vm.removeExpense(e.optLong("id")) }) { Icon(Icons.Default.Delete, "Delete", tint = cs.onSurfaceVariant) }
            }
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
        }
        Spacer(Modifier.height(28.dp))
    }

    if (adding) {
        var amount by remember { mutableStateOf("") }
        var merchant by remember { mutableStateOf("") }
        var cat by remember { mutableStateOf("Food") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add expense") },
            text = {
                Column {
                    OutlinedTextField(value = amount, onValueChange = { amount = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("Amount (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = merchant, onValueChange = { merchant = it }, label = { Text("Where / what") }, singleLine = true)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Data.CATEGORIES.forEach { c -> FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(c) }) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.addExpense(amount.toDoubleOrNull() ?: 0.0, merchant, cat); adding = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } }
        )
    }
    if (budgetDialog) {
        var b by remember { mutableStateOf(if (budget > 0) budget.toLong().toString() else "") }
        AlertDialog(
            onDismissRequest = { budgetDialog = false },
            title = { Text("Monthly budget") },
            text = {
                OutlinedTextField(value = b, onValueChange = { b = it.filter { ch -> ch.isDigit() } }, label = { Text("Amount (₹), empty = no budget") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            },
            confirmButton = { TextButton(onClick = { vm.setBudget(b.toDoubleOrNull() ?: 0.0); budgetDialog = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { budgetDialog = false }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------- Notes

@Composable
fun NotesSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    var query by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    val notes = remember(tick, query) { if (query.isBlank()) Data.notes(vm) else Data.searchNotes(vm, query) }
    val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("🗒 Notes", "Ask “where did I park?” and I'll search these for you")
        OutlinedTextField(value = draft, onValueChange = { draft = it }, placeholder = { Text("Write a note…") }, minLines = 2,
            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Row {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { vm.addNote(draft); draft = "" }, enabled = draft.isNotBlank()) { Text("Save note") }
        }
        OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text("🔎 Search notes") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Spacer(Modifier.height(10.dp))
        if (notes.isEmpty()) Text(if (query.isBlank()) "No notes yet." else "No matching notes.", color = cs.onSurfaceVariant)
        notes.forEach { n ->
            Surface(shape = RoundedCornerShape(18.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(n.optString("text"), style = MaterialTheme.typography.bodyLarge)
                        Text(fmt.format(Date(n.optLong("created"))), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                    IconButton(onClick = { vm.copy(n.optString("text")) }) { Text("📋") }
                    IconButton(onClick = { vm.removeNote(n.optLong("id")) }) { Icon(Icons.Default.Delete, "Delete", tint = cs.onSurfaceVariant) }
                }
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}

// ---------------------------------------------------------------- Calendar

@Composable
fun TodaySheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    val can = remember(tick) { Cal.canRead(vm) }
    val events = remember(tick) { val (s, e) = Cal.dayRange(0, 7); Cal.events(vm, s, e) }
    val dayFmt = SimpleDateFormat("EEEE, d MMM", Locale.ENGLISH)
    val t = SimpleDateFormat("h:mm a", Locale.ENGLISH)
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("📅 Next 7 days", "Say “am I free Friday evening?” or “move my 5 pm to tomorrow”")
        val bdays = remember(tick) { Birthdays.upcoming(vm, 30) }
        if (bdays.isNotEmpty()) {
            Text("🎂 Birthdays and anniversaries", style = MaterialTheme.typography.labelLarge, color = cs.primary, modifier = Modifier.padding(bottom = 4.dp))
            bdays.take(8).forEach { b ->
                Surface(shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text((if (b.kind == "birthday") "🎂 " else "💍 ") + b.name, style = MaterialTheme.typography.bodyLarge)
                            Text(when (b.daysAway) { 0 -> "Today"; 1 -> "Tomorrow"; else -> "In ${b.daysAway} days" } +
                                (b.year?.takeIf { b.kind == "birthday" && it in 1900..b.nextYear }?.let { " · turns ${b.nextYear - it}" } ?: ""),
                                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        }
                        TextButton(onClick = {
                            vm.showToday = false
                            val q = "Write a warm, short ${b.kind} wish for ${b.name} that I can send on WhatsApp."
                            vm.send("Write a ${b.kind} wish for ${b.name}", q)
                        }) { Text("Wish") }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (!can) {
            Text("Allow calendar access so I can read and add events.", color = cs.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.requestBasicPermissions() }, shape = RoundedCornerShape(16.dp)) { Text("Allow calendar") }
        } else if (events.isEmpty()) {
            Text("Nothing scheduled. Enjoy the free time ✨", color = cs.onSurfaceVariant)
        } else {
            events.groupBy { dayFmt.format(Date(it.start)) }.forEach { (d, list) ->
                Text(d, style = MaterialTheme.typography.labelLarge, color = cs.primary, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                list.forEach { e ->
                    Surface(
                        onClick = { vm.openUrl("content://com.android.calendar/events/${e.id}") },
                        shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(4.dp)).background(Brush.verticalGradient(listOf(cs.primary, cs.tertiary))))
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(e.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (e.allDay) "All day" else "${t.format(Date(e.start))} – ${t.format(Date(e.end))}" +
                                    if (e.location.isNotBlank()) " · ${e.location}" else "",
                                    style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}

// ---------------------------------------------------------------- Chat history

@Composable
fun ChatsSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    var q by remember { mutableStateOf("") }
    val chats = remember(tick, q) {
        Data.chats(vm).filter { c -> q.isBlank() || c.optString("title").contains(q, true) || c.optJSONArray("msgs")?.toString()?.contains(q, true) == true }
    }
    val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("🕘 Chats", "Your earlier conversations")
        Button(onClick = { vm.clearChat(); vm.showChats = false }, shape = RoundedCornerShape(16.dp)) { Text("＋ New chat") }
        OutlinedTextField(value = q, onValueChange = { q = it }, placeholder = { Text("🔎 Search chats") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(16.dp))
        Spacer(Modifier.height(8.dp))
        if (chats.isEmpty()) Text("No earlier chats yet.", color = cs.onSurfaceVariant)
        chats.forEach { c ->
            Surface(onClick = { vm.openChat(c) }, shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                        Text((if (c.optBoolean("pinned")) "📌 " else "") + c.optString("title"), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(fmt.format(Date(c.optLong("updated"))), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                    TextButton(onClick = { Data.togglePin(vm, c.optLong("id")); vm.dataTick++ }) { Text(if (c.optBoolean("pinned")) "Unpin" else "Pin") }
                    IconButton(onClick = { vm.deleteChat(c.optLong("id")) }) { Icon(Icons.Default.Delete, "Delete", tint = cs.onSurfaceVariant) }
                }
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}

// ---------------------------------------------------------------- Study: flashcards and quiz

@Composable
fun QuizOverlay(vm: MainActivity, data: JSONObject) {
    val cs = MaterialTheme.colorScheme
    val cards = remember(data) {
        val a = data.optJSONArray("cards")
        (0 until (a?.length() ?: 0)).mapNotNull { a?.optJSONObject(it) }
    }
    var quizMode by remember(data) { mutableStateOf(data.optString("mode") == "quiz" && cards.all { (it.optJSONArray("options")?.length() ?: 0) >= 2 }) }
    var index by remember(data) { mutableIntStateOf(0) }
    var flipped by remember(data) { mutableStateOf(false) }
    var chosen by remember(data) { mutableStateOf<String?>(null) }
    var score by remember(data) { mutableIntStateOf(0) }
    val finished = index >= cards.size
    val rot by animateFloatAsState(if (flipped) 180f else 0f, tween(400), label = "flip")
    val noRipple = remember { MutableInteractionSource() }

    Box(Modifier.fillMaxSize().background(cs.background).clickable(interactionSource = noRipple, indication = null) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("📚 " + data.optString("title", "Study"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(if (finished) "Done!" else "Card ${index + 1} of ${cards.size}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                }
                IconButton(onClick = { vm.quiz = null }) { Icon(Icons.Default.Close, "Close") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                FilterChip(selected = !quizMode, onClick = { quizMode = false; flipped = false; chosen = null }, label = { Text("Flashcards") })
                if (cards.all { (it.optJSONArray("options")?.length() ?: 0) >= 2 })
                    FilterChip(selected = quizMode, onClick = { quizMode = true; flipped = false; chosen = null; index = 0; score = 0 }, label = { Text("Quiz") })
            }
            LinearProgressIndicator(progress = { if (cards.isEmpty()) 1f else index.toFloat() / cards.size }, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)))
            Spacer(Modifier.height(20.dp))
            if (finished) {
                Spacer(Modifier.weight(1f))
                Text(if (quizMode) "You scored $score / ${cards.size} 🎉" else "All cards reviewed 🎉", style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(20.dp))
                Button(onClick = { index = 0; score = 0; flipped = false; chosen = null }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Start again") }
                Spacer(Modifier.weight(1f))
            } else {
                val card = cards[index]
                if (!quizMode) {
                    Box(
                        Modifier.fillMaxWidth().weight(1f)
                            .graphicsLayer { rotationY = rot; cameraDistance = 12 * density }
                            .clip(RoundedCornerShape(28.dp))
                            .background(Brush.linearGradient(if (rot < 90f) listOf(cs.primary, cs.tertiary) else listOf(cs.tertiaryContainer, cs.primaryContainer)))
                            .clickable { flipped = !flipped },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (rot < 90f) card.optString("q") else card.optString("a"),
                            style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
                            color = if (rot < 90f) cs.onPrimary else cs.onTertiaryContainer,
                            modifier = Modifier.padding(24.dp).graphicsLayer { rotationY = if (rot < 90f) 0f else 180f }
                        )
                    }
                    Text("Tap the card to flip", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { if (index > 0) { index--; flipped = false } }, enabled = index > 0, modifier = Modifier.weight(1f)) { Text("Previous") }
                        Button(onClick = { index++; flipped = false }, modifier = Modifier.weight(1f)) { Text("Next") }
                    }
                } else {
                    Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                        Text(card.optString("q"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(20.dp))
                    }
                    Spacer(Modifier.height(14.dp))
                    val options = card.optJSONArray("options")
                    val answer = card.optString("a")
                    for (k in 0 until (options?.length() ?: 0)) {
                        val opt = options!!.optString(k)
                        val correct = opt.trim().equals(answer.trim(), true) || answer.contains(opt.trim(), true) && opt.length > 3
                        val bg = when {
                            chosen == null -> cs.surfaceContainerHigh
                            correct -> Color(0xFF2E7D32).copy(alpha = 0.25f)
                            chosen == opt -> cs.errorContainer
                            else -> cs.surfaceContainerHigh
                        }
                        Surface(
                            onClick = { if (chosen == null) { chosen = opt; if (correct) score++ } },
                            shape = RoundedCornerShape(18.dp), color = bg,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) { Text(opt, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(16.dp)) }
                    }
                    if (chosen != null) {
                        Spacer(Modifier.height(8.dp))
                        Text("Answer: $answer", style = MaterialTheme.typography.bodyMedium, color = cs.primary)
                    }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = { index++; chosen = null }, enabled = chosen != null, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Next") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Live translator

@Composable
fun TranslatorOverlay(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    var pickFor by remember { mutableStateOf<Int?>(null) }
    val noRipple = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize().background(cs.background).clickable(interactionSource = noRipple, indication = null) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🌐 Live translator", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.closeTranslator() }) { Icon(Icons.Default.Close, "Close") }
            }
            Text("Tap your side's mic and speak. I'll translate out loud.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                vm.trLines.forEach { l ->
                    val mine = l.side == 0
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = if (mine) Alignment.Start else Alignment.End) {
                        Text(l.original, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        Surface(shape = RoundedCornerShape(20.dp), color = if (mine) cs.primaryContainer else cs.tertiaryContainer) {
                            Text(l.translated, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(14.dp),
                                color = if (mine) cs.onPrimaryContainer else cs.onTertiaryContainer)
                        }
                    }
                }
                if (vm.trBusy) Text("Translating…", color = cs.primary, modifier = Modifier.padding(8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TrSide(vm, 0, Modifier.weight(1f)) { pickFor = 0 }
                IconButton(onClick = { vm.swapLanguages() }) { Text("⇄", fontSize = 22.sp) }
                TrSide(vm, 1, Modifier.weight(1f)) { pickFor = 1 }
            }
        }
    }
    pickFor?.let { side ->
        AlertDialog(
            onDismissRequest = { pickFor = null },
            title = { Text(if (side == 0) "Your language" else "Their language") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MainActivity.LANGUAGES.forEach { (code, name) ->
                        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().clickable {
                            if (side == 0) vm.trFrom = code else vm.trTo = code; pickFor = null
                        }.padding(vertical = 10.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickFor = null }) { Text("Close") } }
        )
    }
}

@Composable
private fun TrSide(vm: MainActivity, side: Int, modifier: Modifier, onPick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val code = if (side == 0) vm.trFrom else vm.trTo
    val active = vm.trListening == side
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        TextButton(onClick = onPick) { Text(MainActivity.langName(code) + " ▾", fontWeight = FontWeight.SemiBold) }
        Box(
            Modifier.size(76.dp).clip(CircleShape)
                .background(if (active) Brush.linearGradient(listOf(cs.error, cs.tertiary)) else Brush.linearGradient(listOf(cs.primary, cs.tertiary)))
                .clickable { vm.trSpeak(side) },
            contentAlignment = Alignment.Center
        ) { Text(if (active) "■" else "🎤", fontSize = 28.sp, color = cs.onPrimary) }
        Text(if (side == 0) "You" else "Them", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

// ---------------------------------------------------------------- Lock screen

@Composable
fun LockScreen(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(cs.background), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Orb(110.dp, active = false)
            Spacer(Modifier.height(24.dp))
            Text("${vm.assistantName} is locked", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Use your fingerprint or screen lock to continue", color = cs.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
            Button(onClick = { vm.unlock() }, shape = RoundedCornerShape(16.dp)) { Text("🔓 Unlock") }
        }
    }
}
