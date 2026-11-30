package com.fitzy.torio.sync

import com.fitzy.torio.net.AudiobookshelfClient
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** Socket.IO v4 text frames over a raw WebSocket (engine.io: 0 open, 2 ping, 3 pong, 4 message; socket.io: 0 connect, 2 event). Pure, unit-tested. */
object SocketIo {
    sealed interface Frame {
        data object Open : Frame
        data object Ping : Frame
        data object Connected : Frame
        data class Event(val name: String, val data: JsonElement?) : Frame
        data object Other : Frame
    }

    fun parse(text: String): Frame = when {
        text.startsWith("0") -> Frame.Open
        text == "2" -> Frame.Ping
        text.startsWith("40") -> Frame.Connected
        text.startsWith("42") -> runCatching {
            val a = Json.parseToJsonElement(text.substring(2)).jsonArray
            Frame.Event(a[0].jsonPrimitive.content, a.getOrNull(1))
        }.getOrDefault(Frame.Other)
        else -> Frame.Other
    }

    fun event(name: String, arg: String) = "42" + buildJsonArray { add(name); add(arg) }.toString()

    /** `user_item_progress_updated` payload: `{ id, sessionId, deviceDescription, data: { libraryItemId, currentTime, duration, isFinished, lastUpdate } }` (as recalled from ABS; unverified). */
    data class ItemProgress(val itemId: String, val remote: AudiobookshelfClient.Remote)
    fun itemProgress(data: JsonElement?): ItemProgress? = runCatching {
        val d = data!!.jsonObject["data"]!!.jsonObject
        ItemProgress(d["libraryItemId"]!!.jsonPrimitive.content, AudiobookshelfClient.Remote(
            d["currentTime"]?.jsonPrimitive?.doubleOrNull ?: 0.0, d["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
            d["isFinished"]?.jsonPrimitive?.booleanOrNull ?: false, d["lastUpdate"]?.jsonPrimitive?.longOrNull ?: 0L))
    }.getOrNull()
}

/**
 * Listens to the Audiobookshelf Socket.IO endpoint (`/socket.io/`) for progress changes made on other devices.
 * Pushing stays on REST (the socket is not known to accept progress writes). Call [ensure] regularly: it connects when configured and
 * reconnects with 2 s -> 60 s backoff. The token is sent only in the `auth` event and never logged.
 */
class AudiobookshelfWebSocketClient(
    private val http: OkHttpClient, private val client: AudiobookshelfClient, private val base: () -> String, private val token: () -> String,
    private val onProgress: (SocketIo.ItemProgress) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Volatile private var ws: WebSocket? = null
    @Volatile private var nextTry = 0L
    private var backoff = 2_000L

    @Synchronized fun ensure() {
        if (ws != null || !client.configured() || now() < nextTry) return
        val url = base().trimEnd('/').replaceFirst("http", "ws") + "/socket.io/?EIO=4&transport=websocket"
        ws = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                when (val f = SocketIo.parse(text)) {
                    SocketIo.Frame.Open -> webSocket.send("40")
                    SocketIo.Frame.Ping -> webSocket.send("3")
                    SocketIo.Frame.Connected -> { webSocket.send(SocketIo.event("auth", token())); backoff = 2_000L }
                    is SocketIo.Frame.Event -> if (f.name == "user_item_progress_updated") SocketIo.itemProgress(f.data)?.let(onProgress)
                    else -> {}
                }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(webSocket)
        })
    }

    @Synchronized private fun dropped(w: WebSocket) {
        if (ws !== w) return
        ws = null; nextTry = now() + backoff; backoff = (backoff * 2).coerceAtMost(60_000L)
    }

    @Synchronized fun stop() { ws?.close(1000, null); ws = null }
}
