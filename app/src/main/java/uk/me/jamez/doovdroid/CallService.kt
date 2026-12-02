package uk.me.jamez.doovdroid

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.telecom.Call
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.util.Log

/**
 * The phone app's side of every call. Android binds this while Doovdroid is the default phone app
 * (scripts/setup-phone.sh makes it so). Android itself does the calling and plays the ringtone; this
 * keeps the list of calls, puts [CallActivity] on the screen, and handles the red key's two gaps:
 *
 *  - Red is the power key, which apps never see. In a call Android hangs up on it by itself (setup
 *    turns on "power button ends call"), but only while the screen is on. So the screen must stay on:
 *    if it goes off during a call and stays off, it's switched back on.
 *  - While ringing, Android's red only silences the ringtone. What follows depends on the phone:
 *    stock Android turns the screen off; this one sends the phone home (see HomeActivity). Silenced
 *    plus either of those, close in time, means red: the call is rejected ([Calls.rejectIfRed]).
 *    Silenced alone isn't enough: the volume keys (and `*` `#`, which this phone turns into volume
 *    keys) silence the ringtone too.
 * The right soft key also rejects and hangs up; that one is an ordinary key ([CallActivity]).
 */
class CallService : InCallService() {

    private val handler = Handler(Looper.getMainLooper())
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private lateinit var announcer: Announcer

    /** Stop announcing as soon as the call is answered, rejected or gone. */
    private val announceWatch = Runnable { if (Calls.ringing().isEmpty()) announcer.stop() }

    override fun onCreate() {
        super.onCreate()
        announcer = Announcer.shared(this)
        Calls.addListener(announceWatch)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
    }

    override fun onDestroy() {
        Calls.removeListener(announceWatch)
        announcer.stop()
        runCatching { unregisterReceiver(screenOff) }
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        Log.i(TAG, "call added: ${Calls.stateName(call.details.state)}")
        Calls.add(call)
        show()
        maybeAnnounce(call)
    }

    /**
     * "Alice calling", if turned on (announce=on). Only for a call ringing on its own: a second call
     * during a call gets Android's quiet call-waiting beep, not the ringtone.
     */
    private fun maybeAnnounce(call: Call) {
        if (call.details.state != Call.STATE_RINGING || Calls.all.size != 1) return
        val cfg = Config.load(this)
        if (!cfg.announce) return
        val country = Caller.country(this)
        announcer.useVoice(cfg.voice)
        announcer.start(call) { Caller.of(call.details, cfg.speedDial, country).spoken }
    }

    override fun onCallRemoved(call: Call) {
        Log.i(TAG, "call removed")
        Calls.remove(call)
    }

    /** Android asks for the call screen back (e.g. from the in-call notification). */
    override fun onBringToForeground(showDialpad: Boolean) = show()

    /** Red, or a volume key, while ringing. Android stops the ringtone itself. */
    override fun onSilenceRinger() {
        Log.i(TAG, "ringtone silenced")
        Calls.ringtoneSilenced()
        announcer.stop()
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (Calls.ringing().isNotEmpty()) {
                // Rejected a second call during a call: the first still needs a screen that's on.
                if (Calls.rejectIfRed("screen off") && Calls.anyLive()) wake()
                return
            }
            if (!Calls.isEmpty) {
                handler.removeCallbacks(screenStillOff)
                handler.postDelayed(screenStillOff, SCREEN_BACK_MS)
            }
        }
    }

    private val screenStillOff = Runnable {
        if (!Calls.isEmpty && !power.isInteractive) {
            Log.i(TAG, "screen still off during a call: switching it back on")
            wake()
        }
    }

    @Suppress("DEPRECATION") // SCREEN_BRIGHT_WAKE_LOCK: still how a service switches the screen on
    private fun wake() {
        runCatching {
            power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "doovdroid:call")
                .acquire(WAKE_MS)
        }.onFailure { Log.w(TAG, "Can't wake the screen", it) }
        show()
    }

    private fun show() {
        runCatching {
            startActivity(
                Intent(this, CallActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            )
        }.onFailure { Log.w(TAG, "Can't show the call screen", it) }
    }

    companion object {
        const val TAG = "DoovdroidCall"
        private const val SCREEN_BACK_MS = 1000L
        private const val WAKE_MS = 3000L
    }
}

