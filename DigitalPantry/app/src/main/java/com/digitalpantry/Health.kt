package com.digitalpantry

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Nutrition and ingredient details for one product, from Open Food Facts or a label photo. */
data class HealthInfo(
    val name: String,
    val brand: String,
    val nutri: String,          // a–e, or "" if unknown
    val nova: Int,              // 1–4, or 0 if unknown
    val additives: List<String>, // e-numbers like "e211"
    val allergens: List<String>,
    val ingredients: String,
    val kcal: Double?, val fat: Double?, val saturates: Double?, val sugars: Double?,
    val salt: Double?, val fibre: Double?, val protein: Double?,
    val category: String,       // Open Food Facts category tag, for alternatives
    val source: String,         // "Open Food Facts" or "Label photo"
) {
    fun json(): JSONObject = JSONObject().put("name", name).put("brand", brand).put("nutri", nutri).put("nova", nova)
        .put("additives", JSONArray(additives)).put("allergens", JSONArray(allergens)).put("ingredients", ingredients)
        .put("kcal", kcal ?: JSONObject.NULL).put("fat", fat ?: JSONObject.NULL).put("saturates", saturates ?: JSONObject.NULL)
        .put("sugars", sugars ?: JSONObject.NULL).put("salt", salt ?: JSONObject.NULL).put("fibre", fibre ?: JSONObject.NULL)
        .put("protein", protein ?: JSONObject.NULL).put("category", category).put("source", source)

    companion object {
        private fun JSONObject.num(k: String): Double? = if (isNull(k)) null else optDouble(k).takeIf { !it.isNaN() }

        fun from(o: JSONObject) = HealthInfo(
            o.optString("name"), o.optString("brand"), o.optString("nutri").lowercase(Locale.UK).take(1), o.optInt("nova"),
            o.optJSONArray("additives").strings().map { it.lowercase(Locale.UK) }, o.optJSONArray("allergens").strings(),
            o.optString("ingredients"),
            o.num("kcal"), o.num("fat"), o.num("saturates"), o.num("sugars"), o.num("salt"), o.num("fibre"), o.num("protein"),
            o.optString("category"), o.optString("source"),
        )
    }
}

/** One line of "how the score was worked out". */
data class ScorePart(val label: String, val points: Int, val note: String)

object HealthScore {
    private val NUTRI = mapOf("a" to 100, "b" to 80, "c" to 55, "d" to 30, "e" to 10)

    /** 0–100: the Nutri-Score grade sets the base, then processing and additives take points off. */
    fun parts(h: HealthInfo): List<ScorePart> {
        val list = mutableListOf<ScorePart>()
        val base = NUTRI[h.nutri] ?: estimateNutri(h)
        list += ScorePart(
            if (h.nutri.isNotEmpty()) "Nutri-Score ${h.nutri.uppercase()}" else "Nutrition (estimated)", base,
            "Starts from how nutritious it is: sugar, salt, saturated fat and energy against fibre, protein, fruit and veg.",
        )
        when (h.nova) {
            2 -> list += ScorePart("Processed ingredient (NOVA 2)", -3, "Kitchen ingredients like oils, butter, sugar.")
            3 -> list += ScorePart("Processed food (NOVA 3)", -10, "Made with salt, sugar or oil added.")
            4 -> list += ScorePart("Ultra-processed (NOVA 4)", -25, "Industrial recipe with ingredients you wouldn't cook with at home.")
        }
        val pen = h.additives.sumOf { (Additives.info(it)?.risk ?: Risk.LOW).penalty }.coerceAtMost(40)
        if (h.additives.isNotEmpty()) list += ScorePart("${h.additives.size} additive${if (h.additives.size == 1) "" else "s"}", -pen, "Points off for each additive, more for ones with health concerns.")
        return list
    }

    fun score(h: HealthInfo): Int = parts(h).sumOf { it.points }.coerceIn(0, 100)

