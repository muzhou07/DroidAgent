package com.muzhou.droidagent.provider

import com.muzhou.droidagent.BuildConfig
import com.muzhou.droidagent.R
import com.muzhou.droidagent.data.workspace.WorkspaceFactory
import com.muzhou.droidagent.agent.workspace.absoluteFile
import com.muzhou.droidagent.agent.workspace.lexicalFile
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Locale

/**
 * 把应用默认工作区注册到系统“文件”应用的侧栏，提供类似 Termux 的快速入口。
 * 只暴露 filesDir/workspaces/default，且仅供持有 MANAGE_DOCUMENTS 的系统文件应用访问。
 */
class WorkspaceDocumentsProvider : DocumentsProvider() {
    private val root: File by lazy {
        val ctx = requireNotNull(context) { "DocumentsProvider is not attached" }
        val path = WorkspaceFactory.defaultWorkspace(ctx).path
            ?: throw IllegalStateException("Default workspace has no path")
        File(path)
    }
    private val canonicalRoot: File by lazy { root.canonicalFile }

    private val rootColumns = arrayOf(
        Root.COLUMN_ROOT_ID,
        Root.COLUMN_DOCUMENT_ID,
        Root.COLUMN_TITLE,
        Root.COLUMN_SUMMARY,
        Root.COLUMN_ICON,
        Root.COLUMN_FLAGS,
        Root.COLUMN_AVAILABLE_BYTES,
    )

