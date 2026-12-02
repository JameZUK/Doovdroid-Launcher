package uk.me.jamez.doovdroid

import android.content.Intent
import android.telecom.Call
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.util.Log

/**
 * The phone app's side of every call. Android binds this while Doovdroid is the default phone app
 * (scripts/setup-phone.sh makes it so). Android itself does the calling and plays the ringtone; this
 * keeps the list of calls and puts [CallActivity] on the screen.
 */
class CallService : InCallService() {

    override fun onCallAdded(call: Call) {
        Log.i(TAG, "call added: ${Calls.stateName(call.details.state)}")
        Calls.add(call)
        show()
    }

    override fun onCallRemoved(call: Call) {
        Log.i(TAG, "call removed")
        Calls.remove(call)
    }

    /** Android asks for the call screen back (e.g. from the in-call notification). */
    override fun onBringToForeground(showDialpad: Boolean) = show()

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

    private val LIVE = setOf(
        Call.STATE_ACTIVE, Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_NEW,
        Call.STATE_SELECT_PHONE_ACCOUNT, Call.STATE_PULLING_CALL, Call.STATE_HOLDING,
    )
}
