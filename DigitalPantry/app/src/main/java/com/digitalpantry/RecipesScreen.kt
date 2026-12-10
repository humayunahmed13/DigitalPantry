package com.digitalpantry

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun RecipesScreen(s: Store, onOpen: (Recipe) -> Unit, onAdd: () -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    fun suggest() {
        busy = true
        s.setSuggestions(emptyList())
        scope.launch {
            try { Gemini.suggest(s) { s.addSuggestion(it) } } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Something went wrong", Toast.LENGTH_LONG).show()
            }
            busy = false
        }
    }

    // Built-in recipes only show when the pantry covers at least half of them.
    val starters = STARTERS.map { r -> r to r.ings.count { s.has(it) } }
        .filter { (r, n) -> n > 0 && n * 2 >= r.ings.size }
        .sortedByDescending { (r, n) -> n.toFloat() / r.ings.size }
        .map { it.first }
    val list = if (s.apiKey.isBlank()) starters else s.suggestions.filter { s.rating(it.title) != false }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Logo() }
        item { Heading("Cook tonight", "Ideas made from what you've got") }
        item { DietBar(s, onSettings) }
        when {
            s.items.isEmpty() -> item {
                Empty("🥕", "Your pantry's empty", "Add some food first and I'll come up with recipes that use it.") {
                    PopButton("Add food", onAdd, icon = Icons.Rounded.Add)
                }
            }
            s.apiKey.isBlank() -> {
                item {
                    Sticker(Modifier.fillMaxWidth(), bg = pal.pop) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Turn on AI recipes ✨", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, color = Color(0xFF15172B))
                            Text("Add your free Gemini key and I'll invent recipes from your pantry, learn what you like and plan your week.", color = Color(0xFF3A3D55))
                            PopButton("Open Settings", onSettings, small = true, bg = pal.surface, fg = pal.ink)
                        }
                    }
                }
                if (list.isEmpty()) item { Text("None of the basic recipes match your pantry yet.", color = pal.muted, modifier = Modifier.padding(8.dp)) }
            }
            else -> item {
                PopButton(
                    if (busy) "Thinking…" else if (s.suggestions.isEmpty()) "Suggest recipes" else "New ideas",
                    { if (!busy) suggest() }, Modifier.fillMaxWidth(), icon = Icons.Rounded.AutoAwesome, enabled = !busy,
                )
            }
        }
        if (s.items.isNotEmpty()) {
            if (s.apiKey.isNotBlank() && list.isEmpty() && !busy) item {
                Text("Tap the button and I'll suggest a few dishes.", color = pal.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(16.dp))
            }
            items(list, key = { it.id }) { r -> RecipeCard(s, r, ai = s.apiKey.isNotBlank()) { onOpen(r) } }
            if (busy) item { Loading(if (list.isEmpty()) "Looking through your pantry…" else "More coming…") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DietBar(s: Store, onSettings: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (s.diets.isEmpty()) Chip("🥗 Any diet", false, onSettings)
        else s.diets.forEach { Chip(it, true, onSettings) }
        Chip("🍽️ For ${s.servings}", false, onSettings)
    }
}

@Composable
fun Thumbs(s: Store, r: Recipe, onDislike: () -> Unit = {}) {
    val ctx = LocalContext.current
    val rating = s.rating(r.title)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThumbButton(Icons.Rounded.ThumbUp, rating == true, pal.up) {
            s.rate(r, true)
            if (s.rating(r.title) == true) Toast.makeText(ctx, "Noted — more like this 👍", Toast.LENGTH_SHORT).show()
        }
        ThumbButton(Icons.Rounded.ThumbDown, rating == false, pal.accent) {
            s.rate(r, false)
            if (s.rating(r.title) == false) { Toast.makeText(ctx, "Got it — fewer like this", Toast.LENGTH_SHORT).show(); onDislike() }
        }
    }
}

@Composable
private fun ThumbButton(icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(if (on) color else pal.surface)
            .border(2.dp, if (on) pal.ink else pal.line, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = if (on) Color.White else pal.muted, modifier = Modifier.size(20.dp)) }
}

