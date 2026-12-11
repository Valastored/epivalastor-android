package com.example.epivalastor

import java.text.Normalizer

// Mots qui signalent un examen dans le titre (ou dans une ligne « Type » de la description)
private val EXAM_REGEX = Regex(
    "(?<![\\p{L}\\d])(examens?|exams?|partiels?|qcm|contr[ôo]les?|ds|soutenances?|rattrapages?|midterms?|[ée]valuations?|interros?|interrogations?)(?![\\p{L}\\d])",
    RegexOption.IGNORE_CASE
)

// Jours fériés et vacances : pas de vrais cours
private val HOLIDAY_REGEX = Regex(
    "(?<![\\p{L}\\d])(f[ée]ri[ée]s?|vacances|cong[ée]s?|holidays?)(?![\\p{L}\\d])",
    RegexOption.IGNORE_CASE
)

/** true pour un jour férié ou une période de vacances (exclu des stats, notifs et widget). */
fun isHoliday(course: CourseEntity): Boolean = HOLIDAY_REGEX.containsMatchIn(course.title)

/** « 🌴 Vacances » ou « 🎉 Férié » */
fun holidayLabel(course: CourseEntity): String =
    if (normalizeForSearch(course.title).contains("vacances") || normalizeForSearch(course.title).contains("conge")) "🌴 Vacances"
    else "🎉 Férié"

/** true si le cours ressemble à un examen (partiel, QCM, contrôle, soutenance...). */
fun isExam(course: CourseEntity): Boolean {
    if (isHoliday(course)) return false
    if (EXAM_REGEX.containsMatchIn(course.title)) return true
    return course.description.replace("\\n", "\n").lines()
        .any { it.trim().startsWith("type", ignoreCase = true) && EXAM_REGEX.containsMatchIn(it) }
}

/** Nom du prof extrait de la description ICS (« Enseignant : ... »). */
fun courseTeacher(course: CourseEntity): String = courseTeachers(course).joinToString(", ")

/** Minuscules sans accents, pour une recherche tolérante (« genie » trouve « Génie »). */
fun normalizeForSearch(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase()

/** 90 → « 1 h 30 », 45 → « 45 min » */
fun formatMinutes(totalMinutes: Long): String {
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    return when {
        h == 0L -> "$m min"
        m == 0L -> "$h h"
        else -> "$h h ${"%02d".format(m)}"
    }
}

/** Couleurs par jour de la semaine (lundi → dimanche). */
object DayColors {
    val DEFAULTS = listOf(
        0xFF4285F4.toInt(), // lundi : bleu
        0xFF34A853.toInt(), // mardi : vert
        0xFFFF9800.toInt(), // mercredi : orange
        0xFF9C27B0.toInt(), // jeudi : violet
        0xFFEA4335.toInt(), // vendredi : rouge
        0xFF00ACC1.toInt(), // samedi : turquoise
        0xFFE91E63.toInt()  // dimanche : rose
    )
    val PALETTE = listOf(
        0xFF4285F4.toInt(), 0xFF34A853.toInt(), 0xFFFF9800.toInt(), 0xFF9C27B0.toInt(), 0xFFEA4335.toInt(),
        0xFF00ACC1.toInt(), 0xFFE91E63.toInt(), 0xFF795548.toInt(), 0xFF607D8B.toInt(), 0xFFFFC107.toInt(),
        0xFF3F51B5.toInt(), 0xFF8BC34A.toInt()
    )
    val DAY_NAMES = listOf("Lundi", "Mardi", "Mercredi", "Jeudi", "Vendredi", "Samedi", "Dimanche")

    fun load(prefs: android.content.SharedPreferences): List<Int> {
        val raw = prefs.getString(AppSettings.KEY_DAY_COLORS, null) ?: return DEFAULTS
        val list = raw.split(',').mapNotNull { it.toLongOrNull()?.toInt() }
        return if (list.size == 7) list else DEFAULTS
    }

    fun save(prefs: android.content.SharedPreferences, colors: List<Int>) {
        prefs.edit().putString(AppSettings.KEY_DAY_COLORS, colors.joinToString(",") { (it.toLong() and 0xFFFFFFFFL).toString() }).apply()
    }

    /** Couleur à afficher pour un cours (widget, notifications) selon les réglages. */
    fun displayColor(context: android.content.Context, course: CourseEntity): Int {
        val prefs = context.getSharedPreferences(AppSettings.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        if (!prefs.getBoolean(AppSettings.KEY_COLOR_BY_DAY, true)) return course.colorArgb
        return load(prefs)[courseDate(course).dayOfWeek.value - 1]
    }
}

/** Profs du cours : description ICS, sinon annuaire Zeus (agendas des profs). */
fun courseTeachers(course: CourseEntity): List<String> {
    val fromDesc = course.description.replace("\\n", "\n").lines()
        .find { it.contains("Enseignant", true) || it.contains("Intervenant", true) }
        ?.substringAfter(":")?.trim().orEmpty()
    if (fromDesc.isNotBlank()) return listOf(fromDesc)
    return ZeusDirectory.infoFor(course)?.teachers.orEmpty()
}

/** Classes présentes à ce cours (annuaire Zeus). */
fun courseGroups(course: CourseEntity): List<String> =
    ZeusDirectory.infoFor(course)?.groups.orEmpty().map { ZeusDirectory.cleanName(it) }.distinct()
