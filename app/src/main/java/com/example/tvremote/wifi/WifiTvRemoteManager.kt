package com.example.tvremote.wifi

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.example.tvremote.RemoteKey
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Date
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class DiscoveredTv(
    val name: String,
    val host: String,
    val port: Int = 6466
)

data class WifiState(
    val isScanning: Boolean = false,
    val isConnected: Boolean = false,
    val isPairingRequired: Boolean = false,
    val connectedTvName: String? = null,
    val connectedHost: String? = null,
    val discoveredTvs: List<DiscoveredTv> = emptyList(),
    val statusMessage: String = "Tap Scan or enter TV IP"
)

class WifiTvRemoteManager(private val context: Context) {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Coroutine error caught safely", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val prefs = context.getSharedPreferences("tv_remote_prefs", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(WifiState())
    val state: StateFlow<WifiState> = _state.asStateFlow()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val pendingResolves = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val isResolving = AtomicBoolean(false)

    private var remoteSocket: SSLSocket? = null
    private var remoteJob: Job? = null
    private var outgoingChannel = Channel<ByteArray>(Channel.UNLIMITED)

    private var pairingSocket: SSLSocket? = null
    private var pairingHost: String? = null
    private var pairingName: String? = null

    private var userDisconnected = false
    private val certFile = File(context.filesDir, "atv_client.p12")

    companion object {
        private const val TAG = "WifiTvRemoteManager"
        private const val SERVICE_TYPE = "_androidtvremote2._tcp."
        private const val REMOTE_PORT = 6466
        private const val PAIRING_PORT = 6467
        private const val KEY_LAST_HOST = "last_host"
        private const val KEY_LAST_NAME = "last_name"
    }

    fun autoReconnectIfSaved() {
        if (_state.value.isConnected || _state.value.isPairingRequired) return
        val host = prefs.getString(KEY_LAST_HOST, null) ?: return
        val name = prefs.getString(KEY_LAST_NAME, host) ?: host
        connectToTv(host, name)
    }

