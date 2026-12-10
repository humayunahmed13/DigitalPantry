package com.digitalpantry

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import java.util.Locale

/** One pantry deduction offered when cooking finishes. */
private data class Use(val item: Item, val amount: Double?, val label: String)

private fun usesFor(s: Store, r: Recipe): List<Use> = r.ings.mapNotNull { ing ->
    val item = s.item(ing.pantryId) ?: s.items.firstOrNull {
        val a = it.name.lowercase(Locale.UK); val b = ing.name.lowercase(Locale.UK)
        a.contains(b) || b.contains(a)
    } ?: return@mapNotNull null
    val amt = ing.amount
    if (amt != null && ing.unit == item.unit) {
        val used = minOf(amt, item.amount)
        Use(item, used, "${Units.show(used, item.unit)} of ${Units.show(item.amount, item.unit)}")
    } else {
        Use(item, null, "all of it (${Units.show(item.amount, item.unit)})")
    }
}.distinctBy { it.item.id }

@Composable
fun CookMode(s: Store, r: Recipe, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var step by remember { mutableStateOf(0) }
    var finishing by remember { mutableStateOf(false) }
    val total = r.steps.size

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(pal.bg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(pal.surface).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, "Close")
                }
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text("COOK MODE", color = pal.accent, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                    Text(r.title, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, maxLines = 1)
                }
                Text(r.emoji, fontSize = 30.sp)
            }
            LinearProgressIndicator(
                progress = { (step + 1) / total.toFloat() },
                modifier = Modifier.fillMaxWidth().height(10.dp).clip(CircleShape),
                color = pal.accent, trackColor = pal.soft,
            )
            Text("Step ${step + 1} of $total", fontWeight = FontWeight.Bold, color = pal.muted)
            Sticker(Modifier.fillMaxWidth().weight(1f), radius = 22.dp, shadow = 5.dp) {
                AnimatedContent(step, label = "step") { i ->
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("${i + 1}", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 54.sp, color = pal.accent)
                        Text(r.steps.getOrElse(i) { "" }, fontSize = 23.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold)
                        val mentioned = r.ings.filter { r.steps.getOrElse(i) { "" }.contains(it.name, ignoreCase = true) }
                        if (mentioned.isNotEmpty()) {
                            Text("You'll need", fontWeight = FontWeight.Bold, color = pal.muted)
                            mentioned.forEach { ing ->
                                Text("• ${ing.name}" + (ing.amount?.let { " — ${Units.show(it, ing.unit)}" } ?: ""), fontSize = 17.sp)
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlineButton("Back", { if (step > 0) step-- }, Modifier.weight(1f))
                if (step < total - 1) PopButton("Next", { step++ }, Modifier.weight(1f), icon = Icons.Rounded.ArrowForward)
                else PopButton("Done!", { finishing = true }, Modifier.weight(1f), icon = Icons.Rounded.Check, bg = pal.up, fg = Color.White)
            }
        }
    }

    if (finishing) {
        val uses = remember { usesFor(s, r) }
        val on = remember { mutableStateListOf(*Array(uses.size) { uses[it].amount != null }) }
        Popup({ finishing = false }, "Nice one! 🎉") {
            if (uses.isEmpty()) Text("Nothing from your pantry to update.", color = pal.muted)
            else {
                Text("Take these off your pantry?", color = pal.muted)
                uses.forEachIndexed { i, u ->
                    Row(Modifier.fillMaxWidth().clickable { on[i] = !on[i] }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on[i], { on[i] = it }, colors = CheckboxDefaults.colors(checkedColor = pal.accent, checkmarkColor = pal.accentInk))
                        Text(u.item.emoji, fontSize = 20.sp)
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(u.item.name, fontWeight = FontWeight.Bold)
                            Text(u.label, color = pal.muted, fontSize = 13.sp)
                        }
                    }
                }
            }
            if (!r.id.startsWith("s-")) {
                Text("Did you like it?", fontWeight = FontWeight.Bold)
                Thumbs(s, r)
            }
            PopButton("Update pantry", {
                uses.forEachIndexed { i, u -> if (on[i]) s.use(u.item.id, u.amount) }
                Toast.makeText(ctx, "Pantry updated", Toast.LENGTH_SHORT).show()
                finishing = false; onClose()
            }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Check)
        }
    }
}

