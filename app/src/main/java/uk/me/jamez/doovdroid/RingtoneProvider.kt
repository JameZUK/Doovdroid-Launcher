package uk.me.jamez.doovdroid

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.FileNotFoundException

/**
 * Serves the British ring (res/raw/british_ring.ogg) as
 * content://uk.me.jamez.doovdroid.ringtone/british_ring.ogg, which setup makes the phone's ringtone,
 * and any personal ringtones packaged into this build (see [personal]).
 *
 * Why not a file in /sdcard/Ringtones: Android plays ringtones from system_server, which isn't
 * allowed to read the phone's shared storage. And why not android.resource://…: Settings only takes
 * a ringtone whose type it can look up. This answers "audio/ogg" and hands over the sound straight
 * from the app's own package, which system_server can read.
 */
class RingtoneProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = nameOf(uri)?.let(::mimeOf)

    /**
     * The sound itself: its slice of the app's own package file. There's deliberately no openFile():
     * that would have to hand over the whole package file, so plain file readers just get "not found".
     */
    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        val name = nameOf(uri)
        if (name == null || mode != "r") throw FileNotFoundException(uri.toString())
        val ctx = context!!
        return if (name == FILE) ctx.resources.openRawResourceFd(R.raw.british_ring)
        else ctx.assets.openFd("$PERSONAL_DIR/$name")
    }

    /** The name Settings › Sound shows for it. */
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val name = nameOf(uri) ?: return null
        val columns = projection ?: arrayOf(MediaStore.MediaColumns.TITLE, OpenableColumns.DISPLAY_NAME)
        return MatrixCursor(columns).apply {
            addRow(columns.map { col ->
                when (col) {
                    MediaStore.MediaColumns.TITLE -> titleOf(name)
                    OpenableColumns.DISPLAY_NAME -> name
                    MediaStore.MediaColumns.MIME_TYPE -> mimeOf(name)
                    OpenableColumns.SIZE -> runCatching { openAssetFile(uri, "r").use { it.length } }.getOrNull()
                    else -> null
                }
            })
        }
    }

    /** The British ring, or a personal ringtone packaged into this build; null for anything else. */
    private fun nameOf(uri: Uri): String? {
        val name = uri.lastPathSegment ?: return null
        if (uri.pathSegments.size != 1) return null
        if (name == FILE) return name
        if (!SAFE_NAME.matches(name)) return null
        return name.takeIf { personal(context!!).contains(it) }
    }

    private fun mimeOf(name: String) = if (name.endsWith(".mp3")) "audio/mpeg" else "audio/ogg"

    private fun titleOf(name: String) =
        if (name == FILE) TITLE else name.substringBeforeLast('.').replace('-', ' ').replaceFirstChar { it.uppercase() }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val FILE = "british_ring.ogg"
        const val AUTHORITY = "uk.me.jamez.doovdroid.ringtone"
        /** What setup sets as the ringtone; announcements only happen while this is it. */
        const val BRITISH_URI = "content://$AUTHORITY/$FILE"
        private const val TITLE = "British ring"

        /**
         * Personal ringtones: personal/assets/ringtones/ in the checkout (git-ignored), packaged into
         * the app when present. Served as content://uk.me.jamez.doovdroid.ringtone/<file>.
         */
        private const val PERSONAL_DIR = "ringtones"
        private val SAFE_NAME = Regex("[a-z0-9][a-z0-9._-]*\\.(ogg|mp3)")

        fun personal(ctx: Context): List<String> =
            runCatching { ctx.assets.list(PERSONAL_DIR)?.toList() }.getOrNull().orEmpty().filter { SAFE_NAME.matches(it) }
    }
}