    /** When there's no Nutri-Score, a rough stand-in from the UK traffic lights. */
    private fun estimateNutri(h: HealthInfo): Int {
        val lights = listOf(Light.fat(h.fat), Light.saturates(h.saturates), Light.sugars(h.sugars), Light.salt(h.salt)).filterNotNull()
        if (lights.isEmpty()) return 60
        val red = lights.count { it == Light.RED }; val amber = lights.count { it == Light.AMBER }
        return (90 - red * 20 - amber * 8 + ((h.fibre ?: 0.0) * 2).toInt().coerceAtMost(10)).coerceIn(10, 100)
    }

    fun verdict(score: Int) = when {
        score >= 75 -> "Excellent"; score >= 50 -> "Good"; score >= 25 -> "Poor"; else -> "Bad"
    }
}

/** UK front-of-pack traffic lights, per 100 g. */
enum class Light { GREEN, AMBER, RED;
    companion object {
        private fun of(v: Double?, low: Double, high: Double) = when { v == null -> null; v <= low -> GREEN; v > high -> RED; else -> AMBER }
        fun fat(v: Double?) = of(v, 3.0, 17.5)
        fun saturates(v: Double?) = of(v, 1.5, 5.0)
        fun sugars(v: Double?) = of(v, 5.0, 22.5)
        fun salt(v: Double?) = of(v, 0.3, 1.5)
    }
}

enum class Risk(val label: String, val penalty: Int) { LOW("Low concern", 2), MODERATE("Some concern", 7), HIGH("Higher concern", 15) }

data class Additive(val code: String, val name: String, val what: String, val risk: Risk, val note: String)

/**
 * Common food additives with a plain-English note. Concern levels follow EFSA/WHO reviews and published
 * research as a rough guide; all of these are legal in the UK in permitted amounts.
 */
