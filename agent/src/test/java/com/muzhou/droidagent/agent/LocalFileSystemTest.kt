package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.workspace.LocalFileSystem
import com.muzhou.droidagent.agent.workspace.VfsException
import com.muzhou.droidagent.agent.workspace.childRelative
import com.muzhou.droidagent.agent.workspace.normalizeRelative
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocalFileSystemTest {
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("droidagent-vfs").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun writeReadListWalkDelete() = runBlocking {
        val fs = LocalFileSystem(root)

        fs.writeText("a/b.txt", "hello")
        assertEquals("hello", fs.readText("a/b.txt", 1024))
        assertTrue(fs.exists("a/b.txt"))
        assertTrue(fs.isDirectory("a"))

        val entries = fs.list("a")
        assertEquals(1, entries.size)
        assertEquals("a/b.txt", entries.single().relPath)
        assertEquals("b.txt", entries.single().name)

        val walked = fs.walk()
        assertTrue(walked.any { it.relPath == "a/b.txt" })

        assertTrue(fs.delete("a", recursive = true))
        assertFalse(fs.exists("a"))
    }

    @Test
    fun rejectsParentTraversal() = runBlocking {
        val fs = LocalFileSystem(root)
        val error = runCatching { fs.readText("../outside.txt", 100) }.exceptionOrNull()
        assertTrue("应拒绝 .. 路径：$error", error is VfsException)
    }

    @Test
    fun normalizeRelativeRejectsDotDot() {
        val error = runCatching { normalizeRelative("a/../../b") }.exceptionOrNull()
        assertTrue(error is VfsException)
    }

    @Test
    fun childRelativeKeepsRootFlat() {
        assertEquals("a.txt", childRelative(".", "a.txt"))
        assertEquals("dir/a.txt", childRelative("dir", "a.txt"))
    }

    @Test
    fun rejectsSymlinkEscape() = runBlocking {
        if (!System.getProperty("os.name").lowercase().contains("linux")) return@runBlocking
        val outside = Files.createTempDirectory("droidagent-outside").toFile()
        try {
            File(outside, "secret.txt").writeText("secret")
            Files.createSymbolicLink(root.toPath().resolve("link"), outside.toPath())

            val error = runCatching {
                LocalFileSystem(root).readText("link/secret.txt", 100)
            }.exceptionOrNull()

            assertTrue("应拒绝 symlink 越界：$error", error is VfsException)
        } finally {
            outside.deleteRecursively()
        }
    }

    @Test
    fun deleteSymlinkDoesNotTouchTarget() = runBlocking {
        if (!System.getProperty("os.name").lowercase().contains("linux")) return@runBlocking
        val outside = Files.createTempDirectory("droidagent-outside").toFile()
        try {
            val target = File(outside, "keep.txt").apply { writeText("keep") }
            Files.createSymbolicLink(root.toPath().resolve("link"), target.toPath())

            val fs = LocalFileSystem(root)
            assertTrue(fs.delete("link", recursive = true))
            assertFalse(
                "越界 symlink 本身应被删除",
                Files.exists(root.toPath().resolve("link"), java.nio.file.LinkOption.NOFOLLOW_LINKS),
            )
            assertTrue("symlink 目标不应被删除", target.exists())
        } finally {
            outside.deleteRecursively()
        }
    }

    @Test
    fun deleteInternalSymlinkRemovesLinkNotTarget() = runBlocking {
        if (!System.getProperty("os.name").lowercase().contains("linux")) return@runBlocking
        val target = File(root, "keep.txt").apply { writeText("keep") }
        Files.createSymbolicLink(root.toPath().resolve("link"), target.toPath())

        val fs = LocalFileSystem(root)
        assertTrue(fs.delete("link", recursive = true))
        assertTrue("symlink 目标不应被删除", target.exists())
        assertFalse(
            "symlink 本身应被删除",
            Files.exists(root.toPath().resolve("link"), java.nio.file.LinkOption.NOFOLLOW_LINKS),
        )
    }
}
