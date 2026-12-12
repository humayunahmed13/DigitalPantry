package com.digitalpantry

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.launch
import java.io.File

private sealed interface Step {
    data object Menu : Step
    data object Manual : Step
    data class Working(val text: String) : Step
    data class Review(val drafts: List<Draft>) : Step
    data class Amounts(val drafts: List<Draft>, val index: Int) : Step
    data class Barcode(val item: Item) : Step
}

@Composable
fun AddFlow(s: Store, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Menu) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val photo = remember { File(ctx.cacheDir, "receipt.jpg") }
    val photoUri = remember { FileProvider.getUriForFile(ctx, "${ctx.packageName}.fp", photo) }

    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()

    fun read(uri: Uri) {
        step = Step.Working("Reading your receipt…")
        job = scope.launch {
            try {
                val (drafts, receipt) = Gemini.readReceipt(ctx, s, uri)
                // Spending is saved straight away, even if not everything goes into the pantry.
                if (receipt != null) {
                    if (s.addReceipt(receipt)) toast("Saved ${money(receipt.total)} at ${receipt.store} to your spending")
                    else toast("This receipt was already saved to your spending")
                }
                if (drafts.isEmpty()) { toast("No food found on that receipt. Try a clearer photo."); step = Step.Menu }
                else step = Step.Review(drafts)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message ?: "Something went wrong"); step = Step.Menu
            }
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) read(photoUri) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) read(uri) }

    fun scanBarcode() {
        val opts = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E)
            .enableAutoZoom()
            .build()
        GmsBarcodeScanning.getClient(ctx, opts).startScan()
            .addOnSuccessListener { code ->
                val raw = code.rawValue ?: return@addOnSuccessListener
                step = Step.Working("Looking up that product…")
                scope.launch {
                    val d = FoodFacts.lookup(raw)
                    if (d == null) toast("Couldn't find that product. Type it in instead.")
                    val start = if (d == null) blankItem(s) else Item(s.newId(), d.name, d.emoji, d.category, d.amount ?: 0.0, d.unit, today() + d.days, d.score, d.barcode, d.info)
                    step = Step.Barcode(start)
                }
            }
            .addOnFailureListener { toast("Barcode scanner isn't available: ${it.message}") }
    }

    fun finish(drafts: List<Draft>) {
        val t = today()
        s.addAll(drafts.map { d ->
            Item(s.newId(), d.name, d.emoji, d.category, d.amount ?: 1.0, if (d.amount == null) "pcs" else d.unit, t + d.days, d.score)
        })
        toast("Added ${drafts.size} item${if (drafts.size == 1) "" else "s"} to your pantry")
        onDone()
    }

    when (val st = step) {
        Step.Menu -> Popup(onDone, "Add food") {
            Text("How do you want to add it?", color = pal.muted)
            Option(Icons.Rounded.Edit, "Type it in", "Name, amount and use-by date", pal.surface) { step = Step.Manual }
            Option(Icons.Rounded.ReceiptLong, "Snap a receipt", "AI reads every item and amount", pal.pop) {
                if (s.apiKey.isBlank()) toast("Add your free Gemini key in Settings to read receipts.")
                else camera.launch(photoUri)
            }
            Option(Icons.Rounded.PhotoLibrary, "Receipt from photos", "Pick a receipt picture you already took", pal.surface) {
                if (s.apiKey.isBlank()) toast("Add your free Gemini key in Settings to read receipts.")
                else gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            Option(Icons.Rounded.QrCodeScanner, "Scan a barcode", "Finds the product and its size", pal.surface) { scanBarcode() }
        }
        Step.Manual -> ItemEditor(s, blankItem(s), isNew = true, onDone = onDone)
        is Step.Barcode -> ItemEditor(s, st.item, isNew = true, onDone = onDone)
        is Step.Working -> Popup({}, dismissable = false) {
            var secs by remember { mutableStateOf(0) }
            LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); secs++ } }
            Loading(st.text)
            Text(
                if (secs < 20) "${secs}s" else "${secs}s · big receipts can take up to a minute",
                color = pal.muted, fontSize = 13.sp, modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            OutlineButton("Cancel", { job?.cancel(); job = null; step = Step.Menu }, Modifier.align(Alignment.CenterHorizontally), small = true)
        }
        is Step.Review -> ReviewPopup(st.drafts, onCancel = onDone) { chosen ->
            val first = chosen.indexOfFirst { it.needsAmount }
            if (first < 0) finish(chosen) else step = Step.Amounts(chosen, first)
        }
        is Step.Amounts -> AmountPopup(st.drafts, st.index, onCancel = onDone) { updated ->
            val next = updated.withIndex().indexOfFirst { (i, d) -> i > st.index && d.needsAmount }
            if (next < 0) finish(updated) else step = Step.Amounts(updated, next)
        }
    }
}

