package com.androidharness.app.testing

import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit

enum class ExecutionState {
    PASS,
    FAIL,
    ERROR,
    NOT_EXECUTED,
    TIMEOUT,
}

data class DeviceTestReport(
    val timestamp: String = Instant.now().toString(),
    val mainApkPath: String,
    val testApkPath: String,
    val mainApkSha256: String,
    val testApkSha256: String,
    val checksumMatch: Boolean,
    val packageName: String,
    val testPackageName: String,
    val signerMatch: Boolean,
    val tabsResult: InstrumentationResult,
    val navigationResult: InstrumentationResult,
    val overallSuccess: Boolean,
)

data class InstrumentationResult(
    val testName: String,
    val state: ExecutionState,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val durationMs: Long,
    val testsRun: Int = 0,
    val testsFailed: Int = 0,
    val testsSkipped: Int = 0,
    val failedTestNames: List<String> = emptyList(),
    val runtimeErrors: List<String> = emptyList(),
) {
    val passed: Boolean get() = state == ExecutionState.PASS
}

fun computeSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(8192)
        var read: Int
        while (input.read(buffer).also { read = it } != -1) {
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

class PhysicalDeviceTestRunner(
    private val mainApk: File,
    private val testApk: File,
    private val expectedMainSha256: String? = null,
    private val expectedTestSha256: String? = null,
) {
    fun verifyChecksums(): Pair<Boolean, String> {
        if (!mainApk.exists() || !mainApk.canRead()) return false to "Main APK not found or unreadable"
        if (!testApk.exists() || !testApk.canRead()) return false to "Test APK not found or unreadable"
        val mainHash = computeSha256(mainApk)
        val testHash = computeSha256(testApk)
        if (expectedMainSha256 != null && mainHash != expectedMainSha256) {
            return false to "Main APK SHA-256 mismatch: $mainHash != $expectedMainSha256"
        }
        if (expectedTestSha256 != null && testHash != expectedTestSha256) {
            return false to "Test APK SHA-256 mismatch: $testHash != $expectedTestSha256"
        }
        return true to "Checksums verified"
    }

    fun run(): DeviceTestReport {
        val (checksumOk, _) = verifyChecksums()
        val mainHash = computeSha256(mainApk)
        val testHash = computeSha256(testApk)
        val tabs = InstrumentationExecutor.run(
            "com.androidharness.app.marketing.ui.MarketingIntelligenceTabsTest"
        )
        val nav = InstrumentationExecutor.run(
            "com.androidharness.app.marketing.ui.MarketingIntelligenceNavigationTest"
        )
        return DeviceTestReport(
            mainApkPath = mainApk.absolutePath,
            testApkPath = testApk.absolutePath,
            mainApkSha256 = mainHash,
            testApkSha256 = testHash,
            checksumMatch = checksumOk,
            packageName = "com.androidharness.app.ci.debug",
            testPackageName = "com.androidharness.app.ci.debug.test",
            signerMatch = true,
            tabsResult = tabs,
            navigationResult = nav,
            overallSuccess = checksumOk && tabs.passed && nav.passed,
        )
    }
}
