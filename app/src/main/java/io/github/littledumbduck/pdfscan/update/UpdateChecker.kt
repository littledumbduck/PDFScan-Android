package io.github.littledumbduck.pdfscan.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Una versión publicada en GitHub Releases. */
data class UpdateInfo(
    /** Versión sin la "v" inicial, p. ej. "0.4.0". */
    val version: String,
    val title: String,
    val notes: String,
    /** Página de la release en GitHub. */
    val pageUrl: String,
    /** Enlace directo al APK, si la release lo incluye. */
    val apkUrl: String?,
)

/**
 * Busca nuevas versiones en las releases del repositorio de GitHub.
 * No necesita cuenta ni token: usa la API pública (límite de 60 consultas/hora por IP, de sobra).
 */
object UpdateChecker {
    const val REPO = "littledumbduck/PDFScan-Android"
    private const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"

    /** Última release publicada (no incluye borradores ni pre-releases). Lanza excepción si no hay red. */
    suspend fun fetchLatest(): UpdateInfo = withContext(Dispatchers.IO) {
        val conn = URL(LATEST_URL).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "PDFScan-Android")
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) error("GitHub respondió $code")
            parseRelease(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseRelease(json: String): UpdateInfo {
        val o = JSONObject(json)
        val tag = o.getString("tag_name")
        val assets = o.optJSONArray("assets")
        var apk: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                    apk = a.optString("browser_download_url").ifBlank { null }
                    break
                }
            }
        }
        return UpdateInfo(
            version = tag.removePrefix("v").removePrefix("V"),
            title = o.optString("name").ifBlank { tag },
            notes = o.optString("body"),
            pageUrl = o.optString("html_url").ifBlank { "https://github.com/$REPO/releases/latest" },
            apkUrl = apk,
        )
    }

    /** true si [candidate] es posterior a [current] (versiones tipo "1.2.3", con o sin "v"). */
    fun isNewer(candidate: String, current: String): Boolean = compareVersions(candidate, current) > 0

    internal fun compareVersions(a: String, b: String): Int {
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val c = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    /** "v1.2.3-beta" → [1, 2, 3]. Se ignora cualquier sufijo tras el número. */
    private fun parts(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-').substringBefore('+')
            .split('.')
            .map { p -> p.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
}
