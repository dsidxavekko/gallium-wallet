package app.gallium.wallet.feature.access

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppAccessTest {

    @Test
    fun internetIsAlwaysOnWhateverAndroidSays() {
        assertNull(AppAccess.INTERNET.permission)
        assertEquals(AccessStatus.ALWAYS_ON, AccessStatus.of(AppAccess.INTERNET, granted = false))
        assertEquals(AccessStatus.ALWAYS_ON, AccessStatus.of(AppAccess.INTERNET, granted = true))
    }

    @Test
    fun switchableAccessFollowsTheGrant() {
        assertEquals(AccessStatus.ALLOWED, AccessStatus.of(AppAccess.CAMERA, granted = true))
        assertEquals(AccessStatus.NOT_ALLOWED, AccessStatus.of(AppAccess.CAMERA, granted = false))
        assertEquals(AccessStatus.NOT_ALLOWED, AccessStatus.of(AppAccess.NOTIFICATIONS, granted = false))
    }

    @Test
    fun everyRuntimePermissionOfTheAppIsListed() {
        // The manifests declare INTERNET (listed), CAMERA and POST_NOTIFICATIONS; adding a permission must add a row.
        val listed = AppAccess.entries.mapNotNull { it.permission }.toSet()
        assertEquals(setOf("android.permission.CAMERA", "android.permission.POST_NOTIFICATIONS"), listed)
    }
}
