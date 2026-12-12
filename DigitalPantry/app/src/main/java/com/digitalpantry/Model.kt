package com.digitalpantry

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

fun today(): Long = LocalDate.now().toEpochDay()

fun dayLabel(epochDay: Long): String =
    LocalDate.ofEpochDay(epochDay).format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK))

/** A pantry item. Amount is always stored in a base unit: g, ml or pcs. */
data class Item(
    val id: Long,
    val name: String,
    val emoji: String,
    val category: String,
    val amount: Double,
    val unit: String,
    val exp: Long,
    val score: Int,
    val barcode: String = "",
    /** Product health details (HealthInfo as JSON), once looked up. */
    val info: String = "",
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("n", name).put("em", emoji).put("c", category)
        .put("a", amount).put("u", unit).put("e", exp).put("s", score).put("bc", barcode).put("hi", info)

    val health: HealthInfo? get() = if (info.isBlank()) null else runCatching { HealthInfo.from(JSONObject(info)) }.getOrNull()

    companion object {
        fun from(o: JSONObject) = Item(
            o.getLong("id"), o.getString("n"), o.optString("em", "🥫"), o.optString("c", "Other"),
            o.optDouble("a", 1.0), o.optString("u", "pcs"), o.getLong("e"), o.optInt("s", 50),
            o.optString("bc"), o.optString("hi"),
        )
    }
}

/** An item read from a receipt or barcode, before it goes into the pantry. */
data class Draft(
    val name: String,
    val emoji: String,
    val category: String,
    val amount: Double?,
    val unit: String,
    val days: Int,
    val score: Int,
    val suggestAmount: Double?,
    val suggestUnit: String,
    val barcode: String = "",
    val info: String = "",
    /** What was paid for this line on the receipt. */
    val price: Double? = null,
) {
    val needsAmount get() = amount == null
}

data class Ing(val name: String, val amount: Double?, val unit: String, val pantryId: Long?) {
    fun json(): JSONObject = JSONObject().put("name", name).put("amount", amount ?: JSONObject.NULL)
        .put("unit", unit).put("pantryId", pantryId ?: JSONObject.NULL)

    companion object {
        fun from(o: JSONObject) = Ing(
            o.optString("name"),
            if (o.isNull("amount")) null else o.optDouble("amount").takeIf { !it.isNaN() },
            o.optString("unit", "pcs"),
            if (o.isNull("pantryId")) null else o.optLong("pantryId").takeIf { it != 0L },
        )
    }
}

data class Recipe(
    val id: String,
    val title: String,
    val emoji: String,
    val minutes: Int,
    val servings: Int,
    val ings: List<Ing>,
    val steps: List<String>,
    val kcal: Int,
    val protein: Int,
    val carbs: Int,
    val fat: Int,
    val tags: List<String>,
    val why: String,
    val day: Long = 0,
    /** In the weekly plan: how many days this meal covers. */
    val days: Int = 1,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("title", title).put("emoji", emoji)
        .put("minutes", minutes).put("servings", servings)
        .put("ingredients", JSONArray(ings.map { it.json() }))
        .put("steps", JSONArray(steps))
        .put("nutrition", JSONObject().put("kcal", kcal).put("protein", protein).put("carbs", carbs).put("fat", fat))
        .put("tags", JSONArray(tags)).put("why", why).put("day", day).put("days", days)

    companion object {
        fun from(o: JSONObject): Recipe {
            val n = o.optJSONObject("nutrition") ?: JSONObject()
            return Recipe(
                o.optString("id").ifBlank { System.nanoTime().toString() },
                o.optString("title", "Recipe"),
                o.optString("emoji", "🍽️").ifBlank { "🍽️" },
                o.optInt("minutes", 30),
                o.optInt("servings", 2),
                o.optJSONArray("ingredients").objects().map { Ing.from(it) },
                o.optJSONArray("steps").strings(),
                n.optInt("kcal"), n.optInt("protein"), n.optInt("carbs"), n.optInt("fat"),
                o.optJSONArray("tags").strings().let { t ->
                    if (o.optString("course").equals("dessert", true) && t.none { it.equals("dessert", true) }) t + "dessert" else t
                },
                o.optString("why"),
                o.optLong("day", 0),
                o.optInt("days", 1).coerceIn(1, 7),
            )
        }
    }
}

data class Feedback(val title: String, val liked: Boolean, val ings: String) {
    fun json(): JSONObject = JSONObject().put("t", title).put("l", liked).put("i", ings)

    companion object {
        fun from(o: JSONObject) = Feedback(o.getString("t"), o.getBoolean("l"), o.optString("i"))
    }
}

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter { it.isNotBlank() }

