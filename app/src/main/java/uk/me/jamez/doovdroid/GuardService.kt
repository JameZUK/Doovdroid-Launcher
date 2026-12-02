package uk.me.jamez.doovdroid

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * Keeps the phone on the simple home screen (an accessibility service, enabled by
 * scripts/setup-phone.sh). While Doovdroid is the home app, and unless the admin code has been entered:
 *  - the notification pull-down is closed as soon as it opens (it leads to Settings);
 *  - Settings, the app stores, the old launcher and the other hidden apps go straight back home;
 *  - when the screen goes off (the red key is the power key on this phone), the home screen is
 *    brought back, so waking the phone always starts from home. Not during a call or while ringing.
 * Calls, Messages, WhatsApp, Contacts, the keyboard and the system's own dialogs are left alone.
 *
 * It also switches touch off completely while the home or call screen is showing (see [blockTouch]),
 * whether or not it's on duty.
 * If the family makes another launcher the home app, the guard stands aside completely: sending the
 * phone "home" would then open that launcher, which the guard would block, and so on round in a loop.
 */
class GuardService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val dismissShade = Runnable { performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) }

    /**
     * Last resort: SystemUI sometimes ignores the dismiss. If the shade still has focus (and this isn't
     * the lock screen, which is also a SystemUI window), Back closes it. Only the package name of the
     * active window is read.
     */
    private val backOutOfShade = Runnable {
        if (!guarding()) return@Runnable
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val active = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (!locked && active == SYSTEM_UI) {
            Log.i(TAG, "pull-down still open; pressing Back")
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!guarding()) return
            // MODE_IN_CALL (phone), MODE_IN_COMMUNICATION (WhatsApp call), MODE_RINGTONE: leave alone.
            val mode = getSystemService(AudioManager::class.java)?.mode ?: AudioManager.MODE_NORMAL
            if (mode != AudioManager.MODE_NORMAL) return
            Log.i(TAG, "screen off; back to the home screen")
            startHome()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        instance = this
        applyTouch()
        // The guard is always running: a good place to have the speech engine ready for calls.
        Announcer.shared(this).warmUpIfOn()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screenOff) }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        Log.d(TAG, "window: $pkg ${event.className}")
        if (!guarding()) return
        when {
            pkg == SYSTEM_UI && isShade(event) -> {
                Log.i(TAG, "closing the notification pull-down")
                // A dismiss that lands while the shade is still animating open is ignored, so keep
                // trying for a couple of seconds. Dismissing a closed shade does nothing.
                handler.removeCallbacks(dismissShade)
                handler.removeCallbacks(backOutOfShade)
                dismissShade.run()
                for (delay in SHADE_RETRY_MS) handler.postDelayed(dismissShade, delay)
                handler.postDelayed(backOutOfShade, SHADE_BACK_MS)
            }
            pkg in BLOCKED || pkg == AdminActivity.OLD_LAUNCHER -> {
                Log.i(TAG, "blocked $pkg; going home")
                goHome()
            }
        }
    }

    /** On duty: Doovdroid is the home app and the admin menu hasn't unlocked the phone. */
    private fun guarding(): Boolean = !Admin.isUnlocked(this) && isHomeApp()

    private fun isHomeApp(): Boolean =
        runCatching { getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME) }.getOrDefault(true)

    /** The pull-down shade / quick settings, as opposed to the lock screen, volume or power menu. */
    private fun isShade(event: AccessibilityEvent): Boolean {
        val text = event.text.joinToString(" ").lowercase()
        return SHADE_WORDS.any { it in text }
    }

    private fun goHome() {
        performGlobalAction(GLOBAL_ACTION_HOME)
        startHome()
    }

    private fun startHome() {
        runCatching {
            startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }.onFailure { Log.w(TAG, "Can't start home", it) }
    }

    /**
     * Our screens ignore taps themselves, but Android's own swipes still work over them: down from
     * the top for the status bar and pull-down, up from the bottom for the Recents screen. Asking for
     * "explore by touch" (the mode screen readers use) makes Android hand every touch to this service
     * instead, and it ignores them. Nothing is spoken: that's the screen reader's job, and there isn't one.
     */
    private fun applyTouch() {
        val info = serviceInfo ?: return
        val off = touchBlockers.isNotEmpty()
        val flags = if (off) info.flags or TOUCH_OFF_FLAGS else info.flags and TOUCH_OFF_FLAGS.inv()
        if (flags == info.flags) return
        info.flags = flags
        serviceInfo = info
        Log.i(TAG, if (off) "touch off" else "touch on")
    }

    override fun onInterrupt() {}

    companion object {
        private const val TAG = "DoovdroidGuard"
        private const val SYSTEM_UI = "com.android.systemui"
        private val SHADE_WORDS = listOf("notification shade", "quick settings")
        private val SHADE_RETRY_MS = listOf(300L, 700L, 1200L, 2000L)
        private const val SHADE_BACK_MS = 2600L
        private const val TOUCH_OFF_FLAGS =
            AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE or AccessibilityServiceInfo.FLAG_REQUEST_MULTI_FINGER_GESTURES

        private var instance: GuardService? = null
        private val touchBlockers = mutableSetOf<String>()

        /**
         * Touch off (every touch, swipes included) while any screen that asked for it is showing.
         * Call from the main thread: true in onResume, false in onPause. Takes effect once the guard
         * is running; without it, only the screen's own taps are ignored.
         */
        fun blockTouch(screen: Any, on: Boolean) {
            val key = screen.javaClass.name
            if (on) touchBlockers += key else touchBlockers -= key
            instance?.applyTouch()
        }

        /** Apps the phone's user has no reason to be in. Disabled ones are listed too, in case they come back. */
        val BLOCKED = setOf(
            "com.android.settings",
            "com.android.vending",
            "com.android.launcher3",
            "com.google.android.apps.nbu.files",
            "com.android.chrome",
            "com.google.android.youtube",
            "com.facebook.katana",
            "com.google.android.gm",
            "com.android.music",
            "com.android.gallery3d",
            "com.android.calendar",
            "com.android.soundrecorder",
            "com.google.android.calculator",
            "com.android.egg",
            "com.android.traceur",
            "com.android.settings.intelligence",
            "com.google.android.healthconnect.controller",
            "com.mediatek.factorymode",
            "com.android.agingtest",
            "com.mediatek.camera",
            "com.example.google", // vendor app labelled "Gboard"; not the real keyboard
            "com.meng.tools", // "Clean Memory"
        )
    }
}
