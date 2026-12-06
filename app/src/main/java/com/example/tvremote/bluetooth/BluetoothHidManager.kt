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
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager.adapter
    private val executor = Executors.newSingleThreadExecutor()

    private var hidDevice: BluetoothHidDevice? = null
    private var connectedHost: BluetoothDevice? = null

    private val _state = MutableStateFlow(BtState())
    val state: StateFlow<BtState> = _state.asStateFlow()

    companion object {
        private const val TAG = "BluetoothHidManager"
        private const val REPORT_ID_KEYBOARD: Int = 1
        private const val REPORT_ID_CONSUMER: Int = 2

        // Combined Keyboard + Consumer Control HID Descriptor
        private val HID_DESCRIPTOR = byteArrayOf(
            // Keyboard (Report ID 1)
            0x05, 0x01,       // Usage Page (Generic Desktop)
            0x09, 0x06,       // Usage (Keyboard)
            0xA1.toByte(), 0x01, // Collection (Application)
            0x85.toByte(), REPORT_ID_KEYBOARD.toByte(),
            0x05, 0x07,       // Usage Page (Key Codes)
            0x19, 0xE0.toByte(), // Usage Min (224)
            0x29, 0xE7.toByte(), // Usage Max (231)
            0x15, 0x00,       // Logical Min (0)
            0x25, 0x01,       // Logical Max (1)
            0x75, 0x01,       // Report Size (1)
            0x95.toByte(), 0x08, // Report Count (8)
            0x81.toByte(), 0x02, // Input (Data, Variable, Absolute)
            0x95.toByte(), 0x01, // Report Count (1)
            0x75, 0x08,       // Report Size (8)
            0x81.toByte(), 0x01, // Input (Constant)
            0x95.toByte(), 0x06, // Report Count (6)
            0x75, 0x08,       // Report Size (8)
            0x15, 0x00,       // Logical Min (0)
            0x25, 0x65,       // Logical Max (101)
            0x05, 0x07,       // Usage Page (Key Codes)
            0x19, 0x00,       // Usage Min (0)
            0x29, 0x65,       // Usage Max (101)
            0x81.toByte(), 0x00, // Input (Data, Array)
            0xC0.toByte(),    // End Collection

            // Consumer Control (Report ID 2)
            0x05, 0x0C,       // Usage Page (Consumer)
            0x09, 0x01,       // Usage (Consumer Control)
            0xA1.toByte(), 0x01, // Collection (Application)
            0x85.toByte(), REPORT_ID_CONSUMER.toByte(),
            0x15, 0x00,       // Logical Min (0)
            0x26, 0xFF.toByte(), 0x03, // Logical Max (1023)
            0x19, 0x00,       // Usage Min (0)
            0x2A, 0xFF.toByte(), 0x03, // Usage Max (1023)
            0x75, 0x10,       // Report Size (16)
            0x95.toByte(), 0x01, // Report Count (1)
            0x81.toByte(), 0x00, // Input (Data, Array)
            0xC0.toByte()     // End Collection
        )
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            _state.value = _state.value.copy(
                isRegistered = registered,
                statusMessage = if (registered) "HID registered — ready to connect" else "HID unregistered"
            )
            refreshBondedDevices()
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connectedHost = device
                    _state.value = _state.value.copy(
                        isConnected = true,
                        connectedDeviceName = device?.name ?: device?.address ?: "Android TV",
                        statusMessage = "Connected via Bluetooth"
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
                        statusMessage = "Disconnected"
                    )
                }
            }
        }
    }

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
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
        btAdapter.getProfileProxy(context, profileListener, BluetoothProfile.HID_DEVICE)
    }

    fun stop() {
        try {
            hidDevice?.unregisterApp()
            adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hidDevice)
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping HID proxy", e)
        }
        hidDevice = null
        connectedHost = null
    }

    fun refreshBondedDevices() {
        val bonded = adapter?.bondedDevices?.toList().orEmpty()
        _state.value = _state.value.copy(bondedDevices = bonded)
    }

    fun connect(device: BluetoothDevice) {
        val hid = hidDevice ?: return
        _state.value = _state.value.copy(statusMessage = "Connecting to ${device.name ?: device.address}...")
        hid.connect(device)
    }

    fun disconnect() {
        val host = connectedHost ?: return
        hidDevice?.disconnect(host)
    }

    fun sendKey(key: RemoteKey) {
        val hid = hidDevice ?: return
        val host = connectedHost ?: return

        if (key.hidKeyboardUsage.toInt() != 0) {
            val press = byteArrayOf(0, 0, key.hidKeyboardUsage, 0, 0, 0, 0, 0)
            val release = ByteArray(8)
            hid.sendReport(host, REPORT_ID_KEYBOARD, press)
            hid.sendReport(host, REPORT_ID_KEYBOARD, release)
        } else if (key.hidConsumerUsage != 0) {
            val low = (key.hidConsumerUsage and 0xFF).toByte()
            val high = ((key.hidConsumerUsage shr 8) and 0xFF).toByte()
            hid.sendReport(host, REPORT_ID_CONSUMER, byteArrayOf(low, high))
            hid.sendReport(host, REPORT_ID_CONSUMER, byteArrayOf(0, 0))
        }
    }

    fun sendText(text: String) {
        val hid = hidDevice ?: return
        val host = connectedHost ?: return
        for (ch in text) {
            val (mod, usage) = charToHid(ch) ?: continue
            hid.sendReport(host, REPORT_ID_KEYBOARD, byteArrayOf(mod, 0, usage, 0, 0, 0, 0, 0))
            hid.sendReport(host, REPORT_ID_KEYBOARD, ByteArray(8))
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
