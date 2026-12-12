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
fun PlanScreen(s: Store, onOpen: (Recipe) -> Unit, onSettings: () -> Unit, onIdeas: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var desserts by remember { mutableStateOf(s.pref("planDesserts") == "1") }
    var highProtein by remember { mutableStateOf(s.pref("planProtein") == "1") }
    var meals by remember { mutableStateOf(s.pref("planMeals").toIntOrNull() ?: 5) }
    var picking by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    val t = today()
    val dinners = s.plan.filter { !it.isDessert }
    val sweets = s.plan.filter { it.isDessert }
    val covered = dinners.sumOf { it.days }

    fun plan() {
        busy = true
        s.setPlan(emptyList())
        scope.launch {
            try {
                Gemini.planWeek(s, meals, desserts, if (highProtein) listOf("💪 High protein") else emptyList()) { s.addToPlan(it) }
            } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Something went wrong", Toast.LENGTH_LONG).show()
            }
            busy = false
        }
    }

    // Everything the plan needs that isn't in the pantry, scaled by how many days each meal covers.
    val missing = s.plan.flatMap { r -> r.ings.filter { !s.has(it) }.map { it.copy(amount = it.amount?.times(r.days)) } }
        .groupBy { it.name.lowercase(Locale.UK).trim() }
        .map { (_, list) ->
            val first = list.first()
            val same = list.all { it.unit == first.unit && it.amount != null }
            Ing(first.name.replaceFirstChar { it.titlecase(Locale.UK) }, if (same) list.sumOf { it.amount ?: 0.0 } else null, first.unit, null)
        }

    // Which days each dinner falls on, in order, starting tonight.
    var cursor = 0
    val labels = dinners.associate { r ->
        val from = cursor; cursor += r.days
        r.id to (if (r.days == 1) dayName(t + from, t) else dayName(t + from, t) + " – " + dayName(t + from + r.days - 1, t))
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Logo() }
        item { Heading("This week", if (dinners.isEmpty()) "Plan your dinners" else "${dinners.size} meals covering $covered of 7 days") }
        if (s.apiKey.isBlank() && s.plan.isEmpty()) {
            item {
                Empty("🗓️", "Plan your week", "Add ideas from the Recipes tab, or add your free Gemini key in Settings and I'll plan it for you.") {
                    PopButton("Open Settings", onSettings)
                }
            }
        }
        if (s.apiKey.isNotBlank()) {
            item {
                Sticker(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Meals to plan", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Stepper(meals, 1, 7) { meals = it; s.setPref("planMeals", it.toString()) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip("🍰 Desserts", desserts, { desserts = !desserts; s.setPref("planDesserts", if (desserts) "1" else "") })
                            Chip("💪 High protein", highProtein, { highProtein = !highProtein; s.setPref("planProtein", if (highProtein) "1" else "") })
                        }
                        PopButton(
                            if (busy) "Planning…" else if (s.plan.isEmpty()) "Plan $meals meals" else "Re-plan with $meals meals",
                            { if (!busy) plan() }, Modifier.fillMaxWidth(), icon = Icons.Rounded.AutoAwesome, enabled = !busy,
                        )
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("From ideas", onIdeas, Modifier.weight(1f), small = true, icon = Icons.Rounded.Add)
                OutlineButton("My recipes", { picking = true }, Modifier.weight(1f), small = true, icon = Icons.Rounded.Favorite)
            }
        }
        if (busy && s.plan.isEmpty()) item { Loading("Planning your week…") }
        else if (s.plan.isEmpty() && s.apiKey.isNotBlank()) item {
            Empty("🍲", "No meals planned yet", "Pick how many meals you want, or add ideas from the Recipes tab.")
        }
        if (covered > 7) item { Text("That's $covered days of dinners — more than a week, which is fine if you're batch cooking.", color = pal.muted, fontSize = 14.sp) }
        items(dinners, key = { it.id }) { r -> PlanMeal(s, r, labels[r.id] ?: "", onOpen) }
        if (sweets.isNotEmpty()) {
            item { Text("🍰 Desserts", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, modifier = Modifier.padding(top = 6.dp)) }
            items(sweets, key = { it.id }) { r -> PlanMeal(s, r, "Dessert", onOpen) }
        }
        if (busy && s.plan.isNotEmpty()) item { Loading("Planning the rest…") }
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
    if (picking) FavouritesPicker(s, { picking = false; writing = true }) { picking = false }
    if (writing) RecipeEditor(s) { r -> writing = false; if (r != null && !s.inPlan(r)) s.togglePlan(r) }
}

private fun dayName(d: Long, t: Long) = when (d) {
    t -> "Tonight"
    t + 1 -> "Tomorrow"
    else -> java.time.LocalDate.ofEpochDay(d).format(java.time.format.DateTimeFormatter.ofPattern("EEE", Locale.UK))
}

/** One planned meal: the recipe card plus how many days it covers. */
@Composable
private fun PlanMeal(s: Store, r: Recipe, label: String, onOpen: (Recipe) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var swapping by remember(r.id) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        RecipeCard(s, r, ai = false, dayTag = label) { onOpen(r) }
        Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (r.isDessert) "For" else "Covers", color = pal.muted, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.width(8.dp))
            Stepper(r.days, 1, 7, suffix = if (r.days == 1) " day" else " days") { s.setPlanDays(r.id, it) }
            Spacer(Modifier.weight(1f))
            if (s.apiKey.isNotBlank()) {
                if (swapping) CircularProgressIndicator(Modifier.padding(8.dp).size(22.dp), color = pal.accent, strokeWidth = 3.dp)
                else IconButton({
                    swapping = true
                    scope.launch {
                        try {
                            val n = Gemini.swap(s, r)
                            s.replaceInPlan(r.id, n)
                            Toast.makeText(ctx, "Swapped for ${n.title}", Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            Toast.makeText(ctx, e.message ?: "Couldn't swap", Toast.LENGTH_LONG).show()
                        }
                        swapping = false
                    }
                }) { Icon(Icons.Rounded.Autorenew, "Swap for a different recipe", tint = pal.down) }
            }
            IconButton({ s.removeFromPlan(r.id) }) { Icon(Icons.Rounded.Close, "Remove from plan", tint = pal.accent) }
        }
    }
}

@Composable
fun Stepper(value: Int, min: Int, max: Int, suffix: String = "", onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlineButton("−", { if (value > min) onChange(value - 1) }, small = true)
        Text("$value$suffix", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        OutlineButton("+", { if (value < max) onChange(value + 1) }, small = true)
    }
}
