package top.onering.hyperfingerprint.config

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

internal enum class RootResult {
    GRANTED, REQUIRED, TIMED_OUT, RESTART_FAILED,
}

internal suspend fun checkRoot(restartSystemUi: Boolean): RootResult = runInterruptible(Dispatchers.IO) {
    val command = if (restartSystemUi) "$CHECK_ROOT\n$RESTART_SYSTEM_UI" else CHECK_ROOT
    val process = try {
        ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .redirectOutput(File("/dev/null"))
            .start()
    } catch (_: IOException) {
        return@runInterruptible RootResult.REQUIRED
    }
    try {
        if (!process.waitFor(60, TimeUnit.SECONDS)) return@runInterruptible RootResult.TIMED_OUT
        when (process.exitValue()) {
            0 -> RootResult.GRANTED
            42 -> RootResult.RESTART_FAILED
            else -> RootResult.REQUIRED
        }
    } finally {
        process.destroyForcibly()
    }
}

private const val CHECK_ROOT = """[ "$(/system/bin/id -u)" = 0 ] || exit 41"""

private val RESTART_SYSTEM_UI = """
    pid="$(/system/bin/pidof com.android.systemui)" || exit 42
    case "${'$'}pid" in ''|*[!0-9]*) exit 42 ;; esac
    [ "${'$'}pid" -gt 1 ] && /system/bin/kill -TERM "${'$'}pid" || exit 42
""".trimIndent()
