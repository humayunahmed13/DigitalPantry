package com.digitalpantry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

@Composable
fun PantryScreen(s: Store, onAdd: () -> Unit) {
    val p = pal
    var query by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf("All") }
    var editing by remember { mutableStateOf<Item?>(null) }
    val t = today()
    val soon = s.items.count { it.exp - t <= 2 }
    val cats = listOf("All", "Use soon") + CATEGORIES.filter { c -> s.items.any { it.category == c } }
    val shown = s.items
        .filter { query.isBlank() || it.name.lowercase(Locale.UK).contains(query.lowercase(Locale.UK).trim()) }
        .filter { cat == "All" || (cat == "Use soon" && it.exp - t <= 2) || it.category == cat }
        .sortedBy { it.exp }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { Logo() }
        item { Heading("Your pantry", if (s.items.isEmpty()) "Let's stock it up" else "${s.items.size} things in stock") }
        if (s.items.isNotEmpty()) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat(Modifier.weight(1f), "${s.items.size}", "items", p.surface)
                    Stat(Modifier.weight(1f), "$soon", "use soon", if (soon > 0) p.pop else p.surface)
                    Stat(Modifier.weight(1f), "${s.items.map { it.score }.average().toInt()}", "health", p.surface)
                }
            }
            item { Field(query, { query = it }, "Search your pantry") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(cats) { c -> Chip(c, cat == c, { cat = c }) }
                }
            }
        }
        if (s.items.isEmpty()) {
            item {
                Empty("🧺", "Nothing in here yet", "Add food by typing it, snapping a receipt or scanning a barcode.") {
                    PopButton("Add food", onAdd, icon = Icons.Rounded.Add)
                }
            }
        } else if (shown.isEmpty()) {
            item { Text("Nothing matches.", color = p.muted, modifier = Modifier.padding(8.dp)) }
        }
        items(shown, key = { it.id }) { item -> ItemRow(item) { editing = item } }
    }

    editing?.let { e -> ItemEditor(s, e, isNew = false) { editing = null } }
}

@Composable
private fun Stat(modifier: Modifier, value: String, label: String, bg: Color) {
    Sticker(modifier, bg = bg, radius = 14.dp, shadow = 3.dp) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(value, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, color = if (bg == pal.pop) Color(0xFF15172B) else pal.ink)
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (bg == pal.pop) Color(0xFF15172B) else pal.muted)
        }
    }
}

@Composable
fun ExpiryPill(exp: Long) {
    val p = pal
    val d = exp - today()
    when {
        d < 0 -> Pill("Expired", p.accent, p.accentInk)
        d == 0L -> Pill("Use today", p.pop, Color(0xFF15172B))
        d <= 2 -> Pill("${d}d left", p.pop, Color(0xFF15172B))
        d <= 60 -> Pill("${d}d left", p.soft, p.ink)
        else -> Pill("Keeps", p.soft, p.muted)
    }
}

@Composable
private fun ItemRow(item: Item, onClick: () -> Unit) {
    Sticker(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            EmojiBadge(item.emoji)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(item.name, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
                Text("${Units.show(item.amount, item.unit)} · ${item.category}", color = pal.muted, fontSize = 14.sp, maxLines = 1)
            }
            if (item.health != null) { ScoreBadge(item.score, 30.dp); Spacer(Modifier.width(8.dp)) }
            ExpiryPill(item.exp)
        }
    }
}

