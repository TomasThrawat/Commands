package com.hyouka.commands

import android.os.Bundle
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/** Runs in the Shizuku process (shell or root identity). */
class CommandUserService : ICommandService.Stub() {
    private val lock = Any()
    private var process: Process? = null
    private var activeId = 0L
    private var cancelledId = 0L

    override fun execute(command: String, commandId: Long): Bundle {
        require(command.isNotBlank()) { "Command is empty." }
        synchronized(lock) {
            check(activeId == 0L) { "Another command is already running." }
            if (cancelledId == commandId) return result("", "", -1, true)
            activeId = commandId
        }
        try {
            val builder = ProcessBuilder("/system/bin/sh", "-c", command)
            builder.environment()["PATH"] = "/system/bin:/system/xbin:/vendor/bin:/vendor/xbin"
            builder.environment()["LC_ALL"] = "C"
            val started = builder.start()
            synchronized(lock) {
                process = started
                if (cancelledId == commandId) started.destroyForcibly()
            }
            started.outputStream.close()
            val out = Collector(started.inputStream)
            val err = Collector(started.errorStream)
            val threads = listOf(out, err).map { thread(isDaemon = true) { it.drain() } }
            val exit = started.waitFor()
            threads.forEach { it.join(1_000) }
            val cancelled = synchronized(lock) { cancelledId == commandId }
            return result(out.text(), err.text(), if (cancelled) -1 else exit, cancelled)
        } finally {
            synchronized(lock) {
                process?.destroyForcibly()
                process = null
                activeId = 0L
            }
        }
    }

    override fun cancel(commandId: Long): Boolean = synchronized(lock) {
        cancelledId = commandId
        if (activeId == commandId) process?.destroyForcibly()
        true
    }

    override fun destroy() {
        synchronized(lock) { process?.destroyForcibly() }
        exitProcess(0)
    }

    private fun result(out: String, err: String, exit: Int, cancelled: Boolean) = Bundle().apply {
        putString("stdout", out)
        putString("stderr", err)
        putInt("exitCode", exit)
        putBoolean("cancelled", cancelled)
    }

    private class Collector(private val input: InputStream) {
        private val bytes = ByteArrayOutputStream()
        private var truncated = false

        fun drain() {
            val buffer = ByteArray(8192)
            runCatching {
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    synchronized(bytes) {
                        val remaining = MAX_BYTES - bytes.size()
                        bytes.write(buffer, 0, minOf(read, remaining))
                        if (read > remaining) truncated = true
                    }
                }
            }
        }

        fun text(): String = synchronized(bytes) {
            bytes.toString("UTF-8") + if (truncated) "\n[output truncated]" else ""
        }
    }

    private companion object {
        // Both streams cross Binder as UTF-16, so keep well under its ~1 MB limit.
        const val MAX_BYTES = 96 * 1024
    }
}
