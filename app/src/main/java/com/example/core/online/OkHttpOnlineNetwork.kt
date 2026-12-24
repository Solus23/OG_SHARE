package com.example.core.online

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Production network access. TLS certificate and host name checks are OkHttp's defaults. */
class OkHttpOnlineNetwork(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
) : OnlineNetwork {

    override suspend fun request(method: String, url: String, token: String?, body: String?): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            val payload = body?.toRequestBody(JSON) ?: if (method == "POST" || method == "PUT") ByteArray(0).toRequestBody() else null
            val request = Request.Builder().url(url).method(method, payload)
                .apply { if (token != null) header("Authorization", "Bearer $token") }
                .build()
            client.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
        }

    override fun open(url: String, listener: OnlineNetwork.Listener) {
        val closed = AtomicBoolean()
        client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            private fun closeOnce(code: Int) {
                if (closed.compareAndSet(false, true)) listener.onClosed(code)
            }

            // A refused message is lost, so the connection must count as lost at once instead of after a timeout.
            private fun sent(webSocket: WebSocket, accepted: Boolean) {
                if (accepted) return
                webSocket.cancel()
                closeOnce(1006)
            }

            override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen(object : OnlineNetwork.Socket {
                override fun send(text: String) {
                    sent(webSocket, webSocket.send(text))
                }

                override fun send(bytes: ByteArray) {
                    sent(webSocket, webSocket.send(bytes.toByteString()))
                }

                override fun close() {
                    webSocket.close(1000, null)
                }
            })

            override fun onMessage(webSocket: WebSocket, text: String) = listener.onText(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = listener.onBinary(bytes.toByteArray())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                closeOnce(code)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = closeOnce(code)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = closeOnce(1006)
        })
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
