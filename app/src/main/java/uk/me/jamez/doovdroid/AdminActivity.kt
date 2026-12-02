package uk.me.jamez.doovdroid

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast

/**
 * For the family, not the phone's user: opened by typing 0000<pin> on the home screen. Unlocks the
 * guard for [Admin.UNLOCK_MINUTES] minutes so Settings and the rest can be used. Keys or touch.
 */
class AdminActivity : Activity() {

    private class Entry(val label: () -> String, val action: () -> Unit)

    private val entries = listOf(
        Entry({ "Speed dial" }) { startActivity(Intent(this, SpeedDialActivity::class.java)) },
        Entry({ "Announce callers: " + if (announce) "On" else "Off" }) { toggleAnnounce() },
        Entry({ voiceLabel() }) { nextVoice() },
        Entry({ "Settings" }) { open(Intent(Settings.ACTION_SETTINGS)) },
        Entry({ "Doov launcher" }) { open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(OLD_LAUNCHER)) },
        Entry({ "Play Store" }) { packageManager.getLaunchIntentForPackage("com.android.vending")?.let(::open) ?: toast("Play Store is switched off") },
        Entry({ "Lock now" }) { Admin.lock(this); finish() },
    )
    private var selected = 0
    private var announce = false
    private var voice = ""
    private var sampleName = "Alice"
    private var version: String? = null
    private lateinit var speech: Announcer
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var screen: LcdScreen

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Admin.unlock(this)
        val cfg = Config.load(this)
        announce = cfg.announce
        voice = cfg.voice
        sampleName = cfg.speedDial.firstOrNull()?.name ?: "Alice"
        // The speech engine takes a moment to start; the Voice row fills in when it has.
        speech = Announcer.shared(this).apply {
            useVoice(voice)
            onReady = { runOnUiThread { render() } }
            warmUp()
        }
        screen = LcdScreen(this, Palette.named(cfg.style))
        screen.setTitle("Admin")
        screen.setSoft("Select", "Close")
        version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
        screen.setInfo("Doovdroid $version")
        screen.onRowClick = { i ->
            selected = i
            render()
            entries[i].action()
        }
        setContentView(screen.root)
        Ui.hideSystemBars(window)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        speech.onReady = null
        // Kept running for calls while announcements are on; otherwise not needed.
        if (!announce) speech.shutdown()
        super.onDestroy()
    }

    private fun render() {
        screen.setSubtitle(if (Admin.isUnlocked(this)) "Unlocked for ${Admin.minutesLeft(this)} more minutes" else "Locked")
        screen.setRows(entries.map { it.label() }, selected)
    }

    /**
     * Caller announcements on or off (see Announcer). Turning them on says a sample out loud, at the
     * ring volume, with the first speed-dial name, so the voice and the pronunciation can be checked.
     */
    private fun toggleAnnounce() {
        val on = !announce
        if (!Config.saveAnnounce(this, on)) {
            toast("Couldn't save the setting")
            return
        }
        announce = on
        render()
        if (on) saySample()
    }

    /** "Voice: 2 of 6": which of the phone's British voices announces callers. */
    private fun voiceLabel(): String {
        val voices = speech.britishVoices()
        if (voices.isEmpty()) return "Voice"
        val at = voices.indexOfFirst { it.name == speech.currentVoice() }.coerceAtLeast(0)
        return "Voice: ${at + 1} of ${voices.size}"
    }

    /** OK on the Voice row: the next British voice, saved, and a sample in it. */
    private fun nextVoice() {
        val voices = speech.britishVoices()
        if (voices.isEmpty()) {
            toast("The voices are still loading. Try again in a moment.")
            return
        }
        val at = voices.indexOfFirst { it.name == speech.currentVoice() }
        val next = voices[(at + 1) % voices.size].name
        if (!Config.saveVoice(this, next)) {
            toast("Couldn't save the setting")
            return
        }
        voice = next
        speech.useVoice(next)
        render()
        saySample()
    }

    private fun saySample() {
        speech.sample("$sampleName calling")
        handler.postDelayed({
            speech.voiceName()?.let { screen.setInfo("Doovdroid $version · voice: $it") }
        }, VOICE_INFO_MS)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { selected = (selected - 1 + entries.size) % entries.size; render(); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { selected = (selected + 1) % entries.size; render(); return true }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_CALL,
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SOFT_LEFT -> {
                if (event.repeatCount == 0) entries[selected].action()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.w("Doovdroid", "Can't open $intent", e)
            toast("Couldn't open that")
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        const val OLD_LAUNCHER = "com.dp.op"
        private const val VOICE_INFO_MS = 2500L
    }
}
