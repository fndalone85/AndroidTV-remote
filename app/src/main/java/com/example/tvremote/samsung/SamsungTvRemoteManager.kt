package com.example.tvremote.samsung

import android.content.Context
import android.util.Base64
import android.util.Log
import com.example.tvremote.RemoteKey
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class DiscoveredSamsungTv(
    val name: String,
    val host: String
)

data class SamsungState(
    val isScanning: Boolean = false,
    val isConnected: Boolean = false,
    val connectedTvName: String? = null,
    val connectedHost: String? = null,
    val discoveredTvs: List<DiscoveredSamsungTv> = emptyList(),
    val statusMessage: String = "Tap Scan or enter Samsung TV IP"
)

class SamsungTvRemoteManager(context: Context) {

    private val exceptionHandler = CoroutineExceptionHandler { _, t ->
        Log.e(TAG, "Samsung coroutine error", t)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val prefs = context.getSharedPreferences("samsung_tv_prefs", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(SamsungState())
    val state: StateFlow<SamsungState> = _state.asStateFlow()

    private val client: OkHttpClient by lazy { buildUnsafeTlsClient() }
    private var webSocket: WebSocket? = null

    companion object {
        private const val TAG = "SamsungTvRemote"
        private const val KEY_LAST_HOST = "samsung_last_host"
        private const val KEY_LAST_NAME = "samsung_last_name"
        private const val KEY_TOKEN_PREFIX = "samsung_token_"
    }

    fun autoReconnectIfSaved() {
        if (_state.value.isConnected) return
        val host = prefs.getString(KEY_LAST_HOST, null) ?: return
        val name = prefs.getString(KEY_LAST_NAME, host) ?: host
        connect(host, name)
    }

    fun startDiscovery() {
        scope.launch {
            _state.value = _state.value.copy(
                isScanning = true,
                discoveredTvs = emptyList(),
                statusMessage = "Scanning Wi-Fi for Samsung TVs..."
            )
            val foundHosts = mutableSetOf<String>()
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket()
                socket.soTimeout = 1500
                val msg = (
                    "M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "ST: urn:samsung.com:device:RemoteControlReceiver:1\r\n\r\n"
                    ).toByteArray()
                val packet = DatagramPacket(
                    msg,
                    msg.size,
                    InetAddress.getByName("239.255.255.250"),
                    1900
                )
                socket.send(packet)

                val buf = ByteArray(2048)
                val endAt = System.currentTimeMillis() + 3000
                while (System.currentTimeMillis() < endAt) {
                    try {
                        val resp = DatagramPacket(buf, buf.size)
                        socket.receive(resp)
                        val host = resp.address?.hostAddress ?: continue
                        if (foundHosts.add(host)) {
                            val tvName = fetchSamsungTvName(host) ?: "Samsung TV ($host)"
                            val current = _state.value.discoveredTvs
                            if (current.none { it.host == host }) {
                                _state.value = _state.value.copy(
                                    discoveredTvs = current + DiscoveredSamsungTv(tvName, host),
                                    statusMessage = "Found ${current.size + 1} Samsung TV(s)"
                                )
                            }
                        }
                    } catch (_: Exception) {
                        break
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "SSDP scan error: ${e.message}")
            } finally {
                try { socket?.close() } catch (_: Exception) {}
                _state.value = _state.value.copy(
                    isScanning = false,
                    statusMessage = if (_state.value.discoveredTvs.isEmpty()) {
                        "No Samsung TV found — enter IP manually"
                    } else {
                        _state.value.statusMessage
                    }
                )
            }
        }
    }

    private fun fetchSamsungTvName(host: String): String? {
        return try {
            val req = Request.Builder().url("http://$host:8001/api/v2/").build()
            client.newCall(req).execute().use { res ->
                val body = res.body?.string() ?: return null
                val json = JSONObject(body)
                json.optJSONObject("device")?.optString("name")?.takeIf { it.isNotBlank() }
                    ?: json.optString("name").takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun connect(host: String, name: String = host) {
        disconnect(clearSaved = false)
        _state.value = _state.value.copy(
            isConnected = false,
            statusMessage = "Connecting to Samsung TV ($host)..."
        )

        val encodedName = Base64.encodeToString(
            "Fendy TV Remote".toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )
        val savedToken = prefs.getString(KEY_TOKEN_PREFIX + host, null)
        val url = buildString {
            append("wss://$host:8002/api/v2/channels/samsung.remote.control?name=$encodedName")
            if (!savedToken.isNullOrBlank()) {
                append("&token=$savedToken")
            }
        }

        val request = Request.Builder().url(url).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                _state.value = _state.value.copy(
                    statusMessage = "Check TV screen to tap Allow..."
                )
            }

            override fun onMessage(ws: WebSocket, text: String) {
                try {
                    val json = JSONObject(text)
                    val event = json.optString("event")
                    if (event == "ms.channel.connect") {
                        val token = json.optJSONObject("data")?.optString("token")
                        val editor = prefs.edit()
                            .putString(KEY_LAST_HOST, host)
                            .putString(KEY_LAST_NAME, name)
                        if (!token.isNullOrBlank()) {
                            editor.putString(KEY_TOKEN_PREFIX + host, token)
                        }
                        editor.apply()

                        _state.value = _state.value.copy(
                            isConnected = true,
                            connectedTvName = name,
                            connectedHost = host,
                            statusMessage = "Connected: $name"
                        )
                    } else if (event == "ms.channel.unauthorized") {
                        _state.value = _state.value.copy(
                            isConnected = false,
                            statusMessage = "Denied on TV — reconnect and tap Allow"
                        )
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Message parse error", e)
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                _state.value = _state.value.copy(
                    isConnected = false,
                    statusMessage = "Samsung TV disconnected"
                )
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                _state.value = _state.value.copy(
                    isConnected = false,
                    statusMessage = "Samsung connect failed: ${t.message ?: "Check TV IP"}"
                )
            }
        })
    }

    fun sendKey(key: RemoteKey) {
        val ws = webSocket ?: return
        if (!_state.value.isConnected) return
        val payload = JSONObject().apply {
            put("method", "ms.remote.control")
            put("params", JSONObject().apply {
                put("Cmd", "Click")
                put("DataOfCmd", key.samsungKey)
                put("Option", "false")
                put("TypeOfRemote", "SendRemoteKey")
            })
        }
        ws.send(payload.toString())
    }

    fun sendText(text: String) {
        val ws = webSocket ?: return
        if (!_state.value.isConnected || text.isEmpty()) return
        val encoded = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("method", "ms.remote.control")
            put("params", JSONObject().apply {
                put("Cmd", encoded)
                put("DataOfCmd", "base64")
                put("TypeOfRemote", "SendInputString")
            })
        }
        ws.send(payload.toString())
    }

    fun disconnect(clearSaved: Boolean = false) {
        try { webSocket?.close(1000, "User disconnected") } catch (_: Exception) {}
        webSocket = null
        if (clearSaved) {
            prefs.edit().remove(KEY_LAST_HOST).remove(KEY_LAST_NAME).apply()
        }
        _state.value = _state.value.copy(
            isConnected = false,
            connectedTvName = null,
            connectedHost = null,
            statusMessage = "Tap Scan or enter Samsung TV IP"
        )
    }

    private fun buildUnsafeTlsClient(): OkHttpClient {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, trustAll, SecureRandom())
        }
        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustAll[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}
