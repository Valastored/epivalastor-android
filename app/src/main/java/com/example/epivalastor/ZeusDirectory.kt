package com.example.epivalastor

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Annuaire Zeus (Paris) : profs, classes et salles.
 *
 * Le lien ICS de Zeus (…/api/group/<id>/ics/<jeton>) marche aussi pour les salles (/api/room/<id>/ics/<jeton>)
 * et les profs (/api/teacher/<id>/ics/<jeton>). Chaque réservation a le même UID partout : en téléchargeant
 * les agendas des salles et des profs de Paris, on retrouve pour chaque cours son prof et les classes présentes,
 * et on sait quelles salles sont libres.
 */
object ZeusDirectory {

    data class Room(val id: Int, val name: String, val campus: String, val building: String, val capacity: Int, val type: Int) {
        val typeLabel: String get() = when (type) { 2 -> "Amphi"; 3 -> "Salle machine"; else -> "Salle" }
    }
    /** Une réservation de salle (epoch secondes). */
    data class Busy(val start: Long, val end: Long, val title: String, val groups: String)
    /** Ce qu'on sait d'un cours grâce à son UID. */
    data class Info(val teachers: List<String>, val groups: List<String>)
    data class FreeRoom(val room: Room, val freeUntil: Long?, val nextTitle: String?)

    private const val FILE = "zeus_directory.json"
    private const val PREFS_LAST = "zeus_last_sync"
    private const val PREFS_TOKEN = "zeus_token"
    private val TOKEN_REGEX = Regex("zeus\\.ionis-it\\.com/api/[a-z]+/\\d+/ics/([A-Za-z0-9]+)")

    // Version lue par l'interface : quand l'annuaire change, les cartes se redessinent
    private val _version = mutableIntStateOf(0)
    val version: Int get() = _version.intValue

    @Volatile private var info: Map<String, Info> = emptyMap()
    @Volatile private var busy: Map<Int, List<Busy>> = emptyMap()
    @Volatile private var loaded = false

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing
    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress
    private val mutex = Mutex()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    // ---------- Données fournies avec l'app ----------

