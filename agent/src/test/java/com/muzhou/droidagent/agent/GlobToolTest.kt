package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.tool.GlobTool
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlobToolTest {
    @Test
    fun doubleStarMatchesZeroOrMoreDirectories() {
        val regex = GlobTool.globToRegex("a/**/b")
        assertTrue(regex.matches("a/b"))
        assertTrue(regex.matches("a/x/b"))
        assertTrue(regex.matches("a/x/y/b"))
        assertFalse(regex.matches("a/xb"))
    }

    @Test
    fun doubleStarPrefixDoesNotMatchPartialFilename() {
        val regex = GlobTool.globToRegex("**/foo")
        assertTrue(regex.matches("foo"))
        assertTrue(regex.matches("a/foo"))
        assertTrue(regex.matches("a/b/foo"))
        assertFalse(regex.matches("a/barfoo"))
    }
}
