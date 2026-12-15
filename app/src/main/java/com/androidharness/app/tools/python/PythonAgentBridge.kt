package com.androidharness.app.tools.python

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Result of one Python Agent bridge operation.
 */
data class PythonAgentResult(
    val ok: Boolean,
    val status: String, // "PASS" | "WARN" | "FAIL"
    val data: Map<String, Any?>? = null,
    val error: String? = null,
    val metadata: Map<String, Any?>? = null,
)

/**
 * Bridge between the Android app and the bundled Python Agent modules (A–I).
 *
 * Launches `bridge.py` as a subprocess under `su -c` and communicates via
 * line-delimited JSON on stdin/stdout. Each operation gets a unique request id
 * so responses can be matched to requests.
 *
 * Thread-safe: all stdio access is serialized through a single dispatcher.
 */
class PythonAgentBridge(
    private val context: Context,
    private val pythonBin: String,
    private val bridgeScript: String,
    private val agentRoot: String,
) : AutoCloseable {

    private val TAG = "PythonAgentBridge"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val reqId = AtomicInteger(0)

    private var process: Process? = null
    private var writer: OutputStreamWriter? = null
    private var reader: BufferedReader? = null
    private var readerJob: Job? = null

    /** True once the subprocess is running and IO streams are wired. */
    val isRunning: Boolean
        get() = process != null && writer != null

    /**
     * Start the bridge subprocess.
     *
     * @return true when the bridge is running; false when it could not start
     * (no `su` binary, missing python/bridge script, ...) — logged and
     * reported, never thrown. The python-agent is an optional feature: its
     * absence must degrade to clear per-call FAIL results, not crash app
     * startup (this runs synchronously from Application/ToolRegistry init).
     */
    fun start(): Boolean {
        if (process != null) return true
        return try {
            // Prefer direct exec (works in app sandbox when python lives in
            // app-private linux prefix); fall back to su only when needed.
            // Previous code always used `su -c`, which fails with ENOENT on
            // devices where su is not on the app process PATH.
            val direct = java.io.File(pythonBin)
            val cmd = if (direct.exists()) {
                listOf(pythonBin, bridgeScript, agentRoot)
            } else {
                listOf("su", "-c", "$pythonBin $bridgeScript $agentRoot")
            }
            Log.i(TAG, "starting bridge: $cmd")
            process = Runtime.getRuntime().exec(cmd.toTypedArray())
            writer = OutputStreamWriter(process!!.outputStream, "UTF-8")
            reader = BufferedReader(java.io.InputStreamReader(process!!.inputStream, "UTF-8"))

            // Drain stderr so it doesn't block the process.
            scope.launch {
                val errReader = BufferedReader(java.io.InputStreamReader(process!!.errorStream, "UTF-8"))
                errReader.use { lines ->
                    lines.lineSequence().forEach { line ->
                        Log.d(TAG, "bridge stderr: $line")
                    }
                }
            }

            // Read stdout lines and resolve pending deferreds.
            readerJob = scope.launch {
                reader!!.use { br ->
                    br.lineSequence().forEach { line ->
                        try {
                            val obj = org.json.JSONObject(line)
                            val id = obj.optString("id", null)
                            if (id.isNotEmpty()) {
                                pending[id]?.complete(line)
                                pending.remove(id)
                            } else {
                                Log.d(TAG, "bridge event: $line")
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "bridge parse error: $e, line=$line")
                        }
                    }
                }
                Log.i(TAG, "bridge reader ended")
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "bridge start failed (python-agent unavailable)", e)
            stop()
            false
        }
    }

    /** Send one operation and wait for its JSONL response. */
    suspend fun invoke(
        op: String,
        args: Map<String, Any?> = emptyMap(),
        timeoutMs: Long = 30_000,
    ): PythonAgentResult {
        if (!isRunning) {
            return PythonAgentResult(
                ok = false,
                status = "FAIL",
                error = "python-agent bridge not running (start failed: check su/python availability)",
            )
        }
        val id = reqId.incrementAndGet().toString()
        val deferred = CompletableDeferred<String>()
        pending[id] = deferred

        val request = org.json.JSONObject().apply {
            put("id", id)
            put("op", op)
            put("args", org.json.JSONObject(args))
        }

        // Write request.
        withContext(Dispatchers.IO) {
            writer?.write(request.toString() + "\n")
            writer?.flush()
        }

        // Wait for response (null on timeout).
        val response = withTimeoutOrNull(timeoutMs) { deferred.await() }

        if (response == null) {
            pending.remove(id)
            return PythonAgentResult(
                ok = false,
                status = "FAIL",
                error = "bridge timeout after ${timeoutMs}ms for op=$op",
            )
        }

        try {
            val obj = org.json.JSONObject(response)
            return PythonAgentResult(
                ok = obj.optBoolean("ok", false),
                status = obj.optString("status", "FAIL"),
                data = obj.optJSONObject("data")?.let { jsonObjectToMap(it) },
                error = obj.optString("error", null).takeIf { it.isNotEmpty() },
                metadata = obj.optJSONObject("metadata")?.let { jsonObjectToMap(it) },
            )
        } catch (e: Exception) {
            Log.e(TAG, "bridge response parse error", e)
            return PythonAgentResult(
                ok = false,
                status = "FAIL",
                error = "bridge response parse error: ${e.message}",
            )
        }
    }

    /** Shallow org.json.JSONObject -> Map conversion (values stay JSON-native). */
    private fun jsonObjectToMap(obj: org.json.JSONObject): Map<String, Any?> {
        val out = mutableMapOf<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v: Any? = obj.opt(k)
            out[k] = when (v) {
                org.json.JSONObject.NULL -> null
                is org.json.JSONObject, is org.json.JSONArray -> v.toString()
                else -> v
            }
        }
        return out
    }

    /** Stop the bridge subprocess. */
    fun stop() {
        readerJob?.cancel()
        readerJob = null
        try { writer?.close() } catch (e: Exception) { Log.w(TAG, "writer close", e) }
        writer = null
        try { reader?.close() } catch (e: Exception) { Log.w(TAG, "reader close", e) }
        reader = null
        try { process?.destroyForcibly() } catch (e: Exception) { Log.w(TAG, "process destroy", e) }
        process = null
        pending.clear()
    }

    override fun close() {
        stop()
    }

    companion object {
        /**
         * Resolve python3 from candidates in order: app-private linux prefix
         * (filesDir/linux/bin — deployed by LinuxEnvironment), then the
         * shared-storage scratch prefix, then bare `python3` on PATH.
         * The previous hardcoded /data/local/tmp path did not exist on most
         * installs, which (combined with unconditional `su`) made the bridge
         * unstartable even when a working python was present.
         */
        fun resolvePython(context: Context): String {
            val candidates = listOf(
                java.io.File(context.filesDir, "linux/bin/python3").absolutePath,
                "/data/local/tmp/androidharness/${context.packageName}/linux/bin/python3",
                "/data/local/tmp/androidharness/com.androidharness.app.ci.debug/linux/bin/python3",
                "python3",
            )
            return candidates.firstOrNull { java.io.File(it).exists() } ?: candidates.last()
        }

        /** Create a bridge using paths derived from the app's own filesDir. */
        fun createDefault(context: Context): PythonAgentBridge {
            val agentRoot = java.io.File(context.filesDir, "agent").absolutePath
            return PythonAgentBridge(
                context = context,
                pythonBin = resolvePython(context),
                bridgeScript = java.io.File(agentRoot, "bridge.py").absolutePath,
                agentRoot = agentRoot,
            )
        }
    }
}
