package com.digitalpantry

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

data class Item(val id: Long, val name: String, val qty: Int, val exp: Long, val score: Int)
data class Recipe(val name: String, val ings: List<String>, val steps: String, val mine: Boolean = false)

// keyword, health score (0-100), shelf life in days
val FOODS = ("apple,90,14;banana,85,5;spinach,95,5;broccoli,92,7;carrot,90,21;tomato,85,7;onion,80,30;potato,70,30;" +
    "garlic,80,60;lettuce,90,6;chicken,65,3;beef,45,3;salmon,85,2;egg,75,21;milk,60,7;yogurt,70,10;cheese,40,21;" +
    "butter,25,30;bread,50,5;rice,60,365;pasta,55,365;oat,88,180;bean,90,365;lentil,92,365;pepper,88,7;cucumber,90,7;" +
    "mushroom,85,5;lemon,85,21;oil,45,365;sugar,8,730;chocolate,25,180;chip,15,90;soda,5,180;cereal,40,180;bacon,20,10;" +
    "sausage,25,7;tuna,80,730;flour,55,365;cream,30,7;ice cream,12,90;cookie,15,60;nut,85,120;strawberr,90,5")
    .split(";").map { it.split(",") }.map { Triple(it[0], it[1].toInt(), it[2].toLong()) }

val BASE = listOf(
    Recipe("Veggie omelette", listOf("egg", "spinach", "onion", "cheese"), "Whisk eggs. Sauté onion and spinach, add eggs and cheese, fold."),
    Recipe("Tomato garlic pasta", listOf("pasta", "tomato", "garlic", "oil"), "Boil pasta. Fry garlic in oil, add tomato, simmer 10 min, toss."),
    Recipe("Chicken stir-fry", listOf("chicken", "pepper", "broccoli", "rice"), "Cook rice. Stir-fry chicken, then vegetables, 6–8 min."),
    Recipe("Egg fried rice", listOf("rice", "egg", "carrot", "onion"), "Fry onion and carrot, scramble eggs, add cooked rice."),
    Recipe("Banana oat porridge", listOf("oat", "banana", "milk"), "Simmer oats in milk 5 min, top with banana."),
    Recipe("Lentil soup", listOf("lentil", "carrot", "onion", "tomato"), "Sauté veg, add lentils, tomato and water. Simmer 25 min."),
    Recipe("Lemon baked salmon", listOf("salmon", "broccoli", "lemon"), "Bake salmon with lemon at 200°C for 12 min. Steam broccoli."),
    Recipe("Yogurt fruit bowl", listOf("yogurt", "apple", "banana", "nut"), "Layer yogurt with chopped fruit and nuts.")
)

fun info(n: String) = FOODS.filter { n.lowercase().contains(it.first) }.maxByOrNull { it.first.length }
fun today() = LocalDate.now().toEpochDay()

class Store(c: Context) {
    private val p = c.getSharedPreferences("dp", 0)
    val items = mutableStateListOf<Item>()
    val recipes = mutableStateListOf<Recipe>()
    init {
        runCatching { JSONArray(p.getString("i", "[]")).let { a -> for (k in 0 until a.length()) a.getJSONObject(k).let {
            items += Item(it.getLong("id"), it.getString("n"), it.getInt("q"), it.getLong("e"), it.getInt("s")) } } }
        runCatching { JSONArray(p.getString("r", "[]")).let { a -> for (k in 0 until a.length()) a.getJSONObject(k).let {
            recipes += Recipe(it.getString("n"), it.getString("i").split("|"), it.getString("s"), true) } } }
    }
    fun save() = p.edit()
        .putString("i", JSONArray(items.map { JSONObject().put("id", it.id).put("n", it.name).put("q", it.qty).put("e", it.exp).put("s", it.score) }).toString())
        .putString("r", JSONArray(recipes.map { JSONObject().put("n", it.name).put("i", it.ings.joinToString("|")).put("s", it.steps) }).toString()).apply()
    fun add(name: String, qty: Int) {
        val i = info(name); val idx = items.indexOfFirst { it.name.equals(name, true) }
        if (idx >= 0) items[idx] = items[idx].copy(qty = items[idx].qty + qty)
        else items += Item(System.nanoTime(), name, qty, today() + (i?.third ?: 14), i?.second ?: 50)
        save()
    }
    fun use(it: Item) { val x = items.indexOf(it); if (x < 0) return
        if (it.qty <= 1) items.removeAt(x) else items[x] = it.copy(qty = it.qty - 1); save() }
    fun remove(it: Item) { items.remove(it); save() }
}

