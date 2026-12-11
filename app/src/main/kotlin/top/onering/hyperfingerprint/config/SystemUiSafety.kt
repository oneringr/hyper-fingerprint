package top.onering.hyperfingerprint.config

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

internal class SystemUiSafety(private val context: Context) {
    private val installed by lazy {
        context.packageManager.getPackageInfo(MODULE_PACKAGE, PackageManager.PackageInfoFlags.of(0))
    }
    private val resolver get() = context.contentResolver
    private var currentTrip = 0L

    fun tripTime(config: FingerprintConfig): Long {
        val tripped = maxOf(currentTrip, Settings.Global.getLong(resolver, TRIP_KEY, 0))
        return tripped.takeIf { it > config.safeModeResetAt && it >= installed.firstInstallTime } ?: 0
    }

    // Only SystemUI calls this. It can read the exit history for its own UID and write the trip marker.
    fun checkCrashHistory(config: FingerprintConfig): Boolean {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return false
        var crashes = recentCrashCount(manager, config)
        if (crashes == CRASH_LIMIT - 1) {
            // The system records exits on a worker. The latest exit can arrive just after process startup.
            Thread.sleep(250)
            crashes = recentCrashCount(manager, config)
        }
        if (crashes < CRASH_LIMIT) return false

        currentTrip = System.currentTimeMillis()
        try {
            if (!Settings.Global.putLong(resolver, TRIP_KEY, currentTrip)) {
                Log.w(TAG, "Unable to persist automatic safe mode")
            }
        } catch (failure: SecurityException) {
            Log.w(TAG, "Unable to persist automatic safe mode", failure)
        }
        return true
    }

    private fun recentCrashCount(manager: ActivityManager, config: FingerprintConfig): Int {
        val now = System.currentTimeMillis()
        val cutoff = maxOf(
            installed.lastUpdateTime, config.safeModeResetAt, now - SystemClock.elapsedRealtime(), now - CRASH_WINDOW_MS,
        )
        val exits = manager.getHistoricalProcessExitReasons(StockFingerprint.PACKAGE, 0, 16)
            .asSequence()
            .filter { it.processName == StockFingerprint.PACKAGE && it.description != "recoverable_crash" }
            .sortedByDescending { it.timestamp }
            .map {
                SystemUiExit(it.timestamp, it.reason == ApplicationExitInfo.REASON_CRASH ||
                    it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE)
            }
        return countRecentSystemUiCrashes(exits, cutoff, now)
    }

    companion object {
        private const val TAG = "HyperFingerprint"
        private const val MODULE_PACKAGE = "top.onering.hyperfingerprint"
        private const val TRIP_KEY = "$MODULE_PACKAGE.systemui_safe_mode"
        private const val CRASH_WINDOW_MS = 5 * 60 * 1000L
        val tripUri get() = Settings.Global.getUriFor(TRIP_KEY)
    }
}

private const val CRASH_LIMIT = 3
internal data class SystemUiExit(val timestamp: Long, val crashed: Boolean)

// The newest three process exits must all be crashes inside the current observation window.
internal fun countRecentSystemUiCrashes(exits: Sequence<SystemUiExit>, cutoff: Long, now: Long): Int =
    exits.take(CRASH_LIMIT).takeWhile { it.crashed && it.timestamp in cutoff..now }.count()
