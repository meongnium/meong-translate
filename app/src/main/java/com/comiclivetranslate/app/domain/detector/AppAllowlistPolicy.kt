package com.comiclivetranslate.app.domain.detector

/**
 * Pure policy deciding whether live translation + floating pill should be active
 * for the current foreground app package.
 */
object AppAllowlistPolicy {

    fun isAllowed(
        restrictToSelectedApps: Boolean,
        allowedPackages: Set<String>,
        foregroundPackage: String?,
    ): Boolean {
        if (!restrictToSelectedApps || allowedPackages.isEmpty()) return true
        val pkg = foregroundPackage?.trim()
        if (pkg.isNullOrEmpty()) return false
        return pkg in allowedPackages
    }
}
