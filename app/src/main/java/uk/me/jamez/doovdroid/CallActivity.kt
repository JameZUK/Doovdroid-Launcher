package uk.me.jamez.doovdroid

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * The call screen: who it is, and the few keys that do anything.
 *  - Ringing: green answers; red or the right soft key rejects.
 *  - In a call: red or the right soft key hangs up. Every other key, and touch, does nothing.
 * The bar along the bottom labels the right soft key, as on the home screen.
 * The screen stays on for the whole call, because red only hangs up while the screen is on; with the
 * screen off it would just wake the phone. Red itself is handled in [CallService].
 */
class CallActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private var palette = Palette.LCD
    private var speedDial: List<SpeedEntry> = emptyList()
    private var u = 0f

    private lateinit var heading: TextView
    private lateinit var name: TextView
    private lateinit var number: TextView
    private lateinit var status: TextView
    private lateinit var hint: TextView
    private lateinit var softRight: TextView

    private var shownACall = false
    private var finishing = false

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val cfg = Config.load(this)
        palette = Palette.named(cfg.style)
        speedDial = cfg.speedDial
        setContentView(buildViews())
        Ui.hideSystemBars(window)
        Calls.addListener(update)
        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        render()
    }

    override fun onResume() {
        super.onResume()
        Ui.hideSystemBars(window)
        GuardService.blockTouch(this, true)
        render()
    }

    override fun onPause() {
        GuardService.blockTouch(this, false)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Ui.hideSystemBars(window)
    }

    override fun onDestroy() {
        Calls.removeListener(update)
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- keys

    /** Touch does nothing here. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean = true

    /**
     * Green answers a ringing call; the right soft key rejects or hangs up. The digits, OK, the left
     * soft key and the volume keys are all swallowed. (Red never arrives here: see [CallService].)
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_CALL -> Calls.ringing().firstOrNull()?.let {
                Log.i(TAG, "green: answering")
                it.answer(VideoProfile.STATE_AUDIO_ONLY)
            }
            in END_KEYS -> Calls.endFromSoftKey()
        }
        return true
    }

    // ---------------------------------------------------------------- screen

    private val update = Runnable { render() }
    private val tick = Runnable { render() }
    private val finishNow = Runnable { finishing = true; finish() }

    private fun render() {
        if (finishing) return
        main.removeCallbacks(tick)
        val call = Calls.main()
        if (call == null) {
            ended()
            return
        }
        main.removeCallbacks(finishNow)
        shownACall = true
        val d = call.details
        val state = d.state
        val (label, named) = who(d)
        name.text = label
        number.text = if (named) format(d.handle?.schemeSpecificPart.orEmpty()) else ""
        val others = Calls.all.count { it != call && it.details.state != Call.STATE_DISCONNECTED }

        heading.text = when (state) {
            Call.STATE_RINGING -> "Incoming call"
            Call.STATE_ACTIVE -> "In call"
            Call.STATE_HOLDING -> "On hold"
            Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> "Call ended"
            else -> "Calling"
        }
        when (state) {
            Call.STATE_ACTIVE -> {
                status.text = duration(d.connectTimeMillis)
                main.postDelayed(tick, 1000)
            }
            Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED ->
                d.disconnectCause?.label?.toString()?.takeIf { it.isNotBlank() }?.let { status.text = it }
            Call.STATE_RINGING -> status.text = if (others > 0) "You're already in a call" else ""
            else -> status.text = ""
        }
        hint.text = when (state) {
            Call.STATE_RINGING -> keys("Green" to " to answer", "Red" to " to reject")
            Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> ""
            else -> keys("Red" to " to hang up")
        }
        softRight.text = when (state) {
            Call.STATE_RINGING -> "Reject"
            Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> ""
            else -> "Hang up"
        }
    }

    /** No calls left: show "Call ended" for a moment, then go back to whatever was there before. */
    private fun ended() {
        if (!shownACall) {
            finishNow.run()
            return
        }
        heading.text = "Call ended"
        hint.text = ""
        softRight.text = ""
        main.removeCallbacks(finishNow)
        main.postDelayed(finishNow, ENDED_MS)
    }

    /** Who's calling, and whether that's a name (so the number goes underneath). */
    private fun who(d: Call.Details): Pair<String, Boolean> {
        val raw = d.handle?.schemeSpecificPart.orEmpty()
        d.contactDisplayName?.takeIf { it.isNotBlank() }?.let { return it to true }
        speedDialName(raw)?.let { return it to true }
        when (d.handlePresentation) {
            TelecomManager.PRESENTATION_RESTRICTED -> return "Withheld number" to false
            TelecomManager.PRESENTATION_UNKNOWN, TelecomManager.PRESENTATION_PAYPHONE,
            TelecomManager.PRESENTATION_UNAVAILABLE -> return "Unknown caller" to false
        }
        if (d.callerDisplayNamePresentation == TelecomManager.PRESENTATION_ALLOWED) {
            d.callerDisplayName?.takeIf { it.isNotBlank() }?.let { return it to true }
        }
        return format(raw).ifBlank { "Unknown caller" } to false
    }

    /** A speed-dial entry typed in with its own number, for someone who isn't in Contacts. */
    private fun speedDialName(raw: String): String? {
        if (raw.isBlank()) return null
        return speedDial.firstOrNull { e -> e.number?.let { PhoneNumberUtils.areSamePhoneNumber(it, raw, country) } == true }?.name
    }

    private val country: String by lazy {
        val tm = getSystemService(TelephonyManager::class.java)
        runCatching { tm.networkCountryIso.ifBlank { tm.simCountryIso } }.getOrNull()
            ?.takeIf { it.isNotBlank() }?.uppercase() ?: Locale.getDefault().country
    }

    private fun format(raw: String): String =
        if (raw.isBlank()) "" else PhoneNumberUtils.formatNumber(raw, country) ?: raw

    private fun duration(since: Long): String {
        if (since <= 0) return ""
        val s = ((System.currentTimeMillis() - since) / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun keys(vararg lines: Pair<String, String>): CharSequence = SpannableStringBuilder().apply {
        lines.forEachIndexed { i, (key, rest) ->
            if (i > 0) append("\n")
            var start = length
            append(key)
            setSpan(StyleSpan(android.graphics.Typeface.BOLD), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(palette.ink), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            start = length
            append(rest)
            setSpan(ForegroundColorSpan(palette.muted), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun buildViews(): View {
        u = Ui.unit(this)
        val p = palette
        window.statusBarColor = p.paper
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.paper)
        }
        heading = Ui.text(this, 7f * u, Ui.BOLD).apply {
            setTextColor(p.ink)
            setPadding(px(3.4f), px(3f), px(3.4f), px(2.5f))
        }
        root.addView(heading)
        root.addView(rule())

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(px(4f), 0, px(4f), 0)
        }
        name = Ui.text(this, 11f * u, Ui.BOLD, singleLine = false).apply {
            setTextColor(p.ink)
            gravity = Gravity.CENTER
            maxLines = 2
            setAutoSizeTextTypeUniformWithConfiguration(px(6f), px(11f), 1, TypedValue.COMPLEX_UNIT_PX)
        }
        body.addView(name, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(26f)))
        number = Ui.text(this, 6f * u).apply {
            setTextColor(p.muted)
            gravity = Gravity.CENTER
        }
        body.addView(number, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(2f)
        })
        status = Ui.text(this, 8f * u).apply {
            setTextColor(p.ink)
            gravity = Gravity.CENTER
        }
        body.addView(status, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(6f)
        })
        root.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(rule())
        hint = Ui.text(this, 6.4f * u, singleLine = false).apply {
            setLineSpacing(0f, 1.25f)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(4f), 0, px(4f), 0)
        }
        root.addView(hint, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(20f)))

        // Soft-key bar, as on the home screen: only the right key does anything here.
        root.addView(rule())
        softRight = Ui.text(this, 5.8f * u, Ui.BOLD).apply {
            setTextColor(p.ink)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(px(3.4f), 0, px(3.4f), 0)
        }
        root.addView(softRight, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(9f)))
        return root
    }

    private fun rule() = View(this).apply {
        setBackgroundColor(palette.ink)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(0.5f).coerceAtLeast(2))
    }

    private fun px(units: Float): Int = (units * u).toInt()

    companion object {
        private const val TAG = CallService.TAG
        private const val ENDED_MS = 2000L

        /** The right soft key (the dash key above red) sends BACK on this phone. */
        private val END_KEYS = setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_ENDCALL)
    }
}
