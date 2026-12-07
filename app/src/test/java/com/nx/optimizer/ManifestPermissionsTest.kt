package com.nx.optimizer

import com.nx.optimizer.platform.PermissionRequirements
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression test for the v1.1.0 real-phone failure: features whose code was
 * correct but whose manifest permission was never declared (overlay sidebar,
 * usage-stats game detection, media-projection service). Reads the REAL
 * AndroidManifest.xml and asserts every required permission is declared.
 * Gradle unit tests run with the module dir (app/) as working directory;
 * the fallback path covers running from the project root.
 */
class ManifestPermissionsTest {
    private fun manifestText(): String {
        val candidates = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
            File("NXPhoneOptimizer/app/src/main/AndroidManifest.xml")
        )
        val f = candidates.firstOrNull { it.exists() } ?: throw AssertionError("AndroidManifest.xml not found from " + File(".").absolutePath)
        return f.readText()
    }

    @Test fun everyRequiredPermissionIsDeclared() {
        val manifest = manifestText()
        val missing = PermissionRequirements.REQUIRED_MANIFEST_PERMISSIONS.keys.filter { perm ->
            !manifest.contains("android:name=\"$perm\"")
        }
        assertTrue("Manifest is missing required permissions: $missing", missing.isEmpty())
    }

    @Test fun mediaPermissionSetsAreComplete() {
        assertTrue(PermissionRequirements.mediaPermissionsForSdk(34).contains("android.permission.READ_MEDIA_IMAGES"))
        assertTrue(PermissionRequirements.mediaPermissionsForSdk(30).contains("android.permission.READ_EXTERNAL_STORAGE"))
    }
}
