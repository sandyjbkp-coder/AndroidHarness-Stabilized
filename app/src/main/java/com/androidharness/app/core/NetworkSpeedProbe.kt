package com.androidharness.app.core

import android.content.Context
import com.androidharness.app.data.env.RootManager

data class InternetSpeedCoverageConfig(
    val enabled: Boolean = true,
    val minDownloadMbps: Int = 5,
    val minUploadMbps: Int = 1,
)

data class DeviceNetworkCapability(
    val rootAvailable: Boolean,
    val telephonyAvailable: Boolean,
    val nrAvailable: Boolean,
    val preferredNetworkMode: Int?,
    val coverageConfig: InternetSpeedCoverageConfig,
)

object NetworkSpeedProbe {
    suspend fun checkCapability(
        context: Context,
        root: RootManager,
        config: InternetSpeedCoverageConfig = InternetSpeedCoverageConfig(),
    ): DeviceNetworkCapability {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE)
        val nr = try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val m = android.telephony.TelephonyManager::class.java.getMethod("isNrAvailable")
                @Suppress("DEPRECATION") m.invoke(tm) as? Boolean ?: false
            } else false
        } catch (_: Exception) { false }
        val mode = try {
            val res = root.runSystem("settings get global preferred_network_mode 2>/dev/null", null, null, 5000, 200)
            if (res.exitCode == 0 && res.output.isNotBlank()) res.output.trim().toInt() else null
        } catch (_: Exception) { null }
        return DeviceNetworkCapability(
            rootAvailable = mode != null || root.runSystem("id", null, null, 2000, 100).exitCode == 0,
            telephonyAvailable = tm != null,
            nrAvailable = nr,
            preferredNetworkMode = mode,
            coverageConfig = config,
        )
    }
}
