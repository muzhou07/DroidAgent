package com.muzhou.droidagent.data.workspace

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.muzhou.droidagent.agent.workspace.FsEntry
import com.muzhou.droidagent.agent.workspace.VfsException
import com.muzhou.droidagent.agent.workspace.VirtualFileSystem
import com.muzhou.droidagent.agent.workspace.childRelative
import com.muzhou.droidagent.agent.workspace.normalizeRelative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

private const val MAX_READ_BYTES = 16 * 1024 * 1024

class SafFileSystem(
    private val context: Context,
    treeUri: Uri,
    override val writable: Boolean = true,
) : VirtualFileSystem {
    private val root: DocumentFile = DocumentFile.fromTreeUri(context, treeUri)
        ?: throw VfsException("Cannot open the SAF directory")
    private val rootUri: Uri = treeUri
    override val displayRoot: String = buildString {
        append(root.name ?: rootUri.authority ?: "SAF")
        append(" (")
        append(rootUri.authority ?: "saf")
        append(')')
    }

    override suspend fun list(rel: String): List<FsEntry> = withContext(Dispatchers.IO) {
        val parent = normalizeRelative(rel)
        val dir = resolve(parent) ?: throw VfsException("Directory does not exist: $rel")
        if (!dir.isDirectory) throw VfsException("Not a directory: $rel")
        dir.listFiles()
            .sortedWith(compareByDescending<DocumentFile> { it.isDirectory }.thenBy { (it.name ?: "").lowercase() })
            .map { doc ->
                FsEntry(
                    relPath = childRelative(parent, doc.name ?: "(unnamed)"),
                    name = doc.name ?: "(unnamed)",
                    isDirectory = doc.isDirectory,
                    size = doc.length(),
                    lastModified = doc.lastModified(),
                )
            }
    }

    override suspend fun readText(rel: String, maxBytes: Int): String = withContext(Dispatchers.IO) {
        if (maxBytes <= 0) throw VfsException("Invalid read limit")
        val limit = if (maxBytes >= MAX_READ_BYTES) MAX_READ_BYTES else maxBytes
        val doc = resolve(normalizeRelative(rel)) ?: throw VfsException("File does not exist: $rel")
        if (doc.isDirectory) throw VfsException("This is a directory, not a file: $rel")
        if (doc.length() > limit) {
            throw VfsException("File too large (${doc.length()} bytes); read it in chunks or use grep: $rel")
        }
        val input = context.contentResolver.openInputStream(doc.uri)
            ?: throw VfsException("Cannot read file: $rel")
        // 部分 SAF 提供方不返回文件大小（length=0），这里再按字节数硬限制，避免读入超大文件卡死。
        val buffer = ByteArray(limit + 1)
        var total = 0
        input.use { stream ->
            while (total < buffer.size) {
                val read = stream.read(buffer, total, buffer.size - total)
                if (read <= 0) break
                total += read
            }
        }
        if (total > limit) {
            throw VfsException("File too large; read it in chunks or use grep: $rel")
        }
        String(buffer, 0, total, Charsets.UTF_8)
    }

    override suspend fun writeText(rel: String, content: String) = withContext(Dispatchers.IO) {
        val normalized = normalizeRelative(rel)
        if (normalized == ".") throw VfsException("Cannot write to the workspace root directory")
        val parentPath = normalized.substringBeforeLast('/', ".")
        val name = normalized.substringAfterLast('/')
        val parent = resolveDirectory(parentPath, create = true)
            ?: throw VfsException("Cannot create directory: $parentPath")
        var doc = parent.findFile(name)
        if (doc != null && doc.isDirectory) throw VfsException("A directory with the same name already exists: $rel")
        if (doc == null) {
            doc = parent.createFile(mimeOf(name), name)
                ?: throw VfsException("Cannot create file: $rel")
        }
        val output = context.contentResolver.openOutputStream(doc.uri, "wt")
            ?: throw VfsException("Cannot write file: $rel")
        output.use { it.write(content.toByteArray(Charsets.UTF_8)) }
    }

    override suspend fun exists(rel: String): Boolean = withContext(Dispatchers.IO) {
        resolve(normalizeRelative(rel)) != null
    }

    override suspend fun isDirectory(rel: String): Boolean = withContext(Dispatchers.IO) {
        resolve(normalizeRelative(rel))?.isDirectory == true
    }

    override suspend fun delete(rel: String, recursive: Boolean): Boolean = withContext(Dispatchers.IO) {
        val normalized = normalizeRelative(rel)
        if (normalized == ".") throw VfsException("Cannot delete the workspace root directory")
        val doc = resolve(normalized) ?: return@withContext false
        if (doc.isDirectory && !recursive && doc.listFiles().isNotEmpty()) {
            throw VfsException("Directory is not empty and cannot be deleted: $rel")
        }
        if (doc.isDirectory && recursive) {
            doc.listFiles().forEach { deleteDocumentRecursive(it) }
        }
        currentCoroutineContext().ensureActive()
        doc.delete()
    }

    override suspend fun walk(rel: String, maxDepth: Int, maxEntries: Int): List<FsEntry> =
        withContext(Dispatchers.IO) {
            val startRel = normalizeRelative(rel)
            val start = resolve(startRel) ?: throw VfsException("Path does not exist: $rel")
            val results = ArrayList<FsEntry>()
            val queue = ArrayDeque<Pair<DocumentFile, Int>>()
            if (start.isDirectory) queue.add(start to 0) else {
                results.add(FsEntry(startRel, start.name ?: startRel, false, start.length(), start.lastModified()))
            }
            while (queue.isNotEmpty() && results.size < maxEntries) {
                val (dir, depth) = queue.removeFirst()
                if (depth >= maxDepth) continue
                val parentRel = relPathOf(dir)
                dir.listFiles().sortedBy { (it.name ?: "").lowercase() }.forEach { child ->
                    if (results.size >= maxEntries) return@forEach
                    val name = child.name ?: return@forEach
                    val childRel = childRelative(parentRel, name)
                    results.add(FsEntry(childRel, name, child.isDirectory, child.length(), child.lastModified()))
                    if (child.isDirectory) queue.add(child to depth + 1)
                }
            }
            results
        }

    private suspend fun deleteDocumentRecursive(doc: DocumentFile) {
        currentCoroutineContext().ensureActive()
        if (doc.isDirectory) doc.listFiles().forEach { deleteDocumentRecursive(it) }
        currentCoroutineContext().ensureActive()
        doc.delete()
    }

    private fun resolve(rel: String): DocumentFile? {
        if (rel == ".") return root
        var current: DocumentFile = root
        for (segment in rel.split('/')) {
            if (segment.isEmpty()) continue
            val next = current.findFile(segment) ?: return null
            current = next
        }
        return current
    }

    private fun resolveDirectory(rel: String, create: Boolean): DocumentFile? {
        if (rel == ".") return root
        var current: DocumentFile = root
        for (segment in rel.split('/')) {
            if (segment.isEmpty()) continue
            var next = current.findFile(segment)
            if (next == null) {
                if (!create) return null
                next = current.createDirectory(segment) ?: return null
            }
            if (!next.isDirectory) return null
            current = next
        }
        return current
    }

    private fun relPathOf(doc: DocumentFile): String {
        val segments = ArrayList<String>()
        var current: DocumentFile? = doc
        while (current != null && current.uri != root.uri) {
            segments.add(current.name ?: "")
            val parentName = current.parentFile?.name ?: break
            val parent = current.parentFile
            if (parent == null) break
            if (parent.uri == root.uri) break
            current = parent
            if (segments.size > 64) break
        }
        segments.reverse()
        return segments.filter { it.isNotEmpty() }.joinToString("/").ifEmpty { "." }
    }

    private fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}