object Units {
    /** Converts any unit to g, ml or pcs. */
    fun norm(amount: Double, unit: String): Pair<Double, String> = when (unit.lowercase(Locale.UK).trim()) {
        "g", "gram", "grams", "gr" -> amount to "g"
        "kg", "kilo", "kilos" -> amount * 1000 to "g"
        "ml" -> amount to "ml"
        "cl" -> amount * 10 to "ml"
        "l", "litre", "litres", "liter", "liters", "ltr" -> amount * 1000 to "ml"
        "pint", "pints", "pt" -> amount * 568 to "ml"
        "oz" -> amount * 28.35 to "g"
        "lb", "lbs" -> amount * 453.6 to "g"
        "tbsp" -> amount * 15 to "ml"
        "tsp" -> amount * 5 to "ml"
        "cup", "cups" -> amount * 240 to "ml"
        else -> amount to "pcs"
    }

    fun show(amount: Double, unit: String): String = when {
        unit == "g" && amount >= 1000 -> "${num(amount / 1000)} kg"
        unit == "ml" && amount >= 1000 -> "${num(amount / 1000)} L"
        unit == "pcs" -> "×${num(amount)}"
        else -> "${num(amount)} $unit"
    }

    fun num(d: Double): String {
        val r = Math.round(d * 10) / 10.0
        return if (r % 1.0 == 0.0) r.toLong().toString() else r.toString()
    }
}

val CATEGORIES = listOf("Fruit & veg", "Dairy & eggs", "Meat & fish", "Bakery", "Cupboard", "Frozen", "Drinks", "Snacks", "Other")

fun categoryEmoji(c: String) = when (c) {
    "Fruit & veg" -> "🥦"; "Dairy & eggs" -> "🧀"; "Meat & fish" -> "🍗"; "Bakery" -> "🍞"
    "Cupboard" -> "🥫"; "Frozen" -> "🧊"; "Drinks" -> "🧃"; "Snacks" -> "🍪"; else -> "🛒"
}

/** keyword, emoji, category, shelf life (days), health score */
private val FOODS: List<List<String>> = """
apple|🍎|Fruit & veg|14|90;banana|🍌|Fruit & veg|5|85;spinach|🥬|Fruit & veg|5|95;broccoli|🥦|Fruit & veg|7|92;
carrot|🥕|Fruit & veg|21|90;tomato|🍅|Fruit & veg|7|85;onion|🧅|Fruit & veg|30|80;potato|🥔|Fruit & veg|30|70;
garlic|🧄|Fruit & veg|60|80;lettuce|🥬|Fruit & veg|6|90;pepper|🫑|Fruit & veg|7|88;cucumber|🥒|Fruit & veg|7|90;
mushroom|🍄|Fruit & veg|5|85;lemon|🍋|Fruit & veg|21|85;lime|🍋|Fruit & veg|21|85;avocado|🥑|Fruit & veg|5|88;
strawberr|🍓|Fruit & veg|5|90;grape|🍇|Fruit & veg|7|80;orange|🍊|Fruit & veg|14|85;corn|🌽|Fruit & veg|5|75;
chilli|🌶️|Fruit & veg|10|85;ginger|🫚|Fruit & veg|21|85;aubergine|🍆|Fruit & veg|7|88;courgette|🥒|Fruit & veg|7|90;
chicken|🍗|Meat & fish|3|65;beef|🥩|Meat & fish|3|45;mince|🥩|Meat & fish|2|45;lamb|🍖|Meat & fish|3|45;
salmon|🐟|Meat & fish|2|85;fish|🐟|Meat & fish|2|80;prawn|🦐|Meat & fish|2|80;bacon|🥓|Meat & fish|10|20;
sausage|🌭|Meat & fish|7|25;tuna|🐟|Cupboard|730|80;egg|🥚|Dairy & eggs|21|75;milk|🥛|Dairy & eggs|7|60;
yogurt|🥣|Dairy & eggs|10|70;yoghurt|🥣|Dairy & eggs|10|70;cheese|🧀|Dairy & eggs|21|40;butter|🧈|Dairy & eggs|30|25;
cream|🥛|Dairy & eggs|7|30;bread|🍞|Bakery|5|50;bagel|🥯|Bakery|5|45;wrap|🫓|Bakery|14|50;croissant|🥐|Bakery|3|30;
rice|🍚|Cupboard|365|60;pasta|🍝|Cupboard|365|55;spaghetti|🍝|Cupboard|365|55;noodle|🍜|Cupboard|365|50;
oat|🥣|Cupboard|180|88;bean|🫘|Cupboard|365|90;lentil|🫘|Cupboard|365|92;chickpea|🫘|Cupboard|365|90;
flour|🌾|Cupboard|365|55;sugar|🍬|Cupboard|730|8;oil|🫒|Cupboard|365|45;cereal|🥣|Cupboard|180|40;
honey|🍯|Cupboard|730|40;nut|🥜|Snacks|120|85;chocolate|🍫|Snacks|180|25;crisp|🥔|Snacks|90|15;
chip|🍟|Frozen|180|15;biscuit|🍪|Snacks|90|15;cookie|🍪|Snacks|60|15;ice cream|🍨|Frozen|90|12;
peas|🫛|Frozen|180|85;pizza|🍕|Frozen|90|25;juice|🧃|Drinks|7|40;soda|🥤|Drinks|180|5;cola|🥤|Drinks|180|5;
water|💧|Drinks|365|100;coffee|☕|Drinks|180|60;tea|🍵|Drinks|365|70
""".trim().replace("\n", "").split(";").filter { it.isNotBlank() }.map { it.split("|") }

