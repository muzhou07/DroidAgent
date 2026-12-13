package com.muzhou.droidagent.data.workspace

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.muzhou.droidagent.agent.workspace.LocalFileSystem
import com.muzhou.droidagent.agent.workspace.VfsException
import com.muzhou.droidagent.agent.workspace.VirtualFileSystem
import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.agent.workspace.WorkspaceKind
import java.io.File

object WorkspaceFactory {
    private const val EXTERNAL_AUTHORITY = "com.android.externalstorage.documents"

    fun create(context: Context, workspace: Workspace): VirtualFileSystem = when (workspace.kind) {
        WorkspaceKind.LOCAL, WorkspaceKind.EXTERNAL -> {
            val path = workspace.path ?: throw VfsException("Workspace path is empty")
            LocalFileSystem(File(path))
        }
        WorkspaceKind.SAF -> {
            val uri = workspace.uri?.let(Uri::parse) ?: throw VfsException("Workspace URI is empty")
            SafFileSystem(context, uri)
        }
    }

    fun realPath(workspace: Workspace): File? = when (workspace.kind) {
        WorkspaceKind.LOCAL, WorkspaceKind.EXTERNAL -> workspace.path?.let(::File)
        WorkspaceKind.SAF -> workspace.uri?.let(Uri::parse)?.let { safUriToFile(it) }
    }

    fun safUriToFile(uri: Uri): File? {
        if (uri.authority != EXTERNAL_AUTHORITY) return null
        if (!DocumentsContract.isTreeUri(uri)) return null
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val type = docId.substringBefore(':', "")
        val relative = docId.substringAfter(':', "")
        val base = when {
            type.equals("primary", ignoreCase = true) ->
                android.os.Environment.getExternalStorageDirectory()
            type.equals("home", ignoreCase = true) ->
                File(android.os.Environment.getExternalStorageDirectory(), "Documents")
            type.matches(Regex("^[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}$")) -> File("/storage/$type")
            else -> return null
        }
        if (relative.isBlank()) return base
        return try {
            val baseCanonical = base.canonicalFile
            val target = File(baseCanonical, relative).canonicalFile
            if (target.path != baseCanonical.path &&
                !target.path.startsWith(baseCanonical.path + File.separator)
            ) {
                null
            } else {
                target
            }
        } catch (_: Exception) {
            null
        }
    }

    fun defaultWorkspace(context: Context): Workspace {
        val dir = File(context.filesDir, "workspaces/default")
        dir.mkdirs()
        return Workspace(
            id = "default",
            name = "Default workspace",
            kind = WorkspaceKind.LOCAL,
            path = dir.absolutePath,
            createdAt = System.currentTimeMillis(),
        )
    }

    fun createLocalWorkspace(context: Context, name: String): Workspace {
        val id = "ws_" + java.util.UUID.randomUUID().toString().take(8)
        val dir = File(File(context.filesDir, "workspaces"), id)
        if (!dir.mkdirs() && !dir.isDirectory) throw VfsException("Cannot create the local workspace directory")
        return Workspace(
            id = id,
            name = name.ifBlank { "Local workspace" },
            kind = WorkspaceKind.LOCAL,
            path = dir.absolutePath,
        )
    }

    fun createExternalWorkspace(name: String): Workspace {
        val safeName = name.ifBlank { "workspace" }
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .ifEmpty { "workspace" }
        val base = File(android.os.Environment.getExternalStorageDirectory(), "DroidAgent")
        if (!base.exists() && !base.mkdirs()) {
            throw VfsException("Cannot create the shared storage directory. Grant \"All files access\" first.")
        }
        var dir = File(base, safeName)
        var index = 2
        while (dir.exists()) {
            dir = File(base, "$safeName ($index)")
            index++
        }
        if (!dir.mkdirs() && !dir.isDirectory) {
            throw VfsException("Cannot create the shared workspace directory")
        }
        val id = "sh_" + java.util.UUID.randomUUID().toString().take(8)
        return Workspace(
            id = id,
            name = safeName,
            kind = WorkspaceKind.EXTERNAL,
            path = dir.absolutePath,
        )
    }

    fun locationLabel(workspace: Workspace): String = when (workspace.kind) {
        WorkspaceKind.LOCAL -> "App private · ${workspace.path.orEmpty()}"
        WorkspaceKind.EXTERNAL -> "Shared storage · ${workspace.path.orEmpty()}"
        WorkspaceKind.SAF -> "SAF · ${workspace.uri.orEmpty()}"
    }
}