/** Add or edit one item. Also used for barcode results. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ItemEditor(s: Store, start: Item, isNew: Boolean, onDone: () -> Unit) {
    val p = pal
    var name by remember { mutableStateOf(start.name) }
    var amount by remember { mutableStateOf(if (isNew && start.amount == 0.0) "" else Units.num(start.amount)) }
    var unit by remember { mutableStateOf(start.unit) }
    var cat by remember { mutableStateOf(start.category) }
    var emoji by remember { mutableStateOf(start.emoji) }
    var exp by remember { mutableStateOf(start.exp) }
    var score by remember { mutableStateOf(start.score) }
    var touched by remember { mutableStateOf(!isNew || start.name.isNotBlank()) }
    var useSome by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var health by remember { mutableStateOf(false) }

    Popup(onDone, if (isNew) "Add food" else "Edit item") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EmojiBadge(emoji, 56.dp)
            Spacer(Modifier.width(12.dp))
            Field(name, {
                name = it
                if (!touched) {
                    val g = guess(it); emoji = g.emoji; cat = g.category; exp = today() + g.days; score = g.score
                    if (g.category in listOf("Fruit & veg", "Bakery") && unit == "g" && amount.isBlank()) unit = "pcs"
                }
            }, "What is it?", placeholder = "e.g. Butter")
        }
        if (!isNew) {
            val live = s.item(start.id) ?: start
            val h = live.health
            Sticker(Modifier.fillMaxWidth(), radius = 14.dp, shadow = 3.dp, onClick = { health = true }) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (h != null) ScoreBadge(live.score, 40.dp) else EmojiBadge("🔍", 40.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(if (h != null) "Health: ${HealthScore.verdict(live.score)}" else "Check how healthy it is", fontWeight = FontWeight.Bold)
                        Text(if (h != null) "Nutrition, additives, allergens and better picks" else "Scan the barcode or snap the label", color = p.muted, fontSize = 13.sp)
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = p.muted)
                }
            }
        }
        s.lastPaid(start.name)?.let { (r, l) ->
            Text("💷 Last paid ${money(l.price)} at ${r.store} on ${dayLabel(r.day)}" + (l.unitPrice?.let { (p2, u) -> " (${money(p2)}/$u)" } ?: ""),
                color = p.muted, fontSize = 13.sp)
        }
        Text("How much?", fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(amount, { amount = it.filter { c -> c.isDigit() || c == '.' } }, "Amount", Modifier.width(120.dp), number = true)
            Spacer(Modifier.width(8.dp))
        }
        UnitChips(unit) { unit = it }
        Text("Category", fontWeight = FontWeight.Bold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CATEGORIES.forEach { c -> Chip(c, cat == c, { if (emoji == categoryEmoji(cat) || emoji == "🛒") emoji = categoryEmoji(c); cat = c; touched = true }) }
        }
        Text("Use by", fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Sticker(Modifier.weight(1f), radius = 14.dp, shadow = 3.dp, onClick = { picking = true }) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CalendarMonth, null, tint = p.accent)
                    Column(Modifier.padding(start = 10.dp)) {
                        Text(dayLabel(exp), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text(
                            (exp - today()).let { d -> if (d < 0) "${-d} days ago" else if (d == 0L) "today" else "in $d days" },
                            color = p.muted, fontSize = 13.sp,
                        )
                    }
                }
            }
            OutlineButton("+1", { exp += 1; touched = true }, small = true)
            OutlineButton("+7", { exp += 7; touched = true }, small = true)
        }
        if (health) HealthPopup(s, start.id) { health = false }
        if (picking) DatePopup(exp, { picking = false }) { exp = it; touched = true; picking = false }
        if (!isNew) {
            Text("Used some?", fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(useSome, { useSome = it.filter { c -> c.isDigit() || c == '.' } }, "Used ($unit)", Modifier.width(130.dp), number = true)
                OutlineButton("Take off", {
                    val used = useSome.toDoubleOrNull() ?: return@OutlineButton
                    val now = (amount.toDoubleOrNull() ?: start.amount) - used
                    amount = Units.num(maxOf(0.0, now)); useSome = ""
                }, small = true)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!isNew) OutlineButton("Delete", { s.remove(start); onDone() }, icon = Icons.Rounded.Delete, small = true)
            Spacer(Modifier.weight(1f))
            TextButton(onDone) { Text("Cancel", color = p.muted, fontWeight = FontWeight.Bold) }
            PopButton("Save", {
                if (name.isBlank()) return@PopButton
                val a = amount.toDoubleOrNull() ?: 1.0
                if (!isNew && a <= 0.0) { s.remove(start); onDone(); return@PopButton }
                val id = if (isNew) s.newId() else start.id
                // Start from the saved item so health details looked up while editing are kept.
                s.upsert((s.item(start.id) ?: start).copy(id = id, name = name.trim(), emoji = emoji, category = cat, amount = if (a <= 0) 1.0 else a, unit = unit, exp = exp, score = (s.item(start.id) ?: start).health?.let { HealthScore.score(it) } ?: score))
                onDone()
            }, icon = Icons.Rounded.Check)
        }
    }
}

fun blankItem(s: Store): Item = Item(s.newId(), "", "🛒", "Other", 0.0, "g", today() + 7, 50)
