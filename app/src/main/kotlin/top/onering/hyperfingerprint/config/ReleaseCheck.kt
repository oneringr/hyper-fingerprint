package top.onering.hyperfingerprint.config

import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import top.onering.hyperfingerprint.BuildConfig

private const val REPOSITORY = "oneringr/hyper-fingerprint"
internal const val PROJECT_URL = "https://github.com/$REPOSITORY"
internal const val LATEST_RELEASE_URL = "$PROJECT_URL/releases/latest"
internal const val AUTHOR_URL = "https://github.com/oneringr"

internal sealed interface ReleaseCheck {
    data object Checking : ReleaseCheck
    data object UpToDate : ReleaseCheck
    data object Unavailable : ReleaseCheck
    data class Available(val version: String) : ReleaseCheck
}

internal suspend fun checkForRelease(): ReleaseCheck = withContext(Dispatchers.IO) {
    val connection = URL("https://api.github.com/repos/$REPOSITORY/releases/latest")
        .openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "HyperFingerprint")
        val tag = connection.inputStream.bufferedReader().use {
            JSONObject(it.readText()).getString("tag_name")
        }
        releaseStatus(tag, BuildConfig.VERSION_NAME)
    } catch (_: IOException) {
        ReleaseCheck.Unavailable
    } catch (_: JSONException) {
        ReleaseCheck.Unavailable
    } finally {
        connection.disconnect()
    }
}

internal fun releaseStatus(tag: String, installedVersion: String): ReleaseCheck {
    val latestVersion = tag.removePrefix("v")
    val latest = ReleaseVersion.parse(latestVersion) ?: return ReleaseCheck.Unavailable
    val installed = ReleaseVersion.parse(installedVersion) ?: return ReleaseCheck.Unavailable
    return if (latest > installed) ReleaseCheck.Available(latestVersion) else ReleaseCheck.UpToDate
}

private data class ReleaseVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int =
        compareValuesBy(this, other, ReleaseVersion::major, ReleaseVersion::minor, ReleaseVersion::patch)

    companion object {
        fun parse(value: String): ReleaseVersion? {
            val parts = value.split('.')
            if (parts.size != 3) return null
            val major = parts[0].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val minor = parts[1].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val patch = parts[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            return ReleaseVersion(major, minor, patch)
        }
    }
}
