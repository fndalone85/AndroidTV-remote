package com.example.tvremote.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Log
import com.example.tvremote.RemoteKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

data class BtState(
    val isRegistered: Boolean = false,
    val isConnected: Boolean = false,
    val connectedDeviceName: String? = null,
    val bondedDevices: List<BluetoothDevice> = emptyList(),
    val statusMessage: String = "Bluetooth idle"
)

@SuppressLint("MissingPermission")
class BluetoothHidManager(private val context: Context) {

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter
    private val executor = Executors.newSingleThreadExecutor()

    private var hidDevice: BluetoothHidDevice? = null
    private var connectedHost: BluetoothDevice? = null
    private var pendingDevice: BluetoothDevice? = null

    private val _state = MutableStateFlow(BtState())
    val state: StateFlow<BtState> = _state.asStateFlow()

    companion object {
        private const val TAG = "BluetoothHidManager"
        private const val REPORT_ID_KEYBOARD: Int = 1
        private const val REPORT_ID_CONSUMER: Int = 2

        private val HID_DESCRIPTOR = byteArrayOf(
            // Keyboard (Report ID 1)
            0x05, 0x01,
            0x09, 0x06,
            0xA1.toByte(), 0x01,
            0x85.toByte(), REPORT_ID_KEYBOARD.toByte(),
            0x05, 0x07,
            0x19, 0xE0.toByte(),
            0x29, 0xE7.toByte(),
            0x15, 0x00,
            0x25, 0x01,
            0x75, 0x01,
            0x95.toByte(), 0x08,
            0x81.toByte(), 0x02,
            0x95.toByte(), 0x01,
            0x75, 0x08,
            0x81.toByte(), 0x01,
            0x95.toByte(), 0x06,
            0x75, 0x08,
            0x15, 0x00,
            0x25, 0x65,
            0x05, 0x07,
            0x19, 0x00,
            0x29, 0x65,
            0x81.toByte(), 0x00,
            0xC0.toByte(),

            // Consumer Control (Report ID 2)
            0x05, 0x0C,
            0x09, 0x01,
            0xA1.toByte(), 0x01,
            0x85.toByte(), REPORT_ID_CONSUMER.toByte(),
            0x15, 0x00,
            0x26, 0xFF.toByte(), 0x03,
            0x19, 0x00,
            0x2A, 0xFF.toByte(), 0x03,
            0x75, 0x10,
            0x95.toByte(), 0x01,
            0x81.toByte(), 0x00,
            0xC0.toByte()
        )
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            _state.value = _state.value.copy(
                isRegistered = registered,
                statusMessage = if (registered) "HID ready — select your TV" else "HID unregistered"
            )
            refreshBondedDevices()
            if (registered) {
                pendingDevice?.let { dev ->
                    pendingDevice = null
                    connect(dev)
                }
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connectedHost = device
                    _state.value = _state.value.copy(
                        isConnected = true,
                        connectedDeviceName = device?.name ?: device?.address ?: "Android TV",
                        statusMessage = "Connected: ${device?.name ?: "Android TV"}"
                    )
                }
                BluetoothProfile.STATE_CONNECTING -> {
                    _state.value = _state.value.copy(
                        statusMessage = "Connecting to ${device?.name ?: "TV"}..."
                    )
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    connectedHost = null
                    _state.value = _state.value.copy(
                        isConnected = false,
                        connectedDeviceName = null,
                        statusMessage = "Bluetooth disconnected"
                    )
                }
            }
        }
    }

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            try {
                val hid = proxy as BluetoothHidDevice
                hidDevice = hid
                val sdp = BluetoothHidDeviceAppSdpSettings(
                    "TV Remote",
                    "Android TV Bluetooth HID Remote",
                    "Android",
                    BluetoothHidDevice.SUBCLASS1_COMBO,
                    HID_DESCRIPTOR
                )
                val qosOut = BluetoothHidDeviceAppQosSettings(
                    BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
                    800, 9, 0, 11250,
                    BluetoothHidDeviceAppQosSettings.MAX
                )
                hid.registerApp(sdp, null, qosOut, executor, hidCallback)
            } catch (e: Exception) {
                Log.e(TAG, "HID registerApp failed", e)
                _state.value = _state.value.copy(statusMessage = "Bluetooth HID not supported on this phone")
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = null
                connectedHost = null
                _state.value = _state.value.copy(
                    isRegistered = false,
                    isConnected = false,
                    connectedDeviceName = null,
                    statusMessage = "HID service disconnected"
                )
            }
        }
    }

    fun start() {
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            _state.value = _state.value.copy(statusMessage = "Turn on Bluetooth first")
            return
        }
        refreshBondedDevices()
        if (hidDevice != null && _state.value.isRegistered) return
        try {
            btAdapter.getProfileProxy(context, profileListener, BluetoothProfile.HID_DEVICE)
        } catch (e: Exception) {
            Log.e(TAG, "getProfileProxy failed", e)
            _state.value = _state.value.copy(statusMessage = "Bluetooth error: ${e.message}")
        }
    }

    fun stop() {
        try {
            hidDevice?.let { hid ->
                try { hid.unregisterApp() } catch (_: Exception) {}
                try { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid) } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping HID proxy", e)
        }
        hidDevice = null
        connectedHost = null
    }

    fun refreshBondedDevices() {
        try {
            val bonded = adapter?.bondedDevices?.toList().orEmpty()
            _state.value = _state.value.copy(bondedDevices = bonded)
        } catch (e: Exception) {
            Log.w(TAG, "refreshBondedDevices failed", e)
        }
    }

    fun connect(device: BluetoothDevice) {
        val hid = hidDevice
        if (hid == null || !_state.value.isRegistered) {
            pendingDevice = device
            start()
            return
        }
        try {
            _state.value = _state.value.copy(statusMessage = "Connecting to ${device.name ?: device.address}...")
            hid.connect(device)
        } catch (e: Exception) {
            _state.value = _state.value.copy(statusMessage = "Connect failed: ${e.message}")
        }
    }

    fun disconnect() {
        val host = connectedHost ?: return
        try {
            hidDevice?.disconnect(host)
        } catch (_: Exception) {}
    }

    fun sendKey(key: RemoteKey) {
        val hid = hidDevice ?: return
        val host = connectedHost ?: return
        try {
            if (key.hidKeyboardUsage.toInt() != 0) {
                hid.sendReport(host, REPORT_ID_KEYBOARD, byteArrayOf(0, 0, key.hidKeyboardUsage, 0, 0, 0, 0, 0))
                hid.sendReport(host, REPORT_ID_KEYBOARD, ByteArray(8))
            } else if (key.hidConsumerUsage != 0) {
                val low = (key.hidConsumerUsage and 0xFF).toByte()
                val high = ((key.hidConsumerUsage shr 8) and 0xFF).toByte()
                hid.sendReport(host, REPORT_ID_CONSUMER, byteArrayOf(low, high))
                hid.sendReport(host, REPORT_ID_CONSUMER, byteArrayOf(0, 0))
            }
        } catch (e: Exception) {
            Log.w(TAG, "sendKey failed", e)
        }
    }

    fun sendText(text: String) {
        val hid = hidDevice ?: return
        val host = connectedHost ?: return
        try {
            for (ch in text) {
                val (mod, usage) = charToHid(ch) ?: continue
                hid.sendReport(host, REPORT_ID_KEYBOARD, byteArrayOf(mod, 0, usage, 0, 0, 0, 0, 0))
                hid.sendReport(host, REPORT_ID_KEYBOARD, ByteArray(8))
            }
        } catch (e: Exception) {
            Log.w(TAG, "sendText failed", e)
        }
    }

    private fun charToHid(ch: Char): Pair<Byte, Byte>? {
        val shift: Byte = 0x02
        return when (ch) {
            in 'a'..'z' -> 0.toByte() to (0x04 + (ch - 'a')).toByte()
            in 'A'..'Z' -> shift to (0x04 + (ch - 'A')).toByte()
            in '1'..'9' -> 0.toByte() to (0x1E + (ch - '1')).toByte()
            '0' -> 0.toByte() to 0x27.toByte()
            ' ' -> 0.toByte() to 0x2C.toByte()
            '\n' -> 0.toByte() to 0x28.toByte()
            '-' -> 0.toByte() to 0x2D.toByte()
            '.' -> 0.toByte() to 0x37.toByte()
            '/' -> 0.toByte() to 0x38.toByte()
            else -> null
        }
    }
}
