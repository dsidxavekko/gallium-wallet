package app.gallium.wallet.feature.access

import android.Manifest
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.gallium.wallet.core.ui.R as CoreUiR

/**
 * One thing the phone lets the wallet do, in plain words. [permission] is the Android permission the person
 * can switch on or off in system settings; null means Android grants it automatically with no question.
 * The list is deliberately short: it must match the manifest (a self-check test guards that).
 */
enum class AppAccess(
    val permission: String?,
    @StringRes val title: Int,
    @StringRes val why: Int,
    @DrawableRes val icon: Int,
) {
    INTERNET(null, R.string.access_internet, R.string.access_internet_why, CoreUiR.drawable.ic_public),
    CAMERA(Manifest.permission.CAMERA, R.string.access_camera, R.string.access_camera_why, CoreUiR.drawable.ic_qr_code_scanner),
    NOTIFICATIONS(Manifest.permission.POST_NOTIFICATIONS, R.string.access_notifications, R.string.access_notifications_why, CoreUiR.drawable.ic_bolt),
    // A normal permission: Android grants it without a question. It is used only while "Tap phones together" is open.
    NFC(null, R.string.access_nfc, R.string.access_nfc_why, CoreUiR.drawable.ic_nfc),
}

/** Where an [AppAccess] stands right now. */
enum class AccessStatus { ALWAYS_ON, ALLOWED, NOT_ALLOWED;

    companion object {
        /** [granted] is what Android says for the access's permission; ignored when the access has none. */
        fun of(access: AppAccess, granted: Boolean): AccessStatus = when {
            access.permission == null -> ALWAYS_ON
            granted -> ALLOWED
            else -> NOT_ALLOWED
        }
    }
}