@Composable
fun RecipeCard(s: Store, r: Recipe, ai: Boolean, dayTag: String? = null, onClick: () -> Unit) {
    val have = r.ings.count { s.has(it) }
    Sticker(Modifier.fillMaxWidth(), onClick = onClick) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EmojiBadge(r.emoji, 52.dp, pal.pop)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    if (dayTag != null) Text(dayTag.uppercase(Locale.UK), color = pal.accent, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                    Text(r.title, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, lineHeight = 21.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("⏱ ${r.minutes} min", pal.soft, pal.ink)
                if (r.kcal > 0) Pill("🔥 ${r.kcal} kcal", pal.soft, pal.ink)
                Pill("$have/${r.ings.size} in pantry", if (have == r.ings.size) pal.up else pal.soft, if (have == r.ings.size) Color.White else pal.ink)
            }
            if (r.why.isNotBlank()) Text(r.why, color = pal.muted, fontSize = 14.sp)
            if (ai) Row(verticalAlignment = Alignment.CenterVertically) {
                Thumbs(s, r)
                Spacer(Modifier.weight(1f))
                PopButton("Cook", onClick, small = true, icon = Icons.Rounded.Restaurant)
            }
        }
    }
}

/** Full recipe: nutrition, ingredients, steps, rating and "start cooking". */
@Composable
fun RecipePopup(s: Store, r: Recipe, onClose: () -> Unit, onCook: (Recipe) -> Unit) {
    val ctx = LocalContext.current
    var steps by remember(r.id) { mutableStateOf(r.steps) }
    var failed by remember(r.id) { mutableStateOf(false) }
    // AI recipes arrive as cards; the method is written when the recipe is opened.
    LaunchedEffect(r.id, failed) {
        if (steps.isEmpty() && !failed) {
            try {
                val m = Gemini.method(s, r); steps = m; s.saveSteps(r.id, m)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true; Toast.makeText(ctx, e.message ?: "Couldn't get the method", Toast.LENGTH_LONG).show()
            }
        }
    }
    Popup(onClose) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EmojiBadge(r.emoji, 60.dp, pal.pop)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(r.title, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 23.sp, lineHeight = 25.sp)
                Text("${r.minutes} min · serves ${r.servings}", color = pal.muted)
            }
        }
        if (r.why.isNotBlank()) Text(r.why, color = pal.muted)
        if (r.kcal > 0) {
            Text("Per serving", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Nutrient(Modifier.weight(1f), "${r.kcal}", "kcal")
                Nutrient(Modifier.weight(1f), "${r.protein}g", "protein")
                Nutrient(Modifier.weight(1f), "${r.carbs}g", "carbs")
                Nutrient(Modifier.weight(1f), "${r.fat}g", "fat")
            }
        }
        Text("Ingredients", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
        r.ings.forEach { ing ->
            val ok = s.has(ing)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (ok) "✓" else "+", color = if (ok) pal.up else pal.accent, fontWeight = FontWeight.ExtraBold, modifier = Modifier.width(22.dp))
                Text(ing.name.replaceFirstChar { it.titlecase(Locale.UK) }, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                if (ing.amount != null) Text(Units.show(ing.amount, ing.unit), color = pal.muted)
                if (!ok) Pill("buy", pal.accent, pal.accentInk, Modifier.padding(start = 6.dp))
            }
        }
        Text("Method", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
        if (steps.isEmpty()) {
            if (failed) OutlineButton("Try again", { failed = false }, small = true, icon = Icons.Rounded.Refresh)
            else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), color = pal.accent, strokeWidth = 3.dp)
                Text("Writing the method…", color = pal.muted)
            }
        }
        steps.forEachIndexed { i, step ->
            Row {
                Box(Modifier.size(26.dp).clip(CircleShape).background(pal.ink), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = pal.bg, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                }
                Text(step, modifier = Modifier.padding(start = 10.dp).weight(1f))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!r.id.startsWith("s-")) Thumbs(s, r, onDislike = onClose)
            Spacer(Modifier.weight(1f))
            PopButton("Start cooking", { onCook(r.copy(steps = steps)) }, icon = Icons.Rounded.Restaurant, enabled = steps.isNotEmpty())
        }
    }
}

@Composable
private fun Nutrient(modifier: Modifier, value: String, label: String) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(pal.soft).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        Text(label, color = pal.muted, fontSize = 12.sp)
    }
}
