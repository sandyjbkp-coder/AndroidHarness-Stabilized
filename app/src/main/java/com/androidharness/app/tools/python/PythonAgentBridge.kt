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
            // Try each candidate python in order and — critically — verify
            // the child actually stays alive. The Termux-style python3.14
            // shim execs fine but dies instantly with
            // "CANNOT LINK EXECUTABLE ... libandroid-support.so not found"
            // when LD_LIBRARY_PATH does not include <prefix>/lib, which
            // previously counted as a successful start. Candidates are
            // launched with LD_LIBRARY_PATH/PYTHONHOME set from their own
            // prefix, then probed with a short liveness wait.
            // Scratch-prefix candidates first: the app-private
            // files/linux/bin/python3 execve returns EACCES under app
            // SELinux on device, so trying it first wastes the liveness
            // window and previously masked the working candidates.
            val candidates = buildList {
                addAll(pythonCandidates(context))
                add(pythonBin)
                add("python3")
            }.distinct()
            var lastError: Exception? = null
            var started = false
            for (candidate in candidates) {
                if (candidate != "python3" && !java.io.File(candidate).exists()) continue
                try {
                    Log.i(TAG, "starting bridge via $candidate")
                    startWith(listOf(candidate, bridgeScript, agentRoot), candidate)
                    Thread.sleep(600)
                    val alive = process?.isAlive == true
                    if (!alive) throw IllegalStateException("bridge exited immediately via $candidate")
                    started = true
                    break
                } catch (e: Exception) {
                    lastError = e
                    Log.w(TAG, "bridge candidate failed: $candidate (${e.message})")
                    stop()
                }
            }
            if (!started) {
                // su fallback with the same library environment, using the
                // best resolved python (scratch prefix first).
                val fallbackPy = pythonCandidates(context).firstOrNull { java.io.File(it).exists() } ?: pythonBin
                try {
                    val libDir = java.io.File(fallbackPy).parentFile?.parentFile?.let { java.io.File(it, "lib").absolutePath } ?: ""
                    val cmdline = "LD_LIBRARY_PATH=$libDir PYTHONHOME=${java.io.File(fallbackPy).parentFile?.parentFile?.absolutePath ?: ""} $fallbackPy $bridgeScript $agentRoot"
                    Log.i(TAG, "starting bridge via su fallback: $fallbackPy")
                    startWith(listOf("su", "-c", cmdline), fallbackPy)
                    Thread.sleep(600)
                    check(process?.isAlive == true) { "bridge exited immediately via su" }
                    started = true
                } catch (e: Exception) {
                    lastError = e
                }
            }
            check(started) { "all bridge candidates failed: ${lastError?.message}" }
            true
        } catch (e: Exception) {
            Log.e(TAG, "bridge start failed (python-agent unavailable)", e)
            stop()
            false
        }
    }

    private fun startWith(cmd: List<String>, pythonPath: String) {
        // Derive <prefix>/lib from the python path so the Termux-style
        // interpreter finds libpython/libandroid-support (the child dies
        // at link time otherwise, before writing any bridge output).
        val prefix = java.io.File(pythonPath).takeIf { it.isAbsolute }
            ?.parentFile?.parentFile
        val pb = ProcessBuilder(cmd).redirectErrorStream(false)
        if (prefix != null) {
            val env = pb.environment()
            val libDir = java.io.File(prefix, "lib").absolutePath
            val existing = env["LD_LIBRARY_PATH"].orEmpty()
            env["LD_LIBRARY_PATH"] = if (existing.isEmpty()) libDir else "$libDir:$existing"
            env["PYTHONHOME"] = prefix.absolutePath
            // NOTE: do not set PYTHONPATH=agentRoot — agent/types.py shadows
            // the stdlib `types` module and breaks interpreter startup with
            // a circular ImportError. bridge.py receives agentRoot as argv
            // and sets up sys.path itself.
        }
        process = pb.start()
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
         * All python3 candidates in priority order: shared-storage scratch
         * prefix (execs under app SELinux) first, then app-private linux
         * prefix, then bare `python3`. [resolvePython] picks the first
         * existing one for display defaults; [start] tries them all.
         */
        fun pythonCandidates(context: Context): List<String> = listOf(
            // The ci.debug package's own out-of-band prefix copy is the one
            // proven exec-able from this app sandbox on device (EACCES-free,
            // with LD_LIBRARY_PATH set by startWith) — try it explicitly
            // before the app-private files/linux copy.
            "/data/local/tmp/androidharness/com.androidharness.app.ci.debug/linux/bin/python3",
            "/data/local/tmp/androidharness/${context.packageName}/linux/bin/python3",
            // KernelSU host app's prefix (readable when present on device).
            "/data/data/com.androidharness.app.kernelsu/files/linux/bin/python3",
            java.io.File(context.filesDir, "linux/bin/python3").absolutePath,
            "python3",
        )

        fun resolvePython(context: Context): String =
            pythonCandidates(context).firstOrNull { java.io.File(it).exists() } ?: "python3"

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
