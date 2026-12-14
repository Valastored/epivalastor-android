package com.example.epivalastor

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * Partage la liste des emplois du temps avec ValaWake (et seulement lui) :
 * ValaWake règle ses réveils sur les mêmes agendas qu'EpiValastor.
 * content://com.valastor.epivalastor.links/links  → colonnes name, url, enabled
 * content://com.valastor.epivalastor.links/hidden → colonne title (matières masquées)
 */
class LinksProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val ctx = context ?: return null
        val caller = callingPackage
        if (caller != VALAWAKE_PACKAGE && caller != ctx.packageName) return null
        if (uri.lastPathSegment == "hidden") {
            val hidden = ctx.getSharedPreferences(AppSettings.PREFS_NAME, Context.MODE_PRIVATE)
                .getStringSet(AppSettings.KEY_HIDDEN, emptySet()) ?: emptySet()
            return MatrixCursor(arrayOf("title")).apply { hidden.forEach { addRow(arrayOf<Any>(it)) } }
        }
        val links = AppDatabase.getDatabase(ctx).icsLinkDao().getAllLinksSync()
        val disabled = ctx.getSharedPreferences(AppSettings.PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(AppSettings.KEY_DISABLED, emptySet()) ?: emptySet()
        val cursor = MatrixCursor(arrayOf("name", "url", "enabled"))
        links.forEach { cursor.addRow(arrayOf<Any>(it.name, it.url, if (it.name in disabled) 0 else 1)) }
        return cursor
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val VALAWAKE_PACKAGE = "com.valastor.valawake"

        /** Prévient ValaWake qu'un agenda ou une matière masquée a changé (il se resynchronise s'il suit EpiValastor). */
        fun notifyValaWake(context: Context) {
            try {
                context.sendBroadcast(
                    android.content.Intent("com.valastor.valawake.EPI_CHANGED").setPackage(VALAWAKE_PACKAGE)
                )
            } catch (e: Exception) { /* ValaWake absente */ }
        }
    }
}