/** The calls in progress, shared by [CallService] and [CallActivity]. Main thread only. */
object Calls {
    private val calls = mutableListOf<Call>()
    private val listeners = mutableSetOf<Runnable>()

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            Log.i(CallService.TAG, "call now ${stateName(state)}")
            if (state == Call.STATE_SELECT_PHONE_ACCOUNT) pickSim(call)
            changed()
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) = changed()

        /** A number with a pause in it ("123,456"): send the rest straight away. */
        override fun onPostDialWait(call: Call, remainingPostDialSequence: String) = call.postDialContinue(true)
    }

    private var silencedAt = NEVER

    val all: List<Call> get() = calls.toList()
    val isEmpty: Boolean get() = calls.isEmpty()

    fun add(call: Call) {
        calls += call
        call.registerCallback(callback)
        if (call.details.state == Call.STATE_SELECT_PHONE_ACCOUNT) pickSim(call)
        changed()
    }

    fun remove(call: Call) {
        call.unregisterCallback(callback)
        calls -= call
        changed()
    }

    fun ringing(): List<Call> = calls.filter { it.details.state == Call.STATE_RINGING }

    /** A call that's dialling, live or on hold: not ringing, not over. */
    fun anyLive(): Boolean = calls.any { it.details.state in LIVE }

    /** Red or a volume key while ringing (Android's "silence ringer"). */
    fun ringtoneSilenced() {
        silencedAt = SystemClock.uptimeMillis()
    }

    /**
     * Red while ringing is the ringtone being silenced and then, within a moment, [what]: the screen
     * going off, or Android sending the phone home. If so, rejects the ringing call(s).
     */
    fun rejectIfRed(what: String): Boolean {
        val ringing = ringing()
        if (ringing.isEmpty()) return false
        if (SystemClock.uptimeMillis() - silencedAt > RED_WINDOW_MS) {
            Log.i(CallService.TAG, "$what while ringing, but not just after red; ignored")
            return false
        }
        Log.i(CallService.TAG, "red while ringing ($what): rejecting")
        silencedAt = NEVER
        ringing.forEach { it.reject(false, null) }
        return true
    }

    /** The right soft key on the call screen: rejects a ringing call, otherwise hangs up. */
    fun endFromSoftKey() {
        val ringing = ringing()
        if (ringing.isNotEmpty()) {
            Log.i(CallService.TAG, "right soft key: rejecting")
            ringing.forEach { it.reject(false, null) }
        } else {
            Log.i(CallService.TAG, "right soft key: hanging up")
            calls.filter { it.details.state != Call.STATE_DISCONNECTED }.forEach { it.disconnect() }
        }
    }

    /** The call the screen is about: one that's ringing, then one that's live, then any. */
    fun main(): Call? = ringing().firstOrNull()
        ?: calls.firstOrNull { it.details.state in LIVE }
        ?: calls.lastOrNull()

    fun addListener(l: Runnable) { listeners += l }
    fun removeListener(l: Runnable) { listeners -= l }
    private fun changed() = listeners.toList().forEach { it.run() }

    /**
     * Dual-SIM phones can ask the phone app which SIM to call from. This one has a default SIM for
     * calls, so it shouldn't happen; if it does, use the first SIM offered rather than ask.
     */
    private fun pickSim(call: Call) {
        val available = listOfNotNull(call.details.intentExtras, call.details.extras)
            .firstNotNullOfOrNull { it.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS, PhoneAccountHandle::class.java) }
            .orEmpty()
        val choice = available.firstOrNull()
        Log.i(CallService.TAG, if (choice != null) "choosing the first of ${available.size} SIMs" else "no SIM offered; ending the call")
        if (choice != null) call.phoneAccountSelected(choice, false) else call.disconnect()
    }

    fun stateName(state: Int): String = when (state) {
        Call.STATE_NEW -> "new"
        Call.STATE_RINGING -> "ringing"
        Call.STATE_DIALING -> "dialling"
        Call.STATE_CONNECTING -> "connecting"
        Call.STATE_ACTIVE -> "active"
        Call.STATE_HOLDING -> "holding"
        Call.STATE_DISCONNECTING -> "disconnecting"
        Call.STATE_DISCONNECTED -> "disconnected"
        Call.STATE_SELECT_PHONE_ACCOUNT -> "choosing SIM"
        Call.STATE_PULLING_CALL -> "pulling"
        Call.STATE_AUDIO_PROCESSING -> "audio processing"
        Call.STATE_SIMULATED_RINGING -> "simulated ringing"
        else -> "state $state"
    }

    private const val NEVER = -100_000L
    private const val RED_WINDOW_MS = 2000L

    private val LIVE = setOf(
        Call.STATE_ACTIVE, Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_NEW,
        Call.STATE_SELECT_PHONE_ACCOUNT, Call.STATE_PULLING_CALL, Call.STATE_HOLDING,
    )
}