@Composable
private fun Option(icon: ImageVector, title: String, sub: String, bg: Color, onClick: () -> Unit) {
    val dark = bg == pal.pop
    Sticker(Modifier.fillMaxWidth(), bg = bg, onClick = onClick) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(pal.ink), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = pal.bg)
            }
            Column(Modifier.padding(start = 12.dp)) {
                Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, color = if (dark) Color(0xFF15172B) else pal.ink)
                Text(sub, fontSize = 13.sp, color = if (dark) Color(0xFF3A3D55) else pal.muted)
            }
        }
    }
}

@Composable
private fun ReviewPopup(drafts: List<Draft>, onCancel: () -> Unit, onNext: (List<Draft>) -> Unit) {
    val keep = remember { mutableStateListOf(*Array(drafts.size) { true }) }
    val missing = drafts.indices.count { keep[it] && drafts[it].needsAmount }
    Popup(onCancel, "Found ${drafts.size} items") {
        Text(
            if (missing > 0) "Untick anything you don't want. $missing need an amount — I'll ask you next."
            else "Untick anything you don't want.",
            color = pal.muted,
        )
        drafts.forEachIndexed { i, d ->
            Row(
                Modifier.fillMaxWidth().clip(CircleShape).clickable { keep[i] = !keep[i] }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(keep[i], { keep[i] = it }, colors = CheckboxDefaults.colors(checkedColor = pal.accent, checkmarkColor = pal.accentInk))
                Text(d.emoji, fontSize = 22.sp)
                Text(d.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 2)
                if (d.amount != null) Pill(Units.show(d.amount, d.unit), pal.soft, pal.ink)
                else Pill("needs amount", pal.pop, Color(0xFF15172B))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onCancel) { Text("Cancel", color = pal.muted, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(8.dp))
            val chosen = drafts.filterIndexed { i, _ -> keep[i] }
            PopButton(if (missing > 0) "Next" else "Add ${chosen.size}", { if (chosen.isNotEmpty()) onNext(chosen) },
                icon = if (missing > 0) Icons.Rounded.ArrowForward else Icons.Rounded.Check, enabled = chosen.isNotEmpty())
        }
    }
}

@Composable
private fun AmountPopup(drafts: List<Draft>, index: Int, onCancel: () -> Unit, onNext: (List<Draft>) -> Unit) {
    val d = drafts[index]
    val pos = drafts.subList(0, index).count { it.needsAmount } + 1
    val total = pos + drafts.subList(index + 1, drafts.size).count { it.needsAmount }
    var amount by remember(index) { mutableStateOf("") }
    var unit by remember(index) { mutableStateOf(d.suggestUnit) }
    val isLast = drafts.withIndex().none { (i, x) -> i > index && x.needsAmount }
    val next = { a: Double?, u: String ->
        val copy = drafts.toMutableList()
        copy[index] = if (a == null) d.copy(amount = 1.0, unit = "pcs") else d.copy(amount = Units.norm(a, u).first, unit = Units.norm(a, u).second)
        onNext(copy)
    }
    Popup(onCancel, "How much?") {
        Text("$pos of $total", color = pal.muted, fontWeight = FontWeight.Bold)
        LinearProgressIndicator(
            progress = { pos / total.toFloat() },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
            color = pal.accent, trackColor = pal.soft,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            EmojiBadge(d.emoji, 56.dp, pal.pop)
            Column(Modifier.padding(start = 12.dp)) {
                Text(d.name, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                Text("The receipt didn't say how much.", color = pal.muted, fontSize = 14.sp)
            }
        }
        if (d.suggestAmount != null) {
            Chip("Usually ${Units.show(d.suggestAmount, d.suggestUnit)} — use that", false, {
                amount = Units.num(d.suggestAmount); unit = d.suggestUnit
            })
        }
        Field(amount, { amount = it.filter { c -> c.isDigit() || c == '.' } }, "Amount", number = true)
        UnitChips(unit) { unit = it }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ next(null, "pcs") }) { Text("Skip", color = pal.muted, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.weight(1f))
            PopButton(
                if (isLast) "Add to pantry" else "Next",
                { next(amount.toDoubleOrNull()?.takeIf { it > 0 }, unit) },
                icon = if (isLast) Icons.Rounded.Check else Icons.Rounded.ArrowForward,
            )
        }
    }
}
