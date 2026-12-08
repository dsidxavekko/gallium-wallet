package app.gallium.wallet

import android.content.Intent

/**
 * Reads the fields of an intent that may come from any app (the launcher activity is exported). Reading an intent
 * can unparcel its extras, and a malformed parcel throws: that must cost the wallet the link, never a crash.
 */
internal object IntentReading {

    fun action(intent: Intent?): String? = guarded { intent?.action }

    fun data(intent: Intent?): String? = guarded { intent?.dataString }

    fun stringExtra(intent: Intent?, name: String): String? = guarded { intent?.getStringExtra(name) }

    /** [read], or null if it throws. */
    fun <T> guarded(read: () -> T?): T? = try {
        read()
    } catch (_: RuntimeException) {
        null
    }
}
