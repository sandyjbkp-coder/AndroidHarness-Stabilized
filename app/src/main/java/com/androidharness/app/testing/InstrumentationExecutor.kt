package com.androidharness.app.testing

object InstrumentationExecutor {
    fun run(testClass: String): InstrumentationResult {
        val start = System.currentTimeMillis()
        return try {
            val process = Runtime.getRuntime().exec(
                arrayOf(
                    "am", "instrument", "-w", "-r",
                    "-e", "class", testClass,
                    "com.androidharness.app.ci.debug.test/androidx.test.runner.AndroidJUnitRunner"
                )
            )
            val stdout = process.inputStream.bufferedReader().readText()
            val stderr = process.errorStream.bufferedReader().readText()
            val exit = process.waitFor()
            InstrumentationResult(
                testName = testClass,
                exitCode = exit,
                stdout = stdout,
                stderr = stderr,
                durationMs = System.currentTimeMillis() - start,
                state = if (exit == 0 && stdout.contains("OK")) ExecutionState.PASS else ExecutionState.FAIL,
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
}