object Additives {
    private val L = Risk.LOW; private val M = Risk.MODERATE; private val H = Risk.HIGH
    private val list = listOf(
        Additive("e100", "Curcumin", "Colour (from turmeric)", L, "Natural yellow colour."),
        Additive("e102", "Tartrazine", "Colour", M, "One of the 'Southampton six' colours; UK labels must warn it may affect children's activity and attention."),
        Additive("e104", "Quinoline yellow", "Colour", M, "Southampton colour; carries a children's activity warning."),
        Additive("e110", "Sunset yellow", "Colour", M, "Southampton colour; carries a children's activity warning."),
        Additive("e120", "Carmine", "Colour (from insects)", L, "Can cause allergic reactions in some people; not vegetarian."),
        Additive("e122", "Carmoisine", "Colour", M, "Southampton colour; carries a children's activity warning."),
        Additive("e124", "Ponceau 4R", "Colour", M, "Southampton colour; carries a children's activity warning."),
        Additive("e129", "Allura red", "Colour", M, "Southampton colour; carries a children's activity warning."),
        Additive("e133", "Brilliant blue", "Colour", L, "Synthetic blue colour."),
        Additive("e150a", "Plain caramel", "Colour", L, "Made by heating sugar."),
        Additive("e150c", "Ammonia caramel", "Colour", M, "Caramel colour made with ammonia; some by-products have been studied for safety."),
        Additive("e150d", "Sulphite ammonia caramel", "Colour", M, "Common in colas; can contain 4-MEI, which has been studied for possible health effects."),
        Additive("e160a", "Carotenes", "Colour", L, "Natural orange colour (like in carrots)."),
        Additive("e160c", "Paprika extract", "Colour", L, "Natural colour from peppers."),
        Additive("e162", "Beetroot red", "Colour", L, "Natural colour from beetroot."),
        Additive("e170", "Calcium carbonate", "Colour / firming agent", L, "Chalk; also a source of calcium."),
        Additive("e171", "Titanium dioxide", "Whitening colour", H, "Banned in EU food since 2022 after EFSA couldn't rule out genetic harm; still allowed in Great Britain."),
        Additive("e200", "Sorbic acid", "Preservative", L, "Widely used, considered safe."),
        Additive("e202", "Potassium sorbate", "Preservative", L, "Widely used, considered safe."),
        Additive("e210", "Benzoic acid", "Preservative", M, "Can trigger reactions in sensitive people, e.g. asthma."),
        Additive("e211", "Sodium benzoate", "Preservative", M, "Can form benzene with vitamin C in drinks; part of the Southampton study mix."),
        Additive("e220", "Sulphur dioxide", "Preservative", M, "Can trigger asthma; must be labelled as an allergen (sulphites)."),
        Additive("e223", "Sodium metabisulphite", "Preservative", M, "A sulphite; can trigger asthma in sensitive people."),
        Additive("e250", "Sodium nitrite", "Preservative (cured meats)", H, "Can form nitrosamines; processed meat is linked to bowel cancer."),
        Additive("e251", "Sodium nitrate", "Preservative (cured meats)", H, "Converts to nitrite; linked with processed-meat cancer risk."),
        Additive("e252", "Potassium nitrate", "Preservative (cured meats)", H, "Converts to nitrite; linked with processed-meat cancer risk."),
        Additive("e270", "Lactic acid", "Acidity regulator", L, "Naturally made in fermentation."),
        Additive("e290", "Carbon dioxide", "Fizz", L, "The bubbles in fizzy drinks."),
        Additive("e296", "Malic acid", "Acidity regulator", L, "Found naturally in apples."),
        Additive("e300", "Ascorbic acid", "Antioxidant", L, "Vitamin C."),
        Additive("e301", "Sodium ascorbate", "Antioxidant", L, "A form of vitamin C."),
        Additive("e306", "Tocopherols", "Antioxidant", L, "Vitamin E."),
        Additive("e320", "BHA", "Antioxidant", H, "Classed by IARC as possibly carcinogenic to humans."),
        Additive("e321", "BHT", "Antioxidant", M, "Synthetic antioxidant; studies on health effects are mixed."),
        Additive("e322", "Lecithins", "Emulsifier", L, "Usually from soy or sunflower."),
        Additive("e325", "Sodium lactate", "Acidity regulator", L, "Considered safe."),
        Additive("e330", "Citric acid", "Acidity regulator", L, "Found naturally in citrus fruit."),
        Additive("e331", "Sodium citrates", "Acidity regulator", L, "Considered safe."),
        Additive("e332", "Potassium citrates", "Acidity regulator", L, "Considered safe."),
        Additive("e334", "Tartaric acid", "Acidity regulator", L, "Found naturally in grapes."),
        Additive("e338", "Phosphoric acid", "Acidity regulator", M, "Used in colas; high phosphate intake is linked to bone and kidney concerns."),
        Additive("e339", "Sodium phosphates", "Emulsifying salt", M, "Added phosphates; high intake linked to kidney and heart concerns."),
        Additive("e340", "Potassium phosphates", "Emulsifying salt", M, "Added phosphates."),
        Additive("e341", "Calcium phosphates", "Raising agent", L, "Considered safe."),
        Additive("e407", "Carrageenan", "Thickener", M, "Studied for possible gut inflammation."),
        Additive("e410", "Locust bean gum", "Thickener", L, "From carob seeds."),
        Additive("e412", "Guar gum", "Thickener", L, "Plant fibre."),
        Additive("e414", "Gum arabic", "Thickener", L, "Plant gum."),
        Additive("e415", "Xanthan gum", "Thickener", L, "Made by fermentation."),
        Additive("e420", "Sorbitol", "Sweetener", L, "Can have a laxative effect in large amounts."),
        Additive("e422", "Glycerol", "Humectant", L, "Keeps food moist."),
        Additive("e433", "Polysorbate 80", "Emulsifier", M, "Some studies link this emulsifier to gut-lining changes."),
        Additive("e440", "Pectins", "Gelling agent", L, "Plant fibre from fruit."),
        Additive("e450", "Diphosphates", "Raising agent", M, "Added phosphates."),
        Additive("e451", "Triphosphates", "Emulsifying salt", M, "Added phosphates."),
        Additive("e452", "Polyphosphates", "Emulsifying salt", M, "Added phosphates."),
        Additive("e460", "Cellulose", "Bulking agent", L, "Plant fibre."),
        Additive("e466", "Carboxymethyl cellulose", "Thickener", M, "Studies link this emulsifier to gut changes."),
        Additive("e471", "Mono- and diglycerides", "Emulsifier", M, "Very common; a 2023 French study linked it with higher heart-disease risk."),
        Additive("e472e", "DATEM", "Emulsifier", L, "Common in bread."),
        Additive("e476", "PGPR", "Emulsifier", L, "Used in chocolate."),
        Additive("e481", "Sodium stearoyl lactylate", "Emulsifier", L, "Common in bread."),
        Additive("e500", "Sodium carbonates", "Raising agent", L, "Includes bicarbonate of soda."),
        Additive("e503", "Ammonium carbonates", "Raising agent", L, "Raising agent for biscuits."),
        Additive("e509", "Calcium chloride", "Firming agent", L, "Considered safe."),
        Additive("e551", "Silicon dioxide", "Anti-caking agent", L, "Stops powders clumping."),
        Additive("e621", "Monosodium glutamate", "Flavour enhancer", L, "MSG; considered safe for most people."),
        Additive("e627", "Disodium guanylate", "Flavour enhancer", L, "Often used with MSG."),
        Additive("e631", "Disodium inosinate", "Flavour enhancer", L, "Often used with MSG."),
        Additive("e635", "Disodium ribonucleotides", "Flavour enhancer", L, "Often used with MSG."),
        Additive("e950", "Acesulfame K", "Sweetener", M, "Artificial sweetener; long-term effects still being studied."),
        Additive("e951", "Aspartame", "Sweetener", M, "IARC classed it as possibly carcinogenic in 2023; WHO kept the daily limit unchanged."),
        Additive("e952", "Cyclamate", "Sweetener", M, "Artificial sweetener; banned in the US."),
        Additive("e954", "Saccharin", "Sweetener", M, "Artificial sweetener."),
        Additive("e955", "Sucralose", "Sweetener", M, "Artificial sweetener; recent studies question its effect on gut bacteria."),
        Additive("e960", "Steviol glycosides", "Sweetener", L, "From the stevia plant."),
        Additive("e967", "Xylitol", "Sweetener", L, "Sugar alcohol; laxative in large amounts."),
        Additive("e968", "Erythritol", "Sweetener", M, "A 2023 study linked high blood levels with heart risk."),
        Additive("e1422", "Acetylated distarch adipate", "Thickener", L, "Modified starch."),
        Additive("e1442", "Hydroxypropyl distarch phosphate", "Thickener", L, "Modified starch."),
    ).associateBy { it.code }

