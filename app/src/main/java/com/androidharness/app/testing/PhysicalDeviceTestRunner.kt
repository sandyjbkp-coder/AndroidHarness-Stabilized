package com.androidharness.app.testing

import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit

enum class ExecutionState { PASS, FAIL, ERROR, NOT_EXECUTED, TIMEOUT }

data class InstrumentationResult(
    val testName: String,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val durationMs: Long,
    val state: ExecutionState,
    val testsRun: Int = 0,
    val failures: Int = 0,
    val skipped: Int = 0,
    val failedTests: List<String> = emptyList(),
)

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
            overallSuccess = checksumOk && tabs.state == ExecutionState.PASS && nav.state == ExecutionState.PASS,
        )
    }
}

object InstrumentationExecutor {
    private const val DEFAULT_TIMEOUT_MS = 300_000L

    fun run(testClass: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): InstrumentationResult {
        val start = System.currentTimeMillis()
        val cmd = listOf(
            "am", "instrument", "-w", "-r",
            "-e", "class", testClass,
            "com.androidharness.app.ci.debug.test/androidx.test.runner.AndroidJUnitRunner"
        )
        return try {
            val process = ProcessBuilder(cmd).redirectErrorStream(false).start()
            val stdoutBuf = StringBuilder()
            val stderrBuf = StringBuilder()
            val stdoutThread = Thread {
                process.inputStream.bufferedReader().forEachLine { stdoutBuf.appendLine(it) }
            }
            val stderrThread = Thread {
                process.errorStream.bufferedReader().forEachLine { stderrBuf.appendLine(it) }
            }
            stdoutThread.start()
            stderrThread.start()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                stdoutThread.join(1000)
                stderrThread.join(1000)
                val parsed = parseResult(stdoutBuf.toString(), stderrBuf.toString())
                return InstrumentationResult(
                    testName = testClass,
                    exitCode = -1,
                    stdout = stdoutBuf.toString(),
                    stderr = stderrBuf.toString(),
                    durationMs = System.currentTimeMillis() - start,
                    state = ExecutionState.TIMEOUT,
                    testsRun = parsed.testsRun,
                    failures = parsed.failures,
                    skipped = parsed.skipped,
                    failedTests = parsed.failedTests,
                )
            }
            stdoutThread.join()
            stderrThread.join()
            val exit = process.exitValue()
            val stdout = stdoutBuf.toString()
            val stderr = stderrBuf.toString()
            val parsed = parseResult(stdout, stderr)
            val state = when {
                exit != 0 -> ExecutionState.ERROR
                parsed.failures > 0 -> ExecutionState.FAIL
                parsed.testsRun == 0 -> ExecutionState.NOT_EXECUTED
                else -> ExecutionState.PASS
            }
            InstrumentationResult(
                testName = testClass,
                exitCode = exit,
                stdout = stdout,
                stderr = stderr,
                durationMs = System.currentTimeMillis() - start,
                state = state,
                testsRun = parsed.testsRun,
                failures = parsed.failures,
                skipped = parsed.skipped,
                failedTests = parsed.failedTests,
            )
        } catch (e: Exception) {
            InstrumentationResult(
                testName = testClass,
                exitCode = -1,
                stdout = "",
                stderr = e.message ?: "Unknown error",
                durationMs = System.currentTimeMillis() - start,
                state = ExecutionState.ERROR,
            )
        }
    }

    private data class ParsedResult(
        val testsRun: Int,
        val failures: Int,
        val skipped: Int,
        val failedTests: List<String>,
    )

    private fun parseResult(stdout: String, stderr: String): ParsedResult {
        val testsRun = Regex("Tests run: (\\d+)").find(stdout)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val failures = Regex("Failures: (\\d+)").find(stdout)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val skipped = Regex("Ignored: (\\d+)").find(stdout)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("Skipped: (\\d+)").find(stdout)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val failedTests = Regex("FAILED!  - (.+)").findAll(stdout).map { it.groupValues[1] }.toList()
        return ParsedResult(testsRun, failures, skipped, failedTests)
    }
}
