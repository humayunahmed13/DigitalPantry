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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecipesScreen(s: Store, onOpen: (Recipe) -> Unit, onAdd: () -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var searched by rememberSaveable { mutableStateOf("") }
    val filters = remember { mutableStateListOf<String>() }
    var importing by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun go(label: String, block: suspend () -> Unit) {
        job?.cancel()
        busy = true
        s.setSuggestions(emptyList())
        searched = label
        job = scope.launch {
            try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Something went wrong", Toast.LENGTH_LONG).show()
            }
            busy = false
        }
    }
    fun suggest() = go("") { Gemini.suggest(s, filters.toList()) { s.addSuggestion(it) } }
    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        if (s.apiKey.isBlank()) { Toast.makeText(ctx, "Add your Gemini key in Settings to search recipes.", Toast.LENGTH_LONG).show(); return }
        go(q) { Gemini.search(s, q, filters.toList()) { s.addSuggestion(it) } }
    }

    // Photo of a recipe -> saved to favourites as "my recipe".
    val photo = remember { java.io.File(ctx.cacheDir, "recipe.jpg") }
    val photoUri = remember { androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fp", photo) }
    var reading by remember { mutableStateOf(false) }
    fun readRecipe(uri: android.net.Uri) {
        importing = false; reading = true
        scope.launch {
            try {
                val r = Gemini.importRecipe(ctx, s, uri)
                s.addFavourite(r)
                Toast.makeText(ctx, "Saved to your favourites ❤️", Toast.LENGTH_SHORT).show()
                onOpen(r)
            } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Couldn't read that recipe", Toast.LENGTH_LONG).show()
            }
            reading = false
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) readRecipe(photoUri) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) readRecipe(uri) }

    val favMode = "❤️ Favourites" in filters
    val starters = STARTERS.map { r -> r to r.ings.count { s.has(it) } }
        .filter { (r, n) -> n > 0 && n * 2 >= r.ings.size }
        .sortedByDescending { (r, n) -> n.toFloat() / r.ings.size }
        .map { it.first }
    val base = when {
        favMode -> s.favourites.toList()
        s.apiKey.isBlank() -> starters
        else -> s.suggestions.filter { s.rating(it.title) != false }
    }
    // Filters also apply locally, so older ideas that don't fit are hidden.
    val list = base.filter { r -> filters.all { r.matches(it) || (it == "🍰 Dessert" && busy) } }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Logo() }
        item { Heading("Recipe ideas", "Browse ideas, then add the ones you like to your plan") }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Field(query, { query = it }, "Search recipes", placeholder = "e.g. chicken curry, pancakes") }
                Spacer(Modifier.width(8.dp))
                PopButton("Go", { search() }, small = true, icon = Icons.Rounded.Search)
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RECIPE_FILTERS.forEach { f -> Chip(f, f in filters, { if (f in filters) filters.remove(f) else filters.add(f) }) }
            }
        }
        item { DietBar(s, onSettings) }
        when {
            favMode -> item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton("Import from photo", { importing = true }, small = true, icon = Icons.Rounded.PhotoCamera)
                    OutlineButton("Write one", { writing = true }, small = true, icon = Icons.Rounded.Edit)
                }
            }
            s.items.isEmpty() && searched.isEmpty() -> item {
                Empty("🥕", "Your pantry's empty", "Add some food and I'll come up with recipes that use it — or search for any recipe above.") {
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PopButton(
                        if (busy) "Thinking…" else if ("🍰 Dessert" in filters) "Suggest desserts" else "Suggest from my pantry",
                        { if (!busy) suggest() }, Modifier.weight(1f), icon = Icons.Rounded.AutoAwesome, enabled = !busy,
                    )
                    OutlineButton("Photo", { importing = true }, small = true, icon = Icons.Rounded.PhotoCamera)
                }
            }
        }
        if (searched.isNotEmpty() && !favMode) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Results for “$searched”", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton({ searched = ""; query = ""; s.setSuggestions(emptyList()) }) { Text("Clear", color = pal.accent, fontWeight = FontWeight.Bold) }
            }
        }
        if (reading) item { Loading("Reading the recipe…") }
        if (favMode && list.isEmpty()) item {
            Empty("❤️", "No favourites yet", "Tap the heart on any recipe, or import one from a photo of a cookbook or card.")
        }
        if (s.apiKey.isNotBlank() && !favMode && list.isEmpty() && !busy && s.items.isNotEmpty()) item {
            Text(
                if (base.isNotEmpty()) "None of these match your filters — tap Suggest for new ideas." else "Tap Suggest and I'll come up with a few dishes.",
                color = pal.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
        }
        items(list, key = { it.id }) { r -> RecipeCard(s, r, ai = s.apiKey.isNotBlank() || favMode) { onOpen(r) } }
        if (busy) item { Loading(if (list.isEmpty()) "Looking for recipes…" else "More coming…") }
    }

    if (writing) RecipeEditor(s) { r -> writing = false; if (r != null) onOpen(r) }
    if (importing) Popup({ importing = false }, "Import a recipe") {
        Text("Snap a page from a cookbook, a magazine, a screen or a handwritten card. I'll copy it into your favourites.", color = pal.muted)
        PopButton("Take a photo", {
            if (s.apiKey.isBlank()) Toast.makeText(ctx, "Add your Gemini key in Settings first.", Toast.LENGTH_LONG).show() else camera.launch(photoUri)
        }, Modifier.fillMaxWidth(), icon = Icons.Rounded.PhotoCamera)
        OutlineButton("Choose from photos", {
            if (s.apiKey.isBlank()) Toast.makeText(ctx, "Add your Gemini key in Settings first.", Toast.LENGTH_LONG).show()
            else gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }, Modifier.fillMaxWidth(), icon = Icons.Rounded.PhotoLibrary)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecipeCard(s: Store, r: Recipe, ai: Boolean, dayTag: String? = null, onClick: () -> Unit) {
    val have = r.ings.count { s.has(it) }
    Sticker(Modifier.fillMaxWidth(), onClick = onClick) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EmojiBadge(r.emoji, 52.dp, if (r.isDessert) pal.soft else pal.pop)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    if (dayTag != null) Text(dayTag.uppercase(Locale.UK), color = pal.accent, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                    Text(r.title, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, lineHeight = 21.sp)
                }
                Heart(s, r)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                s.cardInfo.forEach { info ->
                    when (info) {
                        "Time" -> Pill("⏱ ${r.minutes} min", pal.soft, pal.ink)
                        "Calories" -> if (r.kcal > 0) Pill("🔥 ${r.kcal} kcal", pal.soft, pal.ink)
                        "Pantry match" -> Pill("$have/${r.ings.size} in pantry", if (have == r.ings.size) pal.up else pal.soft, if (have == r.ings.size) Color.White else pal.ink)
                        "Protein" -> if (r.kcal > 0) Pill("💪 ${r.protein}g protein", if (r.protein >= 30) pal.pop else pal.soft, if (r.protein >= 30) Color(0xFF15172B) else pal.ink)
                        "Carbs" -> if (r.kcal > 0) Pill("🍞 ${r.carbs}g carbs", pal.soft, pal.ink)
                        "Fat" -> if (r.kcal > 0) Pill("🧈 ${r.fat}g fat", pal.soft, pal.ink)
                        else -> {}
                    }
                }
                if (r.isMine) Pill("My recipe", pal.ink, pal.bg)
            }
            if (r.why.isNotBlank()) Text(r.why, color = pal.muted, fontSize = 14.sp)
            if (ai) Row(verticalAlignment = Alignment.CenterVertically) {
                if (!r.isMine) Thumbs(s, r)
                Spacer(Modifier.weight(1f))
                PlanButton(s, r)
            }
        }
    }
}

