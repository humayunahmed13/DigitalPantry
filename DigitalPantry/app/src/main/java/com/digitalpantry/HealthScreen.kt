package com.digitalpantry

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.launch
import java.util.Locale

fun scoreColor(score: Int): Color = when {
    score >= 75 -> Color(0xFF12A36B); score >= 50 -> Color(0xFF7BC67E); score >= 25 -> Color(0xFFFF9F43); else -> Color(0xFFFF3D6E)
}

/** Round score badge, coloured by how healthy it is. */
@Composable
fun ScoreBadge(score: Int, size: Dp = 34.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(scoreColor(score)).border(2.dp, pal.ink, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Text("$score", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.38f).sp) }
}

/** Product health page: score breakdown, traffic lights, additives, allergens, ingredients and better picks. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HealthPopup(s: Store, itemId: Long, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val item = s.item(itemId) ?: run { onClose(); return }
    val h = item.health
    var busy by remember { mutableStateOf("") }
    var alts by remember(item.info) { mutableStateOf<List<Pair<String, Int>>?>(null) }
    var openAdditive by remember { mutableStateOf<String?>(null) }

    fun save(info: HealthInfo, barcode: String = item.barcode) {
        s.upsert(item.copy(info = info.json().toString(), barcode = barcode, score = HealthScore.score(info)))
    }

    // Photo of the label -> Gemini reads it.
    val photo = remember { java.io.File(ctx.cacheDir, "label.jpg") }
    val photoUri = remember { androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fp", photo) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (!ok) return@rememberLauncherForActivityResult
        busy = "Reading the label…"
        scope.launch {
            try { save(Gemini.readLabel(ctx, s, photoUri, item.name)) } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Couldn't read the label", Toast.LENGTH_LONG).show()
            }
            busy = ""
        }
    }

    fun scan() {
        val opts = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E).build()
        GmsBarcodeScanning.getClient(ctx, opts).startScan().addOnSuccessListener { code ->
            val raw = code.rawValue ?: return@addOnSuccessListener
            busy = "Looking up the product…"
            scope.launch {
                val d = FoodFacts.lookup(raw)
                if (d == null || d.info.isBlank()) Toast.makeText(ctx, "Not in Open Food Facts. Try a photo of the label.", Toast.LENGTH_LONG).show()
                else save(HealthInfo.from(org.json.JSONObject(d.info)), raw)
                busy = ""
            }
        }
    }

    // Same-category products from Open Food Facts; if there's no category (e.g. a label photo) or nothing
    // better there, Gemini names healthier swaps and each is looked up so its score is real.
    LaunchedEffect(item.info) {
        if (h == null || alts != null) return@LaunchedEffect
        var found = FoodFacts.alternatives(h)
        if (found.isEmpty() && s.apiKey.isNotBlank()) {
            val mine = HealthScore.score(h)
            found = runCatching { Gemini.healthierSwaps(s, h) }.getOrDefault(emptyList())
                .mapNotNull { FoodFacts.byName(it) }
                .filter { it.second > mine }
                .distinctBy { it.first.lowercase(Locale.UK) }
                .sortedByDescending { it.second }
                .take(4)
        }
        alts = found
    }

    Popup(onClose) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EmojiBadge(item.emoji, 52.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(h?.name?.ifBlank { null } ?: item.name, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp, lineHeight = 23.sp)
                if (h != null && h.brand.isNotBlank()) Text(h.brand, color = pal.muted)
            }
        }
        if (busy.isNotEmpty()) { Loading(busy); return@Popup }

        if (h == null) {
            Text("No product details yet", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            Text("Scan the barcode to look it up on Open Food Facts, or snap the nutrition label and ingredients and I'll read them.", color = pal.muted)
            PopButton("Scan barcode", { scan() }, Modifier.fillMaxWidth(), icon = Icons.Rounded.QrCodeScanner)
            OutlineButton("Photo of the label", {
                if (s.apiKey.isBlank()) Toast.makeText(ctx, "Add your Gemini key in Settings to read labels.", Toast.LENGTH_LONG).show()
                else camera.launch(photoUri)
            }, Modifier.fillMaxWidth(), icon = Icons.Rounded.PhotoCamera)
            return@Popup
        }

        val score = HealthScore.score(h)
        Sticker(Modifier.fillMaxWidth(), bg = scoreColor(score).copy(alpha = 0.18f), shadow = 3.dp) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                ScoreBadge(score, 64.dp)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(HealthScore.verdict(score), fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp)
                    Text("$score / 100", color = pal.muted, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text("How it's scored", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        HealthScore.parts(h).forEach { part ->
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(part.label, fontWeight = FontWeight.Bold)
                    Text(part.note, color = pal.muted, fontSize = 13.sp)
                }
                Text("${part.points}",
                    fontWeight = FontWeight.ExtraBold, color = if (part.points < 0) pal.accent else pal.ink, modifier = Modifier.padding(start = 8.dp))
            }
        }

        if (listOf(h.fat, h.saturates, h.sugars, h.salt).any { it != null }) {
            Text("Per 100 g", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LightTile("Fat", h.fat, Light.fat(h.fat))
                LightTile("Saturates", h.saturates, Light.saturates(h.saturates))
                LightTile("Sugars", h.sugars, Light.sugars(h.sugars))
                LightTile("Salt", h.salt, Light.salt(h.salt))
            }
            Text(
                listOfNotNull(h.kcal?.let { "${it.toInt()} kcal" }, h.protein?.let { "${Units.num(it)} g protein" }, h.fibre?.let { "${Units.num(it)} g fibre" }).joinToString(" · "),
                color = pal.muted, fontSize = 14.sp,
            )
        }

        val avoid = s.avoid.lowercase(Locale.UK).split(",", "\n").map { it.trim() }.filter { it.isNotEmpty() }
        val clash = h.allergens.filter { a -> avoid.any { a.contains(it, true) || it.contains(a, true) } } +
            avoid.filter { w -> h.ingredients.contains(w, true) && h.allergens.none { it.contains(w, true) } }
        if (clash.isNotEmpty()) {
            Sticker(Modifier.fillMaxWidth(), bg = pal.accent, shadow = 3.dp) {
                Text("⚠️ Contains ${clash.distinct().joinToString(", ")}, which is on your never-use list.",
                    color = pal.accentInk, fontWeight = FontWeight.Bold, modifier = Modifier.padding(12.dp))
            }
        }
        if (h.allergens.isNotEmpty()) {
            Text("Allergens", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                h.allergens.forEach { Pill(it.replaceFirstChar { c -> c.titlecase(Locale.UK) }, pal.soft, pal.ink) }
            }
        }

        if (h.additives.isNotEmpty()) {
            Text("Additives", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            h.additives.forEach { code ->
                val a = Additives.info(code)
                val open = openAdditive == code
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(pal.soft).clickable { openAdditive = if (open) null else code }.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(when (a?.risk) { Risk.HIGH -> pal.accent; Risk.MODERATE -> Color(0xFFFF9F43); else -> Color(0xFF12A36B) }))
                        Text(Additives.label(code), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(start = 8.dp))
                        Text(a?.risk?.label ?: "Not in guide", color = pal.muted, fontSize = 12.sp)
                    }
                    if (open) {
                        Text(a?.what ?: "Additive", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                        Text(a?.note ?: "No notes for this one yet.", color = pal.muted, fontSize = 13.sp)
                    }
                }
            }
        } else if (h.nova in 1..3) {
            Text("✓ No additives", color = pal.up, fontWeight = FontWeight.Bold)
        }

        if (h.ingredients.isNotBlank()) {
            Text("Ingredients", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            Text(h.ingredients, fontSize = 14.sp, color = pal.muted)
        }

        if (alts == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), color = pal.accent, strokeWidth = 3.dp)
                Text("Finding healthier picks…", color = pal.muted, fontSize = 14.sp)
            }
        } else if (alts?.isEmpty() == true && HealthScore.score(h) < 75) {
            Text("No healthier picks found for this one.", color = pal.muted, fontSize = 14.sp)
        }
        if (!alts.isNullOrEmpty()) {
            Text("Healthier picks", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            alts?.forEach { (name, sc) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ScoreBadge(sc, 30.dp)
                    Text(name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 2)
                    Box(Modifier.size(34.dp).clip(CircleShape).clickable {
                        s.addShop(name, null, "pcs", from = "Healthier swap"); Toast.makeText(ctx, "Added to your shopping list", Toast.LENGTH_SHORT).show()
                    }, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.AddShoppingCart, "Add to list", tint = pal.muted) }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton("Rescan", { scan() }, small = true, icon = Icons.Rounded.QrCodeScanner)
            OutlineButton("Label photo", {
                if (s.apiKey.isBlank()) Toast.makeText(ctx, "Add your Gemini key in Settings to read labels.", Toast.LENGTH_LONG).show()
                else camera.launch(photoUri)
            }, small = true, icon = Icons.Rounded.PhotoCamera)
        }
        Text(
            "From ${h.source}${if (h.source == "Label photo") " (read by AI, may contain mistakes)" else ""}. " +
                "The score is a guide to how nutritious and processed a product is, not medical advice.",
            color = pal.muted, fontSize = 12.sp,
        )
    }
}

@Composable
private fun LightTile(label: String, value: Double?, light: Light?) {
    val bg = when (light) { Light.GREEN -> Color(0xFF12A36B); Light.AMBER -> Color(0xFFFFB020); Light.RED -> Color(0xFFFF3D6E); null -> pal.soft }
    val fg = if (light == null) pal.muted else Color.White
    Column(
        Modifier.width(74.dp).clip(RoundedCornerShape(12.dp)).background(bg).border(2.dp, pal.ink, RoundedCornerShape(12.dp)).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(value?.let { Units.num(it) + "g" } ?: "–", color = fg, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        Text(when (light) { Light.GREEN -> "Low"; Light.AMBER -> "Med"; Light.RED -> "High"; null -> "" }, color = fg, fontSize = 11.sp)
    }
}
