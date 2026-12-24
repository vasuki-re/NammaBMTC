package vasuki.nammabmtc.data.updater

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val versionName: String,
    val versionCode: Long,
    val downloadUrl: String,
    val changelog: String,
)

class AppUpdateRepository(
    private val context: Context,
) {
    suspend fun checkForUpdate(): AppUpdateInfo? =
        withContext(Dispatchers.IO) {
            val urls =
                listOf(
                    "https://cdn.jsdelivr.net/gh/vasuki-re/NammaBMTC@main/changelog.txt",
                    "https://raw.githubusercontent.com/vasuki-re/NammaBMTC/main/changelog.txt",
                )
            for (urlString in urls) {
                val info = fetchFromUrl(urlString)
                if (info != null) return@withContext info
            }
            null
        }

    private fun fetchFromUrl(urlString: String): AppUpdateInfo? =
        runCatching {
            val url = URL(urlString)
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            val reader = BufferedReader(InputStreamReader(conn.inputStream))
            var versionName = ""
            var remoteVersionCode = 0L
            var link = ""
            val changelog = StringBuilder()
            var parsingChangelog = false
            var line: String?

            while (reader.readLine().also { line = it } != null) {
                val l = line ?: continue
                if (parsingChangelog) {
                    changelog.append(l).append("\n")
                } else if (l.startsWith("versionname:")) {
                    versionName = l.substring("versionname:".length).trim()
                } else if (l.startsWith("versioncode:")) {
                    remoteVersionCode = l.substring("versioncode:".length).trim().toLongOrNull() ?: 0L
                } else if (l.startsWith("link:")) {
                    link = l.substring("link:".length).trim()
                } else if (l.startsWith("changelog:")) {
                    parsingChangelog = true
                }
            }
            reader.close()
            conn.disconnect()

            val currentVersionCode =
                runCatching {
                    val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        pInfo.longVersionCode
                    } else {
                        @Suppress("DEPRECATION")
                        pInfo.versionCode.toLong()
                    }
                }.getOrDefault(0L)

            if (remoteVersionCode > currentVersionCode && link.isNotBlank()) {
                AppUpdateInfo(
                    versionName = versionName,
                    versionCode = remoteVersionCode,
                    downloadUrl = link,
                    changelog = changelog.toString().trim(),
                )
            } else {
                null
            }
        }.getOrNull()
}
