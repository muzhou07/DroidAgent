package com.muzhou.droidagent.agent.workspace

import java.io.File
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

fun normalizeRelative(path: String?): String {
    var value = (path ?: ".").replace('\\', '/').trim()
    if (value.isEmpty()) return "."
    while (value.startsWith("./")) value = value.substring(2)
    if (value == "/" || value == ".") return "."
    val parts = value.split('/').filter { it.isNotEmpty() && it != "." }
    if (parts.any { it == ".." }) throw VfsException("Path must not contain '..': $path")
    return parts.joinToString("/").ifEmpty { "." }
}

fun childRelative(parent: String, name: String): String =
    if (parent == "." || parent.isEmpty()) name else "$parent/$name"

fun absoluteFile(root: File, rel: String): File {
    val normalized = normalizeRelative(rel)
    val file = if (normalized == ".") root else File(root, normalized)
    val rootPath = root.canonicalFile.path
    val target = file.canonicalFile
    if (target.path != rootPath && !target.path.startsWith(rootPath + File.separator)) {
        throw VfsException("Path escapes the workspace: $rel")
    }
    return target
}

/**
 * 只解析父目录，保留最终组件本身。用于删除/重命名：
 * 最终组件是 symlink 时必须操作链接本身，而不是它指向的目标。
 */
fun lexicalFile(root: File, rel: String): File {
    val normalized = normalizeRelative(rel)
    if (normalized == ".") return root.canonicalFile
    val target = File(root, normalized)
    val rootPath = root.canonicalFile.path
    val parent = target.parentFile?.canonicalFile ?: root.canonicalFile
    if (parent.path != rootPath && !parent.path.startsWith(rootPath + File.separator)) {
        throw VfsException("Path escapes the workspace: $rel")
    }
    return File(parent, target.name)
}

class LocalFileSystem(
    private val root: File,
    override val writable: Boolean = true,
) : VirtualFileSystem {
    override val displayRoot: String = root.absolutePath

    override suspend fun list(rel: String): List<FsEntry> = withContext(Dispatchers.IO) {
        val dir = absoluteFile(root, rel)
        if (!dir.exists()) throw VfsException("Directory does not exist: $rel")
        if (!dir.isDirectory) throw VfsException("Not a directory: $rel")
        val parent = normalizeRelative(rel)
        return@withContext dir.listFiles().orEmpty()
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
            .map { file ->
                FsEntry(
                    relPath = childRelative(parent, file.name),
                    name = file.name,
                    isDirectory = file.isDirectory,
                    size = if (file.isFile) file.length() else 0L,
                    lastModified = file.lastModified(),
                )
            }
    }

    override suspend fun readText(rel: String, maxBytes: Int): String = withContext(Dispatchers.IO) {
        val file = absoluteFile(root, rel)
        if (!file.exists()) throw VfsException("File does not exist: $rel")
        if (file.isDirectory) throw VfsException("This is a directory, not a file: $rel")
        if (file.length() > maxBytes) {
            throw VfsException("File too large (${file.length()} bytes); read it in chunks or use grep: $rel")
        }
        return@withContext file.readBytes().toString(StandardCharsets.UTF_8)
    }

    override suspend fun writeText(rel: String, content: String) = withContext(Dispatchers.IO) {
        if (!writable) throw VfsException("Workspace is read-only")
        val file = absoluteFile(root, rel)
        file.parentFile?.mkdirs()
        file.writeText(content, StandardCharsets.UTF_8)
    }

    override suspend fun exists(rel: String): Boolean = withContext(Dispatchers.IO) {
        absoluteFile(root, rel).exists()
    }

    override suspend fun isDirectory(rel: String): Boolean = withContext(Dispatchers.IO) {
        absoluteFile(root, rel).isDirectory
    }

    override suspend fun delete(rel: String, recursive: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (!writable) throw VfsException("Workspace is read-only")
        // 最终组件不 canonical 化：symlink 必须删除链接本身，不能删除目标。
        val file = lexicalFile(root, rel)
        if (file == root.canonicalFile) throw VfsException("Cannot delete the workspace root directory")
        val isLink = java.nio.file.Files.isSymbolicLink(file.toPath())
        if (!recursive && !isLink && file.isDirectory && file.list()?.isNotEmpty() == true) {
            throw VfsException("Directory is not empty and cannot be deleted: $rel")
        }
        deleteNoFollow(file)
    }

    /** 递归删除时不跟随符号链接，避免通过工作区内的 symlink 删除外部文件。 */
    private suspend fun deleteNoFollow(file: File): Boolean {
        currentCoroutineContext().ensureActive()
        if (java.nio.file.Files.isSymbolicLink(file.toPath())) {
            return runCatching { java.nio.file.Files.deleteIfExists(file.toPath()) }.getOrDefault(false)
        }
        if (file.isDirectory) {
            file.listFiles().orEmpty().forEach { child -> deleteNoFollow(child) }
        }
        currentCoroutineContext().ensureActive()
        return file.delete()
    }

    override suspend fun walk(rel: String, maxDepth: Int, maxEntries: Int): List<FsEntry> =
        withContext(Dispatchers.IO) {
            val start = absoluteFile(root, rel)
            if (!start.exists()) throw VfsException("Path does not exist: $rel")
            val results = ArrayList<FsEntry>()
            val queue = ArrayDeque<Pair<File, Int>>()
            val base = normalizeRelative(rel)
            if (start.isDirectory) queue.add(start to 0) else results.add(entryOf(base, start))
            while (queue.isNotEmpty() && results.size < maxEntries) {
                val (dir, depth) = queue.removeFirst()
                if (depth >= maxDepth) continue
                val parentRel = relPathOf(root.canonicalFile, dir)
                dir.listFiles().orEmpty().sortedBy { it.name.lowercase() }.forEach { child ->
                    if (results.size >= maxEntries) return@forEach
                    val childRel = childRelative(parentRel, child.name)
                    results.add(entryOf(childRel, child))
                    if (child.isDirectory && !java.nio.file.Files.isSymbolicLink(child.toPath())) {
                        queue.add(child to depth + 1)
                    }
                }
            }
            results
        }

    private fun entryOf(relPath: String, file: File) = FsEntry(
        relPath = relPath,
        name = file.name,
        isDirectory = file.isDirectory,
        size = if (file.isFile) file.length() else 0L,
        lastModified = file.lastModified(),
    )

    private fun relPathOf(root: File, file: File): String {
        val relative = file.absolutePath.removePrefix(root.absolutePath).trimStart(File.separatorChar)
        return relative.replace(File.separatorChar, '/').ifEmpty { "." }
    }
}
