package io.github.stivengjekaj.moekoma.update

import io.github.stivengjekaj.moekoma.core.AppVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Asks GitHub for the newest release. It sends no data about the user. */
class UpdateChecker(private val http: OkHttpClient) {
    private val asking = Mutex()
    private var answer: String? = null
    private var answeredAt = 0L

    /**
     * The newest version, when it is newer than [current]. Null with no network. An answer counts for a day, so that a
     * new start of the root screen does not ask again.
     */
    suspend fun newerVersion(current: String): String? = asking.withLock {
        val now = System.currentTimeMillis()
        if (answer == null || now - answeredAt !in 0 until DAY) {
            answer = newestVersion()
            answeredAt = now
        }
        answer?.takeIf { AppVersion.isNewer(it, current) }
    }

    private suspend fun newestVersion(): String? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(LATEST_API).header("Accept", "application/vnd.github+json").build())
                .execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val root = Json.parseToJsonElement(response.body.string()) as JsonObject
                    (root["tag_name"] as? JsonPrimitive)?.contentOrNull?.removePrefix("v")
                }
        }.getOrNull()
    }

    companion object {
        private const val DAY = 24 * 60 * 60 * 1000L
        const val REPOSITORY = "https://github.com/Stiven-Gjekaj/Moekoma"
        const val LATEST_API = "https://api.github.com/repos/Stiven-Gjekaj/Moekoma/releases/latest"
        const val DOWNLOAD_URL = "$REPOSITORY/releases/latest/download/Moekoma.apk"
        const val KOFI = "https://ko-fi.com/stivengjekaj"
    }
}
