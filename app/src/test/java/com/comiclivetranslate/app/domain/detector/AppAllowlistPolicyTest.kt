package com.comiclivetranslate.app.domain.detector

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAllowlistPolicyTest {

    @Test
    fun `allows all apps when restriction is disabled or allowlist is empty`() {
        assertTrue(
            AppAllowlistPolicy.isAllowed(
                restrictToSelectedApps = false,
                allowedPackages = setOf("com.android.chrome"),
                foregroundPackage = "com.whatsapp",
            ),
        )
        assertTrue(
            AppAllowlistPolicy.isAllowed(
                restrictToSelectedApps = true,
                allowedPackages = emptySet(),
                foregroundPackage = "com.whatsapp",
            ),
        )
    }

    @Test
    fun `restricts translation and pill strictly to selected packages when enabled`() {
        val selected = setOf("com.android.chrome", "app.mihon")

        assertTrue(
            AppAllowlistPolicy.isAllowed(
                restrictToSelectedApps = true,
                allowedPackages = selected,
                foregroundPackage = "com.android.chrome",
            ),
        )
        assertTrue(
            AppAllowlistPolicy.isAllowed(
                restrictToSelectedApps = true,
                allowedPackages = selected,
                foregroundPackage = "app.mihon",
            ),
        )
        assertFalse(
            AppAllowlistPolicy.isAllowed(
                restrictToSelectedApps = true,
                allowedPackages = selected,
                foregroundPackage = "com.whatsapp",
            ),
        )
        assertFalse(
            AppAllowlistPolicy.isAllowed(
                restrictToSelectedApps = true,
                allowedPackages = selected,
                foregroundPackage = "com.android.launcher3",
            ),
        )
        assertFalse(
            AppAllowlistPolicy.isAllowed(
                restrictToSelectedApps = true,
                allowedPackages = selected,
                foregroundPackage = null,
            ),
        )
    }
}
