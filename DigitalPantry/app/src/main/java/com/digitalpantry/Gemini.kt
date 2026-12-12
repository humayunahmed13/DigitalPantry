package com.digitalpantry

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class AiException(msg: String, val code: Int = 0) : Exception(msg)

object Gemini {
    /**
     * FAST reads receipts and writes methods: Flash-Lite with minimal thinking.
     * SMART invents recipes and plans: Flash with low thinking.
     * Models are tried in order and the first that works is remembered.
     */
    enum class Kind(val models: List<String>, val thinking: String) {
        FAST(listOf("gemini-flash-lite-latest", "gemini-3.5-flash-lite", "gemini-flash-latest", "gemini-3.8-flash", "gemini-2.5-flash"), "minimal"),
        SMART(listOf("gemini-flash-latest", "gemini-3.8-flash", "gemini-2.5-flash"), "low"),
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** Recipe ideas and plans use the quick model unless the user picked "Best" in Settings. */
    private fun ideas(s: Store) = if (s.pref("quality") == "best") Kind.SMART else Kind.FAST

    /**
     * Sends a prompt and returns Gemini's text. With [onText], the answer is streamed and each new
     * piece of text is passed to it as it arrives (on a background thread).
     */
    private suspend fun ask(
        s: Store, kind: Kind, prompt: String, json: Boolean,
        imageB64: String? = null, search: Boolean = false, onText: ((String) -> Unit)? = null,
    ): String = withContext(Dispatchers.IO) {
        if (s.apiKey.isBlank()) throw AiException("Add your Gemini key in Settings first.")
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (imageB64 != null) parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", imageB64)))
        fun body(think: String?): String {
            val cfg = JSONObject().put("temperature", 0.6)
            if (json) cfg.put("responseMimeType", "application/json")
            if (think != null) cfg.put("thinkingConfig", JSONObject().put("thinkingLevel", think))
            val req = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", cfg)
            if (search) req.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            return req.toString()
        }
        val remembered = s.pref("model_" + kind.name)
        val order = (listOf(remembered) + kind.models).filter { it.isNotBlank() }.distinct()
        var last: Exception = AiException("No model answered.")
        for (m in order) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$m:" +
                (if (onText != null) "streamGenerateContent?alt=sse" else "generateContent")
            // Try the fast thinking setting first, then "low", then the model's default.
            var res: Pair<Int, String> = 0 to ""
            for (think in listOf(kind.thinking, "low", null).distinct()) {
                res = post(url, s.apiKey, body(think), onText)
                if (!(res.first == 400 && !res.second.contains("API key", true))) break
            }
            val (code, text) = res
            when {
                code == 200 -> { s.setPref("model_" + kind.name, m); return@withContext text }
                code == 404 -> { last = AiException("Model $m not found"); continue }
                code == 400 && text.contains("API key", true) -> throw AiException("That Gemini key isn't valid. Check it in Settings.")
                code == 403 -> throw AiException("Gemini refused the key (403): " + errorMessage(text).take(140), 403)
                code == 429 -> throw AiException("Gemini's free limit was hit: " + errorMessage(text).take(140), 429)
                code >= 500 -> { last = AiException("Gemini is having a moment ($code). Try again."); continue }
                else -> throw AiException("Gemini error $code: " + errorMessage(text), code)
            }
        }
        throw last
    }

