package com.jarvis.assistant.terminal

import org.junit.Assert.*
import org.junit.Test

class TerminalCommandRulesTest {
    @Test fun pythonAndGitUseLinuxEvenInPipelines() {
        assertTrue(TerminalCommandRules.needsLinux("python bot.py"))
        assertTrue(TerminalCommandRules.needsLinux("git clone https://example.test/repo"))
        assertTrue(TerminalCommandRules.needsLinux("cd project && python3 bot.py"))
        assertTrue(TerminalCommandRules.needsLinux("/usr/bin/python3 -m pip install requests"))
        assertFalse(TerminalCommandRules.needsLinux("echo hello"))
    }
    @Test fun onlyStandaloneCdChangesTheSession() {
        assertEquals("", TerminalCommandRules.cdTarget("cd"))
        assertEquals("my project", TerminalCommandRules.cdTarget("cd 'my project'"))
        assertNull(TerminalCommandRules.cdTarget("cd project && python bot.py"))
        assertNull(TerminalCommandRules.cdTarget("cd project; echo hello"))
    }
    @Test fun backgroundJobsKeepTheActualCommandAsTheOwnedProcess() {
        assertTrue(TerminalCommandRules.isDetached("python bot.py &"))
        assertEquals("python bot.py", TerminalCommandRules.foregroundCommand("python bot.py &"))
        assertFalse(TerminalCommandRules.isDetached("echo hello &&"))
        assertFalse(TerminalCommandRules.isDetached("echo '&'"))
        assertFalse(TerminalCommandRules.isDetached("echo \\&"))
    }
}
