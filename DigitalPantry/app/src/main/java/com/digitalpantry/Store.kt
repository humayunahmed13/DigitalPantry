package com.digitalpantry

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import java.util.Locale

val DIETS = listOf("Vegetarian", "Vegan", "Pescatarian", "Halal", "Kosher", "Gluten-free", "Dairy-free", "Nut-free", "Egg-free", "Low-carb", "High-protein")

class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("pantry2", Context.MODE_PRIVATE)

    val items = mutableStateListOf<Item>()
    val suggestions = mutableStateListOf<Recipe>()
    val plan = mutableStateListOf<Recipe>()
    val feedback = mutableStateListOf<Feedback>()
    val diets = mutableStateListOf<String>()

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
        diets += (p.getString("diets", "") ?: "").split("|").filter { it.isNotBlank() }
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
    fun saveItems() = put("items", JSONArray(items.map { it.json() }))
    private fun saveSuggestions() = put("suggestions", JSONArray(suggestions.map { it.json() }))
    private fun savePlan() = put("plan", JSONArray(plan.map { it.json() }))
    private fun saveFeedback() = put("feedback", JSONArray(feedback.map { it.json() }))

    fun newId(): Long = System.currentTimeMillis() * 1000 + (0..999).random()

    fun upsert(item: Item) {
        val i = items.indexOfFirst { it.id == item.id }
        if (i >= 0) items[i] = item else items += item
        saveItems()
    }

    fun addAll(list: List<Item>) { items += list; saveItems() }
    fun remove(item: Item) { items.removeAll { it.id == item.id }; saveItems() }
    fun item(id: Long?): Item? = items.firstOrNull { it.id == id }

    /** Takes [amount] (in the item's base unit) off an item, or all of it when amount is null. */
    fun use(id: Long, amount: Double?) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        val cur = items[i]
        val left = if (amount == null) 0.0 else cur.amount - amount
        if (left <= 0.0001) items.removeAt(i) else items[i] = cur.copy(amount = left)
        saveItems()
    }

    fun setSuggestions(list: List<Recipe>) { suggestions.clear(); suggestions += list; saveSuggestions() }
    fun setPlan(list: List<Recipe>) { plan.clear(); plan += list; savePlan() }
    fun addSuggestion(r: Recipe) { suggestions += r; saveSuggestions() }
    fun addToPlan(r: Recipe) { plan += r; savePlan() }

    /** Saves a recipe's method once it has been written, wherever the recipe lives. */
    fun saveSteps(id: String, steps: List<String>) {
        val a = suggestions.indexOfFirst { it.id == id }
        if (a >= 0) { suggestions[a] = suggestions[a].copy(steps = steps); saveSuggestions() }
        val b = plan.indexOfFirst { it.id == id }
        if (b >= 0) { plan[b] = plan[b].copy(steps = steps); savePlan() }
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

    fun updateKey(v: String) { apiKey = v.trim(); p.edit().putString("key", apiKey).apply() }
    fun updateAvoid(v: String) { avoid = v; p.edit().putString("avoid", v).apply() }
    fun updateStaples(v: String) { staples = v; p.edit().putString("staples", v).apply() }
    fun updateServings(v: Int) { servings = v.coerceIn(1, 12); p.edit().putInt("servings", servings).apply() }
    fun updateTheme(v: Int) { theme = v; p.edit().putInt("theme", v).apply() }
    fun toggleDiet(d: String) {
        if (d in diets) diets.remove(d) else diets.add(d)
        p.edit().putString("diets", diets.joinToString("|")).apply()
    }

    /** True when a recipe ingredient is covered by the pantry or the user's staples. */
    fun has(ing: Ing): Boolean {
        if (ing.pantryId != null && item(ing.pantryId) != null) return true
        val n = ing.name.lowercase(Locale.UK)
        if (staples.lowercase(Locale.UK).split(",").map { it.trim() }.any { it.isNotEmpty() && (n.contains(it) || it.contains(n)) }) return true
        return items.any { val name = it.name.lowercase(Locale.UK); name.contains(n) || n.contains(name) }
    }
}