    fun info(code: String): Additive? = list[code.lowercase(Locale.UK).removePrefix("en:").trim()]

    fun label(code: String) = info(code)?.let { "${it.code.uppercase()} ${it.name}" } ?: code.removePrefix("en:").uppercase()
}

/** Product data from Open Food Facts (free, no key). */
object FoodFacts {
    private const val FIELDS = "product_name,brands,quantity,nutriscore_grade,nova_group,additives_tags,allergens_tags," +
        "ingredients_text_en,ingredients_text,nutriments,categories_tags"

    private fun get(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "DigitalPantry/3.0 (Android)")
        c.connectTimeout = 15_000; c.readTimeout = 20_000
        try { return JSONObject(c.inputStream.bufferedReader().use { it.readText() }) } finally { c.disconnect() }
    }

    private fun clean(tags: JSONArray?) = tags.strings().map { it.substringAfter(':').replace('-', ' ') }

    private fun toInfo(p: JSONObject): HealthInfo {
        val n = p.optJSONObject("nutriments") ?: JSONObject()
        fun v(k: String) = if (n.has(k)) n.optDouble(k).takeIf { !it.isNaN() } else null
        return HealthInfo(
            p.optString("product_name").trim(), p.optString("brands").substringBefore(',').trim(),
            p.optString("nutriscore_grade").lowercase(Locale.UK).takeIf { it in listOf("a", "b", "c", "d", "e") } ?: "",
            p.optInt("nova_group"),
            p.optJSONArray("additives_tags").strings().map { it.substringAfter(':').lowercase(Locale.UK) },
            clean(p.optJSONArray("allergens_tags")),
            p.optString("ingredients_text_en").ifBlank { p.optString("ingredients_text") },
            v("energy-kcal_100g"), v("fat_100g"), v("saturated-fat_100g"), v("sugars_100g"), v("salt_100g"), v("fiber_100g"), v("proteins_100g"),
            p.optJSONArray("categories_tags").strings().lastOrNull { it.startsWith("en:") } ?: "",
            "Open Food Facts",
        )
    }

    /** Looks up a barcode: name, pack size and health details. */
    suspend fun lookup(code: String): Draft? = withContext(Dispatchers.IO) {
        runCatching {
            val o = get("https://world.openfoodfacts.org/api/v2/product/$code.json?fields=$FIELDS")
            if (o.optInt("status") != 1) return@runCatching null
            val p = o.getJSONObject("product")
            val name = p.optString("product_name").trim().ifBlank { return@runCatching null }
            val q = Regex("""([\d.,]+)\s*(kg|g|ml|cl|l)\b""", RegexOption.IGNORE_CASE).find(p.optString("quantity"))
            val amt = q?.let { Units.norm(it.groupValues[1].replace(",", ".").toDoubleOrNull() ?: 0.0, it.groupValues[2]) }
            val g = guess(name)
            val info = toInfo(p)
            Draft(name, g.emoji, g.category, amt?.first?.takeIf { it > 0 }, amt?.second ?: "pcs", g.days, HealthScore.score(info), null, "g",
                barcode = code, info = info.json().toString())
        }.getOrNull()
    }

    /** Finds a product by name and returns it with its score, or null if it isn't in Open Food Facts. */
    suspend fun byName(name: String): Pair<String, Int>? = withContext(Dispatchers.IO) {
        runCatching {
            val q = java.net.URLEncoder.encode(name, "UTF-8")
            val o = get("https://world.openfoodfacts.org/cgi/search.pl?search_terms=$q&search_simple=1&json=1&page_size=3&fields=$FIELDS")
            o.optJSONArray("products").objects().map { toInfo(it) }
                .firstOrNull { it.name.isNotBlank() && (it.nutri.isNotEmpty() || it.nova > 0) }
                ?.let { (if (it.brand.isNotBlank()) "${it.brand} ${it.name}" else it.name) to HealthScore.score(it) }
        }.getOrNull()
    }

    /** Products in the same category that score higher, sold in the UK. */
    suspend fun alternatives(h: HealthInfo): List<Pair<String, Int>> = withContext(Dispatchers.IO) {
        if (h.category.isBlank()) return@withContext emptyList()
        runCatching {
            val cat = java.net.URLEncoder.encode(h.category, "UTF-8")
            val o = get(
                "https://world.openfoodfacts.org/api/v2/search?categories_tags=$cat&countries_tags=en:united-kingdom" +
                    "&fields=$FIELDS&sort_by=popularity_key&page_size=40",
            )
            val mine = HealthScore.score(h)
            o.optJSONArray("products").objects().map { toInfo(it) }
                .filter { it.name.isNotBlank() && !it.name.equals(h.name, true) && (it.nutri.isNotEmpty() || it.nova > 0) }
                .map { (if (it.brand.isNotBlank()) "${it.brand} ${it.name}" else it.name) to HealthScore.score(it) }
                .filter { it.second > mine }
                .distinctBy { it.first.lowercase(Locale.UK) }
                .sortedByDescending { it.second }
                .take(4)
        }.getOrDefault(emptyList())
    }
}
