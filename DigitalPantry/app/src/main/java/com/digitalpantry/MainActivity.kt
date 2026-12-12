package com.digitalpantry

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val store = Store(applicationContext)
        if (store.notify) Notify.schedule(applicationContext)
        setContent { AppTheme(store.theme) { App(store) } }
    }
}

@Composable
fun App(s: Store) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Recipe?>(null) }
    var cooking by remember { mutableStateOf<Recipe?>(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sync = remember { Sync(ctx.applicationContext, s, scope) }
    val owner = LocalLifecycleOwner.current

    // While the app is open, check for changes from the other phones every 15 seconds.
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { sync.pull(); delay(15_000) }
        }
    }

    Scaffold(
        containerColor = pal.bg,
        bottomBar = { BottomTabs(tab) { tab = it } },
        floatingActionButton = { if (tab == 0 && s.items.isNotEmpty()) PopButton("Add food", { adding = true }, icon = Icons.Rounded.Add) },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            AnimatedContent(tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") { t ->
                when (t) {
                    0 -> PantryScreen(s) { adding = true }
                    1 -> RecipesScreen(s, { open = it }, { tab = 0; adding = true }, { tab = 4 })
                    2 -> PlanScreen(s, { open = it }, { tab = 4 }, { tab = 1 })
                    3 -> ShoppingScreen(s)
                    else -> SettingsScreen(s, sync)
                }
            }
        }
    }

    if (adding) AddFlow(s) { adding = false }
    open?.let { r -> RecipePopup(s, r, onClose = { open = null }, onCook = { full -> open = null; cooking = full }) }
    cooking?.let { r -> CookMode(s, r) { cooking = null } }
    if (s.ranOut.isNotEmpty() && cooking == null) RestockPopup(s)
}

/** "You've run out of milk — add it to the shopping list?" */
@Composable
private fun RestockPopup(s: Store) {
    val list = s.ranOut.distinctBy { it.name.lowercase() }
    val on = remember(list.size) { mutableStateListOf(*Array(list.size) { true }) }
    Popup({ s.removeRanOut() }, if (list.size == 1) "Run out of ${list[0].name.lowercase()}?" else "Run out of these?") {
        Text("Add to your shopping list so you don't forget.", color = pal.muted)
        list.forEachIndexed { i, it ->
            Row(Modifier.fillMaxWidth().clickable { on[i] = !on[i] }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(on[i], { v -> on[i] = v }, colors = CheckboxDefaults.colors(checkedColor = pal.accent, checkmarkColor = pal.accentInk))
                Text(it.emoji, fontSize = 20.sp)
                Text(it.name, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton({ s.removeRanOut() }) { Text("No thanks", color = pal.muted, fontWeight = FontWeight.Bold) }
            PopButton("Add to list", {
                list.forEachIndexed { i, it -> if (on[i]) s.addShop(it.name, null, it.unit) }
                s.removeRanOut()
            }, icon = Icons.Rounded.AddShoppingCart, enabled = on.any { it })
        }
    }
}

@Composable
private fun BottomTabs(tab: Int, onTab: (Int) -> Unit) {
    val p = pal
    val tabs = listOf(
        Triple("Pantry", Icons.Rounded.Kitchen, 0),
        Triple("Recipes", Icons.Rounded.RestaurantMenu, 1),
        Triple("Plan", Icons.Rounded.CalendarMonth, 2),
        Triple("Shop", Icons.Rounded.ShoppingCart, 3),
        Triple("Settings", Icons.Rounded.Settings, 4),
    )
    Column(Modifier.fillMaxWidth().background(p.surface).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(p.ink))
        // Extra side and bottom room so curved screen corners don't clip the outer tabs.
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            tabs.forEach { (label, icon, i) -> TabItem(label, icon, tab == i) { onTab(i) } }
        }
    }
}

