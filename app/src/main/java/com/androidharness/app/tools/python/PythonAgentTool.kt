package com.androidharness.app.tools.python

import com.androidharness.app.tools.Tool
import com.androidharness.app.tools.ToolContext
import com.androidharness.app.tools.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Tool that exposes the Python Agent's memory-aware self-healing capabilities
 * to the AndroidHarness LLM engine via the [PythonAgentBridge].
 *
 * Supported `args` keys:
 *   op        — "status" | "session_init" | "plan" | "retrieve" | "guard" |
 *               "approve" | "execute" | "failure" | "memory_save" | "shutdown"
 *   task      — task description (for "plan")
 *   command   — command string (for "retrieve")
 *   argv      — structured command args (for "guard"/"execute"/"failure")
 *   requires_root — Boolean (for "guard"/"execute")
 *   android_env — Boolean (for "guard"/"execute")
 *   timeout   — Int seconds (for "guard"/"execute")
 *   exit_code — Int (for "retrieve"/"failure")
 *   stdout    — String (for "failure")
 *   stderr    — String (for "failure")
 *   anticipated_error — String (for "retrieve")
 *   approved  — Boolean (for "approve")
 *   root_authorized — Boolean (for "approve")
 *   dry_run   — Boolean (for "approve")
 *   auto_retry_allowed — Boolean (for "failure")
 */
class PythonAgentTool(
    private val bridge: PythonAgentBridge,
) : Tool {

    override val name = "python_agent"
    override val description =
        "Invoke the AndroidHarness memory-aware self-healing Agent (Python) " +
        "via JSONL bridge. Operations: status, session_init, plan, retrieve, " +
        "guard, approve, execute, failure, memory_save, shutdown. " +
        "Use 'status' first to check environment; 'session_init' to create a " +
        "session; then plan/retrieve/guard/approve/execute for controlled " +
        "command execution with failure recovery."

    override val parametersSchema: JsonObject =
        buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("op", buildJsonObject {
                    put("type", "string")
                    put("description", "Bridge operation to perform")
                })
                put("task", buildJsonObject {
                    put("type", "string")
                    put("description", "Task description for planning")
                })
                put("command", buildJsonObject {
                    put("type", "string")
                    put("description", "Command string for retrieval")
                })
                put("argv", buildJsonObject {
                    put("type", "array")
                    put("description", "Structured command arguments")
                })
                put("requires_root", buildJsonObject {
                    put("type", "boolean")
                })
                put("android_env", buildJsonObject {
                    put("type", "boolean")
                })
                put("timeout", buildJsonObject {
                    put("type", "integer")
                    put("description", "Command timeout in seconds")
                })
                put("exit_code", buildJsonObject {
                    put("type", "integer")
                })
                put("stdout", buildJsonObject {
                    put("type", "string")
                })
                put("stderr", buildJsonObject {
                    put("type", "string")
                })
                put("anticipated_error", buildJsonObject {
                    put("type", "string")
                })
                put("approved", buildJsonObject {
                    put("type", "boolean")
                })
                put("root_authorized", buildJsonObject {
                    put("type", "boolean")
                })
                put("dry_run", buildJsonObject {
                    put("type", "boolean")
                })
                put("auto_retry_allowed", buildJsonObject {
                    put("type", "boolean")
                })
            })
            put("required", buildJsonArray { add("op") })
        }
    override val isReadOnly = false

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val op = args["op"]?.jsonPrimitive?.contentOrNull ?: return ToolResult(
            ok = false,
            output = "python_agent: 'op' argument is required",
        )

        return withContext(Dispatchers.Default) {
            val bridgeResult: PythonAgentResult = try {
                when (op) {
                    "status" -> bridge.invoke("status")
                    "session_init" -> bridge.invoke("session_init")
                    "plan" -> bridge.invoke("plan", mapOf<String, Any?>("task" to (args["task"]?.jsonPrimitive?.contentOrNull ?: "")))
                    "retrieve" -> bridge.invoke("retrieve", buildMap<String, Any?> {
                        put("command", args["command"]?.jsonPrimitive?.contentOrNull ?: "")
                        put("argv", parseArgv(args["argv"]))
                        put("anticipated_error", args["anticipated_error"]?.jsonPrimitive?.contentOrNull ?: "")
                        put("exit_code", args["exit_code"]?.jsonPrimitive?.contentOrNull?.toInt() ?: 1)
                    })
                    "guard" -> bridge.invoke("guard", buildMap<String, Any?> {
                        put("argv", parseArgv(args["argv"]))
                        put("requires_root", args["requires_root"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false)
                        put("android_env", args["android_env"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false)
                        put("timeout", args["timeout"]?.jsonPrimitive?.contentOrNull?.toInt() ?: 30)
                    })
                    "approve" -> bridge.invoke("approve", buildMap<String, Any?> {
                        put("approved", args["approved"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: true)
                        put("root_authorized", args["root_authorized"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false)
                        put("dry_run", args["dry_run"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false)
                    })
                    "execute" -> bridge.invoke("execute", buildMap<String, Any?> {
                        put("argv", parseArgv(args["argv"]))
                        put("requires_root", args["requires_root"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false)
                        put("android_env", args["android_env"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false)
                        put("timeout", args["timeout"]?.jsonPrimitive?.contentOrNull?.toInt() ?: 30)
                    })
                    "failure" -> bridge.invoke("failure", buildMap<String, Any?> {
                        put("argv", parseArgv(args["argv"]))
                        put("exit_code", args["exit_code"]?.jsonPrimitive?.contentOrNull?.toInt() ?: 1)
                        put("stdout", args["stdout"]?.jsonPrimitive?.contentOrNull ?: "")
                        put("stderr", args["stderr"]?.jsonPrimitive?.contentOrNull ?: "")
                        put("auto_retry_allowed", args["auto_retry_allowed"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false)
                    })
                    "memory_save" -> bridge.invoke("memory_save")
                    "shutdown" -> bridge.invoke("shutdown")
                    else -> PythonAgentResult(
                        ok = false,
                        status = "FAIL",
                        error = "unknown op: $op",
                    )
                }
            } catch (e: Exception) {
                PythonAgentResult(
                    ok = false,
                    status = "FAIL",
                    error = "bridge error: ${e.message ?: e.javaClass.simpleName}",
                )
            }
            ToolResult(
                ok = bridgeResult.ok,
                output = formatResult(op, bridgeResult),
            )
        }
    }

    private fun parseArgv(arg: kotlinx.serialization.json.JsonElement?): List<String> {
        return arg?.jsonPrimitive?.contentOrNull?.let { it.split(" ").filter { it.isNotEmpty() } }
            ?: arg?.let { jsonElement ->
                try {
                    val arr = org.json.JSONArray(jsonElement.toString())
                    (0 until arr.length()).map { arr.getString(it) }
                } catch (e: Exception) {
                    emptyList()
                }
            } ?: emptyList()
    }

    private fun formatResult(op: String, result: com.androidharness.app.tools.python.PythonAgentResult): String {
        val sb = StringBuilder()
        sb.append("python_agent[$op] ")
        sb.append(if (result.ok) "OK" else "FAIL")
        sb.append(" [")
        sb.append(result.status)
        sb.append("]")
        result.error?.let { sb.append(" error=").append(it) }
        result.data?.let { data ->
            sb.append(" data=")
            sb.append(data.toString())
        }
        result.metadata?.let { meta ->
            sb.append(" meta=")
            sb.append(meta.toString())
        }
        return sb.toString()
    }
}
