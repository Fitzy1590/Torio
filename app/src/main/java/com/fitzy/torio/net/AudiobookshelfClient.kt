package com.fitzy.torio.net

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Blocking Audiobookshelf REST calls (run off the main thread). Endpoints follow the ABS API as recalled; not tested against a server. */
class AudiobookshelfClient(private val http: OkHttpClient, private val base: () -> String, private val token: () -> String) {
    data class Remote(val currentSec: Double, val durationSec: Double, val finished: Boolean, val lastUpdateMs: Long)

    fun configured() = base().isNotBlank() && token().isNotBlank()

    private fun builder(vararg segs: String, q: Pair<String, String>? = null): Request.Builder {
        val u = base().trimEnd('/').toHttpUrl().newBuilder().apply {
            segs.forEach { addPathSegments(it) }
            q?.let { addQueryParameter(it.first, it.second) }
        }.build()
        return Request.Builder().url(u).header("Authorization", "Bearer ${token()}")
    }

    private fun json(r: Request): JsonObject? = http.newCall(r).execute().use { if (it.code == 404) null else if (!it.isSuccessful) error("ABS HTTP ${it.code}") else Json.parseToJsonElement(it.body!!.string()).jsonObject }

    /** First library item whose search matches [title], or null. */
    fun findItem(title: String): String? {
        val libs = json(builder("api/libraries").build())?.get("libraries")?.jsonArray ?: return null
        for (lib in libs) {
            val o = lib.jsonObject
            if (o["mediaType"]?.jsonPrimitive?.content != "book") continue
            val hit = json(builder("api/libraries/${o["id"]!!.jsonPrimitive.content}/search", q = "q" to title).build())
                ?.get("book")?.jsonArray?.firstOrNull()?.jsonObject?.get("libraryItem")?.jsonObject?.get("id")?.jsonPrimitive?.content
            if (hit != null) return hit
        }
        return null
    }

    fun progress(itemId: String): Remote? = json(builder("api/me/progress/$itemId").build())?.let {
        Remote(
            it["currentTime"]?.jsonPrimitive?.doubleOrNull ?: 0.0, it["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
            it["isFinished"]?.jsonPrimitive?.booleanOrNull ?: false, it["lastUpdate"]?.jsonPrimitive?.longOrNull ?: 0L,
        )
    }

    fun push(itemId: String, currentSec: Double, durationSec: Double, finished: Boolean) {
        val body = buildJsonObject {
            put("currentTime", currentSec); put("duration", durationSec)
            put("progress", if (durationSec > 0) currentSec / durationSec else 0.0); put("isFinished", finished)
        }.toString().toRequestBody("application/json".toMediaType())
        http.newCall(builder("api/me/progress/$itemId").patch(body).build()).execute().use { if (!it.isSuccessful) error("ABS HTTP ${it.code}") }
    }
}