@Composable
private fun TabItem(label: String, icon: ImageVector, on: Boolean, onClick: () -> Unit) {
    val p = pal
    Column(
        Modifier.clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.clip(CircleShape).background(if (on) p.pop else Color.Transparent)
                .border(2.dp, if (on) p.ink else Color.Transparent, CircleShape)
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) { Icon(icon, label, tint = if (on) Color(0xFF15172B) else p.muted) }
        Text(label, fontSize = 11.sp, maxLines = 1, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold, color = if (on) p.ink else p.muted)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(s: Store, sync: Sync) {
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
        item { SyncCard(sync) }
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
            SettingCard("🏷️ Recipe cards", "What to show under each recipe's name.") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CARD_INFO.forEach { c -> Chip(c, c in s.cardInfo, { s.toggleCardInfo(c) }) }
                }
            }
        }
        item {
            val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                s.updateNotify(ok)
                if (ok) Notify.schedule(ctx) else Toast.makeText(ctx, "Notifications are blocked for this app in Android settings.", Toast.LENGTH_LONG).show()
            }
            SettingCard("🔔 Use-by alerts", "A reminder at 9am when something goes off tomorrow.") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("On", s.notify, {
                        if (Build.VERSION.SDK_INT >= 33 && !Notify.allowed(ctx)) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else { s.updateNotify(true); Notify.schedule(ctx) }
                    })
                    Chip("Off", !s.notify, { s.updateNotify(false); Notify.cancel(ctx) })
                }
            }
        }
        item {
            SettingCard("🛒 Supermarket", "Prices on your shopping list come from here.") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SUPERMARKETS.forEach { m -> Chip(m, s.supermarket == m, { s.updateSupermarket(m) }) }
                }
            }
        }
        item {
            SettingCard("🎨 Appearance", null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Auto", "Light", "Dark").forEachIndexed { i, label -> Chip(label, s.theme == i, { s.updateTheme(i) }) }
                }
            }
        }
        item { Text("Digital Pantry 3.0 · barcode data from Open Food Facts", color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(8.dp)) }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SyncCard(sync: Sync) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf(sync.email) }
    var password by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    var server by remember { mutableStateOf(sync.url) }
    var anon by remember { mutableStateOf(sync.key) }

    fun go(block: suspend () -> String) {
        busy = true
        scope.launch {
            val msg = try { block() } catch (e: Exception) { e.message ?: "Something went wrong" }
            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show(); busy = false
        }
    }

    SettingCard("☁️ Sync & household", "Share one pantry, shopping list and plan across phones.") {
        when {
            !sync.configured -> {
                Text("Enter your Supabase project details (Project Settings → API).", color = pal.muted, fontSize = 14.sp)
                Field(server, { server = it }, "Project URL", placeholder = "https://xxxx.supabase.co")
                Field(anon, { anon = it }, "anon public key")
                PopButton("Save", { sync.setServer(server, anon) }, small = true, enabled = server.startsWith("https://") && anon.length > 20)
            }
            !sync.signedIn -> {
                Field(email, { email = it.trim() }, "Email")
                OutlinedTextField(
                    password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = pal.ink, unfocusedBorderColor = pal.line, cursorColor = pal.accent),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PopButton(if (busy) "…" else "Sign in", { go { sync.signIn(email, password) } }, small = true, enabled = !busy && email.contains("@") && password.length >= 6)
                    OutlineButton("Create account", { if (!busy && email.contains("@") && password.length >= 6) go { sync.signUp(email, password) } }, small = true)
                }
                Text("Password needs 6+ characters.", color = pal.muted, fontSize = 12.sp)
            }
            !sync.inHousehold -> {
                Text("Signed in as ${sync.email}", fontWeight = FontWeight.Bold)
                PopButton("Start a household", { go { sync.create() } }, Modifier.fillMaxWidth(), small = true, enabled = !busy, icon = Icons.Rounded.Home)
                Text("…or join your partner's with their code:", color = pal.muted, fontSize = 14.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { Field(joinCode, { joinCode = it.uppercase().take(6) }, "Invite code") }
                    PopButton("Join", { go { sync.join(joinCode) } }, small = true, enabled = !busy && joinCode.length == 6)
                }
                TextButton({ sync.signOut() }) { Text("Sign out", color = pal.muted, fontWeight = FontWeight.Bold) }
            }
            else -> {
                LaunchedEffect(Unit) { runCatching { sync.refreshMembers() } }
                Sticker(Modifier.fillMaxWidth(), bg = pal.pop, shadow = 3.dp) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Invite code", color = Color(0xFF3A3D55), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(sync.code, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, color = Color(0xFF15172B), letterSpacing = 4.sp)
                        Text("Your partner signs in on their phone and enters this code.", color = Color(0xFF3A3D55), fontSize = 13.sp)
                    }
                }
                if (sync.members.isNotEmpty()) Text("👥 " + sync.members.joinToString(", "), fontSize = 14.sp)
                Text(
                    sync.status.ifBlank {
                        if (sync.lastSync == 0L) "Not synced yet"
                        else "Synced " + android.text.format.DateUtils.getRelativeTimeSpanString(sync.lastSync).toString().lowercase()
                    },
                    color = if (sync.status.isBlank()) pal.up else pal.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PopButton(if (busy) "Syncing…" else "Sync now", { go { sync.syncNow() } }, small = true, enabled = !busy, icon = Icons.Rounded.Sync)
                    OutlineButton("Share code", {
                        val text = "Join my Digital Pantry household with code ${sync.code}"
                        ctx.startActivity(android.content.Intent.createChooser(
                            android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text), "Share code"))
                    }, small = true, icon = Icons.Rounded.Share)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton({ go { sync.leave() } }) { Text("Leave household", color = pal.muted, fontWeight = FontWeight.Bold) }
                    TextButton({ sync.signOut() }) { Text("Sign out", color = pal.muted, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}
