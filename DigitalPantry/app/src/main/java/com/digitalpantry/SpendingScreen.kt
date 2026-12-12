package com.digitalpantry

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private val RANGES = listOf("This week", "This month", "This year", "Custom")

private fun d(e: Long) = LocalDate.ofEpochDay(e)
private fun fmt(e: Long, p: String) = d(e).format(DateTimeFormatter.ofPattern(p, Locale.UK))

/** First and last day (inclusive) of a range. */
private fun rangeOf(name: String, from: Long, to: Long): Pair<Long, Long> {
    val now = LocalDate.now()
    return when (name) {
        "This week" -> now.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toEpochDay() to now.toEpochDay()
        "This month" -> now.withDayOfMonth(1).toEpochDay() to now.toEpochDay()
        "This year" -> now.withDayOfYear(1).toEpochDay() to now.toEpochDay()
        else -> minOf(from, to) to maxOf(from, to)
    }
}

/** Spending view, shown inside the Shop tab. Adds its rows to the shop tab's list. */
fun LazyListScope.spendingSection(s: Store, state: SpendState) {
    val (from, to) = rangeOf(state.range, state.from, state.to)
    val inRange = s.receipts.filter { it.day in from..to }.sortedByDescending { it.day }
    val total = inRange.sumOf { it.total }
    // Same length of time just before, for "up/down on last week".
    val len = to - from + 1
    val before = s.receipts.filter { it.day in (from - len) until from }.sumOf { it.total }

    item {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(RANGES) { r -> Chip(r, state.range == r, { state.range = r; if (r == "Custom") state.picking = 1 }) }
        }
    }
    item {
        Sticker(Modifier.fillMaxWidth(), bg = pal.ink) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    if (state.range == "Custom") "${fmt(from, "d MMM yyyy")} – ${fmt(to, "d MMM yyyy")}" else state.range,
                    color = pal.bg.copy(alpha = 0.7f), fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    modifier = if (state.range == "Custom") Modifier.clickable { state.picking = 1 } else Modifier,
                )
                Text(money(total), fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 38.sp, color = pal.bg)
                val trips = inRange.size
                Text(
                    "$trips shop${if (trips == 1) "" else "s"}" + (if (trips > 0) " · ${money(total / trips)} average" else "") +
                        (if (before > 0 && state.range != "This year") {
                            val pct = ((total - before) / before * 100).toInt()
                            " · " + (if (pct >= 0) "▲ $pct%" else "▼ ${-pct}%") + " vs before"
                        } else ""),
                    color = pal.bg.copy(alpha = 0.8f), fontSize = 14.sp,
                )
            }
        }
    }
    if (inRange.isEmpty()) {
        item { Empty("🧾", "No spending here yet", "Scan receipts when you add food and your spending builds up here automatically. You can also add a shop by hand.") }
    } else {
        item { SpendChart(inRange, from, to) }
        item { Breakdown("By shop", inRange.groupBy { it.store }.mapValues { (_, l) -> l.sumOf { it.total } }, total) }
        val byCat = inRange.flatMap { it.lines }.groupBy { it.category }.mapValues { (_, l) -> l.sumOf { it.price } }.toMutableMap()
        val other = total - byCat.values.sum()
        if (other > 0.5) byCat["Other / discounts"] = other
        if (byCat.isNotEmpty()) item { Breakdown("By category", byCat, total) }
    }
    item {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Text("Receipts", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, modifier = Modifier.weight(1f))
            OutlineButton("Add a shop", { state.manual = true }, small = true, icon = Icons.Rounded.Add)
        }
    }
    items(inRange, key = { "r-${it.id}" }) { r ->
        Sticker(Modifier.fillMaxWidth(), radius = 14.dp, shadow = 3.dp, onClick = { state.open = r }) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("🧾", fontSize = 22.sp)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(r.store, fontWeight = FontWeight.Bold)
                    Text(fmt(r.day, "EEE d MMM yyyy") + (if (r.lines.isNotEmpty()) " · ${r.lines.size} items" else "") + (if (r.manual) " · added by hand" else ""),
                        color = pal.muted, fontSize = 13.sp)
                }
                Text(money(r.total), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            }
        }
    }
    item { PriceTracker(s, state) }
}

