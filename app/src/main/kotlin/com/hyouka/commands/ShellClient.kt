package com.hyouka.commands

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku

data class CommandResult(val stdout: String, val stderr: String, val exitCode: Int, val cancelled: Boolean)

data class ShizukuStatus(
    val installed: Boolean = false,
    val running: Boolean = false,
    val permission: Boolean = false,
    val connected: Boolean = false,
) {
    val ready get() = running && permission
    val message get() = when {
        ready -> "Shizuku is ready."
        running -> "Shizuku permission is required."
        installed -> "Shizuku is installed but not running."
        else -> "Shizuku is not installed."
    }
}

class ShellClient(private val context: Context) {
    private val mutex = Mutex()
    private val ids = AtomicLong(System.currentTimeMillis())
    @Volatile private var service: ICommandService? = null
    @Volatile private var pending: CompletableDeferred<ICommandService>? = null
    @Volatile private var currentId = 0L

    private val args = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, CommandUserService::class.java.name)
    ).version(3).tag("commands").daemon(false).processNameSuffix("commands")

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val connected = ICommandService.Stub.asInterface(binder)
            service = connected
            pending?.complete(connected)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
        }
    }

    fun status() = runCatching {
        // Sui provides the same API without the Shizuku app being installed.
        val running = Shizuku.pingBinder()
        ShizukuStatus(
            installed = running || isInstalled(),
            running = running,
            permission = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED,
            connected = service != null,
        )
    }.getOrDefault(ShizukuStatus())

    private fun isInstalled() = runCatching {
        context.packageManager.getApplicationInfo("moe.shizuku.privileged.api", 0)
    }.isSuccess

    suspend fun run(command: String): CommandResult = mutex.withLock {
        check(status().ready) { "Shizuku is not running or not authorized." }
        val id = ids.incrementAndGet()
        currentId = id
        try {
            val shell = service?.takeIf { it.asBinder().isBinderAlive } ?: bind()
            withContext(Dispatchers.IO) {
                val bundle = shell.execute(command, id)
                CommandResult(
                    bundle.getString("stdout", ""),
                    bundle.getString("stderr", ""),
                    bundle.getInt("exitCode", -1),
                    bundle.getBoolean("cancelled"),
                )
            }
        } finally {
            currentId = 0L
        }
    }

    private suspend fun bind(): ICommandService {
        val deferred = CompletableDeferred<ICommandService>()
        pending = deferred
        Shizuku.bindUserService(args, connection)
        return try {
            withTimeout(15_000) { deferred.await() }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            error("Timed out connecting to the Shizuku service.")
        } finally {
            pending = null
        }
    }

    suspend fun cancel(): Boolean {
        val id = currentId
        val shell = service ?: return false
        if (id == 0L) return false
        return withContext(Dispatchers.IO) { runCatching { shell.cancel(id) }.getOrDefault(false) }
    }

    fun close() {
        runCatching { Shizuku.unbindUserService(args, connection, true) }
        service = null
    }
}
