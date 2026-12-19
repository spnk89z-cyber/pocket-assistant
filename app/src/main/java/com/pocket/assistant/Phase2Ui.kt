@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.pocket.assistant

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val dayFmt = SimpleDateFormat("EEE d MMM", Locale.ENGLISH)
private fun num(s: String) = s.filter { it.isDigit() || it == '.' }

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Box(Modifier.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)) { content() }
    }
}

@Composable
private fun Hint(text: String) { Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
private fun Progress(frac: Float) {
    val cs = MaterialTheme.colorScheme
    val anim by animateFloatAsState(frac.coerceIn(0f, 1f), tween(700), label = "progress")
    LinearProgressIndicator(progress = { anim }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)), color = cs.primary, trackColor = cs.surface)
}

// ---------------------------------------------------------------- Bills & subscriptions

@Composable
fun BillsSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    val bills = remember(tick) { Money.bills(vm) }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("💳 Bills & subscriptions", "Say “Netflix 649 every month on the 28th”")
        Surface(shape = RoundedCornerShape(22.dp), color = cs.primaryContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Every month", style = MaterialTheme.typography.labelLarge, color = cs.onPrimaryContainer)
                Text(Data.money(bills.sumOf { Money.monthlyCost(it) }), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer)
                Text("${bills.size} recurring payment(s) · about ${Data.money(bills.sumOf { Money.monthlyCost(it) } * 12)} a year", style = MaterialTheme.typography.labelMedium, color = cs.onPrimaryContainer)
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { adding = true }, shape = RoundedCornerShape(16.dp)) { Text("＋ Add bill or subscription") }
        bills.forEach { b ->
            val days = ((b.optLong("next") - System.currentTimeMillis()) / 86_400_000L).toInt()
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(b.optString("name"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        Text("${Data.money(b.optDouble("amount"))} · ${b.optString("cycle")} · " + when { days < 0 -> "overdue"; days == 0 -> "due today"; days == 1 -> "due tomorrow"; else -> "due ${dayFmt.format(Date(b.optLong("next")))}" },
                            style = MaterialTheme.typography.labelMedium, color = if (days <= 1) cs.error else cs.onSurfaceVariant)
                    }
                    TextButton(onClick = { Money.payBill(vm, b.optLong("id").toString()); vm.dataTick++; vm.toast("Paid and logged ✅") }) { Text("Paid") }
                    IconButton(onClick = { Money.removeBill(vm, b.optLong("id")); vm.dataTick++ }) { Icon(Icons.Default.Delete, "Delete", tint = cs.onSurfaceVariant) }
                }
            }
        }
        if (bills.isEmpty()) Hint("Track rent, EMIs, SIPs, insurance and subscriptions. I'll remind you 2 days before each one.")
        Spacer(Modifier.height(28.dp))
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var amount by remember { mutableStateOf("") }
        var cycle by remember { mutableStateOf("monthly") }
        var dayOfMonth by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("New recurring payment") },
            text = {
                Column {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name (e.g. Netflix, Rent)") }, singleLine = true)
                    OutlinedTextField(value = amount, onValueChange = { amount = num(it) }, label = { Text("Amount (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(value = dayOfMonth, onValueChange = { dayOfMonth = it.filter { c -> c.isDigit() }.take(2) }, label = { Text("Next due: day of month") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Money.CYCLES.forEach { c -> FilterChip(selected = cycle == c, onClick = { cycle = c }, label = { Text(c) }) } }
                }
            },
            confirmButton = { TextButton(onClick = {
                val d = dayOfMonth.toIntOrNull()?.coerceIn(1, 28) ?: Calendar.getInstance().get(Calendar.DAY_OF_MONTH)
                val c = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, d); set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0) }
                if (c.timeInMillis < System.currentTimeMillis()) c.add(Calendar.MONTH, 1)
                if (name.isNotBlank() && (amount.toDoubleOrNull() ?: 0.0) > 0) { Money.addBill(vm, name, amount.toDouble(), cycle, c.timeInMillis, "Bills"); vm.dataTick++ }
                adding = false
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------- Lent, borrowed and splits

@Composable
fun PeopleSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    val balances = remember(tick) { Money.balances(vm) }
    val items = remember(tick) { Money.ious(vm) }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("🤝 Lent, borrowed & splits", "Say “split 2400 dinner with Rahul and Amit” or “lent Priya 500”")
        val owedToMe = balances.filter { it.second > 0 }.sumOf { it.second }
        val iOwe = -balances.filter { it.second < 0 }.sumOf { it.second }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(shape = RoundedCornerShape(20.dp), color = Color(0xFF2E7D32).copy(alpha = 0.15f), modifier = Modifier.weight(1f)) {
                Column(Modifier.padding(14.dp)) { Hint("You'll get"); Text(Data.money(owedToMe), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            }
            Surface(shape = RoundedCornerShape(20.dp), color = cs.errorContainer, modifier = Modifier.weight(1f)) {
                Column(Modifier.padding(14.dp)) { Hint("You owe"); Text(Data.money(iOwe), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { adding = true }, shape = RoundedCornerShape(16.dp)) { Text("＋ Add") }
        if (balances.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Balances", style = MaterialTheme.typography.labelLarge, color = cs.primary)
            balances.forEach { (person, amt) ->
                Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(person, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(if (amt > 0) "owes you ${Data.money(amt)}" else "you owe ${Data.money(-amt)}", style = MaterialTheme.typography.labelMedium,
                                color = if (amt > 0) Color(0xFF2E7D32) else cs.error)
                        }
                        if (amt > 0) TextButton(onClick = {
                            vm.showPeople = false
                            vm.send("Remind $person to pay me back", "Draft a friendly WhatsApp reminder to $person about the ${Data.money(amt)} they owe me, and open WhatsApp with it (contact: $person).")
                        }) { Text("Remind") }
                        TextButton(onClick = { Money.settle(vm, person); vm.dataTick++ }) { Text("Settle") }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("History", style = MaterialTheme.typography.labelLarge, color = cs.primary)
        if (items.isEmpty()) Hint("Nothing yet.")
        items.take(40).forEach { i ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Column(Modifier.weight(1f)) {
                    Text((if (i.optString("direction") == "lent") "→ ${i.optString("person")}" else "← ${i.optString("person")}") + if (i.optString("note").isNotBlank()) " · ${i.optString("note")}" else "",
                        style = MaterialTheme.typography.bodyMedium, color = if (i.optBoolean("settled")) cs.onSurfaceVariant else cs.onSurface)
                    Hint(dayFmt.format(Date(i.optLong("date"))) + if (i.optBoolean("settled")) " · settled" else "")
                }
                Text(Data.money(i.optDouble("amount")), fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { Money.removeIou(vm, i.optLong("id")); vm.dataTick++ }) { Icon(Icons.Default.Delete, "Delete", tint = cs.onSurfaceVariant) }
            }
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
        }
        Spacer(Modifier.height(28.dp))
    }
    if (adding) {
        var person by remember { mutableStateOf("") }
        var amount by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }
        var dir by remember { mutableStateOf("lent") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Lent or borrowed") },
            text = {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = dir == "lent", onClick = { dir = "lent" }, label = { Text("I lent") })
                        FilterChip(selected = dir == "borrowed", onClick = { dir = "borrowed" }, label = { Text("I borrowed") })
                    }
                    OutlinedTextField(value = person, onValueChange = { person = it }, label = { Text("Person") }, singleLine = true)
                    OutlinedTextField(value = amount, onValueChange = { amount = num(it) }, label = { Text("Amount (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("What for (optional)") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = {
                if (person.isNotBlank() && (amount.toDoubleOrNull() ?: 0.0) > 0) { Money.addIou(vm, person, amount.toDouble(), dir, note); vm.dataTick++ }
                adding = false
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------- Savings goals

@Composable
fun GoalsSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    val goals = remember(tick) { Money.goals(vm) }
    var adding by remember { mutableStateOf(false) }
    var addTo by remember { mutableStateOf<JSONObject?>(null) }
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("🎯 Savings goals", "Say “save 30,000 for Goa by March” or “add 2000 to Goa”")
        Button(onClick = { adding = true }, shape = RoundedCornerShape(16.dp)) { Text("＋ New goal") }
        goals.forEach { g ->
            val saved = g.optDouble("saved"); val target = g.optDouble("target").coerceAtLeast(1.0)
            val dl = g.optLong("deadline")
            val months = if (dl > 0) ((dl - System.currentTimeMillis()) / (30L * 86_400_000L)).toInt().coerceAtLeast(1) else 0
            Card {
                Column(Modifier.padding(end = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(g.optString("name"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { Money.removeGoal(vm, g.optLong("id")); vm.dataTick++ }) { Icon(Icons.Default.Delete, "Delete", tint = cs.onSurfaceVariant) }
                    }
                    Text("${Data.money(saved)} of ${Data.money(target)} · ${(100 * saved / target).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(6.dp))
                    Progress((saved / target).toFloat())
                    if (months > 0 && saved < target) Hint("Save about ${Data.money((target - saved) / months)} a month to reach it by ${dayFmt.format(Date(dl))}")
                    if (saved >= target) Text("🎉 Goal reached!", color = cs.primary, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { addTo = g }) { Text("＋ Add money") }
                }
            }
        }
        if (goals.isEmpty()) Hint("A trip, a phone, an emergency fund… set a target and watch it fill up.")
        Spacer(Modifier.height(28.dp))
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var target by remember { mutableStateOf("") }
        var months by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("New savings goal") },
            text = {
                Column {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Goal (e.g. Goa trip)") }, singleLine = true)
                    OutlinedTextField(value = target, onValueChange = { target = num(it) }, label = { Text("Target (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(value = months, onValueChange = { months = it.filter { c -> c.isDigit() } }, label = { Text("In how many months? (optional)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
            },
            confirmButton = { TextButton(onClick = {
                val dl = months.toIntOrNull()?.let { m -> Calendar.getInstance().apply { add(Calendar.MONTH, m) }.timeInMillis } ?: 0L
                if (name.isNotBlank() && (target.toDoubleOrNull() ?: 0.0) > 0) { Money.addGoal(vm, name, target.toDouble(), dl); vm.dataTick++ }
                adding = false
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } }
        )
    }
    addTo?.let { g ->
        var amt by remember(g) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addTo = null },
            title = { Text("Add to ${g.optString("name")}") },
            text = { OutlinedTextField(value = amt, onValueChange = { amt = num(it) }, label = { Text("Amount (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) },
            confirmButton = { TextButton(onClick = { amt.toDoubleOrNull()?.let { Money.addToGoalId(vm, g.optLong("id"), it); vm.dataTick++ }; addTo = null }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { addTo = null }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------- Habits

@Composable
fun HabitsSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    val habits = remember(tick) { Habits.all(vm) }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("💪 Habits", "Say “remind me to drink 8 glasses of water” or “I want to quit smoking”")
        Button(onClick = { adding = true }, shape = RoundedCornerShape(16.dp)) { Text("＋ New habit") }
        habits.forEach { h ->
            val id = h.optLong("id")
            val quit = h.optString("kind") == "quit"
            val target = h.optInt("target", 1)
            val today = Habits.count(vm, id)
            val streak = Habits.streak(vm, h)
            val hist = Habits.history(vm, h, 35)
            Card {
                Column(Modifier.padding(end = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(h.optString("emoji"), fontSize = 24.sp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(h.optString("name"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Hint(if (quit) "🔥 $streak day(s) clean · best ${Habits.longest(vm, h)}" else "🔥 $streak day streak · best ${Habits.longest(vm, h)}" + if (target > 1) " · $today/$target today" else "")
                        }
                        IconButton(onClick = { Habits.remove(vm, id); vm.dataTick++ }) { Icon(Icons.Default.Delete, "Delete", tint = cs.onSurfaceVariant) }
                    }
                    Spacer(Modifier.height(8.dp))
                    // 5-week heat map
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        hist.chunked(7).forEach { week ->
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                week.forEach { d ->
                                    Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(when (d) {
                                        true -> cs.primary; false -> cs.outlineVariant.copy(alpha = 0.5f); null -> cs.surface
                                    }))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (quit) {
                            OutlinedButton(onClick = { Habits.mark(vm, id, 1); vm.dataTick++; vm.toast("Logged. Tomorrow's a fresh start 💙") }) { Text("I slipped") }
                        } else {
                            val done = today >= target
                            Button(onClick = { Habits.mark(vm, id, 1); vm.dataTick++ }, enabled = !done || target > 1) {
                                Text(if (done && target == 1) "Done today ✓" else if (target > 1) "+1" else "Mark done")
                            }
                            if (today > 0) TextButton(onClick = { Habits.mark(vm, id, -1); vm.dataTick++ }) { Text("Undo") }
                        }
                    }
                }
            }
        }
        if (habits.isEmpty()) Hint("Build good habits or quit bad ones. Set the days that suit you, a daily count, and several reminders. Your history is kept in Backup, so it survives a reinstall.")
        Spacer(Modifier.height(28.dp))
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var emoji by remember { mutableStateOf("✅") }
        var quit by remember { mutableStateOf(false) }
        var target by remember { mutableStateOf("1") }
        var times by remember { mutableStateOf("08:00") }
        val days = remember { mutableStateOf(setOf<Int>()) }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("New habit") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = !quit, onClick = { quit = false }, label = { Text("Build") })
                        FilterChip(selected = quit, onClick = { quit = true }, label = { Text("Quit") })
                    }
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Habit") }, singleLine = true)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("✅", "💧", "🏃", "📚", "🧘", "💊", "🥗", "😴", "🚭", "📵").forEach { e -> FilterChip(selected = emoji == e, onClick = { emoji = e }, label = { Text(e) }) }
                    }
                    if (!quit) OutlinedTextField(value = target, onValueChange = { target = it.filter { c -> c.isDigit() }.take(2) }, label = { Text("Times per day") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Hint("Days (none selected = every day)")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(2 to "Mon", 3 to "Tue", 4 to "Wed", 5 to "Thu", 6 to "Fri", 7 to "Sat", 1 to "Sun").forEach { (d, l) ->
                            FilterChip(selected = d in days.value, onClick = { days.value = if (d in days.value) days.value - d else days.value + d }, label = { Text(l) })
                        }
                    }
                    OutlinedTextField(value = times, onValueChange = { times = it }, label = { Text("Reminder times, e.g. 08:00, 14:00") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = {
                if (name.isNotBlank()) {
                    Habits.add(vm, name, emoji, if (quit) "quit" else "build", target.toIntOrNull() ?: 1, days.value.toList(),
                        times.split(",").map { it.trim() }.filter { it.isNotBlank() })
                    vm.dataTick++
                }
                adding = false
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------- Medicines

@Composable
fun MedicinesSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    val tick = vm.dataTick
    val meds = remember(tick) { Money.medicines(vm) }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("💊 Medicine refills", "I count down your tablets and warn you before they run out")
        Button(onClick = { adding = true }, shape = RoundedCornerShape(16.dp)) { Text("＋ Add medicine") }
        meds.forEach { m ->
            val left = Money.pillsLeft(m); val days = Money.daysLeft(m)
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.optString("name"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        Text("$left left · about $days day(s)", style = MaterialTheme.typography.labelMedium, color = if (days <= m.optInt("refillDays", 5)) cs.error else cs.onSurfaceVariant)
                    }
                    TextButton(onClick = { Money.refill(vm, m.optString("name"), m.optInt("pills", 30)); vm.dataTick++; vm.toast("Refilled") }) { Text("Refilled") }
                    IconButton(onClick = { Money.removeMedicine(vm, m.optLong("id")); vm.dataTick++ }) { Icon(Icons.Default.Delete, "Delete", tint = cs.onSurfaceVariant) }
                }
            }
        }
        Hint("This tracks refills only. For doses or changes, follow your doctor or pharmacist. For daily dose reminders, add a habit or a repeating reminder.")
        Spacer(Modifier.height(28.dp))
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var pills by remember { mutableStateOf("30") }
        var perDay by remember { mutableStateOf("1") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Track a medicine") },
            text = {
                Column {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(value = pills, onValueChange = { pills = it.filter { c -> c.isDigit() } }, label = { Text("Tablets you have now") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(value = perDay, onValueChange = { perDay = num(it) }, label = { Text("Tablets per day") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
            },
            confirmButton = { TextButton(onClick = {
                if (name.isNotBlank()) { Money.addMedicine(vm, name, pills.toIntOrNull() ?: 30, perDay.toDoubleOrNull() ?: 1.0, 5); vm.dataTick++ }
                adding = false
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------- Calculators

@Composable
fun CalcSheet(vm: MainActivity) {
    val cs = MaterialTheme.colorScheme
    var kind by remember { mutableStateOf("emi") }
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var c by remember { mutableStateOf("") }
    var inclusive by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val fields = when (kind) {
        "emi" -> listOf("Loan amount (₹)", "Interest rate (% a year)", "Months")
        "sip" -> listOf("Monthly SIP (₹)", "Expected return (% a year)", "Months")
        "gst" -> listOf("Amount (₹)", "GST rate (%)", "")
        "split" -> listOf("Bill total (₹)", "People", "Tip (%)")
        else -> listOf("Amount", "From (e.g. USD)", "To (e.g. INR)")
    }
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("🧮 Calculators", "Exact numbers, no guessing. You can also just ask in chat.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("emi" to "EMI", "sip" to "SIP", "gst" to "GST", "split" to "Split & tip", "currency" to "Currency").forEach { (k, l) ->
                FilterChip(selected = kind == k, onClick = { kind = k; a = ""; b = if (k == "gst") "18" else if (k == "currency") "USD" else ""; c = if (k == "currency") "INR" else ""; result = "" }, label = { Text(l) })
            }
        }
        OutlinedTextField(value = a, onValueChange = { a = num(it) }, label = { Text(fields[0]) }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        OutlinedTextField(value = b, onValueChange = { b = if (kind == "currency") it.uppercase().take(3) else num(it) }, label = { Text(fields[1]) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (fields[2].isNotBlank()) OutlinedTextField(value = c, onValueChange = { c = if (kind == "currency") it.uppercase().take(3) else num(it) }, label = { Text(fields[2]) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (kind == "gst") Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = !inclusive, onClick = { inclusive = false }, label = { Text("Add GST") })
            Spacer(Modifier.width(6.dp))
            FilterChip(selected = inclusive, onClick = { inclusive = true }, label = { Text("GST included") })
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = {
            val o = JSONObject().put("kind", kind)
            when (kind) {
                "emi" -> o.put("principal", a.toDoubleOrNull() ?: 0.0).put("rate", b.toDoubleOrNull() ?: 0.0).put("months", c.toIntOrNull() ?: 12)
                "sip" -> o.put("monthly", a.toDoubleOrNull() ?: 0.0).put("rate", b.toDoubleOrNull() ?: 0.0).put("months", c.toIntOrNull() ?: 12)
                "gst" -> o.put("amount", a.toDoubleOrNull() ?: 0.0).put("rate", b.toDoubleOrNull() ?: 18.0).put("inclusive", inclusive)
                "split" -> o.put("amount", a.toDoubleOrNull() ?: 0.0).put("people", b.toDoubleOrNull()?.toInt() ?: 2).put("tip", c.toDoubleOrNull() ?: 0.0)
                else -> o.put("amount", a.toDoubleOrNull() ?: 1.0).put("from", b.ifBlank { "USD" }).put("to", c.ifBlank { "INR" })
            }
            result = "Calculating…"
            kotlin.concurrent.thread { val r = Money.calc(o); vm.runOnUiThread { result = r } }
        }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Calculate") }
        if (result.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Surface(shape = RoundedCornerShape(18.dp), color = cs.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                Text(result, style = MaterialTheme.typography.bodyLarge, color = cs.onPrimaryContainer, modifier = Modifier.padding(16.dp))
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}

// ---------------------------------------------------------------- Backup and restore

@Composable
fun BackupSheet(vm: MainActivity) {
    var confirmRestore by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        SheetTitle("💾 Backup & restore", "Keep your notes, lists, expenses, habits and chats safe")
        Card {
            Column(Modifier.padding(end = 10.dp)) {
                Text("Save a backup file", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Hint("Choose Google Drive or your phone's storage. Your Gemini key isn't included, for safety.")
                Spacer(Modifier.height(6.dp))
                Button(onClick = { vm.backupNow() }, shape = RoundedCornerShape(16.dp)) { Text("Back up now") }
            }
        }
        Card {
            Column(Modifier.padding(end = 10.dp)) {
                Text("Restore from a backup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Hint("Replaces what's in the app now with the backup's contents.")
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { confirmRestore = true }, shape = RoundedCornerShape(16.dp)) { Text("Restore…") }
            }
        }
        Card {
            Column(Modifier.padding(end = 10.dp)) {
                Text("Export expenses", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Hint("A CSV file that opens in Google Sheets or Excel.")
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { vm.exportCsvNow() }, shape = RoundedCornerShape(16.dp)) { Text("Export CSV") }
            }
        }
        Spacer(Modifier.height(28.dp))
    }
    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text("Restore a backup?") },
            text = { Text("This replaces your current notes, lists, expenses, habits, settings and chats with the ones in the backup file. It can't be undone.") },
            confirmButton = { TextButton(onClick = { confirmRestore = false; vm.restoreNow() }) { Text("Choose file") } },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Cancel") } }
        )
    }
}