data class Guess(val emoji: String, val category: String, val days: Int, val score: Int)

fun guess(name: String): Guess {
    val n = name.lowercase(Locale.UK)
    val f = FOODS.filter { n.contains(it[0]) }.maxByOrNull { it[0].length }
    return if (f == null) Guess("🛒", "Other", 7, 50) else Guess(f[1], f[2], f[3].toInt(), f[4].toInt())
}

/** Starter recipes used when no AI key is set. Ingredient names are matched against pantry items. */
val STARTERS: List<Recipe> = listOf(
    starter("Veggie omelette", "🍳", 15, listOf("egg", "spinach", "onion", "cheese"), "Whisk the eggs.|Soften the onion and spinach in a pan.|Pour in the eggs, scatter the cheese, fold and serve."),
    starter("Tomato garlic pasta", "🍝", 20, listOf("pasta", "tomato", "garlic", "oil"), "Boil the pasta.|Fry the garlic gently in oil.|Add chopped tomato and simmer 10 minutes.|Toss with the pasta."),
    starter("Chicken stir-fry", "🥡", 25, listOf("chicken", "pepper", "broccoli", "rice"), "Cook the rice.|Stir-fry the sliced chicken until golden.|Add the vegetables for 5 minutes and serve on the rice."),
    starter("Egg fried rice", "🍚", 15, listOf("rice", "egg", "carrot", "onion"), "Fry the onion and carrot.|Push aside and scramble the eggs.|Stir in cooked rice and fry until hot."),
    starter("Banana oat porridge", "🥣", 10, listOf("oat", "banana", "milk"), "Simmer the oats in milk for 5 minutes.|Top with sliced banana."),
    starter("Lentil soup", "🍲", 35, listOf("lentil", "carrot", "onion", "tomato"), "Soften the onion and carrot.|Add lentils, tomato and 1 litre of water.|Simmer 25 minutes and blend if you like."),
    starter("Lemon baked salmon", "🐟", 20, listOf("salmon", "broccoli", "lemon"), "Bake the salmon with lemon at 200°C for 12 minutes.|Steam the broccoli and serve together."),
    starter("Cheese toastie", "🥪", 10, listOf("bread", "cheese", "butter"), "Butter the outside of two slices.|Fill with cheese and toast in a pan until golden on both sides."),
)

private fun starter(t: String, e: String, m: Int, ings: List<String>, steps: String) =
    Recipe("s-$t", t, e, m, 2, ings.map { Ing(it, null, "pcs", null) }, steps.split("|"), 0, 0, 0, 0, emptyList(), "")

val Recipe.isDessert: Boolean get() = tags.any { it.equals("dessert", true) }
val Recipe.isMine: Boolean get() = tags.any { it.equals("my recipe", true) }

/** A shopping list line. When ticked it goes into the pantry as [pantryId]. */
data class ShopItem(
    val id: Long,
    val name: String,
    val amount: Double?,
    val unit: String,
    val emoji: String,
    val category: String,
    val checked: Boolean = false,
    val price: Double? = null,
    val product: String = "",
    val link: String = "",
    val from: String = "",
    val pantryId: Long? = null,
    /** True when the price is Gemini's estimate rather than found on the supermarket's site. */
    val estimate: Boolean = false,
) {
    fun json(): JSONObject = JSONObject().put("est", estimate).put("id", id).put("n", name).put("a", amount ?: JSONObject.NULL).put("u", unit)
        .put("em", emoji).put("c", category).put("ck", checked).put("p", price ?: JSONObject.NULL)
        .put("pr", product).put("l", link).put("f", from).put("pid", pantryId ?: JSONObject.NULL)

    companion object {
        fun from(o: JSONObject) = ShopItem(
            o.getLong("id"), o.getString("n"),
            if (o.isNull("a")) null else o.optDouble("a").takeIf { !it.isNaN() },
            o.optString("u", "pcs"), o.optString("em", "🛒"), o.optString("c", "Other"), o.optBoolean("ck"),
            if (o.isNull("p")) null else o.optDouble("p").takeIf { !it.isNaN() },
            o.optString("pr"), o.optString("l"), o.optString("f"),
            if (o.isNull("pid")) null else o.optLong("pid"),
            o.optBoolean("est"),
        )
    }
}

