package com.muzhou.droidagent.agent.shell

import java.io.File

/**
 * 终止进程树。
 *
 * `/proc` 解析是纯 JVM 逻辑，实际发送信号的策略由调用方提供：
 * Android 侧传入 `Process.sendSignal`，测试可传入记录回调。
 */
fun killProcessTree(rootPid: Long, kill: (Long) -> Unit) {
    if (rootPid <= 0) return
    val children = HashMap<Long, MutableList<Long>>()
    File("/proc").listFiles()?.forEach { dir ->
        val pid = dir.name.toLongOrNull() ?: return@forEach
        val stat = runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@forEach
        val close = stat.lastIndexOf(')')
        if (close < 0) return@forEach
        val fields = stat.substring(close + 1).trim().split(' ')
        val ppid = fields.getOrNull(1)?.toLongOrNull() ?: return@forEach
        children.getOrPut(ppid) { mutableListOf() }.add(pid)
    }

    fun killRecursive(pid: Long) {
        children[pid]?.forEach(::killRecursive)
        runCatching { kill(pid) }
    }

    killRecursive(rootPid)
}
