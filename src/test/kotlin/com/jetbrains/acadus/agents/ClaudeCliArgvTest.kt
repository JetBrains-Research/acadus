package com.jetbrains.acadus.agents

import com.intellij.execution.configurations.GeneralCommandLine
import com.jetbrains.acadus.adapters.ClaudeCli
import junit.framework.TestCase

/**
 * The exact command line each Claude Code caller built before the agent job layer existed. These
 * expectations are literal lists, so they keep pinning the invocations after the callers move
 * behind the claude-cli engine.
 */
class ClaudeCliArgvTest : TestCase() {

    private fun argv(cmd: GeneralCommandLine): List<String> = listOf(cmd.exePath) + cmd.parametersList.list

    fun testRewriteCallerArgv() {
        val cmd = ClaudeCli.buildCommand(
            "claude", "USER MESSAGE", systemPrompt = "SYSTEM", model = "claude-sonnet-5", tools = ""
        )
        assertEquals(
            listOf(
                "claude", "-p", "USER MESSAGE", "--output-format", "json", "--strict-mcp-config",
                "--no-session-persistence", "--system-prompt", "SYSTEM", "--model", "claude-sonnet-5", "--tools", ""
            ),
            argv(cmd)
        )
        assertNull(cmd.workDirectory)
    }

    fun testRewriteCallerArgvWithoutModel() {
        val cmd = ClaudeCli.buildCommand("claude", "USER MESSAGE", systemPrompt = "SYSTEM", model = null, tools = "")
        assertEquals(
            listOf(
                "claude", "-p", "USER MESSAGE", "--output-format", "json", "--strict-mcp-config",
                "--no-session-persistence", "--system-prompt", "SYSTEM", "--tools", ""
            ),
            argv(cmd)
        )
    }

    fun testCitationCheckCallerArgv() {
        val cmd = ClaudeCli.buildCommand("/opt/bin/claude", "ARS PROMPT", workDirectory = "/work/project")
        assertEquals(
            listOf(
                "/opt/bin/claude", "-p", "ARS PROMPT", "--output-format", "json", "--strict-mcp-config",
                "--no-session-persistence"
            ),
            argv(cmd)
        )
        assertEquals("/work/project", cmd.workDirectory?.path)
    }

    fun testTemplateMigrationCallerArgv() {
        val cmd = ClaudeCli.buildCommand(
            cliPath = "claude", prompt = "MIGRATE", workDirectory = "/tmp/shadow", permissionMode = "bypassPermissions"
        )
        assertEquals(
            listOf(
                "claude", "-p", "MIGRATE", "--output-format", "json", "--strict-mcp-config",
                "--no-session-persistence", "--permission-mode", "bypassPermissions"
            ),
            argv(cmd)
        )
        assertEquals("/tmp/shadow", cmd.workDirectory?.path)
    }

    fun testHealthProbeArgv() {
        val cmd = ClaudeCli.buildCommand("claude", "Reply with the single word OK and nothing else.")
        assertEquals(
            listOf(
                "claude", "-p", "Reply with the single word OK and nothing else.", "--output-format", "json",
                "--strict-mcp-config", "--no-session-persistence"
            ),
            argv(cmd)
        )
    }
}