val SUPERMARKETS = listOf("Tesco", "Asda", "Aldi", "Lidl", "Sainsbury's", "Morrisons")

fun supermarketSite(name: String) = when (name) {
    "Tesco" -> "tesco.com/groceries"
    "Asda" -> "groceries.asda.com"
    "Aldi" -> "aldi.co.uk"
    "Lidl" -> "lidl.co.uk"
    "Sainsbury's" -> "sainsburys.co.uk/gol-ui/groceries"
    else -> "groceries.morrisons.com"
}

/** What a recipe card can show under its title. */
val CARD_INFO = listOf("Time", "Calories", "Pantry match", "Protein", "Carbs", "Fat")

val RECIPE_FILTERS = listOf("❤️ Favourites", "💪 High protein", "⚡ Under 30 min", "🥗 Under 500 kcal", "🍰 Dessert")

fun Recipe.matches(filter: String): Boolean = when (filter) {
    "💪 High protein" -> protein >= 30
    "⚡ Under 30 min" -> minutes <= 30
    "🥗 Under 500 kcal" -> kcal in 1 until 500
    "🍰 Dessert" -> isDessert
    else -> true
}

/** Extra instructions sent to Gemini for the chosen filters. */
fun filterPrompt(filters: Collection<String>): String = filters.mapNotNull {
    when (it) {
        "💪 High protein" -> "Every recipe must be high in protein: at least 30g protein per serving."
        "⚡ Under 30 min" -> "Every recipe must take 30 minutes or less."
        "🥗 Under 500 kcal" -> "Every recipe must be under 500 kcal per serving."
        "🍰 Dessert" -> "Every recipe must be a dessert or sweet treat, and include \"dessert\" in its tags."
        else -> null
    }
}.joinToString(" ")

fun Recipe.shareText(): String = buildString {
    append("$emoji $title\n")
    append("$minutes min · serves $servings")
    if (kcal > 0) append(" · $kcal kcal, ${protein}g protein per serving")
    append("\n\nIngredients\n")
    ings.forEach { append("• ${it.name}${it.amount?.let { a -> " – " + Units.show(a, it.unit) } ?: ""}\n") }
    if (steps.isNotEmpty()) {
        append("\nMethod\n")
        steps.forEachIndexed { i, st -> append("${i + 1}. $st\n") }
    }
    append("\nShared from Digital Pantry")
}

/** One priced line from a receipt. */
data class ReceiptLine(val name: String, val price: Double, val amount: Double?, val unit: String, val category: String) {
    fun json(): JSONObject = JSONObject().put("n", name).put("p", price).put("a", amount ?: JSONObject.NULL).put("u", unit).put("c", category)

    /** Price per kg / litre / item, when the pack size is known. */
    val unitPrice: Pair<Double, String>? get() = amount?.takeIf { it > 0 }?.let {
        when (unit) { "g" -> price / it * 1000 to "kg"; "ml" -> price / it * 1000 to "L"; else -> price / it to "each" }
    }

    companion object {
        fun from(o: JSONObject) = ReceiptLine(
            o.getString("n"), o.optDouble("p", 0.0),
            if (o.isNull("a")) null else o.optDouble("a").takeIf { !it.isNaN() }, o.optString("u", "pcs"), o.optString("c", "Other"),
        )
    }
}

/** A shopping trip: from a scanned receipt, or typed in by hand. */
data class Receipt(val id: Long, val store: String, val day: Long, val total: Double, val lines: List<ReceiptLine>, val manual: Boolean = false) {
    fun json(): JSONObject = JSONObject().put("id", id).put("s", store).put("d", day).put("t", total)
        .put("l", JSONArray(lines.map { it.json() })).put("m", manual)

    companion object {
        fun from(o: JSONObject) = Receipt(
            o.getLong("id"), o.optString("s", "Shop"), o.getLong("d"), o.optDouble("t", 0.0),
            o.optJSONArray("l").objects().map { ReceiptLine.from(it) }, o.optBoolean("m"),
        )
    }
}

/** Matches "TESCO STORES LTD" etc. to the supermarket list. */
fun normaliseStore(raw: String): String {
    val r = raw.lowercase(Locale.UK)
    return SUPERMARKETS.firstOrNull { r.contains(it.lowercase(Locale.UK).removeSuffix("'s").removeSuffix("s")) }
        ?: raw.trim().replaceFirstChar { it.titlecase(Locale.UK) }.ifBlank { "Shop" }
}
