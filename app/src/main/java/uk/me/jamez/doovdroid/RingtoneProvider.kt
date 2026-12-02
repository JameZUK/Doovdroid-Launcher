package uk.me.jamez.doovdroid

import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.FileNotFoundException

/**
 * Serves the British ring (res/raw/british_ring.ogg) as
 * content://uk.me.jamez.doovdroid.ringtone/british_ring.ogg, which setup makes the phone's ringtone.
 *
 * Why not a file in /sdcard/Ringtones: Android plays ringtones from system_server, which isn't
 * allowed to read the phone's shared storage. And why not android.resource://…: Settings only takes
 * a ringtone whose type it can look up. This answers "audio/ogg" and hands over the sound straight
 * from the app's own package, which system_server can read.
 */
class RingtoneProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = if (known(uri)) MIME else null

    /**
     * The sound itself: its slice of the app's own package file. There's deliberately no openFile():
     * that would have to hand over the whole package file, so plain file readers just get "not found".
     */
    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        if (!known(uri) || mode != "r") throw FileNotFoundException(uri.toString())
        return context!!.resources.openRawResourceFd(R.raw.british_ring)
    }

    /** The name Settings › Sound shows for it. */
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        if (!known(uri)) return null
        val columns = projection ?: arrayOf(MediaStore.MediaColumns.TITLE, OpenableColumns.DISPLAY_NAME)
        return MatrixCursor(columns).apply {
            addRow(columns.map { col ->
                when (col) {
                    MediaStore.MediaColumns.TITLE -> TITLE
                    OpenableColumns.DISPLAY_NAME -> FILE
                    MediaStore.MediaColumns.MIME_TYPE -> MIME
                    OpenableColumns.SIZE -> runCatching { openAssetFile(uri, "r").use { it.length } }.getOrNull()
                    else -> null
                }
            })
        }
    }

    private fun known(uri: Uri) = uri.lastPathSegment == FILE

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val FILE = "british_ring.ogg"
        private const val TITLE = "British ring"
        private const val MIME = "audio/ogg"
    }
}