    private val documentColumns = arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE,
        Document.COLUMN_LAST_MODIFIED,
        Document.COLUMN_FLAGS,
    )

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(rootColumns)
        val dir = runCatching { root }.getOrNull() ?: return cursor
        val row = cursor.newRow()
        row.add(Root.COLUMN_ROOT_ID, ROOT_ID)
        row.add(Root.COLUMN_DOCUMENT_ID, ROOT_DOCUMENT_ID)
        row.add(Root.COLUMN_TITLE, rootTitle())
        row.add(Root.COLUMN_SUMMARY, context?.getString(R.string.documents_root_summary).orEmpty())
        row.add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
        row.add(
            Root.COLUMN_FLAGS,
            Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD,
        )
        row.add(Root.COLUMN_AVAILABLE_BYTES, dir.usableSpace)
        return cursor
    }

    override fun queryDocument(
        documentId: String,
        projection: Array<out String>?,
    ): Cursor {
        val file = fileFor(documentId)
        if (!file.exists()) throw FileNotFoundException(documentId)
        val cursor = MatrixCursor(documentColumns)
        addDocument(cursor, file)
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val parent = fileFor(parentDocumentId)
        if (!parent.isDirectory) throw FileNotFoundException(parentDocumentId)
        val cursor = MatrixCursor(documentColumns)
        parent.listFiles()
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
            ?.forEach { addDocument(cursor, it) }
        return cursor
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        val file = fileFor(documentId)
        if (!file.exists() || file.isDirectory) throw FileNotFoundException(documentId)
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        } catch (e: IOException) {
            throw FileNotFoundException(e.message)
        }
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String,
    ): String {
        val parent = fileFor(parentDocumentId)
        if (!parent.isDirectory) throw FileNotFoundException(parentDocumentId)
        val target = uniqueFile(parent, safeName(displayName))
        val created = if (mimeType == Document.MIME_TYPE_DIR) {
            target.mkdirs()
        } else {
            target.parentFile?.mkdirs()
            try {
                target.createNewFile()
            } catch (e: IOException) {
                throw FileNotFoundException(e.message)
            }
        }
        if (!created) throw FileNotFoundException("Cannot create $displayName")
        return documentId(target)
    }

    override fun deleteDocument(documentId: String) {
        // 最终组件不 canonical 化：删除 symlink 本身，不能删除它指向的目标。
        val file = fileForMutation(documentId)
        if (documentId == ROOT_DOCUMENT_ID) throw FileNotFoundException(documentId)
        if (java.nio.file.Files.isSymbolicLink(file.toPath())) {
            runCatching { java.nio.file.Files.deleteIfExists(file.toPath()) }
            return
        }
        if (!file.exists()) return
        if (!deleteRecursivelyNoFollow(file) && file.exists()) {
            throw FileNotFoundException("Cannot delete $documentId")
        }
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val file = fileForMutation(documentId)
        if (documentId == ROOT_DOCUMENT_ID) throw FileNotFoundException(documentId)
        val parent = file.parentFile ?: throw FileNotFoundException(documentId)
        val safe = safeName(displayName)
        val same = File(parent, safe)
        if (same.absolutePath == file.absolutePath) return documentId(file)
        val target = uniqueFile(parent, safe)
        if (!file.renameTo(target)) throw FileNotFoundException("Cannot rename $documentId")
        return documentId(target)
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        return runCatching {
            val parent = fileFor(parentDocumentId).canonicalFile
            val child = fileFor(documentId).canonicalFile
            child.path == parent.path || child.path.startsWith(parent.path + File.separator)
        }.getOrDefault(false)
    }

    private fun rootTitle(): String {
        val name = context?.getString(R.string.app_name).orEmpty()
        return if (BuildConfig.DEBUG) "$name Debug" else name
    }

    private fun fileFor(documentId: String): File {
        if (documentId == ROOT_DOCUMENT_ID) return root
        val prefix = "$ROOT_DOCUMENT_ID/"
        if (!documentId.startsWith(prefix)) throw FileNotFoundException(documentId)
        val relative = documentId.removePrefix(prefix)
        return try {
            absoluteFile(root, relative)
        } catch (e: Exception) {
            throw FileNotFoundException(documentId)
        }
    }

    /** 用于删除/重命名：保留最终组件本身，symlink 不会被解析成目标。 */
    private fun fileForMutation(documentId: String): File {
        if (documentId == ROOT_DOCUMENT_ID) return root
        val prefix = "$ROOT_DOCUMENT_ID/"
        if (!documentId.startsWith(prefix)) throw FileNotFoundException(documentId)
        val relative = documentId.removePrefix(prefix)
        return try {
            lexicalFile(root, relative)
        } catch (e: Exception) {
            throw FileNotFoundException(documentId)
        }
    }

    private fun deleteRecursivelyNoFollow(file: File): Boolean {
        if (java.nio.file.Files.isSymbolicLink(file.toPath())) {
            return runCatching { java.nio.file.Files.deleteIfExists(file.toPath()) }.getOrDefault(false)
        }
        if (file.isDirectory) {
            file.listFiles().orEmpty().forEach { child -> deleteRecursivelyNoFollow(child) }
        }
        return file.delete()
    }

    private fun documentId(file: File): String {
        val target = file.canonicalFile
        if (target.path == canonicalRoot.path) return ROOT_DOCUMENT_ID
        val prefix = canonicalRoot.path + File.separator
        if (!target.path.startsWith(prefix)) throw FileNotFoundException(file.path)
        val relative = target.path.removePrefix(prefix).replace(File.separatorChar, '/')
        return "$ROOT_DOCUMENT_ID/$relative"
    }

    private fun addDocument(cursor: MatrixCursor, file: File) {
        // 不向系统文件应用暴露 symlink，避免删除/重命名被解析到目标。
        if (java.nio.file.Files.isSymbolicLink(file.toPath())) return
        val id = runCatching { documentId(file) }.getOrNull() ?: return
        val row = cursor.newRow()
        row.add(Document.COLUMN_DOCUMENT_ID, id)
        row.add(
            Document.COLUMN_DISPLAY_NAME,
            if (id == ROOT_DOCUMENT_ID) context?.getString(R.string.documents_root_summary).orEmpty()
            else file.name,
        )
        row.add(Document.COLUMN_MIME_TYPE, mimeType(file))
        row.add(Document.COLUMN_SIZE, if (file.isDirectory) 0L else file.length())
        row.add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
        row.add(Document.COLUMN_FLAGS, documentFlags(file, id))
    }

    private fun documentFlags(file: File, id: String): Int {
        if (id == ROOT_DOCUMENT_ID) return Document.FLAG_DIR_SUPPORTS_CREATE
        return if (file.isDirectory) {
            Document.FLAG_DIR_SUPPORTS_CREATE or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        } else {
            Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        }
    }

    private fun mimeType(file: File): String {
        if (file.isDirectory) return Document.MIME_TYPE_DIR
        val extension = file.extension.lowercase(Locale.ROOT)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
    }

    private fun safeName(displayName: String): String {
        val name = displayName.replace('/', '_').replace('\\', '_').trim().ifEmpty { "Untitled" }
        if (name == "." || name == "..") throw FileNotFoundException(displayName)
        return name
    }

    private fun uniqueFile(parent: File, name: String): File {
        val first = File(parent, name)
        if (!first.exists()) return first
        val base = name.substringBeforeLast('.', name)
        val extension = name.substringAfterLast('.', "")
        var index = 1
        while (true) {
            val candidate = if (extension.isEmpty()) {
                File(parent, "$base ($index)")
            } else {
                File(parent, "$base ($index).$extension")
            }
            if (!candidate.exists()) return candidate
            index++
        }
    }

    private companion object {
        const val ROOT_ID = "droidagent_default"
        const val ROOT_DOCUMENT_ID = "root"
    }
}
