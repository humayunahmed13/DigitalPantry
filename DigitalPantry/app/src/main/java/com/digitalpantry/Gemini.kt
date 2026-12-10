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

class AiException(msg: String) : Exception(msg)

object Gemini {
    /** Tried in order; the first that works is remembered. "flash-latest" follows Google's newest Flash model. */
    private val MODELS = listOf("gemini-flash-latest", "gemini-3.8-flash", "gemini-2.5-flash")

    private suspend fun call(s: Store, prompt: String, imageB64: String? = null): JSONObject = withContext(Dispatchers.IO) {
        if (s.apiKey.isBlank()) throw AiException("Add your Gemini key in Settings first.")
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (imageB64 != null) parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", imageB64)))
        // Low thinking keeps answers fast; models that don't accept it get a plain request instead.
        fun body(fast: Boolean): String {
            val cfg = JSONObject().put("responseMimeType", "application/json").put("temperature", 0.6)
            if (fast) cfg.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
            return JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", cfg)
                .toString()
        }
        val order = (listOf(s.model) + MODELS).filter { it.isNotBlank() }.distinct()
        var last: Exception = AiException("No model answered.")
        for (m in order) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent"
            var (code, text) = post(url, s.apiKey, body(true))
            if (code == 400 && !text.contains("API key", true)) {
                val retry = post(url, s.apiKey, body(false)); code = retry.first; text = retry.second
            }
            when {
                code == 200 -> { s.model = m; return@withContext parse(text) }
                code == 404 -> { last = AiException("Model $m not found"); continue }
                code == 400 && text.contains("API key", true) -> throw AiException("That Gemini key isn't valid. Check it in Settings.")
                code == 403 -> throw AiException("Gemini refused the key (403). Make sure the Generative Language API is enabled for it.")
                code == 429 -> throw AiException("Gemini's free limit is busy. Try again in a minute.")
                code >= 500 -> { last = AiException("Gemini is having a moment ($code). Try again."); continue }
                else -> throw AiException("Gemini error $code: " + errorMessage(text))
            }
        }
        throw last
    }

    private fun post(url: String, key: String, body: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 20_000
            c.readTimeout = 75_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            return code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } catch (e: java.net.SocketTimeoutException) {
            throw AiException("Gemini took too long to answer. Try again, or use a closer, flatter photo.")
        } catch (e: java.io.IOException) {
            throw AiException("Couldn't reach Gemini. Check your internet connection.")
        } finally {
            c.disconnect()
        }
    }

    private fun errorMessage(text: String) =
        runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault(text.take(200))

    private fun parse(text: String): JSONObject {
        val res = JSONObject(text)
        val parts = res.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        val out = parts.objects().filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }.trim()
        if (out.isEmpty()) throw AiException("Gemini sent an empty answer. Try again.")
        val clean = out.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return runCatching { JSONObject(clean) }.getOrElse {
            runCatching { JSONObject().put("items", JSONArray(clean)) }.getOrElse { throw AiException("Gemini's answer couldn't be read. Try again.") }
        }
    }

    suspend fun test(s: Store): String {
        call(s, "Reply with {\"ok\":true}")
        return s.model
    }

    // ---------- Receipts ----------

    suspend fun readReceipt(ctx: Context, s: Store, uri: Uri): List<Draft> {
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
            Answer with JSON only:
            {"items":[{"name":"Butter","emoji":"🧈","category":"Dairy & eggs","amount":250,"unit":"g",
            "suggestAmount":null,"suggestUnit":"g","shelfLifeDays":30,"healthScore":25}]}
            category must be one of: ${CATEGORIES.joinToString(", ")}.
            shelfLifeDays = typical days until it should be used if stored properly. healthScore 0-100 (fresh veg ~95, sweets ~10).
        """.trimIndent()
        val res = call(s, prompt, img)
        return res.optJSONArray("items").objects().mapNotNull { o ->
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
            )
        }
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

    private val RECIPE_JSON = """
        {"recipes":[{"title":"","emoji":"🍝","minutes":25,"servings":2,"why":"one short friendly line on why this suits them",
        "tags":["quick"],"nutrition":{"kcal":520,"protein":32,"carbs":48,"fat":18},
        "ingredients":[{"name":"Butter","amount":30,"unit":"g","pantryId":123}],
        "steps":["Short clear step."]}]}
        Rules: nutrition is per serving. unit is g, ml or pcs. pantryId is the id of the pantry item the ingredient
        comes from, or null if the user must buy it. Amounts are what the recipe uses (not more than the pantry holds).
        Steps are short and clear for a home cook, 4-8 steps.
    """.trimIndent()

    suspend fun suggest(s: Store): List<Recipe> {
        val prompt = """
            You are a friendly home-cooking assistant. Suggest 6 recipes the user can cook now.
            ${context(s)}
            Build each recipe mainly from the pantry, using items that expire soonest first.
            At most 2 ingredients per recipe may be missing from the pantry (common cheap ones only). Staples are free to use.
            Vary the dishes (different cuisines and meal types). Don't repeat recipes they disliked.
            Answer with JSON only in this shape:
            $RECIPE_JSON
        """.trimIndent()
        return recipes(s, call(s, prompt))
    }

    suspend fun planWeek(s: Store): List<Recipe> {
        val t = today()
        val days = (0 until 7).joinToString(", ") { dayLabel(t + it) }
        val prompt = """
            You are a friendly meal planner. Plan one dinner for each of these 7 days: $days.
            ${context(s)}
            Use pantry food before it expires (earliest first), then add easy dishes that need a few extra ingredients.
            Don't repeat the main ingredient on consecutive days. Mix quick weeknight meals with one or two treats at the weekend.
            Answer with JSON only, exactly 7 recipes in day order, in this shape:
            $RECIPE_JSON
        """.trimIndent()
        return recipes(s, call(s, prompt)).take(7).mapIndexed { i, r -> r.copy(day = t + i) }
    }

    private fun recipes(s: Store, res: JSONObject): List<Recipe> {
        val arr = res.optJSONArray("recipes") ?: res.optJSONArray("items")
        val list = arr.objects().mapIndexed { i, o ->
            val r = Recipe.from(o)
            r.copy(
                id = "ai-${System.currentTimeMillis()}-$i",
                ings = r.ings.map { ing ->
                    val norm = ing.amount?.let { Units.norm(it, ing.unit) }
                    ing.copy(
                        amount = norm?.first,
                        unit = norm?.second ?: ing.unit.lowercase(Locale.UK),
                        pantryId = ing.pantryId?.takeIf { id -> s.item(id) != null },
                    )
                },
            )
        }.filter { it.ings.isNotEmpty() && it.steps.isNotEmpty() }
        if (list.isEmpty()) throw AiException("Gemini didn't return any recipes. Try again.")
        return list
    }
}

/** Looks up a barcode on Open Food Facts (free, no key). */
object FoodFacts {
    suspend fun lookup(code: String): Draft? = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL("https://world.openfoodfacts.org/api/v2/product/$code.json?fields=product_name,brands,quantity").openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", "DigitalPantry/2.0 (Android)")
            c.connectTimeout = 15_000; c.readTimeout = 15_000
            val text = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val o = JSONObject(text)
            if (o.optInt("status") != 1) return@runCatching null
            val p = o.getJSONObject("product")
            val name = p.optString("product_name").trim().ifBlank { return@runCatching null }
            val q = Regex("""([\d.,]+)\s*(kg|g|ml|cl|l)\b""", RegexOption.IGNORE_CASE).find(p.optString("quantity"))
            val amt = q?.let { Units.norm(it.groupValues[1].replace(",", ".").toDoubleOrNull() ?: 0.0, it.groupValues[2]) }
            val g = guess(name)
            Draft(name, g.emoji, g.category, amt?.first?.takeIf { it > 0 }, amt?.second ?: "pcs", g.days, g.score, null, "g")
        }.getOrNull()
    }
}