@Composable
fun PlanScreen(s: Store, onOpen: (Recipe) -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var desserts by remember { mutableStateOf(s.pref("planDesserts") == "1") }
    var highProtein by remember { mutableStateOf(s.pref("planProtein") == "1") }
    val t = today()
    val week = s.plan.filter { it.day >= t }.sortedWith(compareBy({ it.day }, { it.isDessert }))

    fun plan() {
        busy = true
        s.setPlan(emptyList())
        scope.launch {
            try {
                Gemini.planWeek(s, desserts, if (highProtein) listOf("💪 High protein") else emptyList()) { s.addToPlan(it) }
            } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Something went wrong", Toast.LENGTH_LONG).show()
            }
            busy = false
        }
    }

    // Everything the plan needs that isn't in the pantry, merged by name.
    val missing = week.flatMap { r -> r.ings.filter { !s.has(it) } }
        .groupBy { it.name.lowercase(Locale.UK).trim() }
        .map { (_, list) ->
            val first = list.first()
            val same = list.all { it.unit == first.unit && it.amount != null }
            Ing(first.name.replaceFirstChar { it.titlecase(Locale.UK) }, if (same) list.sumOf { it.amount ?: 0.0 } else null, first.unit, null)
        }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Logo() }
        item { Heading("This week", "Dinners planned around your pantry") }
        if (s.apiKey.isBlank()) {
            item {
                Empty("🗓️", "Meal planning needs AI", "Add your free Gemini key in Settings and I'll plan a week of dinners.") {
                    PopButton("Open Settings", onSettings)
                }
            }
        } else {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("🍰 Add desserts", desserts, { desserts = !desserts; s.setPref("planDesserts", if (desserts) "1" else "") })
                    Chip("💪 High protein", highProtein, { highProtein = !highProtein; s.setPref("planProtein", if (highProtein) "1" else "") })
                }
            }
            item {
                PopButton(
                    if (busy) "Planning…" else if (week.isEmpty()) "Plan my week" else "Re-plan the week",
                    { if (!busy) plan() }, Modifier.fillMaxWidth(), icon = Icons.Rounded.CalendarMonth, enabled = !busy,
                )
            }
            if (busy && week.isEmpty()) item { Loading("Planning your week…") }
            else if (week.isEmpty()) item {
                Empty("🍲", "No plan yet", "I'll use what's going off first and keep the shopping list short.")
            } else {
                items(week, key = { it.id }) { r ->
                    val day = if (r.day == t) "Tonight" else dayLabel(r.day)
                    RecipeCard(s, r, ai = true, dayTag = if (r.isDessert) "$day · dessert" else day) { onOpen(r) }
                }
                if (busy) item { Loading("Planning the rest of the week…") }
                if (missing.isNotEmpty() && !busy) item {
                    Sticker(Modifier.fillMaxWidth(), bg = pal.pop) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("🛒 Needed this week", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, color = Color(0xFF15172B))
                            missing.forEach { ing ->
                                Row {
                                    Text("• ${ing.name}", color = Color(0xFF15172B), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    Text(ing.amount?.let { Units.show(it, ing.unit) } ?: "", color = Color(0xFF3A3D55))
                                }
                            }
                            PopButton("Add all to shopping list", {
                                missing.forEach { s.addShop(it.name, it.amount, it.unit, from = "Meal plan") }
                                Toast.makeText(ctx, "Added ${missing.size} to your shopping list 🛒", Toast.LENGTH_SHORT).show()
                            }, small = true, bg = pal.surface, fg = pal.ink, icon = Icons.Rounded.AddShoppingCart)
                        }
                    }
                }
            }
        }
    }
}
