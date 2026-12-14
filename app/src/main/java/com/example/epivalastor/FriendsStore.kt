package com.example.epivalastor

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

/** Un pote : son prénom, sa classe et le lien ICS de son emploi du temps. */
data class Friend(val id: String, val name: String, val className: String, val url: String)

/** Un créneau libre en commun (secondes epoch). */
data class CommonSlot(val start: Long, val end: Long)

/**
 * Liste des potes + cache de leurs cours.
 * Les potes sont dans les préférences, leurs cours dans un fichier JSON local
 * (comme ça on voit où ils sont même sans réseau).
 */
object FriendsStore {
    private const val KEY_FRIENDS = "friends_json"
    private const val KEY_MY_NAME = "friends_my_name"
    private const val CACHE_FILE = "friends_cache.json"
    const val QR_PREFIX = "EPIVALASTOR-POTE"

    val friends = mutableStateOf<List<Friend>>(emptyList())
    val events = mutableStateOf<Map<String, List<CourseEvent>>>(emptyMap())
    val refreshing = mutableStateOf(false)
    private var loaded = false

    private fun prefs(c: Context) = c.getSharedPreferences(AppSettings.PREFS_NAME, Context.MODE_PRIVATE)

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        try {
            val arr = JSONArray(prefs(context).getString(KEY_FRIENDS, "[]"))
            friends.value = (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Friend(o.getString("id"), o.getString("name"), o.optString("class"), o.getString("url"))
            }
        } catch (e: Exception) { e.printStackTrace() }
        try {
            val f = File(context.filesDir, CACHE_FILE)
            if (f.exists()) {
                val root = JSONObject(f.readText())
                events.value = root.keys().asSequence().associateWith { id ->
                    val a = root.getJSONArray(id)
                    (0 until a.length()).map { k ->
                        val e = a.getJSONArray(k)
                        CourseEvent(e.getString(0), e.getString(1), e.getString(2), e.getString(3), e.getLong(4), e.getLong(5))
                    }
                }
            }
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun saveFriends(context: Context) {
        val arr = JSONArray()
        friends.value.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("class", it.className).put("url", it.url)) }
        prefs(context).edit().putString(KEY_FRIENDS, arr.toString()).apply()
    }

    private fun saveCache(context: Context) {
        try {
            val root = JSONObject()
            events.value.forEach { (id, list) ->
                val a = JSONArray()
                list.forEach { e -> a.put(JSONArray().put(e.eventKey).put(e.title).put(e.description).put(e.location).put(e.startEpoch).put(e.endEpoch)) }
                root.put(id, a)
            }
            File(context.filesDir, CACHE_FILE).writeText(root.toString())
        } catch (e: Exception) { e.printStackTrace() }
    }

    fun add(context: Context, name: String, className: String, url: String): Friend {
        val f = Friend(System.currentTimeMillis().toString(), name.trim(), className.trim(), url.trim())
        friends.value = friends.value + f
        saveFriends(context)
        return f
    }

    fun remove(context: Context, id: String) {
        friends.value = friends.value.filterNot { it.id == id }
        events.value = events.value - id
        saveFriends(context)
        saveCache(context)
    }

    fun myName(context: Context): String = prefs(context).getString(KEY_MY_NAME, "") ?: ""
    fun setMyName(context: Context, name: String) = prefs(context).edit().putString(KEY_MY_NAME, name.trim()).apply()

    /** Texte du QR code : préfixe | prénom | classe | lien ICS. */
    fun qrPayload(name: String, className: String, url: String) = listOf(QR_PREFIX, name, className, url).joinToString("|")

    fun parseQr(text: String): Triple<String, String, String>? {
        val p = text.split("|")
        if (p.size < 4 || p[0] != QR_PREFIX) return null
        return Triple(p[1], p[2], p.subList(3, p.size).joinToString("|"))
    }

    /** Recharge l'emploi du temps de tous les potes (ou d'un seul). */
    suspend fun refresh(context: Context, only: Friend? = null) {
        refreshing.value = true
        try {
            val targets = only?.let { listOf(it) } ?: friends.value
            val ics = IcsManager()
            val results = coroutineScope {
                targets.map { f -> async { f.id to ics.fetchAndParseIcs(f.url) } }.awaitAll()
            }
            val map = events.value.toMutableMap()
            results.forEach { (id, list) -> if (list != null) map[id] = list }
            events.value = map
            saveCache(context)
        } finally {
            refreshing.value = false
        }
    }

    enum class State { IN_CLASS, FREE, NO_CLASS }
    data class Status(val state: State, val current: CourseEvent?, val next: CourseEvent?)

    fun status(friend: Friend, now: Long): Status {
        val list = events.value[friend.id].orEmpty()
        val current = list.firstOrNull { now >= it.startEpoch && now < it.endEpoch }
        val next = list.filter { it.startEpoch > now }.minByOrNull { it.startEpoch }
        val today = Instant.ofEpochSecond(now).atZone(PARIS_ZONE).toLocalDate()
        return when {
            current != null -> Status(State.IN_CLASS, current, next)
            next != null && Instant.ofEpochSecond(next.startEpoch).atZone(PARIS_ZONE).toLocalDate() == today -> Status(State.FREE, null, next)
            else -> Status(State.NO_CLASS, null, next)
        }
    }

    fun inClassCount(now: Long) = friends.value.count { status(it, now).state == State.IN_CLASS }

    /**
     * Créneaux d'au moins [minMinutes] où tout le monde est libre, en semaine de 8 h à 19 h,
     * sur les 7 prochains jours. [busy] = intervalles occupés (moi + potes choisis).
     */
    fun commonSlots(busy: List<Pair<Long, Long>>, now: Long, minMinutes: Int = 60): List<CommonSlot> {
        val out = mutableListOf<CommonSlot>()
        val startDay = Instant.ofEpochSecond(now).atZone(PARIS_ZONE).toLocalDate()
        for (d in 0 until 7) {
            val day: LocalDate = startDay.plusDays(d.toLong())
            if (day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY) continue
            var from = maxOf(day.atTime(8, 0).atZone(PARIS_ZONE).toEpochSecond(), now)
            val to = day.atTime(19, 0).atZone(PARIS_ZONE).toEpochSecond()
            if (from >= to) continue
            val dayBusy = busy.filter { it.first < to && it.second > from }.sortedBy { it.first }
            for ((s, e) in dayBusy) {
                if (s - from >= minMinutes * 60L) out += CommonSlot(from, s)
                if (e > from) from = e
            }
            if (to - from >= minMinutes * 60L) out += CommonSlot(from, to)
        }
        return out
    }
}
