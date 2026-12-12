package com.digitalpantry

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

val DIETS = listOf("Vegetarian", "Vegan", "Pescatarian", "Halal", "Kosher", "Gluten-free", "Dairy-free", "Nut-free", "Egg-free", "Low-carb", "High-protein")

class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("pantry2", Context.MODE_PRIVATE)

    val items = mutableStateListOf<Item>()
    val suggestions = mutableStateListOf<Recipe>()
    val plan = mutableStateListOf<Recipe>()
    val feedback = mutableStateListOf<Feedback>()
    val diets = mutableStateListOf<String>()
    val shopping = mutableStateListOf<ShopItem>()
    val favourites = mutableStateListOf<Recipe>()
    val cardInfo = mutableStateListOf<String>()
    val receipts = mutableStateListOf<Receipt>()

    /** Items that just ran out, waiting for the "add to shopping list?" prompt. */
    val ranOut = mutableStateListOf<Item>()

    /** Called with a data kind ("items", "shopping"...) after every local change, for sync. */
    var onChange: ((String) -> Unit)? = null
    private var importing = false
    private fun changed(kind: String) { if (!importing) onChange?.invoke(kind) }

    var supermarket by mutableStateOf(p.getString("supermarket", "Tesco") ?: "Tesco")
        private set
    var notify by mutableStateOf(p.getBoolean("notify", true))
        private set

    var apiKey by mutableStateOf(p.getString("key", "") ?: "")
        private set
    var avoid by mutableStateOf(p.getString("avoid", "") ?: "")
        private set
    var staples by mutableStateOf(p.getString("staples", "salt, pepper, cooking oil, water") ?: "")
        private set
    var servings by mutableStateOf(p.getInt("servings", 2))
        private set
    var theme by mutableStateOf(p.getInt("theme", 0))
        private set
    fun pref(k: String): String = p.getString(k, "") ?: ""
    fun setPref(k: String, v: String) = p.edit().putString(k, v).apply()

    init {
        load("items") { items += Item.from(it) }
        load("suggestions") { suggestions += Recipe.from(it) }
        load("plan") { plan += Recipe.from(it) }
        load("feedback") { feedback += Feedback.from(it) }
        load("shopping") { shopping += ShopItem.from(it) }
        load("favourites") { favourites += Recipe.from(it) }
        load("receipts") { receipts += Receipt.from(it) }
        diets += (p.getString("diets", "") ?: "").split("|").filter { it.isNotBlank() }
        cardInfo += (p.getString("cardInfo", null) ?: "Time|Calories|Pantry match").split("|").filter { it.isNotBlank() }
        migrateOld(ctx)
    }

    private fun load(key: String, add: (org.json.JSONObject) -> Unit) {
        runCatching { JSONArray(p.getString(key, "[]") ?: "[]").objects().forEach(add) }
    }

    /** Brings over items saved by the first version of the app. */
    private fun migrateOld(ctx: Context) {
        val old = ctx.getSharedPreferences("dp", Context.MODE_PRIVATE)
        val raw = old.getString("i", null) ?: return
        runCatching {
            JSONArray(raw).objects().forEach {
                val name = it.getString("n"); val g = guess(name)
                items += Item(it.getLong("id"), name, g.emoji, g.category, it.optInt("q", 1).toDouble(), "pcs", it.getLong("e"), it.optInt("s", g.score))
            }
        }
        old.edit().clear().apply()
        saveItems()
    }

    private fun put(key: String, arr: JSONArray) = p.edit().putString(key, arr.toString()).apply()
    fun saveItems() { put("items", itemsJson()); changed("items") }
    private fun saveSuggestions() = put("suggestions", JSONArray(suggestions.map { it.json() }))
    private fun savePlan() { put("plan", planJson()); changed("plan") }
    private fun saveFeedback() { put("feedback", feedbackJson()); changed("feedback") }
    private fun saveShopping() { put("shopping", shoppingJson()); changed("shopping") }
    private fun saveFavourites() { put("favourites", favouritesJson()); changed("favourites") }

    private fun itemsJson() = JSONArray(items.map { it.json() })
    private fun planJson() = JSONArray(plan.map { it.json() })
    private fun feedbackJson() = JSONArray(feedback.map { it.json() })
    private fun shoppingJson() = JSONArray(shopping.map { it.json() })
    private fun favouritesJson() = JSONArray(favourites.map { it.json() })
    private fun receiptsJson() = JSONArray(receipts.map { it.json() })
    private fun saveReceipts() { put("receipts", receiptsJson()); changed("receipts") }
    private fun settingsJson() = JSONObject().put("diets", JSONArray(diets.toList())).put("avoid", avoid).put("staples", staples)
        .put("servings", servings).put("supermarket", supermarket).put("key", apiKey)

    // ---------- Sync ----------

    val SYNC_KINDS = listOf("items", "shopping", "favourites", "plan", "feedback", "settings", "receipts")

    fun export(kind: String): Any = when (kind) {
        "items" -> itemsJson(); "shopping" -> shoppingJson(); "favourites" -> favouritesJson()
        "plan" -> planJson(); "feedback" -> feedbackJson(); "receipts" -> receiptsJson(); else -> settingsJson()
    }

    /** Replaces local data with data from the household, without echoing it back. */
    fun importDoc(kind: String, data: Any) {
        importing = true
        try {
            when (kind) {
                "items" -> { items.clear(); (data as JSONArray).objects().forEach { items += Item.from(it) }; put("items", itemsJson()) }
                "shopping" -> { shopping.clear(); (data as JSONArray).objects().forEach { shopping += ShopItem.from(it) }; put("shopping", shoppingJson()) }
                "favourites" -> { favourites.clear(); (data as JSONArray).objects().forEach { favourites += Recipe.from(it) }; put("favourites", favouritesJson()) }
                "plan" -> { plan.clear(); (data as JSONArray).objects().forEach { plan += Recipe.from(it) }; put("plan", planJson()) }
                "receipts" -> { receipts.clear(); (data as JSONArray).objects().forEach { receipts += Receipt.from(it) }; put("receipts", receiptsJson()) }
                "feedback" -> { feedback.clear(); (data as JSONArray).objects().forEach { feedback += Feedback.from(it) }; put("feedback", feedbackJson()) }
                "settings" -> {
                    val o = data as JSONObject
                    diets.clear(); diets += o.optJSONArray("diets").strings()
                    p.edit().putString("diets", diets.joinToString("|")).apply()
                    updateAvoid(o.optString("avoid", avoid)); updateStaples(o.optString("staples", staples))
                    updateServings(o.optInt("servings", servings)); updateSupermarket(o.optString("supermarket", supermarket))
                    o.optString("key").takeIf { it.isNotBlank() && apiKey.isBlank() }?.let { updateKey(it) }
                }
            }
        } finally { importing = false }
    }

    /** Joining a household: keep any local pantry/list items it doesn't already have. */
    fun mergeInto(kind: String, remote: JSONArray): JSONArray {
        val ids = remote.objects().map { it.optLong("id") }.toSet()
        val local = (export(kind) as JSONArray).objects().filter { it.optLong("id") !in ids }
        local.forEach { remote.put(it) }
        return remote
    }

    fun newId(): Long = System.currentTimeMillis() * 1000 + (0..999).random()

    fun upsert(item: Item) {
        val i = items.indexOfFirst { it.id == item.id }
        if (i >= 0) items[i] = item else items += item
        saveItems()
    }

    fun addAll(list: List<Item>) { items += list; saveItems() }
    fun remove(item: Item) { items.removeAll { it.id == item.id }; ranOut += item; saveItems() }
    fun item(id: Long?): Item? = items.firstOrNull { it.id == id }

    /** Takes [amount] (in the item's base unit) off an item, or all of it when amount is null. */
    fun use(id: Long, amount: Double?) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        val cur = items[i]
        val left = if (amount == null) 0.0 else cur.amount - amount
        if (left <= 0.0001) { items.removeAt(i); ranOut += cur } else items[i] = cur.copy(amount = left)
        saveItems()
    }

    fun removeRanOut() = ranOut.clear()

    // ---------- Shopping list ----------

    fun addShop(name: String, amount: Double?, unit: String, from: String = "") {
        val n = name.trim().replaceFirstChar { it.titlecase(Locale.UK) }
        if (n.isEmpty()) return
        val i = shopping.indexOfFirst { !it.checked && it.name.equals(n, true) }
        if (i >= 0) {
            val cur = shopping[i]
            val merged = if (cur.amount != null && amount != null && cur.unit == unit) cur.amount + amount else cur.amount ?: amount
            shopping[i] = cur.copy(amount = merged, price = null)
        } else {
            val g = guess(n)
            shopping += ShopItem(newId(), n, amount, unit, g.emoji, g.category, from = from)
        }
        saveShopping()
    }

    fun removeShop(x: ShopItem) { shopping.removeAll { it.id == x.id }; saveShopping() }
    fun clearTicked() { shopping.removeAll { it.checked }; saveShopping() }

    /** Ticking puts the item into the pantry; unticking takes it back out. */
    fun tick(x: ShopItem) {
        val i = shopping.indexOfFirst { it.id == x.id }
        if (i < 0) return
        if (!x.checked) {
            val g = guess(x.name)
            val item = Item(newId(), x.name, x.emoji, x.category, x.amount ?: 1.0, if (x.amount == null) "pcs" else x.unit, today() + g.days, g.score)
            items += item; saveItems()
            shopping[i] = x.copy(checked = true, pantryId = item.id)
        } else {
            x.pantryId?.let { id -> items.removeAll { it.id == id }; saveItems() }
            shopping[i] = x.copy(checked = false, pantryId = null)
        }
        saveShopping()
    }

    fun setPrice(name: String, price: Double?, product: String, link: String, estimate: Boolean) {
        val i = shopping.indexOfFirst { it.name.equals(name.trim(), true) }
        if (i >= 0) { shopping[i] = shopping[i].copy(price = price, product = product, link = link, estimate = estimate); saveShopping() }
    }

    // ---------- Receipts, spending and price history ----------

    /** Saves a receipt; returns false if the same one (store, date, total) is already saved. */
    fun addReceipt(r: Receipt): Boolean {
        if (receipts.any { it.store == r.store && it.day == r.day && Math.abs(it.total - r.total) < 0.01 }) return false
        receipts += r; receipts.sortByDescending { it.day }; saveReceipts(); return true
    }

    fun removeReceipt(r: Receipt) { receipts.removeAll { it.id == r.id }; saveReceipts() }

    /** Every time an item was bought, newest first. */
    fun priceHistory(name: String): List<Pair<Receipt, ReceiptLine>> {
        val n = name.lowercase(Locale.UK).trim()
        return receipts.flatMap { r -> r.lines.filter { it.name.lowercase(Locale.UK).trim() == n }.map { r to it } }
            .sortedByDescending { it.first.day }
    }

    fun lastPaid(name: String, store: String? = null): Pair<Receipt, ReceiptLine>? =
        priceHistory(name).firstOrNull { store == null || it.first.store == store }

    // ---------- Favourites ----------

    fun isFav(r: Recipe) = favourites.any { it.title.equals(r.title, true) }
    fun toggleFav(r: Recipe) {
        if (isFav(r)) favourites.removeAll { it.title.equals(r.title, true) }
        else favourites.add(0, r.copy(id = if (r.id.startsWith("fav-")) r.id else "fav-${System.currentTimeMillis()}", day = 0))
        saveFavourites()
    }
    fun addFavourite(r: Recipe) { favourites.add(0, r); saveFavourites() }

    fun setSuggestions(list: List<Recipe>) { suggestions.clear(); suggestions += list; saveSuggestions() }
    fun setPlan(list: List<Recipe>) { plan.clear(); plan += list; savePlan() }
    fun addSuggestion(r: Recipe) { suggestions += r; saveSuggestions() }
    fun addToPlan(r: Recipe) { plan += r; savePlan() }

    fun inPlan(r: Recipe) = plan.any { it.title.equals(r.title, true) }

    /** Adds a recipe idea to the weekly plan (covering one day), or takes it out again. */
    fun togglePlan(r: Recipe) {
        if (inPlan(r)) plan.removeAll { it.title.equals(r.title, true) }
        else plan += r.copy(id = "plan-${System.currentTimeMillis()}", day = 0, days = 1)
        savePlan()
    }

    fun setPlanDays(id: String, n: Int) {
        val i = plan.indexOfFirst { it.id == id }
        if (i >= 0) { plan[i] = plan[i].copy(days = n.coerceIn(1, 7)); savePlan() }
    }

    fun removeFromPlan(id: String) { plan.removeAll { it.id == id }; savePlan() }

    fun replaceInPlan(id: String, r: Recipe) {
        val i = plan.indexOfFirst { it.id == id }
        if (i >= 0) { plan[i] = r; savePlan() }
    }

    /** Saves a recipe's method once it has been written, wherever the recipe lives. */
    fun saveSteps(id: String, steps: List<String>) {
        val a = suggestions.indexOfFirst { it.id == id }
        if (a >= 0) { suggestions[a] = suggestions[a].copy(steps = steps); saveSuggestions() }
        val b = plan.indexOfFirst { it.id == id }
        if (b >= 0) { plan[b] = plan[b].copy(steps = steps); savePlan() }
        val c = favourites.indexOfFirst { it.id == id }
        if (c >= 0) { favourites[c] = favourites[c].copy(steps = steps); saveFavourites() }
    }

    fun rating(title: String): Boolean? = feedback.firstOrNull { it.title.equals(title, true) }?.liked

    fun rate(r: Recipe, liked: Boolean) {
        val current = rating(r.title)
        feedback.removeAll { it.title.equals(r.title, true) }
        if (current != liked) feedback.add(0, Feedback(r.title, liked, r.ings.joinToString(", ") { it.name }))
        while (feedback.size > 60) feedback.removeAt(feedback.size - 1)
        saveFeedback()
        if (liked == false && current != false) { suggestions.removeAll { it.id == r.id }; saveSuggestions() }
    }

    fun resetTaste() { feedback.clear(); saveFeedback() }

    fun updateKey(v: String) { apiKey = v.trim(); p.edit().putString("key", apiKey).apply(); changed("settings") }
    fun updateAvoid(v: String) { avoid = v; p.edit().putString("avoid", v).apply(); changed("settings") }
    fun updateStaples(v: String) { staples = v; p.edit().putString("staples", v).apply(); changed("settings") }
    fun updateServings(v: Int) { servings = v.coerceIn(1, 12); p.edit().putInt("servings", servings).apply(); changed("settings") }
    fun updateSupermarket(v: String) {
        if (v != supermarket) shopping.indices.forEach { shopping[it] = shopping[it].copy(price = null, product = "", link = "") }
        supermarket = v; p.edit().putString("supermarket", v).apply(); changed("settings")
    }
    fun updateNotify(v: Boolean) { notify = v; p.edit().putBoolean("notify", v).apply() }
    fun toggleCardInfo(v: String) {
        if (v in cardInfo) cardInfo.remove(v) else cardInfo.add(v)
        p.edit().putString("cardInfo", cardInfo.joinToString("|")).apply()
    }
    fun updateTheme(v: Int) { theme = v; p.edit().putInt("theme", v).apply() }
    fun toggleDiet(d: String) {
        if (d in diets) diets.remove(d) else diets.add(d)
        p.edit().putString("diets", diets.joinToString("|")).apply(); changed("settings")
    }

    /** True when a recipe ingredient is covered by the pantry or the user's staples. */
    fun has(ing: Ing): Boolean {
        if (ing.pantryId != null && item(ing.pantryId) != null) return true
        val n = ing.name.lowercase(Locale.UK)
        if (staples.lowercase(Locale.UK).split(",").map { it.trim() }.any { it.isNotEmpty() && (n.contains(it) || it.contains(n)) }) return true
        return items.any { val name = it.name.lowercase(Locale.UK); name.contains(n) || n.contains(name) }
    }
}