@Composable
fun PlanButton(s: Store, r: Recipe) {
    val ctx = LocalContext.current
    val added = s.inPlan(r)
    if (added) PopButton("In plan", {
        s.togglePlan(r); Toast.makeText(ctx, "Removed from this week's plan", Toast.LENGTH_SHORT).show()
    }, small = true, icon = Icons.Rounded.Check, bg = pal.up, fg = Color.White)
    else PopButton("Add to plan", {
        s.togglePlan(r); Toast.makeText(ctx, "Added to this week's plan 🗓️", Toast.LENGTH_SHORT).show()
    }, small = true, icon = Icons.Rounded.CalendarMonth)
}

@Composable
fun Heart(s: Store, r: Recipe) {
    val on = s.isFav(r)
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable { s.toggleFav(r) },
        contentAlignment = Alignment.Center,
    ) { Icon(if (on) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Favourite", tint = if (on) pal.accent else pal.muted) }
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
            Heart(s, r)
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
        val missing = r.ings.filter { !s.has(it) }
        if (missing.isNotEmpty()) {
            OutlineButton("Add ${missing.size} missing to shopping list", {
                missing.forEach { s.addShop(it.name, it.amount, it.unit, from = r.title) }
                Toast.makeText(ctx, "Added to your shopping list 🛒", Toast.LENGTH_SHORT).show()
            }, small = true, icon = Icons.Rounded.AddShoppingCart)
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
            if (!r.id.startsWith("s-") && !r.isMine) Thumbs(s, r, onDislike = onClose)
            Box(
                Modifier.padding(start = 8.dp).size(40.dp).clip(CircleShape).clickable {
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, r.copy(steps = steps).shareText())
                    ctx.startActivity(android.content.Intent.createChooser(send, "Share recipe"))
                },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Share, "Share", tint = pal.muted) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            if (!r.id.startsWith("plan-")) PlanButton(s, r)
            PopButton("Cook", { onCook(r.copy(steps = steps)) }, small = true, icon = Icons.Rounded.Restaurant, enabled = steps.isNotEmpty())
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

/** Type in your own recipe. Ingredients one per line, e.g. "200 g chicken" or "2 onions". */
@Composable
fun RecipeEditor(s: Store, onDone: (Recipe?) -> Unit) {
    var title by remember { mutableStateOf("") }
    var emoji by remember { mutableStateOf("🍲") }
    var minutes by remember { mutableStateOf("30") }
    var servings by remember { mutableStateOf(s.servings) }
    var ings by remember { mutableStateOf("") }
    var steps by remember { mutableStateOf("") }
    var dessert by remember { mutableStateOf(false) }

    Popup({ onDone(null) }, "Write a recipe") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(76.dp)) { Field(emoji, { emoji = it.take(2) }, "Icon") }
            Spacer(Modifier.width(8.dp))
            Field(title, { title = it }, "Recipe name", placeholder = "e.g. Mum's chicken curry")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.width(110.dp)) { Field(minutes, { minutes = it.filter { c -> c.isDigit() } }, "Minutes", number = true) }
            Text("Serves", fontWeight = FontWeight.Bold)
            Stepper(servings, 1, 12) { servings = it }
        }
        Chip("🍰 It's a dessert", dessert, { dessert = !dessert })
        Field(ings, { ings = it }, "Ingredients (one per line)", singleLine = false, placeholder = "500 g chicken thighs\n2 onions\n1 tbsp curry powder")
        Field(steps, { steps = it }, "Method (one step per line)", singleLine = false, placeholder = "Fry the onions until soft.\nAdd the chicken…")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton({ onDone(null) }) { Text("Cancel", color = pal.muted, fontWeight = FontWeight.Bold) }
            PopButton("Save", {
                val parsed = ings.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { parseIngredient(s, it) }
                val r = Recipe(
                    "fav-${System.currentTimeMillis()}", title.trim(), emoji.ifBlank { "🍲" }, minutes.toIntOrNull() ?: 30, servings,
                    parsed, steps.lines().map { it.trim() }.filter { it.isNotEmpty() }, 0, 0, 0, 0,
                    listOf("my recipe") + if (dessert) listOf("dessert") else emptyList(), "",
                )
                s.addFavourite(r); onDone(r)
            }, icon = Icons.Rounded.Check, enabled = title.isNotBlank() && ings.isNotBlank())
        }
    }
}

