package com.digitalpantry

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(applicationContext)
        setContent { AppTheme(store.theme) { App(store) } }
    }
}

@Composable
fun App(s: Store) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Recipe?>(null) }
    var cooking by remember { mutableStateOf<Recipe?>(null) }

    Scaffold(
        containerColor = pal.bg,
        bottomBar = { BottomTabs(tab) { tab = it } },
        floatingActionButton = { if (tab == 0 && s.items.isNotEmpty()) PopButton("Add food", { adding = true }, icon = Icons.Rounded.Add) },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            AnimatedContent(tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") { t ->
                when (t) {
                    0 -> PantryScreen(s) { adding = true }
                    1 -> RecipesScreen(s, { open = it }, { tab = 0; adding = true }, { tab = 3 })
                    2 -> PlanScreen(s, { open = it }, { tab = 3 })
                    else -> SettingsScreen(s)
                }
            }
        }
    }

    if (adding) AddFlow(s) { adding = false }
    open?.let { r -> RecipePopup(s, r, onClose = { open = null }, onCook = { full -> open = null; cooking = full }) }
    cooking?.let { r -> CookMode(s, r) { cooking = null } }
}

@Composable
private fun BottomTabs(tab: Int, onTab: (Int) -> Unit) {
    val p = pal
    val tabs = listOf(
        Triple("Pantry", Icons.Rounded.Kitchen, 0),
        Triple("Recipes", Icons.Rounded.RestaurantMenu, 1),
        Triple("Plan", Icons.Rounded.CalendarMonth, 2),
        Triple("Settings", Icons.Rounded.Settings, 3),
    )
    Column(Modifier.fillMaxWidth().background(p.surface).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(p.ink))
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceAround) {
            tabs.forEach { (label, icon, i) -> TabItem(label, icon, tab == i) { onTab(i) } }
        }
    }
}

@Composable
private fun TabItem(label: String, icon: ImageVector, on: Boolean, onClick: () -> Unit) {
    val p = pal
    Column(
        Modifier.clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.clip(CircleShape).background(if (on) p.pop else Color.Transparent)
                .border(2.dp, if (on) p.ink else Color.Transparent, CircleShape)
                .padding(horizontal = 18.dp, vertical = 5.dp),
        ) { Icon(icon, label, tint = if (on) Color(0xFF15172B) else p.muted) }
        Text(label, fontSize = 12.sp, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold, color = if (on) p.ink else p.muted)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(s: Store) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(s.apiKey) }
    var show by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var avoid by remember { mutableStateOf(s.avoid) }
    var staples by remember { mutableStateOf(s.staples) }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Logo() }
        item { Heading("Settings", "Make it yours") }
        item {
            SettingCard("✨ Gemini AI", "Reads receipts, suggests recipes and plans your week. Google's key is free — paste it here. It stays on this phone.") {
                OutlinedTextField(
                    key, { key = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Gemini API key") }, singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton({ show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Show key") }
                    },
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = pal.ink, unfocusedBorderColor = pal.line, focusedLabelColor = pal.ink, cursorColor = pal.accent),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PopButton(if (testing) "Checking…" else "Save & test", {
                        s.updateKey(key); testing = true
                        scope.launch {
                            val msg = try { "Connected ✓ (${Gemini.test(s)})" } catch (e: Exception) { e.message ?: "Didn't work" }
                            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show(); testing = false
                        }
                    }, small = true, enabled = key.isNotBlank() && !testing, icon = Icons.Rounded.Key)
                    OutlineButton("Get a free key", {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
                    }, small = true, icon = Icons.Rounded.OpenInNew)
                }
                var quality by remember { mutableStateOf(s.pref("quality").ifBlank { "quick" }) }
                Text("Recipe ideas", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("⚡ Quick", quality == "quick", { quality = "quick"; s.setPref("quality", "quick") })
                    Chip("🧠 Best (slower)", quality == "best", { quality = "best"; s.setPref("quality", "best") })
                }
                Text(if (s.apiKey.isBlank()) "Not set up yet" else "Key saved", color = if (s.apiKey.isBlank()) pal.accent else pal.up, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }
        item {
            SettingCard("🥗 Dietary needs", "Recipes and meal plans will always follow these.") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DIETS.forEach { d -> Chip(d, d in s.diets, { s.toggleDiet(d) }) }
                }
                Field(avoid, { avoid = it; s.updateAvoid(it) }, "Never use (allergies, dislikes)", placeholder = "e.g. mushrooms, coriander", singleLine = false)
            }
        }
        item {
            SettingCard("🍽️ Cooking for", "How many people recipes should serve.") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    OutlineButton("−", { s.updateServings(s.servings - 1) }, small = true)
                    Text("${s.servings}", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp)
                    OutlineButton("+", { s.updateServings(s.servings + 1) }, small = true)
                }
            }
        }
        item {
            SettingCard("🧂 Always in the cupboard", "Things recipes can use without them being in your pantry list.") {
                Field(staples, { staples = it; s.updateStaples(it) }, "Staples", singleLine = false)
            }
        }
        item {
            val likes = s.feedback.count { it.liked }
            val dislikes = s.feedback.size - likes
            SettingCard("👍 Your taste", "Thumbs up and down teach the AI what you enjoy.") {
                Text("$likes liked · $dislikes disliked", fontWeight = FontWeight.Bold)
                if (s.feedback.isNotEmpty()) OutlineButton("Reset taste", { s.resetTaste() }, small = true, icon = Icons.Rounded.Refresh)
            }
        }
        item {
            SettingCard("🎨 Appearance", null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Auto", "Light", "Dark").forEachIndexed { i, label -> Chip(label, s.theme == i, { s.updateTheme(i) }) }
                }
            }
        }
        item { Text("Digital Pantry 2.0 · barcode data from Open Food Facts", color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(8.dp)) }
    }
}

@Composable
private fun SettingCard(title: String, sub: String?, content: @Composable ColumnScope.() -> Unit) {
    Sticker(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            if (sub != null) Text(sub, color = pal.muted, fontSize = 14.sp)
            content()
        }
    }
}
