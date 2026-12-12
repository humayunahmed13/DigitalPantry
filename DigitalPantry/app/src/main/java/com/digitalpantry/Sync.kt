package com.digitalpantry

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** The household's Supabase project. Filled in once the project exists; can also be set in Settings. */
object SupaConfig {
    const val URL = "https://vjkifijbugvlbatwejrt.supabase.co"
    // Public "anon" key: safe to ship, row level security keeps each household's data private.
    const val KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InZqa2lmaWpidWd2bGJhdHdlanJ0Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTY5MjgyMzEsImV4cCI6MjExMjUwNDIzMX0._vGM-Xxj7-Iu76cQXF4thHz85r4VHA5apX-8OvGtKqo"
}

class SyncException(msg: String) : Exception(msg)

/**
 * Keeps one household's pantry, shopping list, favourites, plan, taste and settings in Supabase.
 * Each kind of data is one JSON document; the latest save wins.
 */
class Sync(ctx: Context, private val s: Store, private val scope: CoroutineScope) {
    private val p = ctx.getSharedPreferences("sync", Context.MODE_PRIVATE)
    private fun str(k: String, d: String = "") = p.getString(k, d) ?: d

    var url by mutableStateOf(str("url").ifBlank { SupaConfig.URL })
        private set
    var key by mutableStateOf(str("anon").ifBlank { SupaConfig.KEY })
        private set
    var email by mutableStateOf(str("email"))
        private set
    var household by mutableStateOf(str("hh"))
        private set
    var code by mutableStateOf(str("code"))
        private set
    var status by mutableStateOf("")
        private set
    var lastSync by mutableStateOf(p.getLong("last", 0))
        private set
    val members = mutableStateListOf<String>()

    private var access = str("access")
    private var refresh by mutableStateOf(str("refresh"))
    private var expiresAt = p.getLong("exp", 0)
    private val dirty = mutableSetOf<String>()
    private var pushJob: Job? = null
    private val lock = Mutex()

    val configured get() = url.isNotBlank() && key.isNotBlank()
    val signedIn get() = refresh.isNotBlank()
    val inHousehold get() = signedIn && household.isNotBlank()

    init {
        s.onChange = { kind -> markDirty(kind) }
    }

    fun setServer(u: String, k: String) {
        url = u.trim().trimEnd('/'); key = k.trim()
        p.edit().putString("url", url).putString("anon", key).apply()
    }

    // ---------- HTTP ----------

    private fun http(method: String, path: String, body: String?, token: String?, prefer: String? = null): Pair<Int, String> {
        val c = URL(url + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000; c.readTimeout = 20_000
            c.setRequestProperty("apikey", key)
            c.setRequestProperty("Authorization", "Bearer " + (token ?: key))
            c.setRequestProperty("Content-Type", "application/json")
            if (prefer != null) c.setRequestProperty("Prefer", prefer)
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            return code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } catch (e: java.io.IOException) {
            throw SyncException("Couldn't reach the sync server. Check your connection.")
        } finally { c.disconnect() }
    }

    private fun message(text: String): String = runCatching {
        val o = JSONObject(text)
        o.optString("msg").ifBlank { o.optString("message") }.ifBlank { o.optString("error_description") }.ifBlank { o.optString("error") }
    }.getOrDefault("").ifBlank { text.take(160) }

    private fun saveSession(o: JSONObject) {
        access = o.getString("access_token")
        refresh = o.getString("refresh_token")
        expiresAt = System.currentTimeMillis() / 1000 + o.optLong("expires_in", 3600)
        p.edit().putString("access", access).putString("refresh", refresh).putLong("exp", expiresAt).apply()
    }

