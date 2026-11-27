package app.gallium.wallet.core.nfc

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation

/** What this phone can do for "Tap to receive". */
enum class NfcState {
    /** No NFC, or no card emulation: the option is not shown. */
    UNSUPPORTED,

    /** NFC is there but switched off in the system settings. */
    OFF,
    READY,
}

object NfcAvailability {

    fun state(context: Context): NfcState {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)) return NfcState.UNSUPPORTED
        val adapter = NfcAdapter.getDefaultAdapter(context) ?: return NfcState.UNSUPPORTED
        return if (adapter.isEnabled) NfcState.READY else NfcState.OFF
    }

    /** Asks the system to give this app the tag while [activity] is in front, so another wallet's tag can't answer first. */
    fun prefer(activity: Activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        runCatching { CardEmulation.getInstance(adapter).setPreferredService(activity, ComponentName(activity, NdefTagService::class.java)) }
    }

    fun release(activity: Activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        runCatching { CardEmulation.getInstance(adapter).unsetPreferredService(activity) }
    }
}
