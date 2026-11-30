package app.offlineothello

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the app may ask of the phone, from its merged manifest, libraries' parts included. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PermissionsTest {

    /**
     * The camera, for reading a board from a photo, is the one permission; the app never goes
     * online. AndroidX adds a permission of the app's own for its broadcast receivers, which
     * other apps cannot hold.
     */
    @Test
    fun theCameraIsTheOnlyPermission() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val requested = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertEquals(listOf(Manifest.permission.CAMERA), requested.filterNot { it.startsWith("${context.packageName}.") })
    }
}