    /** A valid access token, refreshing it when it's about to expire. */
    private fun token(): String {
        if (!signedIn) throw SyncException("Sign in first.")
        if (System.currentTimeMillis() / 1000 < expiresAt - 60) return access
        val (code, text) = http("POST", "/auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", refresh).toString(), null)
        if (code !in 200..299) {
            if (code in 400..499) clearSession()
            throw SyncException("Please sign in again.")
        }
        saveSession(JSONObject(text))
        return access
    }

    private fun rpc(fn: String, args: JSONObject): String {
        val (code, text) = http("POST", "/rest/v1/rpc/$fn", args.toString(), token())
        if (code !in 200..299) throw SyncException(message(text))
        return text
    }

    private fun clearSession() {
        access = ""; refresh = ""; expiresAt = 0
        p.edit().remove("access").remove("refresh").remove("exp").apply()
    }

    // ---------- Account ----------

    suspend fun signUp(mail: String, password: String): String = io {
        val (code, text) = http("POST", "/auth/v1/signup", JSONObject().put("email", mail.trim()).put("password", password).toString(), null)
        if (code !in 200..299) throw SyncException(message(text))
        val o = JSONObject(text)
        rememberEmail(mail)
        if (o.has("access_token")) { saveSession(o); afterSignIn(); "Account created ✓" }
        else "Check your email and tap the confirm link. If it opens a page that won't load, that's fine — you're confirmed. Then come back and sign in."
    }

    suspend fun signIn(mail: String, password: String): String = io {
        val (code, text) = http("POST", "/auth/v1/token?grant_type=password", JSONObject().put("email", mail.trim()).put("password", password).toString(), null)
        if (code !in 200..299) throw SyncException(message(text).let { if (it.contains("Email not confirmed", true)) "Confirm your email first (check your inbox)." else it })
        saveSession(JSONObject(text))
        rememberEmail(mail)
        afterSignIn()
        if (household.isBlank()) "Signed in ✓ Now create or join a household." else "Signed in and synced ✓"
    }

    private fun rememberEmail(mail: String) { email = mail.trim(); p.edit().putString("email", email).apply() }

    fun signOut() {
        clearSession()
        household = ""; code = ""; members.clear()
        p.edit().remove("hh").remove("code").apply()
        status = ""
    }

    private suspend fun afterSignIn() {
        loadHousehold()
        if (household.isNotBlank()) pullNow(merge = true)
    }

    // ---------- Household ----------

    private suspend fun loadHousehold() {
        val arr = JSONArray(rpc("my_household", JSONObject()))
        val o = arr.optJSONObject(0)
        val list = o?.optJSONArray("members").strings()
        withContext(Dispatchers.Main) {
            household = o?.optString("id") ?: ""
            code = o?.optString("code") ?: ""
            members.clear(); members += list
        }
        p.edit().putString("hh", household).putString("code", code).apply()
    }

    suspend fun refreshMembers() = io { loadHousehold() }

    /** Starts a household from this phone's data. */
    suspend fun create(): String = io {
        rpc("create_household", JSONObject().put("hname", "Home"))
        loadHousehold()
        for (k in s.SYNC_KINDS) push(k)
        "Household created ✓ Share the code with your partner."
    }

    /** Joins with a code; anything only on this phone is kept and added to the household. */
    suspend fun join(joinCode: String): String = io {
        rpc("join_household", JSONObject().put("join_code", joinCode.trim().uppercase()))
        loadHousehold()
        pullNow(merge = true)
        "Joined ✓ You're now sharing one pantry."
    }

    suspend fun leave(): String = io {
        rpc("leave_household", JSONObject())
        withContext(Dispatchers.Main) { household = ""; code = ""; members.clear() }
        p.edit().remove("hh").remove("code").apply()
        "You've left the household. Your data stays on this phone."
    }

    // ---------- Data ----------

    private fun stamp(kind: String) = str("stamp_$kind")
    private fun setStamp(kind: String, v: String) = p.edit().putString("stamp_$kind", v).apply()

    private fun markDirty(kind: String) {
        if (!inHousehold) return
        synchronized(dirty) { dirty += kind }
        pushJob?.cancel()
        pushJob = scope.launch {
            delay(1500)
            val kinds = synchronized(dirty) { dirty.toList() }
            try { io { kinds.forEach { push(it) } } } catch (e: Exception) { status = e.message ?: "Sync failed" }
        }
    }

    private suspend fun push(kind: String) = lock.withLock {
        val data = withContext(Dispatchers.Main) { s.export(kind) }
        val row = JSONObject().put("household_id", household).put("kind", kind).put("data", data)
        val (code, text) = http(
            "POST", "/rest/v1/household_data?on_conflict=household_id,kind", JSONArray().put(row).toString(), token(),
            prefer = "resolution=merge-duplicates,return=representation",
        )
        if (code !in 200..299) throw SyncException("Sync failed: " + message(text))
        JSONArray(text).optJSONObject(0)?.optString("updated_at")?.let { setStamp(kind, it) }
        synchronized(dirty) { dirty -= kind }
        markSynced()
    }

    private suspend fun markSynced() = withContext(Dispatchers.Main) {
        lastSync = System.currentTimeMillis(); p.edit().putLong("last", lastSync).apply(); status = ""
    }

    /** Fetches anything changed on another phone. */
    suspend fun pull() {
        if (!inHousehold || !configured) return
        try { io { pullNow(merge = false) } } catch (e: Exception) { withContext(Dispatchers.Main) { status = e.message ?: "Sync failed" } }
    }

    private suspend fun pullNow(merge: Boolean) {
        val (code, text) = http("GET", "/rest/v1/household_data?household_id=eq.$household&select=kind,data,updated_at", null, token())
        if (code !in 200..299) throw SyncException("Sync failed: " + message(text))
        val rows = JSONArray(text).objects()
        val toPush = mutableListOf<String>()
        for (row in rows) {
            val kind = row.optString("kind")
            if (kind !in s.SYNC_KINDS) continue
            val updated = row.optString("updated_at")
            val isDirty = synchronized(dirty) { kind in dirty }
            if (isDirty || (!merge && updated == stamp(kind))) continue
            var data = row.opt("data") ?: continue
            if (merge && (kind == "items" || kind == "shopping" || kind == "receipts") && data is JSONArray) {
                val before = data.length()
                data = withContext(Dispatchers.Main) { s.mergeInto(kind, data as JSONArray) }
                if ((data as JSONArray).length() > before) toPush += kind
            }
            val d = data
            withContext(Dispatchers.Main) { s.importDoc(kind, d) }
            setStamp(kind, updated)
        }
        // Kinds the household doesn't have yet come from this phone.
        if (merge) s.SYNC_KINDS.filter { k -> rows.none { it.optString("kind") == k } }.forEach { toPush += it }
        toPush.distinct().forEach { push(it) }
        markSynced()
    }

    suspend fun syncNow(): String = io { pullNow(merge = false); "Synced ✓" }

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        if (!configured) throw SyncException("Sync isn't set up yet.")
        block()
    }
}
