package com.jetbrains.acadus.implementation

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.jetbrains.acadus.model.Producer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

/** How the smoke run ended: [passed], the run's id when one was created, and a line for the record. */
data class SmokeResult(val passed: Boolean, val runId: String?, val message: String?)

/**
 * Runs the plan's smoke configuration in the implementation's worktree. Tests replace it with a
 * fake; the default runs the producer through the selected runner on the default target.
 */
fun interface SmokeRunner {
    fun run(worktree: File, producer: Producer, smoke: SmokeConfig, indicator: ProgressIndicator?): SmokeResult
}

/** Runs `acadus-exp run PRODUCER` in the worktree and waits for it. */
class ExpCliSmokeRunner(private val project: Project) : SmokeRunner {

    override fun run(worktree: File, producer: Producer, smoke: SmokeConfig, indicator: ProgressIndicator?): SmokeResult {
        val exe = PathEnvironmentVariableUtil.findInPath("acadus-exp")?.path
            ?: File(System.getProperty("user.home"), ".local/bin/acadus-exp").takeIf { it.canExecute() }?.path
            ?: return SmokeResult(false, null, "acadus-exp is not installed. Install it with `uv tool install git+https://github.com/JetBrains-Research/acadus-exp.git` or choose the built-in runner.")
        val argv = mutableListOf(exe, "-q", "--project", worktree.path, "run", producer.id)
        smoke.target?.let { argv += listOf("--target", it) }
        for ((k, v) in smoke.params.toSortedMap()) argv += listOf("--param", "$k=$v")
        val cmd = GeneralCommandLine(argv).withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE).withWorkDirectory(worktree)
        val handler = CapturingProcessHandler(cmd)
        val output = runCatching {
            if (indicator != null) handler.runProcessWithProgressIndicator(indicator, 30 * 60_000, true) else handler.runProcess(30 * 60_000, true)
        }.getOrElse { return SmokeResult(false, null, "acadus-exp could not start: ${it.message}") }
        val line = output.stdout.lines().lastOrNull { it.isNotBlank() }?.trim()
        val json: JsonObject? = if (line != null && line.startsWith("{")) runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() else null
        val runId = (json?.get("run_id") as? JsonPrimitive)?.contentOrNull
        return when {
            output.isTimeout -> SmokeResult(false, runId, "The smoke run did not finish in 30 minutes.")
            output.exitCode == 0 && json != null && (json["status"] as? JsonPrimitive)?.contentOrNull != "failure" ->
                SmokeResult(true, runId, runId)
            else -> SmokeResult(false, runId, listOfNotNull(
                runId?.let { "run $it" },
                (json?.get("reason") as? JsonPrimitive)?.contentOrNull ?: (json?.get("error") as? JsonPrimitive)?.contentOrNull
                    ?: output.stderr.trim().lines().lastOrNull { it.isNotBlank() } ?: "exit code ${output.exitCode}"
            ).joinToString(": "))
        }
    }
}
