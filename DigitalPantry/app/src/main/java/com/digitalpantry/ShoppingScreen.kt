package com.digitalpantry

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import java.util.Locale

fun money(v: Double) = "£" + String.format(Locale.UK, "%.2f", v)

@Composable
fun ShoppingScreen(s: Store) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("pcs") }
    var pricing by remember { mutableStateOf(false) }
    var view by rememberSaveable { mutableStateOf("list") }
    val spend = remember { SpendState() }

    val open = s.shopping.filter { !it.checked }
    val done = s.shopping.filter { it.checked }
    val priced = open.mapNotNull { it.price }
    val groups = open.groupBy { it.category }.toList().sortedBy { (c, _) -> CATEGORIES.indexOf(c).let { if (it < 0) 99 else it } }

    fun add() {
        if (name.isBlank()) return
        val a = amount.toDoubleOrNull()?.takeIf { it > 0 }
        val n = a?.let { Units.norm(it, unit) }
        s.addShop(name, n?.first, n?.second ?: unit)
        name = ""; amount = ""
    }

    fun checkPrices() {
        if (s.apiKey.isBlank()) { Toast.makeText(ctx, "Add your Gemini key in Settings to check prices.", Toast.LENGTH_LONG).show(); return }
        if (open.isEmpty()) return
        pricing = true
        scope.launch {
            try {
                val estimated = Gemini.prices(s, open) { n, price, product, link, est -> s.setPrice(n, price, product, link, est) }
                if (estimated) Toast.makeText(
                    ctx, "Live price search is over Google's free limit for now, so these are Gemini's estimates.", Toast.LENGTH_LONG,
                ).show()
            } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Couldn't check prices", Toast.LENGTH_LONG).show()
            }
            pricing = false
        }
    }

    fun share() {
        val text = buildString {
            append("🛒 Shopping list (${s.supermarket})\n")
            open.forEach { append("☐ ${it.name}${it.amount?.let { a -> " – " + Units.show(a, it.unit) } ?: ""}${it.price?.let { p -> " (" + money(p) + ")" } ?: ""}\n") }
            if (priced.isNotEmpty()) append("\nAbout ${money(priced.sum())}")
        }
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share list"))
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { Logo() }
        item {
            Heading(
                if (view == "list") "Shopping list" else "Spending",
                if (view == "spend") "What you've spent on groceries" else if (open.isEmpty()) "Nothing to buy" else "${open.size} to buy",
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("🛒 List", view == "list", { view = "list" })
                Chip("💷 Spending", view == "spend", { view = "spend" })
            }
        }
        if (view == "spend") {
            spendingSection(s, spend)
            return@LazyColumn
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(SUPERMARKETS) { m -> Chip(m, s.supermarket == m, { s.updateSupermarket(m) }) }
            }
        }
        item {
            Sticker(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(name, { name = it }, "Add an item", placeholder = "e.g. Semi-skimmed milk")
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field(amount, { amount = it.filter { c -> c.isDigit() || c == '.' } }, "Qty", Modifier.width(90.dp), number = true)
                        UnitChips(unit) { unit = it }
                    }
                    PopButton("Add to list", { add() }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Add, small = true, enabled = name.isNotBlank())
                }
            }
        }
        if (open.isNotEmpty()) item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PopButton(if (pricing) "Checking ${s.supermarket}…" else "Prices at ${s.supermarket}", { if (!pricing) checkPrices() },
                    Modifier.weight(1f), small = true, icon = Icons.Rounded.Sell, enabled = !pricing, bg = pal.pop, fg = Color(0xFF15172B))
                OutlineButton("Share", { share() }, small = true, icon = Icons.Rounded.Share)
            }
        }
        if (priced.isNotEmpty()) item {
            Sticker(Modifier.fillMaxWidth(), bg = pal.ink) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("About ${money(priced.sum())}", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, color = pal.bg)
                        Text(
                            "${priced.size} of ${open.size} items priced at ${s.supermarket} · " +
                                if (open.any { it.price != null && it.estimate }) "includes estimates" else "prices are approximate",
                            color = pal.bg.copy(alpha = 0.75f), fontSize = 13.sp,
                        )
                    }
                }
            }
        }
        if (pricing) item { Loading("Searching ${s.supermarket}'s website…") }
        if (s.shopping.isEmpty()) item {
            Empty("🛒", "Your list is empty", "Add things here, or tap \"Add missing to shopping list\" on any recipe.")
        }
        groups.forEach { (cat, list) ->
            item(key = "h-$cat") { Text("${categoryEmoji(cat)} $cat", fontWeight = FontWeight.ExtraBold, color = pal.muted, modifier = Modifier.padding(top = 6.dp)) }
            items(list, key = { it.id }) { x -> ShopRow(s, x) }
        }
        if (done.isNotEmpty()) {
            item(key = "done") {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Text("✓ In the pantry now (${done.size})", fontWeight = FontWeight.ExtraBold, color = pal.muted, modifier = Modifier.weight(1f))
                    TextButton({ s.clearTicked() }) { Text("Clear", color = pal.accent, fontWeight = FontWeight.Bold) }
                }
            }
            items(done, key = { it.id }) { x -> ShopRow(s, x) }
        }
    }
    SpendingPopups(s, spend)
}

@Composable
private fun ShopRow(s: Store, x: ShopItem) {
    val ctx = LocalContext.current
    val p = pal
    Sticker(Modifier.fillMaxWidth(), shadow = if (x.checked) 0.dp else 3.dp, radius = 14.dp, bg = if (x.checked) p.soft else p.surface) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(if (x.checked) p.up else p.surface)
                    .border(2.dp, if (x.checked) p.ink else p.line, CircleShape).clickable { s.tick(x) },
                contentAlignment = Alignment.Center,
            ) { if (x.checked) Icon(Icons.Rounded.Check, "Ticked", tint = Color.White, modifier = Modifier.size(18.dp)) }
            Text(x.emoji, fontSize = 20.sp, modifier = Modifier.padding(start = 10.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(
                    x.name, fontWeight = FontWeight.Bold, maxLines = 1,
                    textDecoration = if (x.checked) TextDecoration.LineThrough else null,
                    color = if (x.checked) p.muted else p.ink,
                )
                val paid = if (x.price == null && !x.checked) s.lastPaid(x.name) else null
                val sub = listOfNotNull(
                    x.amount?.let { Units.show(it, x.unit) },
                    x.product.takeIf { it.isNotBlank() && !x.checked },
                    paid?.let { (r, l) -> "last paid ${money(l.price)} at ${r.store}" },
                    x.from.takeIf { it.isNotBlank() }?.let { "for $it" },
                ).joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, color = p.muted, fontSize = 13.sp, maxLines = 2)
            }
            if (x.price != null && !x.checked) {
                Text(
                    (if (x.estimate) "~" else "") + money(x.price), fontWeight = FontWeight.ExtraBold,
                    color = if (x.estimate) p.muted else p.ink,
                    modifier = Modifier.clip(CircleShape).clickable(enabled = x.link.startsWith("http")) {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(x.link)))
                    }.padding(6.dp),
                )
            }
            Box(Modifier.size(32.dp).clip(CircleShape).clickable { s.removeShop(x) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "Remove", tint = p.muted, modifier = Modifier.size(18.dp))
            }
        }
    }
}
