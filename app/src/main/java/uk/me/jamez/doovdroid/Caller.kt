package uk.me.jamez.doovdroid

import android.content.Context
import android.telecom.Call
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import java.util.Locale

/**
 * Who a call is with, worked out the same way for the call screen and for the spoken announcement.
 * [label] is a name when [named], otherwise the number (or "Withheld number" / "Unknown caller").
 */
class Caller(val label: String, val named: Boolean, val withheld: Boolean, val number: String) {

    /** What the announcement says, e.g. "Alice calling". */
    val spoken: String
        get() = when {
            named -> "$label calling"
            withheld -> "Withheld number"
            else -> "Unknown number"
        }

    companion object {
        fun of(d: Call.Details, speedDial: List<SpeedEntry>, country: String): Caller {
            val raw = d.handle?.schemeSpecificPart.orEmpty()
            val number = format(raw, country)
            d.contactDisplayName?.takeIf { it.isNotBlank() }?.let { return Caller(it, true, false, number) }
            speedDialName(raw, speedDial, country)?.let { return Caller(it, true, false, number) }
            when (d.handlePresentation) {
                TelecomManager.PRESENTATION_RESTRICTED -> return Caller("Withheld number", false, true, "")
                TelecomManager.PRESENTATION_UNKNOWN, TelecomManager.PRESENTATION_PAYPHONE,
                TelecomManager.PRESENTATION_UNAVAILABLE -> return Caller("Unknown caller", false, false, "")
            }
            if (d.callerDisplayNamePresentation == TelecomManager.PRESENTATION_ALLOWED) {
                d.callerDisplayName?.takeIf { it.isNotBlank() }?.let { return Caller(it, true, false, number) }
            }
            return Caller(number.ifBlank { "Unknown caller" }, false, false, number)
        }

        /** A speed-dial entry typed in with its own number, for someone who isn't in Contacts. */
        private fun speedDialName(raw: String, speedDial: List<SpeedEntry>, country: String): String? {
            if (raw.isBlank()) return null
            return speedDial.firstOrNull { e -> e.number?.let { PhoneNumberUtils.areSamePhoneNumber(it, raw, country) } == true }?.name
        }

        /** The country for formatting numbers: the network's, else the SIM's, else the phone's. */
        fun country(ctx: Context): String {
            val tm = ctx.getSystemService(TelephonyManager::class.java)
            return runCatching { tm.networkCountryIso.ifBlank { tm.simCountryIso } }.getOrNull()
                ?.takeIf { it.isNotBlank() }?.uppercase() ?: Locale.getDefault().country
        }

        fun format(raw: String, country: String): String =
            if (raw.isBlank()) "" else PhoneNumberUtils.formatNumber(raw, country) ?: raw
    }
}
