package com.androidharness.app.tools

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/**
 * Opens a URL through the bundled Chrome-compatible shim (`assets/bin/chrome`).
 *
 * The shim is materialized once into the app's files dir (exec-capable), then
 * invoked through the configured shell tier router so it runs with the right
 * privileges (su -c / toolchain prefix / toybox fallback). The shim emits
 * `AGY_OPEN_URL=<url>` markers to stdout and falls back to
 * `android.intent.action.VIEW` / `am broadcast` intents.
 *
 * This gives the agent a `chrome`-like URL opener (xdg-open / open /
 * sensible-browser equivalent) for Android.
 */
class OpenUrlTool(
    private val appContext: Context,
    private val shellRouter: com.androidharness.app.data.env.ShellTierRouter,
) : Tool {

    override val name = "open_url"
    override val description =
        "Open a URL in the system browser (Chrome-compatible). The bundled " +
            "assets/bin/chrome shim parses Chrome-style flags and dispatches " +
            "the URL via am start android.intent.action.VIEW plus AGY broadcast " +
            "markers captured by CoreProcessSupervisor. Supports --new-window, " +
            "--incognito, --app=<url>, and --profile-directory=.."
    override val parametersSchema = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            put("url", buildJsonObject {
                put("type", "string")
                put("description", "The URL to open (http:// or https://).")
            })
            put("flags", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "string")
                })
                put("description", "Optional Chrome-style flags: --new-window, --incognito, --app=<url>, --profile-directory=<name>")
            })
            put("cwd", buildJsonObject {
                put("type", "string")
                put("description", "Working directory for the shim (defaults to workspace root).")
            })
        }
        putJsonArray("required") { add("url") }
    }
    override val isReadOnly = false

    private val ASSET_PATH = "bin/chrome"
    private val INSTALL_NAME = "chrome"

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult =
        withContext(Dispatchers.IO) {
            val url = args["url"]?.jsonPrimitive?.content
                ?: throw ToolFailure("Missing required argument: url")
            if (url.isBlank()) throw ToolFailure("url must not be blank")

            val flags = args["flags"]?.jsonArray?.mapNotNull { element ->
                element.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
            }.orEmpty()
            val cwd = args["cwd"]?.jsonPrimitive?.content?.trim()

            val shim = installShim(appContext)
            val command = buildCommand(shim, url, flags)

            val root = ctx.workspace.shellRoot
                ?: throw ToolFailure("This workspace has no real filesystem path, so open_url cannot run here.")
            val dir = if (cwd.isNullOrBlank()) root else {
                val d = File(root, cwd)
                if (!d.exists() || !d.isDirectory) {
                    throw ToolFailure("cwd does not exist or is not a directory: $cwd")
                }
                d
            }

            val res = shellRouter.run(command, dir, 30 * 1000, 65_536)

            val sb = StringBuilder()
            sb.append("Opened URL: $url")
            if (res.rawOutput.isNotBlank()) {
                sb.append("\nstdout: ").append(res.rawOutput.take(4096))
            }
            if (res.rawStderr.isNotBlank()) {
                sb.append("\nstderr: ").append(res.rawStderr.take(4096))
            }
            sb.append("\nexit code: ").append(if (res.timedOut) "killed (timeout)" else res.exitCode)
            sb.append("\ntier: ${res.tier.name}")

            ToolResult(
                ok = !res.timedOut && res.exitCode == 0,
                output = sb.toString().trimEnd(),
            )
        }

    /** Materializes the chrome shim asset into app files dir with exec permissions. Idempotent. */
    private fun installShim(context: Context): File {
        val target = File(context.filesDir, INSTALL_NAME)
        if (target.isFile && target.length() > 0 && target.canExecute()) return target

        target.parentFile.mkdirs()
        var opened: InputStream? = null
        var out: FileOutputStream? = null
        try {
            opened = context.assets.open(ASSET_PATH)
            out = FileOutputStream(target)
            opened.copyTo(out, 64 * 1024)
            out.flush()
        } finally {
            out?.use { }
            opened?.use { }
        }
        target.setExecutable(true, false)
        target.setReadable(true, false)
        return target
    }

    private fun buildCommand(shim: File, url: String, flags: List<String>): String {
        val sb = StringBuilder(shim.absolutePath)
        for (f in flags) {
            sb.append(" '").append(f.replace("'", "'\\''")).append("'")
        }
        // Quote the URL safely for sh.
        val quoted = "'" + url.replace("'", "'\\''") + "'"
        sb.append(" ").append(quoted)
        return sb.toString()
    }
}