/** "200 g chicken", "2 onions", "1.5kg potatoes" -> an ingredient linked to the pantry if it's there. */
fun parseIngredient(s: Store, line: String): Ing {
    val m = Regex("""^([\d.,/]+)\s*(kg|g|ml|l|tbsp|tsp|cups?|pcs|x)?\b\s*(?:of\s+)?(.+)$""", RegexOption.IGNORE_CASE).find(line)
    val name = (m?.groupValues?.get(3) ?: line).trim()
    val qty = m?.groupValues?.get(1)?.replace(",", ".")?.let { q ->
        if (q.contains("/")) q.split("/").let { (a, b) -> (a.toDoubleOrNull() ?: 0.0) / (b.toDoubleOrNull() ?: 1.0) } else q.toDoubleOrNull()
    }
    val norm = qty?.let { Units.norm(it, m.groupValues[2].ifBlank { "pcs" }) }
    val item = s.items.firstOrNull { it.name.contains(name, true) || name.contains(it.name, true) }
    return Ing(name, norm?.first, norm?.second ?: "pcs", item?.id)
}

/** Pick from favourites and your own recipes to add to the plan. */
@Composable
fun FavouritesPicker(s: Store, onWrite: () -> Unit, onClose: () -> Unit) {
    Popup(onClose, "Add to this week") {
        OutlineButton("Write a new recipe", onWrite, Modifier.fillMaxWidth(), small = true, icon = Icons.Rounded.Edit)
        if (s.favourites.isEmpty()) Text("No favourites yet. Tap ❤️ on any recipe, import one from a photo, or write your own.", color = pal.muted)
        s.favourites.forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.emoji, fontSize = 22.sp)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(r.title, fontWeight = FontWeight.Bold, maxLines = 2)
                    Text((if (r.isMine) "My recipe · " else "") + "${r.minutes} min", color = pal.muted, fontSize = 13.sp)
                }
                PlanButton(s, r)
            }
        }
    }
}
