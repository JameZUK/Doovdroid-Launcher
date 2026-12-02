package uk.me.jamez.doovdroid

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.telecom.Call
import android.util.Log
import java.util.Locale

/**
 * Says who's calling ("Alice calling") in the pause after each ring-ring of the British ring, the
 * first [TIMES] times. Optional: `announce=on` in the settings file, or the admin menu.
 *
 * Android still plays the ringtone; this only adds the voice, so if speech fails the phone simply
 * rings as normal. The pauses are found by timing: Android starts the ringtone as the call arrives,
 * and the British ring is 1 s of ringing then 2 s of quiet, over and over. So it only speaks while
 * the British ring is the ringtone: with any other the words would land on top of it.
 *
 * Uses Google's speech engine (the phone's default one is Chinese), in one of its offline British
 * voices (chosen in the admin menu: `voice=`), at the ring volume: silent when the phone is on
 * silent, vibrate or Do Not Disturb.
 *
 * One shared instance ([shared]). While announcements are on, the guard starts the speech engine
 * when it starts and it stays running: started from cold it takes over 1.5 s, which misses the first
 * pause.
 */
class Announcer private constructor(private val ctx: Context) {

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var call: Call? = null
    private var words: () -> String = { "" }
    private var spoken = 0
    private var startedAt = 0L
    private var preferredVoice: String? = null
    @Volatile private var british: List<Voice> = emptyList()

    /** Called once the speech engine is up (the admin menu then knows the voices). */
    var onReady: (() -> Unit)? = null

    /** Start announcing a call that has just started ringing. [words] is asked each time, so a name
     * that arrives a moment late is still used. */
    fun start(call: Call, words: () -> String) {
        stop()
        if (!allowed()) {
            Log.i(TAG, "not announcing: another ringtone, or silent, vibrate or Do Not Disturb")
            return
        }
        this.call = call
        this.words = words
        spoken = 0
        startedAt = SystemClock.uptimeMillis()
        open()
        schedule(0)
    }

    /** Stop for this call (answered, rejected, silenced, gone). */
    fun stop() {
        main.removeCallbacksAndMessages(TOKEN)
        if (call != null) tts?.stop()
        call = null
    }

    /** Speak [text] once, now (for trying it out in the admin menu). */
    fun sample(text: String) {
        open()
        if (ready) speak(text) else pendingSample = text
    }

    /** Start the speech engine if announcements are on, so the first call doesn't wait for it. */
    fun warmUpIfOn() {
        val cfg = Config.load(ctx)
        if (!cfg.announce) return
        useVoice(cfg.voice)
        warmUp()
    }

    /** Start the speech engine now, so [britishVoices] is known by the time it's wanted. */
    fun warmUp() = open()

    /** Use this voice (a name from [britishVoices]); null or unknown means the first one. */
    fun useVoice(name: String?) {
        preferredVoice = name?.takeIf { it.isNotBlank() }
        if (ready) applyVoice()
    }

    /** The offline British voices, in a fixed order (empty until the engine is ready). */
    fun britishVoices(): List<Voice> = british

    private fun loadBritishVoices(t: TextToSpeech): List<Voice> {
        val all = runCatching { t.voices }.getOrNull().orEmpty()
            .filter { it.locale.language == "en" && it.locale.country == "GB" }
            .filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
            .sortedBy { it.name }
        // Google lists each voice as "en-gb-x-gba-local" etc., plus "en-GB-language", an alias.
        return all.filter { it.name.endsWith("-local") }.ifEmpty { all }
    }

    /** The voice speaking now, e.g. "en-gb-x-gba-local". */
    fun currentVoice(): String? = if (ready) tts?.voice?.name else null

    private var pendingSample: String? = null

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
        ready = false
    }

    /** The voice in use, for the admin menu: e.g. "English (United Kingdom)". */
    fun voiceName(): String? = tts?.voice?.locale?.displayName

    private fun schedule(gap: Int) {
        if (gap >= MAX_GAPS || spoken >= TIMES) return
        main.postAtTime({ gap(gap) }, TOKEN, startedAt + FIRST_MS + gap * CYCLE_MS)
    }

    private fun gap(gap: Int) {
        val c = call ?: return
        if (c.details.state != Call.STATE_RINGING) {
            stop()
            return
        }
        // Not ready yet (the speech engine takes a moment to start): try again in the next pause.
        if (ready && allowed()) {
            speak(words())
            spoken++
        }
        schedule(gap + 1)
    }

    private fun speak(text: String) {
        Log.i(TAG, "saying it (${text.length} characters)")
        val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "doovdroid")
        if (result == TextToSpeech.ERROR) {
            // The engine was probably closed under us (memory). Start it again for next time.
            Log.w(TAG, "speech engine gone; restarting it")
            shutdown()
            open()
        }
    }

    private fun open() {
        if (tts != null) return
        tts = TextToSpeech(ctx, { status ->
            if (status == TextToSpeech.SUCCESS) {
                // Asking the engine for its voices takes a second or more: not on the screen's thread.
                Thread {
                    configure()
                    main.post {
                        ready = true
                        onReady?.invoke()
                        pendingSample?.let { pendingSample = null; speak(it) }
                    }
                }.start()
            } else {
                Log.w(TAG, "speech engine didn't start ($status)")
            }
        }, GOOGLE_TTS)
    }

    private fun configure() {
        val t = tts ?: return
        t.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        t.setSpeechRate(0.9f)
        british = loadBritishVoices(t)
        applyVoice()
    }

    /** The chosen British voice, else the first, else any British English, else American. */
    private fun applyVoice() {
        val t = tts ?: return
        val pick: Voice? = british.firstOrNull { it.name == preferredVoice } ?: british.firstOrNull()
        if (pick != null) {
            t.voice = pick
        } else if (t.setLanguage(Locale.UK) < TextToSpeech.LANG_AVAILABLE) {
            t.setLanguage(Locale.US)
        }
        Log.i(TAG, "voice: ${t.defaultEngine} / ${t.voice?.name} (${british.size} British voices installed)")
    }

    /** Only when the phone is actually going to ring out loud, with the British ring. */
    private fun allowed(): Boolean {
        val audio = ctx.getSystemService(AudioManager::class.java)
        val dnd = ctx.getSystemService(NotificationManager::class.java)
        val ringtone = runCatching { Settings.System.getString(ctx.contentResolver, Settings.System.RINGTONE) }.getOrNull()
        return ringtone == RingtoneProvider.BRITISH_URI &&
            audio.ringerMode == AudioManager.RINGER_MODE_NORMAL &&
            audio.getStreamVolume(AudioManager.STREAM_RING) > 0 &&
            dnd.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
    }

    companion object {
        private var instance: Announcer? = null

        /** The one announcer. Main thread only. */
        fun shared(ctx: Context): Announcer =
            instance ?: Announcer(ctx.applicationContext).also { instance = it }

        private const val TAG = "DoovdroidSpeech"
        private const val GOOGLE_TTS = "com.google.android.tts"
        private val TOKEN = Any()

        const val TIMES = 3
        private const val MAX_GAPS = 6 // if the engine is slow to start, keep trying a little longer
        private const val FIRST_MS = 1300L // ring-ring lasts 1 s (and rings on a moment); speak just after
        private const val CYCLE_MS = 3000L // the British ring repeats every 3 s
    }
}