fun parse(text: String): List<Pair<String, Int>> = text.lines().mapNotNull { l ->
    if (Regex("total|tax|change|visa|card|cash|thank|balance", RegexOption.IGNORE_CASE).containsMatchIn(l)) return@mapNotNull null
    var t = l.replace(Regex("[$£€]?\\s*\\d+[.,]\\d{2}\\s*[A-Z]?"), "").trim(); var q = 1
    Regex("^(\\d+)\\s*[x×]?\\s+").find(t)?.let { q = it.groupValues[1].toInt(); t = t.substring(it.value.length) }
    t = t.replace(Regex("[^\\p{L}\\s'&-]"), "").replace(Regex("\\s+"), " ").trim()
    if (t.length >= 3) t.lowercase().replaceFirstChar { it.uppercase() } to q else null
}

fun grade(s: Int) = when { s >= 75 -> Color(0xFF3E9B61) to "Excellent"; s >= 50 -> Color(0xFF9DB83A) to "Good"
    s >= 25 -> Color(0xFFE59A2F) to "Poor"; else -> Color(0xFFD65A4E) to "Bad" }

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val store = Store(this)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF3E7C59), background = Color(0xFFF6F5EF),
                surface = Color.White, onPrimary = Color.White, secondaryContainer = Color(0xFFE3EEE5))) { App(store) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(s: Store) {
    var tab by remember { mutableStateOf(0) }
    var dialog by remember { mutableStateOf(false) }
    Scaffold(containerColor = MaterialTheme.colorScheme.background,
        bottomBar = { NavigationBar(containerColor = Color.White) {
            listOf("Pantry" to Icons.Default.Kitchen, "Scan" to Icons.Default.ReceiptLong, "Recipes" to Icons.Default.RestaurantMenu)
                .forEachIndexed { i, (n, ic) -> NavigationBarItem(tab == i, { tab = i }, { Icon(ic, n) }, label = { Text(n) }) } } },
        floatingActionButton = { if (tab != 1) FloatingActionButton({ dialog = true }, shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.primary, contentColor = Color.White) { Icon(Icons.Default.Add, "Add") } }
    ) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 20.dp)) {
            Text(listOf("My pantry", "Scan receipt", "Cook tonight")[tab], fontSize = 28.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 24.dp))
            Text(if (tab == 0) "${s.items.size} items" else if (tab == 1) "Add groceries from a receipt" else "Made from what you have",
                color = Color.Gray, modifier = Modifier.padding(bottom = 12.dp))
            when (tab) { 0 -> Pantry(s); 1 -> Scan(s); else -> Recipes(s) }
        }
        if (dialog) if (tab == 0) AddItem(s) { dialog = false } else AddRecipe(s) { dialog = false }
    }
}

@Composable
fun Pill(t: String, c: Color) = Text(t, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium,
    modifier = Modifier.clip(RoundedCornerShape(50)).background(c).padding(horizontal = 8.dp, vertical = 2.dp))

@Composable
fun Pantry(s: Store) {
    if (s.items.isEmpty()) Text("Nothing here yet. Tap + or scan a receipt.", color = Color.Gray)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
        items(s.items.sortedBy { it.exp }, key = { it.id }) {
            val d = (it.exp - today()).toInt(); val (gc, gl) = grade(it.score)
            val ec = if (d < 0) Color(0xFFD65A4E) else if (d <= 2) Color(0xFFE59A2F) else Color(0xFF3E7C59)
            Card(colors = CardDefaults.cardColors(Color.White), shape = RoundedCornerShape(20.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).clip(CircleShape).background(gc), Alignment.Center) {
                        Text("${it.score}", color = Color.White, fontWeight = FontWeight.Bold) }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(it.name, fontWeight = FontWeight.Medium, fontSize = 16.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("$gl · ×${it.qty}", color = Color.Gray, fontSize = 13.sp)
                            Pill(if (d < 0) "Expired" else if (d == 0) "Today" else "${d}d left", ec) } }
                    IconButton({ s.use(it) }) { Icon(Icons.Default.RemoveCircleOutline, "Use one") }
                    IconButton({ s.remove(it) }) { Icon(Icons.Default.Close, "Remove", tint = Color.Gray) }
                }
            }
        }
    }
}

