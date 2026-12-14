package com.neonsong.app.playback

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import java.security.MessageDigest

/** Browsing the user's library requires more trust than controlling a media session. */
internal object MediaBrowserAccess {
    private const val PLAY_SERVICES = "com.google.android.gms"
    private val platformClients = setOf(
        "com.android.systemui", "com.android.bluetooth", "com.android.car.media",
    )
    private val googleClients = setOf(
        PLAY_SERVICES, "com.google.android.projection.gearhead", "com.google.android.carprojection",
        "com.google.android.apps.auto.repl", "com.google.android.googlequicksearchbox",
        "com.google.android.wearable.app",
    )

    @Suppress("DEPRECATION")
    fun allowed(pm: PackageManager, name: String, uid: Int): Boolean {
        if (uid == Process.SYSTEM_UID || uid == Process.myUid()) return true
        val anchor = when (name) {
            in platformClients -> "android"
            in googleClients -> PLAY_SERVICES
            else -> return false
        }
        return try {
            if (pm.getPackagesForUid(uid)?.contains(name) != true) return false
            // Only use a device-provisioned trust anchor. A sideloaded package with the
            // same name on a device without Google services cannot grant itself access.
            val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            val trusted = pm.getPackageInfo(anchor, if (modern) PackageManager.GET_SIGNING_CERTIFICATES else 0)
            val flags = trusted.applicationInfo?.flags ?: return false
            if (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0) return false
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                return pm.checkSignatures(name, anchor) == PackageManager.SIGNATURE_MATCH
            }
            val signer = trusted.signingInfo?.apkContentsSigners?.singleOrNull() ?: return false
            val digest = MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
            pm.hasSigningCertificate(name, digest, PackageManager.CERT_INPUT_SHA256)
        } catch (_: Exception) {
            false
        }
    }
}