/** UI state for the spending view, kept by the Shop tab. */
class SpendState {
    var range by mutableStateOf("This month")
    var from by mutableStateOf(today() - 30)
    var to by mutableStateOf(today())
    var picking by mutableStateOf(0)       // 0 none, 1 picking start, 2 picking end
    var open by mutableStateOf<Receipt?>(null)
    var manual by mutableStateOf(false)
    var query by mutableStateOf("")
    var item by mutableStateOf<String?>(null)
}

@Composable
private fun SpendChart(list: List<Receipt>, from: Long, to: Long) {
    val days = to - from + 1
    // Bars per day for a week, per week for a month, per month for longer.
    val buckets: List<Pair<String, Double>> = when {
        days <= 8 -> (0 until days).map { i -> fmt(from + i, "EEEEE") to list.filter { it.day == from + i }.sumOf { it.total } }
        days <= 62 -> {
            val starts = generateSequence(from) { it + 7 }.takeWhile { it <= to }.toList()
            starts.map { st -> fmt(st, "d MMM") to list.filter { it.day in st until st + 7 }.sumOf { it.total } }
        }
        else -> {
            val months = generateSequence(d(from).withDayOfMonth(1)) { it.plusMonths(1) }.takeWhile { !it.isAfter(d(to)) }.toList()
            months.map { m -> m.format(DateTimeFormatter.ofPattern("MMM", Locale.UK)) to list.filter { d(it.day).year == m.year && d(it.day).month == m.month }.sumOf { it.total } }
        }
    }.takeLast(12)
    val max = buckets.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: 1.0
    Sticker(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(150.dp).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            buckets.forEach { (label, v) ->
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    if (v > 0) Text("£" + v.toInt(), fontSize = 10.sp, color = pal.muted, maxLines = 1)
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight((v / max * 0.75).toFloat().coerceAtLeast(0.02f))
                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                            .background(if (v > 0) pal.accent else pal.soft),
                    )
                    Text(label, fontSize = 10.sp, color = pal.muted, maxLines = 1, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun Breakdown(title: String, values: Map<String, Double>, total: Double) {
    Sticker(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            values.entries.sortedByDescending { it.value }.forEach { (name, v) ->
                Column {
                    Row {
                        Text((if (title == "By category") categoryEmoji(name) + " " else "") + name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(money(v), fontWeight = FontWeight.Bold)
                    }
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(pal.soft)) {
                        Box(Modifier.fillMaxWidth((v / total).toFloat().coerceIn(0.01f, 1f)).fillMaxHeight().clip(CircleShape).background(pal.pop))
                    }
                }
            }
        }
    }
}

/** Search what you've bought and see what you paid over time. */
@Composable
private fun PriceTracker(s: Store, state: SpendState) {
    val names = remember(s.receipts.size) {
        s.receipts.flatMap { r -> r.lines.map { it.name } }.groupingBy { it.lowercase(Locale.UK).trim() }.eachCount()
            .entries.sortedByDescending { it.value }.map { e -> s.receipts.asSequence().flatMap { it.lines }.first { it.name.lowercase(Locale.UK).trim() == e.key }.name }
    }
    Sticker(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("📈 Price tracker", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            if (names.isEmpty()) {
                Text("Prices from your scanned receipts show up here, so you can see what you paid and where it's cheapest.", color = pal.muted, fontSize = 14.sp)
                return@Column
            }
            Field(state.query, { state.query = it }, "Search items you've bought")
            names.filter { state.query.isBlank() || it.contains(state.query.trim(), true) }.take(if (state.query.isBlank()) 8 else 20).forEach { n ->
                val h = s.priceHistory(n)
                val latest = h.first().second.price
                val prev = h.getOrNull(1)?.second?.price
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { state.item = n }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(n, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
                    if (prev != null && Math.abs(prev - latest) >= 0.01) {
                        Text(if (latest > prev) "▲" else "▼", color = if (latest > prev) pal.accent else pal.up, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(end = 6.dp))
                    }
                    Text(money(latest), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Pop-ups for the spending view: receipt details, adding a shop, picking dates, an item's price history. */
@Composable
fun SpendingPopups(s: Store, state: SpendState) {
    state.open?.let { r ->
        Popup({ state.open = null }, r.store) {
            Text(fmt(r.day, "EEEE d MMMM yyyy"), color = pal.muted)
            r.lines.forEach { l ->
                Row {
                    Text(l.name + (l.amount?.let { " · " + Units.show(it, l.unit) } ?: ""), modifier = Modifier.weight(1f))
                    Text(money(l.price), fontWeight = FontWeight.SemiBold)
                }
            }
            HorizontalDivider(color = pal.line)
            Row {
                Text("Total paid", fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                Text(money(r.total), fontWeight = FontWeight.ExtraBold)
            }
            OutlineButton("Delete receipt", { s.removeReceipt(r); state.open = null }, small = true, icon = Icons.Rounded.Delete)
        }
    }
    if (state.manual) {
        var store by remember { mutableStateOf(s.supermarket) }
        var amount by remember { mutableStateOf("") }
        var day by remember { mutableStateOf(today()) }
        var picking by remember { mutableStateOf(false) }
        Popup({ state.manual = false }, "Add a shop") {
            Text("For shops without a receipt to scan.", color = pal.muted)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(SUPERMARKETS + "Other") { m -> Chip(m, store == m, { store = m }) }
            }
            Field(amount, { amount = it.filter { c -> c.isDigit() || c == '.' } }, "Amount (£)", number = true)
            OutlineButton(fmt(day, "EEE d MMM yyyy"), { picking = true }, small = true, icon = Icons.Rounded.CalendarMonth)
            PopButton("Save", {
                val v = amount.toDoubleOrNull() ?: return@PopButton
                s.addReceipt(Receipt(System.currentTimeMillis(), store, day, v, emptyList(), manual = true))
                state.manual = false
            }, Modifier.fillMaxWidth(), enabled = (amount.toDoubleOrNull() ?: 0.0) > 0)
        }
        if (picking) DatePopup(day, { picking = false }, "Date of shop", quick = false) { day = it; picking = false }
    }
    if (state.picking == 1) DatePopup(state.from, { state.picking = 0 }, "From", quick = false) { state.from = it; state.picking = 2 }
    if (state.picking == 2) DatePopup(maxOf(state.to, state.from), { state.picking = 0 }, "To", quick = false) { state.to = it; state.picking = 0 }

    state.item?.let { name ->
        val h = s.priceHistory(name)
        Popup({ state.item = null }, name) {
            if (h.isEmpty()) { Text("No prices yet.", color = pal.muted); return@Popup }
            val prices = h.map { it.second.price }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniStat(Modifier.weight(1f), "Last", money(prices.first()))
                MiniStat(Modifier.weight(1f), "Lowest", money(prices.min()))
                MiniStat(Modifier.weight(1f), "Highest", money(prices.max()))
            }
            val byStore = h.groupBy { it.first.store }.mapValues { (_, l) -> l.first().second }
            if (byStore.size > 1) {
                Text("Cheapest at", fontWeight = FontWeight.Bold)
                byStore.entries.sortedBy { it.value.price }.forEach { (store, line) ->
                    Row {
                        Text(store, modifier = Modifier.weight(1f))
                        Text(money(line.price) + (line.unitPrice?.let { (p, u) -> "  (" + money(p) + "/" + u + ")" } ?: ""), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Text("History", fontWeight = FontWeight.Bold)
            h.forEach { (r, l) ->
                Row {
                    Text(fmt(r.day, "d MMM yyyy") + " · " + r.store, color = pal.muted, modifier = Modifier.weight(1f))
                    Text(money(l.price) + (l.amount?.let { " · " + Units.show(it, l.unit) } ?: ""), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun MiniStat(modifier: Modifier, label: String, value: String) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(pal.soft).border(2.dp, pal.line, RoundedCornerShape(12.dp)).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = pal.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(value, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
    }
}
