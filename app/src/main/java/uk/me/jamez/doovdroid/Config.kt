package uk.me.jamez.doovdroid

import android.content.Context
import android.util.Log
import java.io.File

data class SpeedEntry(val name: String, val number: String?)

/**
 * The settings file on the phone:
 *   /sdcard/Android/data/uk.me.jamez.doovdroid/files/doovdroid.conf
 * Written with a template the first time the app runs; edit it with adb (scripts/conf.sh).
 * Re-read every time the home screen comes back, so a change shows after the red key.
 */
data class Config(
    val pin: String,
    val style: String,
    val speedDial: List<SpeedEntry>,
    val announce: Boolean = false,
    val voice: String = "",
) {
    /** What to type on the home screen. No real phone number starts with 0000. */
    val adminCode: String get() = ADMIN_PREFIX + pin

    companion object {
        const val ADMIN_PREFIX = "0000"
        const val FILE_NAME = "doovdroid.conf"
        const val DEFAULT_PIN = "3210"
        const val MAX_SPEED_DIAL = 8
        val DEFAULT = Config(DEFAULT_PIN, "lcd", emptyList())

        private const val TAG = "Doovdroid"
        private const val VOICE_COMMENT = "# Which British voice says it (chosen in the admin menu). Empty: the first."
        private const val ANNOUNCE_COMMENT = "# Say who's calling (\"Alice calling\") while it rings, the first 3 times: on or off."

        private val TEMPLATE = """
            |# Doovdroid settings. Lines starting with # are ignored.
            |# Changes show the next time the home screen appears (press the red key).
            |
            |# Admin menu: type 0000 and then this PIN on the home screen (4 to 12 digits).
            |# (* and # can't be used: on this phone they change the volume.)
            |pin=$DEFAULT_PIN
            |
            |# Screen colours: lcd (pale green), light (black on white) or dark (white on black).
            |style=lcd
            |
            |$ANNOUNCE_COMMENT
            |announce=off
            |$VOICE_COMMENT
            |voice=
            |
            |# Speed dial, top to bottom, up to $MAX_SPEED_DIAL. The name exactly as it is in Contacts;
            |# its number is looked up. To force a number: speed=Name|07700900123
            |# With no speed= lines, starred contacts are shown instead.
            |
        """.trimMargin()

        fun file(ctx: Context): File? = ctx.getExternalFilesDir(null)?.let { File(it, FILE_NAME) }

        fun load(ctx: Context): Config {
            val f = file(ctx) ?: return DEFAULT
            if (!f.exists()) {
                runCatching { f.writeText(TEMPLATE) }.onFailure { Log.w(TAG, "Can't write $f", it) }
            }
            val lines = runCatching { f.readLines() }.getOrElse {
                Log.w(TAG, "Can't read $f; using defaults", it)
                return DEFAULT
            }
            var pin = DEFAULT_PIN
            var style = "lcd"
            var announce = false
            var voice = ""
            val speed = mutableListOf<SpeedEntry>()
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val key = line.substring(0, eq).trim().lowercase()
                val value = line.substring(eq + 1).trim()
                when (key) {
                    "pin" -> if (value.length in 4..12 && value.all { it.isDigit() }) pin = value
                    "style" -> style = value.lowercase()
                    "announce" -> announce = value.lowercase() in setOf("on", "yes", "true", "1")
                    "voice" -> voice = value
                    "speed" -> if (value.isNotEmpty() && speed.size < MAX_SPEED_DIAL) {
                        val bar = value.indexOf('|')
                        speed += if (bar < 0) SpeedEntry(value, null)
                        else SpeedEntry(value.substring(0, bar).trim(), value.substring(bar + 1).trim().ifEmpty { null })
                    }
                }
            }
            return Config(pin, style, speed.filter { it.name.isNotEmpty() }, announce, voice)
        }

        /** Turn caller announcements on or off (the `announce=` line), keeping everything else. */
        fun saveAnnounce(ctx: Context, on: Boolean): Boolean =
            saveSetting(ctx, "announce", if (on) "on" else "off", ANNOUNCE_COMMENT)

        /** The voice for announcements (the `voice=` line). */
        fun saveVoice(ctx: Context, name: String): Boolean = saveSetting(ctx, "voice", name, VOICE_COMMENT)

        /** Replace the `key=` line (or add it at the end, with [comment] above it), keeping everything else. */
        private fun saveSetting(ctx: Context, key: String, value: String, comment: String): Boolean = rewrite(ctx) { lines ->
            val out = mutableListOf<String>()
            var done = false
            for (line in lines) {
                if (isKeyLine(line, key)) {
                    if (!done) { out += "$key=$value"; done = true }
                    continue
                }
                out += line
            }
            if (!done) {
                while (out.isNotEmpty() && out.last().isBlank()) out.removeAt(out.lastIndex)
                out += listOf("", comment, "$key=$value")
            }
            out
        }

        /**
         * Replace the `speed=` lines, keeping every other line (PIN, style, comments) as it is. The new
         * lines go where the first old one was, or at the end if there were none. Written to a temporary
         * file and renamed over the original, so a half-written file is never read.
         */
        fun saveSpeedDial(ctx: Context, entries: List<SpeedEntry>): Boolean = rewrite(ctx) { lines ->
            val speedLines = entries.take(MAX_SPEED_DIAL).map { e -> "speed=${e.name}" + (e.number?.let { "|$it" } ?: "") }
            val out = mutableListOf<String>()
            var inserted = false
            for (line in lines) {
                if (isKeyLine(line, "speed")) {
                    if (!inserted) { out += speedLines; inserted = true }
                    continue
                }
                out += line
            }
            if (!inserted) {
                while (out.isNotEmpty() && out.last().isBlank()) out.removeAt(out.lastIndex)
                out += speedLines
            }
            out
        }

        /** Read the file, change its lines, write it back safely (see [saveSpeedDial]). */
        private fun rewrite(ctx: Context, change: (List<String>) -> List<String>): Boolean {
            val f = file(ctx) ?: return false
            if (!f.exists()) load(ctx)
            val lines = runCatching { f.readLines() }.getOrElse {
                Log.w(TAG, "Can't read $f", it)
                return false
            }
            val out = change(lines)
            val tmp = File(f.parentFile, "$FILE_NAME.tmp")
            return runCatching {
                tmp.writeText(out.joinToString("\n", postfix = "\n"))
                if (!tmp.renameTo(f)) {
                    f.writeText(tmp.readText())
                    tmp.delete()
                }
                true
            }.getOrElse {
                Log.w(TAG, "Can't write $f", it)
                false
            }
        }

        private fun isKeyLine(line: String, key: String): Boolean {
            val t = line.trim()
            if (t.startsWith("#")) return false
            val eq = t.indexOf('=')
            return eq > 0 && t.substring(0, eq).trim().equals(key, ignoreCase = true)
        }
    }
}