    private var roomsCache: List<Room>? = null
    fun rooms(context: Context): List<Room> = roomsCache ?: run {
        val a = JSONArray(context.assets.open("zeus_rooms.json").bufferedReader().use { it.readText() })
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Room(o.getInt("id"), o.getString("name"), o.getString("campus"), o.optString("building"), o.optInt("capacity"), o.optInt("type"))
        }.also { roomsCache = it }
    }

    private fun teachers(context: Context): List<Pair<Int, String>> =
        context.assets.open("zeus_teachers.txt").bufferedReader().use { it.readText() }
            .trim().split(';').mapNotNull { e ->
                val id = e.substringBefore('|').toIntOrNull() ?: return@mapNotNull null
                id to e.substringAfter('|').trim()
            }

    /** Jeton du lien ICS Zeus de l'utilisateur, ou null s'il n'a pas de lien Zeus. */
    fun tokenFrom(urls: List<String>): String? = urls.firstNotNullOfOrNull { TOKEN_REGEX.find(it)?.groupValues?.get(1) }

    /** Jeton mémorisé (gardé même si on supprime tous les agendas), sinon celui d'un lien existant. */
    fun savedToken(context: Context, urls: List<String> = emptyList()): String? {
        val prefs = context.getSharedPreferences(AppSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val fromLinks = tokenFrom(urls)
        if (fromLinks != null) {
            prefs.edit().putString(PREFS_TOKEN, fromLinks).apply()
            return fromLinks
        }
        // Sinon le jeton fourni avec l'app (local.properties au moment de la compilation)
        return prefs.getString(PREFS_TOKEN, null) ?: BuildConfig.ZEUS_TOKEN.ifBlank { null }
    }

    fun saveToken(context: Context, token: String) {
        context.getSharedPreferences(AppSettings.PREFS_NAME, Context.MODE_PRIVATE).edit().putString(PREFS_TOKEN, token).apply()
    }

    /** Type d'emploi du temps Zeus : classe, prof ou salle. */
    enum class Kind(val api: String, val label: String) { GROUP("group", "Classes"), TEACHER("teacher", "Profs"), ROOM("room", "Salles") }

    /** Lien ICS Zeus d'une classe / d'un prof / d'une salle, depuis la rentrée (15 août). */
    fun icsUrl(kind: Kind, id: Int, token: String): String {
        val today = LocalDate.now(PARIS_ZONE)
        val year = if (today.monthValue >= 8) today.year else today.year - 1
        return "https://zeus.ionis-it.com/api/${kind.api}/$id/ics/$token?startDate=$year-08-15"
    }

    /** « B2 (P ING1) » → « B2 » */
    fun cleanName(name: String): String = name.replace(Regex("\\s*\\([^)]*\\)\\s*$"), "").trim().ifBlank { name.trim() }

    data class Group(val id: Int, val parentId: Int?, val name: String)

    private var groupsCache: List<Group>? = null
    fun groups(context: Context): List<Group> = groupsCache ?: context.assets.open("zeus_groups.txt").bufferedReader().use { it.readText() }
        .trim().split(';').mapNotNull { e ->
            val parts = e.split('|')
            if (parts.size < 3) return@mapNotNull null
            Group(parts[0].toIntOrNull() ?: return@mapNotNull null, parts[1].toIntOrNull(), parts[2].trim())
        }.also { groupsCache = it }

    fun teacherList(context: Context): List<Pair<Int, String>> = teachers(context).distinctBy { it.second }.sortedBy { it.second.lowercase() }

    fun lastSync(context: Context): Long =
        context.getSharedPreferences(AppSettings.PREFS_NAME, Context.MODE_PRIVATE).getLong(PREFS_LAST, 0L)

    fun isReady(): Boolean = busy.isNotEmpty()

    // ---------- Lecture ----------

    /** Profs et classes d'un cours (null si inconnu). Lit `version` pour que Compose se mette à jour. */
    fun infoFor(course: CourseEntity): Info? {
        @Suppress("UNUSED_VARIABLE") val v = version
        val uid = course.eventKey.substringBefore('#')
        if (uid.isBlank()) return null
        return info[uid]
    }

    /** Salles libres à `from` pendant au moins `minMinutes`, les plus longtemps libres en premier. */
    /** Lieux qu'on peut cocher dans « Salles libres ». */
    val ZONES = listOf("Voltaire", "Pasteur", "Paritalie", "Villejuif", "La Défense", "Lyon", "Rennes", "Strasbourg", "Toulouse")

    /** Lieu d'une salle : bâtiment au Kremlin-Bicêtre, sinon la ville (Villejuif, Lyon…). */
    fun zoneOf(room: Room): String = if (room.campus == "KB") room.building else room.campus

    fun freeRooms(context: Context, zones: Set<String>, from: Long, minMinutes: Int): List<FreeRoom> {
        val to = from + minMinutes * 60L
        // Fin de journée (22 h) : au-delà, on considère la salle « libre jusqu'à la fermeture »
        val endOfDay = java.time.Instant.ofEpochSecond(from).atZone(PARIS_ZONE).toLocalDate()
            .atTime(22, 0).atZone(PARIS_ZONE).toEpochSecond()
        return rooms(context)
            .filter { zoneOf(it) in zones }
            .mapNotNull { room ->
                val events = busy[room.id].orEmpty()
                if (events.any { it.start < to && it.end > from }) return@mapNotNull null
                val next = events.filter { it.start >= to }.minByOrNull { it.start }
                val until = next?.start?.takeIf { it < endOfDay }
                FreeRoom(room, until, if (until != null) next.title else null)
            }
            .sortedWith(compareByDescending<FreeRoom> { it.freeUntil ?: Long.MAX_VALUE }.thenBy { it.room.name })
    }

    // ---------- Fichier local ----------

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        try {
            val f = File(context.filesDir, FILE)
            if (!f.exists()) return
            val root = JSONObject(f.readText())
            val i = root.getJSONObject("info")
            val infoMap = HashMap<String, Info>(i.length())
            for (uid in i.keys()) {
                val o = i.getJSONArray(uid)
                infoMap[uid] = Info(o.getJSONArray(0).toStringList(), o.getJSONArray(1).toStringList())
            }
            val b = root.getJSONObject("busy")
            val busyMap = HashMap<Int, List<Busy>>()
            for (rid in b.keys()) {
                val arr = b.getJSONArray(rid)
                busyMap[rid.toInt()] = (0 until arr.length()).map { k ->
                    val e = arr.getJSONArray(k)
                    Busy(e.getLong(0), e.getLong(1), e.getString(2), e.getString(3))
                }
            }
            info = infoMap
            busy = busyMap
            _version.intValue++
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun save(context: Context) {
        val i = JSONObject()
        info.forEach { (uid, inf) -> i.put(uid, JSONArray().put(JSONArray(inf.teachers)).put(JSONArray(inf.groups))) }
        val b = JSONObject()
        busy.forEach { (rid, list) ->
            b.put(rid.toString(), JSONArray(list.map { JSONArray().put(it.start).put(it.end).put(it.title).put(it.groups) }))
        }
        File(context.filesDir, FILE).writeText(JSONObject().put("info", i).put("busy", b).toString())
    }

    // ---------- Synchro ----------

    /** Télécharge les agendas des salles et des profs de Paris. Ne fait rien si c'est récent (sauf force). */
    suspend fun sync(context: Context, force: Boolean = false): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            load(context)
            val links = AppDatabase.getDatabase(context).icsLinkDao().getAllLinksSync()
            val token = savedToken(context, links.map { it.url }) ?: return@withContext false
            val now = System.currentTimeMillis() / 1000
            if (!force && now - lastSync(context) < 12 * 3600 && busy.isNotEmpty()) return@withContext true

            _syncing.value = true
            _progress.value = 0f
            try {
                val roomList = rooms(context)
                val teacherList = teachers(context)
                val total = roomList.size + teacherList.size
                var done = 0
                val today = LocalDate.now(PARIS_ZONE)
                val roomsFrom = today.minusDays(1).toString()
                val teachersFrom = today.minusDays(45).toString()
                val horizon = now + 120L * 86400
                val semaphore = Semaphore(8)
                var failures = 0

                suspend fun fetch(url: String): List<Ev>? = semaphore.withPermit {
                    val r = try {
                        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                            if (resp.isSuccessful) resp.body?.string() else null
                        }
                    } catch (e: Exception) { null }
                    synchronized(this@ZeusDirectory) {
                        done++
                        _progress.value = done.toFloat() / total
                        if (r == null) failures++
                    }
                    r?.let { parse(it) }
                }

                val newInfo = HashMap<String, Pair<MutableSet<String>, MutableSet<String>>>()
                fun addInfo(uid: String, teacher: String?, groups: List<String>) {
                    val p = newInfo.getOrPut(uid) { linkedSetOf<String>() to linkedSetOf() }
                    if (teacher != null) p.first += teacher
                    p.second += groups
                }

                val roomResults = coroutineScope {
                    roomList.map { room ->
                        async { room to fetch("https://zeus.ionis-it.com/api/room/${room.id}/ics/$token?startDate=$roomsFrom") }
                    }.awaitAll()
                }
                val teacherResults = coroutineScope {
                    teacherList.map { (id, name) ->
                        async { name to fetch("https://zeus.ionis-it.com/api/teacher/$id/ics/$token?startDate=$teachersFrom") }
                    }.awaitAll()
                }
                // Trop d'échecs (pas de réseau, jeton expiré) : on garde l'ancien annuaire
                if (failures > total / 2) return@withContext false

                val newBusy = HashMap<Int, List<Busy>>()
                for ((room, events) in roomResults) {
                    val list = events.orEmpty().filter { it.end > now - 86400 && it.start < horizon }
                    newBusy[room.id] = list.map { Busy(it.start, it.end, it.title, it.groups.joinToString(", ")) }.sortedBy { it.start }
                    list.forEach { addInfo(it.uid, null, it.groups) }
                }
                for ((teacher, events) in teacherResults) {
                    events.orEmpty().filter { it.start < horizon }.forEach { addInfo(it.uid, teacher, it.groups) }
                }

                info = newInfo.mapValues { (_, p) -> Info(p.first.toList(), p.second.toList()) }
                busy = newBusy
                save(context)
                context.getSharedPreferences(AppSettings.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putLong(PREFS_LAST, now).apply()
                withContext(Dispatchers.Main) { _version.intValue++ }
                true
            } catch (e: Exception) {
                e.printStackTrace()
                false
            } finally {
                _syncing.value = false
            }
        }
    }

    // ---------- Lecture ICS minimale ----------

    private data class Ev(val uid: String, val start: Long, val end: Long, val title: String, val groups: List<String>)

    private val ICS_DT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    private fun parseDate(v: String): Long? = try {
        if (v.endsWith("Z")) LocalDateTime.parse(v.removeSuffix("Z"), ICS_DT).toEpochSecond(ZoneOffset.UTC)
        else LocalDateTime.parse(v, ICS_DT).atZone(PARIS_ZONE).toEpochSecond()
    } catch (e: Exception) { null }

    private fun unescape(s: String) = s.replace("\\n", "\n").replace("\\N", "\n").replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\")

    private fun parse(raw: String): List<Ev> {
        val text = raw.replace("\r\n", "\n").replace("\n ", "").replace("\n\t", "")
        return text.split("BEGIN:VEVENT").drop(1).mapNotNull { block ->
            var uid = ""; var start: Long? = null; var end: Long? = null; var title = ""; var desc = ""
            for (line in block.lineSequence()) {
                val key = line.substringBefore(':').substringBefore(';')
                val value = line.substringAfter(':', "")
                when (key) {
                    "UID" -> uid = value.trim()
                    "DTSTART" -> start = parseDate(value.trim())
                    "DTEND" -> end = parseDate(value.trim())
                    "SUMMARY" -> title = unescape(value).trim()
                    "DESCRIPTION" -> desc = unescape(value)
                }
            }
            val s = start ?: return@mapNotNull null
            if (uid.isBlank()) return@mapNotNull null
            // La description Zeus contient les classes (« B2, B3 ») puis éventuellement « Séance : 1/4 »
            val groups = desc.lines().map { it.trim() }
                .filter { it.isNotBlank() && !it.contains(':') }
                .flatMap { it.split(',') }.map { cleanName(it) }.filter { it.isNotBlank() }.distinct()
            Ev(uid, s, end ?: (s + 3600), title, groups)
        }
    }

    private fun JSONArray.toStringList() = (0 until length()).map { getString(it) }
}