    /** Returns the HTTP code and, on success, the answer text (already pulled out of Gemini's response). */
    private fun post(url: String, key: String, body: String, onText: ((String) -> Unit)?): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) return code to (c.errorStream?.bufferedReader()?.use { it.readText() } ?: "")
            if (onText == null) return code to answerText(c.inputStream.bufferedReader().use { it.readText() })
            val all = StringBuilder()
            c.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    if (!line.startsWith("data:")) return@forEach
                    val piece = runCatching { answerText(line.removePrefix("data:").trim()) }.getOrDefault("")
                    if (piece.isNotEmpty()) { all.append(piece); onText(piece) }
                }
            }
            return code to all.toString()
        } catch (e: java.net.SocketTimeoutException) {
            throw AiException("Gemini took too long to answer. Try again.")
        } catch (e: java.io.IOException) {
            throw AiException("Couldn't reach Gemini. Check your internet connection.")
        } finally {
            c.disconnect()
        }
    }

    private fun errorMessage(text: String) =
        runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault(text.take(200))

    /** Pulls the visible text (not the hidden thinking) out of one Gemini response. */
    private fun answerText(raw: String): String {
        val parts = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        return parts.objects().filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }
    }

    private fun parseJson(out: String): JSONObject {
        val clean = out.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        if (clean.isEmpty()) throw AiException("Gemini sent an empty answer. Try again.")
        return runCatching { JSONObject(clean) }.getOrElse {
            runCatching { JSONObject().put("items", JSONArray(clean)) }.getOrElse { throw AiException("Gemini's answer couldn't be read. Try again.") }
        }
    }

    /** Streams one JSON object per line and hands each finished one to [onObject] on the main thread. */
    private suspend fun streamLines(s: Store, kind: Kind, prompt: String, search: Boolean = false, onObject: (JSONObject) -> Unit): Int {
        val buf = StringBuilder()
        var count = 0
        fun flush(all: Boolean) {
            while (true) {
                val nl = buf.indexOf("\n")
                if (nl < 0 && !all) return
                val line = if (nl < 0) buf.toString() else buf.substring(0, nl)
                buf.delete(0, if (nl < 0) buf.length else nl + 1)
                val t = line.trim().trimEnd(',').removePrefix("```json").removePrefix("```").trim()
                if (t.startsWith("{") && t.endsWith("}")) {
                    runCatching { JSONObject(t) }.getOrNull()?.let { o -> count++; main.post { onObject(o) } }
                }
                if (nl < 0) return
            }
        }
        ask(s, kind, prompt, json = false, search = search) { piece -> synchronized(buf) { buf.append(piece); flush(false) } }
        synchronized(buf) { flush(true) }
        return count
    }

    suspend fun test(s: Store): String {
        ask(s, Kind.SMART, "Reply with {\"ok\":true}", json = true)
        return s.pref("model_SMART")
    }

    // ---------- Receipts ----------

    /** Reads a receipt photo: the food items for the pantry, plus the shop, date, total and prices for spending. */
    suspend fun readReceipt(ctx: Context, s: Store, uri: Uri): Pair<List<Draft>, Receipt?> {
        val img = withContext(Dispatchers.IO) { jpegBase64(ctx, uri) }
        val prompt = """
            This is a photo of a grocery receipt (probably UK). List every food or drink item bought, plus cooking ingredients.
            Ignore totals, VAT, discounts/savings lines, bags, payment lines and non-food items.
            Expand shop abbreviations into friendly names (e.g. "TS SEMI SKMD MLK 2PT" -> "Semi-skimmed milk").
            If a line shows a multiplier (e.g. "2 x" or "2 @"), multiply the amount.
            For each item give the amount in g, ml or pcs ONLY when the receipt shows it or it is certain
            (a pack size like 250G, 2PT, 1.5L, a weighed item like 0.85kg, or a count like 6 eggs / 4 pack).
            If the weight or volume is not on the receipt, set "amount": null and give the usual UK pack size in
            "suggestAmount"/"suggestUnit". Single whole items sold one at a time (a cucumber, a lettuce) can be 1 pcs.
            Convert kg to g, litres and pints to ml.
            Today is ${dayLabel(today())}.
            Also read the shop name, the date printed on the receipt (YYYY-MM-DD) and the final total paid in GBP.
            For each item, "price" is what was paid for that line in GBP (after multipliers, before multi-buy savings).
            Answer with JSON only:
            {"store":"Tesco","date":"2026-12-12","total":23.45,
            "items":[{"name":"Butter","emoji":"🧈","category":"Dairy & eggs","amount":250,"unit":"g","price":1.85,
            "suggestAmount":null,"suggestUnit":"g","shelfLifeDays":30,"healthScore":25}]}
            category must be one of: ${CATEGORIES.joinToString(", ")}.
            shelfLifeDays = typical days until it should be used if stored properly. healthScore 0-100 (fresh veg ~95, sweets ~10).
        """.trimIndent()
        val res = parseJson(ask(s, Kind.FAST, prompt, json = true, imageB64 = img))
        val drafts = res.optJSONArray("items").objects().mapNotNull { o ->
            val name = o.optString("name").trim()
            if (name.isEmpty()) return@mapNotNull null
            val rawAmount = if (o.isNull("amount")) null else o.optDouble("amount").takeIf { !it.isNaN() && it > 0 }
            val norm = rawAmount?.let { Units.norm(it, o.optString("unit", "pcs")) }
            val sug = if (o.isNull("suggestAmount")) null else o.optDouble("suggestAmount").takeIf { !it.isNaN() && it > 0 }
            val sugN = sug?.let { Units.norm(it, o.optString("suggestUnit", "g")) }
            val g = guess(name)
            Draft(
                name = name,
                emoji = o.optString("emoji").ifBlank { g.emoji },
                category = o.optString("category").takeIf { it in CATEGORIES } ?: g.category,
                amount = norm?.first,
                unit = norm?.second ?: sugN?.second ?: "g",
                days = o.optInt("shelfLifeDays", g.days).coerceIn(1, 1500),
                score = o.optInt("healthScore", g.score).coerceIn(0, 100),
                suggestAmount = sugN?.first,
                suggestUnit = sugN?.second ?: "g",
                price = if (o.isNull("price")) null else o.optDouble("price").takeIf { !it.isNaN() && it >= 0 },
            )
        }
        val lines = drafts.filter { it.price != null }.map { ReceiptLine(it.name, it.price ?: 0.0, it.amount, it.unit, it.category) }
        val day = runCatching { java.time.LocalDate.parse(res.optString("date")).toEpochDay() }.getOrNull()
            ?.takeIf { it in (today() - 400)..today() } ?: today()
        val total = res.optDouble("total").takeIf { !it.isNaN() && it > 0 } ?: lines.sumOf { it.price }
        val receipt = if (total > 0) Receipt(System.currentTimeMillis(), normaliseStore(res.optString("store")), day, total, lines) else null
        return drafts to receipt
    }

    private fun jpegBase64(ctx: Context, uri: Uri): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1400) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw AiException("Couldn't open that photo.")
        val scale = 1600f / maxOf(bmp.width, bmp.height)
        val sized = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        sized.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    // ---------- Recipes ----------

    private fun context(s: Store): String {
        val t = today()
        val pantry = s.items.sortedBy { it.exp }.joinToString("\n") {
            val d = it.exp - t
            "- id=${it.id} | ${it.name} | ${Units.show(it.amount, it.unit)} | " +
                (if (d < 0) "EXPIRED" else "use within $d days")
        }.ifBlank { "(empty)" }
        val liked = s.feedback.filter { it.liked }.take(20).joinToString("; ") { "${it.title} (${it.ings})" }.ifBlank { "nothing yet" }
        val disliked = s.feedback.filter { !it.liked }.take(20).joinToString("; ") { "${it.title} (${it.ings})" }.ifBlank { "nothing yet" }
        return """
            PANTRY (ids matter):
            $pantry
            Always available staples: ${s.staples.ifBlank { "none" }}
            Dietary requirements (must be followed strictly): ${s.diets.joinToString(", ").ifBlank { "none" }}
            Never use: ${s.avoid.ifBlank { "nothing listed" }}
            Cooking for: ${s.servings} people
            Recipes the user LIKED (lean towards similar flavours, cuisines and ingredients): $liked
            Recipes the user DISLIKED (avoid similar dishes and their key ingredients): $disliked
        """.trimIndent()
    }

    private val CARD_LINE = """
        Write each recipe as ONE line of compact JSON, one recipe per line, nothing else (no array, no markdown, no blank lines):
        {"title":"","emoji":"🍝","minutes":25,"servings":2,"why":"one short friendly line on why it suits them","tags":["quick"],"nutrition":{"kcal":520,"protein":32,"carbs":48,"fat":18},"ingredients":[{"name":"Butter","amount":30,"unit":"g","pantryId":123}]}
        Rules: nutrition is per serving. unit is g, ml or pcs. pantryId is the id of the pantry item the ingredient comes
        from, or null if the user must buy it. Amounts are what the recipe uses (never more than the pantry holds).
        Do not include the method.
    """.trimIndent()

    /** Streams recipe cards; [onRecipe] is called on the main thread as each one arrives. */
    suspend fun suggest(s: Store, filters: Collection<String>, onRecipe: (Recipe) -> Unit) {
        val prompt = """
            You are a friendly home-cooking assistant. Suggest 6 recipes the user can cook now.
            ${filterPrompt(filters)}
            ${context(s)}
            Build each recipe mainly from the pantry, using items that expire soonest first.
            At most 2 ingredients per recipe may be missing from the pantry (common cheap ones only). Staples are free to use.
            Vary the dishes (different cuisines and meal types). Don't repeat recipes they disliked.
            $CARD_LINE
        """.trimIndent()
        var i = 0
        val n = streamLines(s, ideas(s), prompt) { o -> card(s, o, i++)?.let(onRecipe) }
        if (n == 0) throw AiException("Gemini didn't return any recipes. Try again.")
    }

    /** Recipes for anything the user types, using their pantry where it fits. */
    suspend fun search(s: Store, query: String, filters: Collection<String>, onRecipe: (Recipe) -> Unit) {
        val prompt = """
            You are a friendly home-cooking assistant. The user is searching for: "$query".
            Suggest 5 recipes that match the search. Use their pantry items where they fit, but the search comes first.
            ${filterPrompt(filters)}
            ${context(s)}
            $CARD_LINE
        """.trimIndent()
        var i = 0
        val n = streamLines(s, ideas(s), prompt) { o -> card(s, o, i++)?.let(onRecipe) }
        if (n == 0) throw AiException("No recipes found for that. Try different words.")
    }

    /** Streams [meals] different dinners for the week (plus a couple of desserts if asked). */
    suspend fun planWeek(s: Store, meals: Int, desserts: Boolean, filters: Collection<String>, onRecipe: (Recipe) -> Unit) {
        val dessertRule = if (desserts) "After the dinners, add 2 simple desserts, each with \"course\":\"dessert\"." else ""
        val prompt = """
            You are a friendly meal planner. Plan $meals different dinners for this week.
            ${context(s)}
            Use pantry food before it expires (earliest first), then add easy dishes that need a few extra ingredients.
            Make them varied (different main ingredients and cuisines). Leftover-friendly dishes are welcome.
            ${filterPrompt(filters.filter { it != "🍰 Dessert" })}
            $dessertRule
            Add "course" ("dinner" or "dessert") to every line.
            $CARD_LINE
        """.trimIndent()
        var i = 0
        val n = streamLines(s, ideas(s), prompt) { o -> card(s, o, i++)?.let { onRecipe(it.copy(id = "plan-${System.currentTimeMillis()}-$i")) } }
        if (n == 0) throw AiException("Gemini didn't return a plan. Try again.")
    }

    /** One different recipe to replace [old] in the plan, avoiding anything already planned. */
    suspend fun swap(s: Store, old: Recipe): Recipe {
        val avoid = (s.plan.map { it.title } + old.title).distinct().joinToString(", ")
        val prompt = """
            You are a friendly meal planner. The user wants to swap "${old.title}" out of this week's plan for something different.
            Suggest exactly 1 ${if (old.isDessert) "dessert" else "dinner"} recipe. Don't suggest any of: $avoid.
            Make it clearly different from "${old.title}" (different main ingredient or cuisine).
            ${context(s)}
            Use pantry items where they fit, especially ones expiring soon.
            $CARD_LINE
        """.trimIndent()
        // One recipe, so no streaming: ask for a single JSON object.
        val o = parseJson(ask(s, ideas(s), prompt, json = true)).let { it.optJSONArray("items")?.optJSONObject(0) ?: it.optJSONArray("recipes")?.optJSONObject(0) ?: it }
        val r = card(s, o, 0) ?: throw AiException("Couldn't find a swap. Try again.")
        return r.copy(id = "plan-${System.currentTimeMillis()}", days = old.days,
            tags = if (old.isDessert && !r.isDessert) r.tags + "dessert" else r.tags)
    }

    /** Reads a photo of a recipe (cookbook, magazine, handwritten card) into a full recipe. */
    suspend fun importRecipe(ctx: Context, s: Store, uri: Uri): Recipe {
        val img = withContext(Dispatchers.IO) { jpegBase64(ctx, uri) }
        val prompt = """
            This photo shows a recipe (from a book, magazine, screen or handwritten card). Copy it into JSON exactly as written:
            title, servings, minutes (estimate if not stated), every ingredient with amount and unit (convert to g, ml or pcs;
            null if not given), and every method step in order. Estimate nutrition per serving. Pick a fitting emoji.
            Add "dessert" to tags if it is a dessert.
            Answer with JSON only:
            {"title":"","emoji":"🍲","minutes":30,"servings":4,"why":"","tags":[],"nutrition":{"kcal":0,"protein":0,"carbs":0,"fat":0},
            "ingredients":[{"name":"","amount":100,"unit":"g","pantryId":null}],"steps":[""]}
            If there is no recipe in the photo, answer {"error":"no recipe"}.
        """.trimIndent()
        val o = parseJson(ask(s, Kind.FAST, prompt, json = true, imageB64 = img))
        if (o.has("error")) throw AiException("Couldn't find a recipe in that photo.")
        val r = card(s, o, 0) ?: throw AiException("Couldn't read the ingredients from that photo.")
        val steps = o.optJSONArray("steps").strings()
        return r.copy(id = "fav-${System.currentTimeMillis()}", steps = steps, tags = (r.tags + "my recipe").distinct(),
            ings = r.ings.map { ing -> ing.copy(pantryId = s.items.firstOrNull { it.name.contains(ing.name, true) || ing.name.contains(it.name, true) }?.id) })
    }

    /**
     * Prices for the shopping list. First searches the supermarket's site through Google (live prices).
     * Google Search grounding has a much smaller free allowance than normal Gemini use, so when it's
     * used up this falls back to Gemini's own typical-price estimate, marked as an estimate.
     */
    suspend fun prices(s: Store, list: List<ShopItem>, onPrice: (String, Double?, String, String, Boolean) -> Unit): Boolean {
        val shop = s.supermarket
        val lines = list.joinToString("\n") { "- " + it.name + (it.amount?.let { a -> " (" + Units.show(a, it.unit) + ")" } ?: "") }
        val live = """
            Search ${shop}'s UK grocery website (${supermarketSite(shop)}) for each item below and find the closest matching
            product and its current price in GBP. Prefer ${shop}'s own-brand in the nearest pack size. Use Google Search.
            Items:
            $lines
            Write ONE line of compact JSON per item, nothing else (no markdown, no array):
            {"name":"<item name exactly as given above>","product":"${shop} Butter 250g","price":1.85,"url":"https://..."}
            Use "price": null if you can't find it.
        """.trimIndent()
        fun take(est: Boolean): (JSONObject) -> Unit = { o ->
            val price = if (o.isNull("price")) null else o.optDouble("price").takeIf { !it.isNaN() && it > 0 }
            onPrice(o.optString("name"), price, o.optString("product"), if (est) "" else o.optString("url"), est)
        }
        for (kind in listOf(Kind.SMART, Kind.FAST)) {
            try {
                if (streamLines(s, kind, live, search = true, onObject = take(false)) > 0) return false
            } catch (e: AiException) {
                if (e.code != 429 && e.code != 403 && e.code != 400) throw e
            }
        }
        val estimate = """
            You know typical UK supermarket prices. Estimate the current price at $shop for each item below,
            for ${shop}'s own-brand in the nearest usual pack size.
            Items:
            $lines
            Write ONE line of compact JSON per item, nothing else (no markdown, no array):
            {"name":"<item name exactly as given above>","product":"${shop} Butter 250g","price":1.85}
        """.trimIndent()
        if (streamLines(s, Kind.FAST, estimate, onObject = take(true)) == 0) throw AiException("Couldn't price the list right now. Try again later.")
        return true
    }

    /** Reads a photo of a nutrition label / ingredients list into health details. */
    suspend fun readLabel(ctx: Context, s: Store, uri: Uri, name: String): HealthInfo {
        val img = withContext(Dispatchers.IO) { jpegBase64(ctx, uri) }
        val prompt = """
            This photo shows the packaging of "$name": a nutrition table and/or ingredients list. Read it and answer with JSON only:
            {"name":"","brand":"","nutri":"a|b|c|d|e","nova":1,"additives":["e471"],"allergens":["milk"],"ingredients":"full ingredients text",
            "kcal":0,"fat":0,"saturates":0,"sugars":0,"salt":0,"fibre":0,"protein":0,"category":"en:breakfast-cereals"}
            "category" is the most specific Open Food Facts category tag for this kind of product (e.g. "en:crisps", "en:yogurts").
            Rules: nutrition values are per 100 g or 100 ml (convert if the label shows per serving); use null when not shown.
            "additives" lists E-numbers in lower case (convert names like "sodium benzoate" to "e211").
            "nutri" is your best estimate of the Nutri-Score grade from the values. "nova" is the NOVA processing group 1-4.
            If the photo isn't a food label, answer {"error":"no label"}.
        """.trimIndent()
        val o = parseJson(ask(s, Kind.FAST, prompt, json = true, imageB64 = img))
        if (o.has("error")) throw AiException("Couldn't find a food label in that photo.")
        return HealthInfo.from(o.put("source", "Label photo").put("name", o.optString("name").ifBlank { name }))
    }

    /** Real UK products that are a healthier swap for [h], by name, to look up on Open Food Facts. */
    suspend fun healthierSwaps(s: Store, h: HealthInfo): List<String> {
        val prompt = """
            Suggest 6 specific products sold in UK supermarkets that are a healthier swap for "${h.brand} ${h.name}".
            Same kind of product (a cereal for a cereal, crisps for crisps), but less processed and lower in sugar, salt
            and saturated fat, with fewer additives. Use real product names as printed on the pack, brand first.
            Answer with JSON only: {"products":["Brand Product name"]}
        """.trimIndent()
        return parseJson(ask(s, Kind.FAST, prompt, json = true)).optJSONArray("products").strings().take(6)
    }

    /** Writes the method for a recipe card. */
    suspend fun method(s: Store, r: Recipe): List<String> {
        val ings = r.ings.joinToString("; ") { it.name + (it.amount?.let { a -> " " + Units.show(a, it.unit) } ?: "") }
        val prompt = """
            Write the method for "${r.title}" serving ${r.servings}, ready in about ${r.minutes} minutes.
            Ingredients: $ings. Staples available: ${s.staples}.
            Give 4-8 short, clear steps for a home cook, mentioning ingredients by name and oven temperatures in °C.
            Answer with JSON only: {"steps":["..."]}
        """.trimIndent()
        val steps = parseJson(ask(s, Kind.FAST, prompt, json = true)).optJSONArray("steps").strings()
        if (steps.isEmpty()) throw AiException("Couldn't get the method. Try again.")
        return steps
    }

    private fun card(s: Store, o: JSONObject, i: Int): Recipe? {
        val r = Recipe.from(o)
        if (r.ings.isEmpty()) return null
        return r.copy(
            id = "ai-${System.currentTimeMillis()}-$i",
            steps = emptyList(),
            ings = r.ings.map { ing ->
                val norm = ing.amount?.let { Units.norm(it, ing.unit) }
                ing.copy(
                    amount = norm?.first,
                    unit = norm?.second ?: ing.unit.lowercase(Locale.UK),
                    pantryId = ing.pantryId?.takeIf { id -> s.item(id) != null },
                )
            },
        )
    }
}