@Composable
fun Scan(s: Store) {
    val ctx = LocalContext.current
    var found by remember { mutableStateOf(listOf<Pair<String, Int>>()) }
    var busy by remember { mutableStateOf(false) }
    val uri = remember { FileProvider.getUriForFile(ctx, "${ctx.packageName}.fp", File(ctx.cacheDir, "receipt.jpg")) }
    val cam = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) { busy = true
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(InputImage.fromFilePath(ctx, uri))
                .addOnSuccessListener { found = parse(it.text); busy = false }.addOnFailureListener { busy = false } } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button({ cam.launch(uri) }, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) {
            Icon(Icons.Default.PhotoCamera, null); Spacer(Modifier.width(8.dp)); Text(if (busy) "Reading…" else "Photograph receipt") }
        if (found.isNotEmpty()) {
            Text("Found ${found.size} items", fontWeight = FontWeight.Medium)
            LazyColumn(Modifier.weight(1f, false).heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(found) { (n, q) -> Card(colors = CardDefaults.cardColors(Color.White), shape = RoundedCornerShape(14.dp)) {
                    Row(Modifier.padding(12.dp).fillMaxWidth(), Arrangement.SpaceBetween) {
                        Text(n); Text("×$q  ·  ${info(n)?.second ?: 50}", color = Color.Gray) } } } }
            Button({ found.forEach { s.add(it.first, it.second) }; found = emptyList() }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Add all to pantry") }
        }
    }
}

@Composable
fun Recipes(s: Store) {
    val list = (BASE + s.recipes).map { r -> r to r.ings.filter { k -> s.items.any { it.name.lowercase().contains(k) } } }
        .sortedByDescending { it.second.size.toFloat() / it.first.ings.size }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
        items(list) { (r, have) ->
            Card(colors = CardDefaults.cardColors(Color.White), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.name + if (r.mine) " ⭐" else "", Modifier.weight(1f), fontWeight = FontWeight.Medium, fontSize = 17.sp)
                        Pill("${have.size * 100 / r.ings.size}%", if (have.size == r.ings.size) Color(0xFF3E9B61) else Color(0xFF8A948B)) }
                    Text(r.ings.joinToString("  ") { if (it in have) "✓ $it" else "· $it" }, color = Color.Gray, fontSize = 13.sp)
                    Text(r.steps, fontSize = 14.sp)
                    Row {
                        TextButton({ have.forEach { k -> s.items.filter { it.name.lowercase().contains(k) }.minByOrNull { it.exp }?.let(s::use) } },
                            enabled = have.isNotEmpty()) { Text("I cooked this") }
                        if (r.mine) TextButton({ s.recipes.remove(r); s.save() }) { Text("Delete", color = Color.Gray) } }
                }
            }
        }
    }
}

@Composable
fun AddItem(s: Store, close: () -> Unit) {
    var n by remember { mutableStateOf("") }; var q by remember { mutableStateOf("1") }
    AlertDialog(onDismissRequest = close, title = { Text("Add item") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(n, { n = it }, label = { Text("Name") }, singleLine = true)
            OutlinedTextField(q, { q = it.filter(Char::isDigit) }, label = { Text("Quantity") }, singleLine = true)
            Text("Expiry and health score are estimated automatically.", fontSize = 12.sp, color = Color.Gray) } },
        confirmButton = { TextButton({ if (n.isNotBlank()) s.add(n.trim(), q.toIntOrNull()?.coerceAtLeast(1) ?: 1); close() }) { Text("Add") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}

@Composable
fun AddRecipe(s: Store, close: () -> Unit) {
    var n by remember { mutableStateOf("") }; var i by remember { mutableStateOf("") }; var st by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, title = { Text("My recipe") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(n, { n = it }, label = { Text("Name") }, singleLine = true)
            OutlinedTextField(i, { i = it }, label = { Text("Ingredients, comma separated") })
            OutlinedTextField(st, { st = it }, label = { Text("Steps") }) } },
        confirmButton = { TextButton({
            val l = i.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (n.isNotBlank() && l.isNotEmpty()) { s.recipes += Recipe(n.trim(), l, st, true); s.save() }; close() }) { Text("Save") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}