    fun startDiscovery() {
        stopDiscovery()
        pendingResolves.clear()
        isResolving.set(false)
        _state.value = _state.value.copy(
            isScanning = true,
            discoveredTvs = emptyList(),
            statusMessage = "Scanning Wi-Fi for Android TVs..."
        )
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                pendingResolves.add(serviceInfo)
                drainResolveQueue()
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {
                _state.value = _state.value.copy(isScanning = false)
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _state.value = _state.value.copy(
                    isScanning = false,
                    statusMessage = "Scan failed (error $errorCode)"
                )
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                isScanning = false,
                statusMessage = "Discovery error: ${e.message}"
            )
        }
    }

    private fun drainResolveQueue() {
        if (!isResolving.compareAndSet(false, true)) return
        val next = pendingResolves.poll()
        if (next == null) {
            isResolving.set(false)
            return
        }
        try {
            nsdManager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) {
                    isResolving.set(false)
                    drainResolveQueue()
                }

                override fun onServiceResolved(si: NsdServiceInfo) {
                    val host = si.host?.hostAddress
                    if (host != null) {
                        val tv = DiscoveredTv(name = si.serviceName, host = host, port = si.port)
                        val current = _state.value.discoveredTvs
                        if (current.none { it.host == tv.host }) {
                            _state.value = _state.value.copy(
                                discoveredTvs = current + tv,
                                statusMessage = "Found ${current.size + 1} TV(s)"
                            )
                        }
                    }
                    isResolving.set(false)
                    drainResolveQueue()
                }
            })
        } catch (_: Exception) {
            isResolving.set(false)
            drainResolveQueue()
        }
    }

    fun stopDiscovery() {
        discoveryListener?.let {
            try {
                nsdManager.stopServiceDiscovery(it)
            } catch (_: Exception) {
            }
        }
        discoveryListener = null
        _state.value = _state.value.copy(isScanning = false)
    }

    fun connectToTv(host: String, name: String = host) {
        userDisconnected = false
        closeSocketsOnly()
        remoteJob?.cancel()
        outgoingChannel = Channel(Channel.UNLIMITED)

        remoteJob = scope.launch {
            var sessionEstablished = false
            _state.value = _state.value.copy(
                isConnected = false,
                statusMessage = "Connecting to $name..."
            )
            try {
                val ssl = openTlsSocket(host, REMOTE_PORT, readTimeoutMs = 10000)
                remoteSocket = ssl
                val input = ssl.inputStream
                val output = ssl.outputStream

                // Read initial RemoteConfigure from TV (if unpaired, TV closes TLS)
                val firstMsg = ProtoWire.readFramed(input)
                if (firstMsg == null) {
                    ssl.close()
                    startPairing(host, name)
                    return@launch
                }

                // Disable read timeout once active so idle periods don't drop the session
                ssl.soTimeout = 0

                val deviceInfo = ByteArrayOutputStream().apply {
                    ProtoWire.writeStringField(this, 1, android.os.Build.MODEL)
                    ProtoWire.writeStringField(this, 2, android.os.Build.MANUFACTURER)
                    ProtoWire.writeVarintField(this, 3, 1)
                    ProtoWire.writeStringField(this, 4, "1.0")
                    ProtoWire.writeStringField(this, 5, "com.example.tvremote")
                }.toByteArray()
                val configure = ByteArrayOutputStream().apply {
                    ProtoWire.writeVarintField(this, 1, 622)
                    ProtoWire.writeBytesField(this, 2, deviceInfo)
                }.toByteArray()
                val configEnvelope = ByteArrayOutputStream().apply {
                    ProtoWire.writeBytesField(this, 1, configure)
                }.toByteArray()
                ProtoWire.sendFramed(output, configEnvelope)

                val setActive = ByteArrayOutputStream().apply {
                    ProtoWire.writeVarintField(this, 1, 622)
                }.toByteArray()
                val activeEnvelope = ByteArrayOutputStream().apply {
                    ProtoWire.writeBytesField(this, 2, setActive)
                }.toByteArray()
                ProtoWire.sendFramed(output, activeEnvelope)

                sessionEstablished = true
                prefs.edit()
                    .putString(KEY_LAST_HOST, host)
                    .putString(KEY_LAST_NAME, name)
                    .apply()

                _state.value = _state.value.copy(
                    isConnected = true,
                    isPairingRequired = false,
                    connectedTvName = name,
                    connectedHost = host,
                    statusMessage = "Connected to $name"
                )

                val writerJob = launch {
                    try {
                        for (msg in outgoingChannel) {
                            if (ssl.isClosed) break
                            ProtoWire.sendFramed(output, msg)
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Writer closed: ${e.message}")
                    }
                }

                try {
                    while (!ssl.isClosed) {
                        val frame = ProtoWire.readFramed(input) ?: break
                        val fields = ProtoWire.parseFields(frame)
                        val pingReq = fields[8]?.firstOrNull()?.second as? ByteArray
                        if (pingReq != null) {
                            val pingFields = ProtoWire.parseFields(pingReq)
                            val val1 = (pingFields[1]?.firstOrNull()?.second as? Long) ?: 0L
                            val pong = ByteArrayOutputStream().apply {
                                ProtoWire.writeVarintField(this, 1, val1)
                            }.toByteArray()
                            val pongEnv = ByteArrayOutputStream().apply {
                                ProtoWire.writeBytesField(this, 9, pong)
                            }.toByteArray()
                            outgoingChannel.trySend(pongEnv)
                        }
                    }
                } finally {
                    writerJob.cancel()
                }

                // Cleanly dropped after being connected -> auto-reconnect without re-pairing
                if (!userDisconnected) {
                    _state.value = _state.value.copy(
                        isConnected = false,
                        statusMessage = "Reconnecting to $name..."
                    )
                    delay(1500)
                    connectToTv(host, name)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Remote session error (established=$sessionEstablished): ${e.message}")
                if (!sessionEstablished && !userDisconnected) {
                    // Only pair if initial handshake failed before session was established
                    startPairing(host, name)
                } else if (!userDisconnected) {
                    _state.value = _state.value.copy(
                        isConnected = false,
                        statusMessage = "Connection lost — tap to reconnect"
                    )
                }
            }
        }
    }

    private fun startPairing(host: String, name: String) {
        scope.launch {
            try {
                _state.value = _state.value.copy(
                    isConnected = false,
                    statusMessage = "Starting pairing with $name..."
                )
                val ssl = openTlsSocket(host, PAIRING_PORT, readTimeoutMs = 30000)
                pairingSocket = ssl
                pairingHost = host
                pairingName = name

                val input = ssl.inputStream
                val output = ssl.outputStream

                val pairingReq = ByteArrayOutputStream().apply {
                    ProtoWire.writeStringField(this, 1, "com.example.tvremote")
                    ProtoWire.writeStringField(this, 2, "TV Remote")
                }.toByteArray()
                val reqEnv = ByteArrayOutputStream().apply {
                    ProtoWire.writeVarintField(this, 1, 2)
                    ProtoWire.writeVarintField(this, 2, 200)
                    ProtoWire.writeBytesField(this, 10, pairingReq)
                }.toByteArray()
                ProtoWire.sendFramed(output, reqEnv)
                ProtoWire.readFramed(input)

                val encoding = ByteArrayOutputStream().apply {
                    ProtoWire.writeVarintField(this, 1, 3)
                    ProtoWire.writeVarintField(this, 2, 6)
                }.toByteArray()
                val option = ByteArrayOutputStream().apply {
                    ProtoWire.writeBytesField(this, 1, encoding)
                    ProtoWire.writeVarintField(this, 3, 1)
                }.toByteArray()
                val optEnv = ByteArrayOutputStream().apply {
                    ProtoWire.writeVarintField(this, 1, 2)
                    ProtoWire.writeVarintField(this, 2, 200)
                    ProtoWire.writeBytesField(this, 20, option)
                }.toByteArray()
                ProtoWire.sendFramed(output, optEnv)
                ProtoWire.readFramed(input)

                val config = ByteArrayOutputStream().apply {
                    ProtoWire.writeBytesField(this, 1, encoding)
                    ProtoWire.writeVarintField(this, 2, 1)
                }.toByteArray()
                val cfgEnv = ByteArrayOutputStream().apply {
                    ProtoWire.writeVarintField(this, 1, 2)
                    ProtoWire.writeVarintField(this, 2, 200)
                    ProtoWire.writeBytesField(this, 30, config)
                }.toByteArray()
                ProtoWire.sendFramed(output, cfgEnv)
                ProtoWire.readFramed(input)

                _state.value = _state.value.copy(
                    isPairingRequired = true,
                    statusMessage = "Enter the 6-character code shown on $name"
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isPairingRequired = false,
                    statusMessage = "Pairing failed: ${e.message}"
                )
            }
        }
    }

    fun submitPairingCode(code: String) {
        val ssl = pairingSocket ?: return
        val host = pairingHost ?: return
        val name = pairingName ?: host
        scope.launch {
            try {
                val clean = code.trim().uppercase()
                require(clean.length == 6) { "Code must be 6 hex characters" }
                val codeBytes = clean.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

                val (clientCert, _) = getOrCreateIdentity()
                val serverCert = ssl.session.peerCertificates.first() as X509Certificate

                val clientPub = clientCert.publicKey as RSAPublicKey
                val serverPub = serverCert.publicKey as RSAPublicKey

                val digest = MessageDigest.getInstance("SHA-256")
                digest.update(stripLeadingZero(clientPub.modulus.toByteArray()))
                digest.update(stripLeadingZero(clientPub.publicExponent.toByteArray()))
                digest.update(stripLeadingZero(serverPub.modulus.toByteArray()))
                digest.update(stripLeadingZero(serverPub.publicExponent.toByteArray()))
                digest.update(codeBytes.copyOfRange(1, 3))
                val secret = digest.digest()

                val secretMsg = ByteArrayOutputStream().apply {
                    ProtoWire.writeBytesField(this, 1, secret)
                }.toByteArray()
                val secretEnv = ByteArrayOutputStream().apply {
                    ProtoWire.writeVarintField(this, 1, 2)
                    ProtoWire.writeVarintField(this, 2, 200)
                    ProtoWire.writeBytesField(this, 40, secretMsg)
                }.toByteArray()
                ProtoWire.sendFramed(ssl.outputStream, secretEnv)
                val ack = ProtoWire.readFramed(ssl.inputStream)
                ssl.close()
                pairingSocket = null

                if (ack != null) {
                    _state.value = _state.value.copy(
                        isPairingRequired = false,
                        statusMessage = "Paired! Connecting..."
                    )
                    connectToTv(host, name)
                } else {
                    _state.value = _state.value.copy(
                        isPairingRequired = false,
                        statusMessage = "Invalid pairing code"
                    )
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isPairingRequired = false,
                    statusMessage = "Pairing error: ${e.message}"
                )
            }
        }
    }

    fun sendKey(key: RemoteKey) {
        if (!_state.value.isConnected) return
        val keyInject = ByteArrayOutputStream().apply {
            ProtoWire.writeVarintField(this, 1, key.androidKeyCode.toLong())
            ProtoWire.writeVarintField(this, 2, 3)
        }.toByteArray()
        val env = ByteArrayOutputStream().apply {
            ProtoWire.writeBytesField(this, 10, keyInject)
        }.toByteArray()
        outgoingChannel.trySend(env)
    }

    fun sendText(text: String) {
        if (!_state.value.isConnected || text.isEmpty()) return
        val editInfo = ByteArrayOutputStream().apply {
            ProtoWire.writeVarintField(this, 1, 2)
            ProtoWire.writeVarintField(this, 2, 0)
            ProtoWire.writeVarintField(this, 3, text.length.toLong())
            ProtoWire.writeStringField(this, 4, text)
        }.toByteArray()
        val batchEdit = ByteArrayOutputStream().apply {
            ProtoWire.writeVarintField(this, 1, 0)
            ProtoWire.writeVarintField(this, 2, 0)
            ProtoWire.writeBytesField(this, 3, editInfo)
        }.toByteArray()
        val env = ByteArrayOutputStream().apply {
            ProtoWire.writeBytesField(this, 22, batchEdit)
        }.toByteArray()
        outgoingChannel.trySend(env)
    }

    fun disconnect() {
        userDisconnected = true
        remoteJob?.cancel()
        closeSocketsOnly()
        _state.value = _state.value.copy(
            isConnected = false,
            isPairingRequired = false,
            connectedTvName = null,
            connectedHost = null,
            statusMessage = "Tap Scan or enter TV IP"
        )
    }

    private fun closeSocketsOnly() {
        try { remoteSocket?.close() } catch (_: Exception) {}
        try { pairingSocket?.close() } catch (_: Exception) {}
        remoteSocket = null
        pairingSocket = null
    }

    private fun openTlsSocket(host: String, port: Int, readTimeoutMs: Int): SSLSocket {
        val (cert, key) = getOrCreateIdentity()
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("atv", key, charArrayOf(), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, charArrayOf())
        }
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        val sslCtx = SSLContext.getInstance("TLSv1.2").apply {
            init(kmf.keyManagers, trustAll, SecureRandom())
        }
        val raw = Socket()
        raw.connect(InetSocketAddress(host, port), 5000)
        val ssl = sslCtx.socketFactory.createSocket(raw, host, port, true) as SSLSocket
        ssl.soTimeout = readTimeoutMs
        ssl.startHandshake()
        return ssl
    }

    private fun getOrCreateIdentity(): Pair<X509Certificate, PrivateKey> {
        val password = "atv".toCharArray()
        if (certFile.exists()) {
            try {
                val ks = KeyStore.getInstance("PKCS12")
                certFile.inputStream().use { ks.load(it, password) }
                val cert = ks.getCertificate("atv") as? X509Certificate
                val key = ks.getKey("atv", password) as? PrivateKey
                if (cert != null && key != null) return cert to key
            } catch (e: Exception) {
                Log.w(TAG, "Corrupt cert file, regenerating", e)
                certFile.delete()
            }
        }
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val kp: KeyPair = kpg.generateKeyPair()
        val now = System.currentTimeMillis()
        val issuer = X500Name("CN=TVRemote")
        val builder = JcaX509v3CertificateBuilder(
            issuer,
            BigInteger.valueOf(now),
            Date(now - 86400_000L),
            Date(now + 10L * 365 * 86400_000L),
            issuer,
            kp.public
        )
        val bcProvider = BouncyCastleProvider()
        val signer = JcaContentSignerBuilder("SHA256withRSA")
            .setProvider(bcProvider)
            .build(kp.private)
        val holder = builder.build(signer)
        val cert = JcaX509CertificateConverter()
            .setProvider(bcProvider)
            .getCertificate(holder)

        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("atv", kp.private, password, arrayOf(cert))
        }
        certFile.outputStream().use { ks.store(it, password) }
        return cert to kp.private
    }

    private fun stripLeadingZero(bytes: ByteArray): ByteArray {
        return if (bytes.size > 1 && bytes[0] == 0.toByte()) {
            bytes.copyOfRange(1, bytes.size)
        } else {
            bytes
        }
    }
}
