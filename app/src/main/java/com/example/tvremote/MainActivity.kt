package com.example.tvremote

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SettingsInputHdmi
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.tvremote.bluetooth.BluetoothHidManager
import com.example.tvremote.samsung.SamsungTvRemoteManager
import com.example.tvremote.wifi.WifiTvRemoteManager

enum class ConnectionMode { ANDROID_WIFI, SAMSUNG_WIFI, BLUETOOTH }

class MainActivity : ComponentActivity() {
    private lateinit var btManager: BluetoothHidManager
    private lateinit var wifiManager: WifiTvRemoteManager
    private lateinit var samsungManager: SamsungTvRemoteManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        btManager = BluetoothHidManager(this)
        wifiManager = WifiTvRemoteManager(this)
        samsungManager = SamsungTvRemoteManager(this)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF0F1115),
                    surface = Color(0xFF1A1E26),
                    primary = Color(0xFF3B82F6)
                )
            ) {
                TvRemoteScreen(
                    btManager = btManager,
                    wifiManager = wifiManager,
                    samsungManager = samsungManager
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        wifiManager.autoReconnectIfSaved()
        samsungManager.autoReconnectIfSaved()
    }

    override fun onDestroy() {
        super.onDestroy()
        btManager.stop()
        wifiManager.disconnect()
        wifiManager.stopDiscovery()
        samsungManager.disconnect()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TvRemoteScreen(
    btManager: BluetoothHidManager,
    wifiManager: WifiTvRemoteManager,
    samsungManager: SamsungTvRemoteManager
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    var mode by remember { mutableStateOf(ConnectionMode.ANDROID_WIFI) }
    var showConnectSheet by remember { mutableStateOf(false) }
    var showKeyboardDialog by remember { mutableStateOf(false) }
    var manualIp by remember { mutableStateOf("") }
    var pairingCode by remember { mutableStateOf("") }
    var textToSend by remember { mutableStateOf("") }

    val btState by btManager.state.collectAsState()
    val wifiState by wifiManager.state.collectAsState()
    val samsungState by samsungManager.state.collectAsState()

    val btPerms = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )
        } else {
            arrayOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN
            )
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.all { it }) {
            btManager.start()
        }
    }

    LaunchedEffect(Unit) {
        wifiManager.autoReconnectIfSaved()
        samsungManager.autoReconnectIfSaved()
    }

    val sendKey: (RemoteKey) -> Unit = { key ->
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        when (mode) {
            ConnectionMode.ANDROID_WIFI -> wifiManager.sendKey(key)
            ConnectionMode.SAMSUNG_WIFI -> samsungManager.sendKey(key)
            ConnectionMode.BLUETOOTH -> btManager.sendKey(key)
        }
    }

    val isConnected = when (mode) {
        ConnectionMode.ANDROID_WIFI -> wifiState.isConnected
        ConnectionMode.SAMSUNG_WIFI -> samsungState.isConnected
        ConnectionMode.BLUETOOTH -> btState.isConnected
    }
    val statusText = when (mode) {
        ConnectionMode.ANDROID_WIFI -> wifiState.statusMessage
        ConnectionMode.SAMSUNG_WIFI -> samsungState.statusMessage
        ConnectionMode.BLUETOOTH -> btState.statusMessage
    }

    Scaffold(
        containerColor = Color(0xFF0F1115)
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Fendy TV Remote",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))

                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = mode == ConnectionMode.ANDROID_WIFI,
                        onClick = { mode = ConnectionMode.ANDROID_WIFI },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                        icon = { Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    ) {
                        Text("Android", maxLines = 1, fontSize = 12.sp)
                    }
                    SegmentedButton(
                        selected = mode == ConnectionMode.SAMSUNG_WIFI,
                        onClick = { mode = ConnectionMode.SAMSUNG_WIFI },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                        icon = { Icon(Icons.Default.Tv, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    ) {
                        Text("Samsung", maxLines = 1, fontSize = 12.sp)
                    }
                    SegmentedButton(
                        selected = mode == ConnectionMode.BLUETOOTH,
                        onClick = {
                            mode = ConnectionMode.BLUETOOTH
                            val hasPerms = btPerms.all {
                                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                            }
                            if (hasPerms) btManager.start() else permLauncher.launch(btPerms)
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                        icon = { Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    ) {
                        Text("BT", maxLines = 1, fontSize = 12.sp)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF1A1E26),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            when (mode) {
                                ConnectionMode.ANDROID_WIFI -> wifiManager.startDiscovery()
                                ConnectionMode.SAMSUNG_WIFI -> samsungManager.startDiscovery()
                                ConnectionMode.BLUETOOTH -> {
                                    val hasPerms = btPerms.all {
                                        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                                    }
                                    if (hasPerms) btManager.start() else permLauncher.launch(btPerms)
                                }
                            }
                            showConnectSheet = true
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(if (isConnected) Color(0xFF22C55E) else Color(0xFFF59E0B))
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = statusText,
                                color = Color.White,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = if (isConnected) "Devices" else "Connect",
                            color = Color(0xFF60A5FA),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                RoundRemoteButton(
                    icon = Icons.Default.PowerSettingsNew,
                    label = "Power",
                    tint = Color(0xFFEF4444),
                    onClick = { sendKey(RemoteKey.POWER) }
                )
                RoundRemoteButton(
                    icon = Icons.Default.SettingsInputHdmi,
                    label = "Input",
                    onClick = { sendKey(RemoteKey.INPUT) }
                )
                RoundRemoteButton(
                    icon = Icons.AutoMirrored.Filled.VolumeOff,
                    label = "Mute",
                    onClick = { sendKey(RemoteKey.MUTE) }
                )
            }

            Box(
                modifier = Modifier
                    .size(216.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1A1E26)),
                contentAlignment = Alignment.Center
            ) {
                IconButton(
                    onClick = { sendKey(RemoteKey.DPAD_UP) },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp)
                        .size(56.dp)
                ) {
                    Icon(Icons.Default.KeyboardArrowUp, "Up", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                IconButton(
                    onClick = { sendKey(RemoteKey.DPAD_DOWN) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp)
                        .size(56.dp)
                ) {
                    Icon(Icons.Default.KeyboardArrowDown, "Down", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                IconButton(
                    onClick = { sendKey(RemoteKey.DPAD_LEFT) },
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 10.dp)
                        .size(56.dp)
                ) {
                    Icon(Icons.Default.KeyboardArrowLeft, "Left", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                IconButton(
                    onClick = { sendKey(RemoteKey.DPAD_RIGHT) },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 10.dp)
                        .size(56.dp)
                ) {
                    Icon(Icons.Default.KeyboardArrowRight, "Right", tint = Color.White, modifier = Modifier.size(34.dp))
                }

                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2B3240))
                        .clickable { sendKey(RemoteKey.DPAD_CENTER) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("OK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                RoundRemoteButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { sendKey(RemoteKey.BACK) }
                RoundRemoteButton(Icons.Default.Home, "Home") { sendKey(RemoteKey.HOME) }
                RoundRemoteButton(Icons.Default.Menu, "Menu") { sendKey(RemoteKey.MENU) }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RockerControl(
                    title = "VOL",
                    onUp = { sendKey(RemoteKey.VOLUME_UP) },
                    onDown = { sendKey(RemoteKey.VOLUME_DOWN) }
                )

                RoundRemoteButton(
                    icon = Icons.Default.Keyboard,
                    label = "Type",
                    onClick = { showKeyboardDialog = true }
                )

                RockerControl(
                    title = "CH",
                    onUp = { sendKey(RemoteKey.CHANNEL_UP) },
                    onDown = { sendKey(RemoteKey.CHANNEL_DOWN) }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF1A1E26))
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                IconButton(onClick = { sendKey(RemoteKey.MEDIA_REWIND) }) {
                    Icon(Icons.Default.FastRewind, "Rewind", tint = Color.White)
                }
                IconButton(onClick = { sendKey(RemoteKey.MEDIA_PLAY_PAUSE) }) {
                    Icon(Icons.Default.PlayArrow, "Play/Pause", tint = Color.White)
                }
                IconButton(onClick = { sendKey(RemoteKey.MEDIA_FAST_FORWARD) }) {
                    Icon(Icons.Default.FastForward, "Fast Forward", tint = Color.White)
                }
            }
        }
    }

    if (showConnectSheet) {
        AlertDialog(
            onDismissRequest = { showConnectSheet = false },
            title = {
                Text(
                    when (mode) {
                        ConnectionMode.ANDROID_WIFI -> "Connect Android TV (Wi-Fi)"
                        ConnectionMode.SAMSUNG_WIFI -> "Connect Samsung TV (Wi-Fi)"
                        ConnectionMode.BLUETOOTH -> "Connect via Bluetooth"
                    }
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (mode == ConnectionMode.ANDROID_WIFI || mode == ConnectionMode.SAMSUNG_WIFI) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = manualIp,
                                onValueChange = { manualIp = it },
                                label = { Text("TV IP Address") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(onClick = {
                                if (manualIp.isNotBlank()) {
                                    val ip = manualIp.trim()
                                    if (mode == ConnectionMode.ANDROID_WIFI) {
                                        wifiManager.connectToTv(ip)
                                    } else {
                                        samsungManager.connect(ip)
                                    }
                                    showConnectSheet = false
                                }
                            }) {
                                Text("Go")
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Discovered TVs", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Spacer(modifier = Modifier.height(6.dp))
                        LazyColumn(modifier = Modifier.height(160.dp)) {
                            if (mode == ConnectionMode.ANDROID_WIFI) {
                                items(wifiState.discoveredTvs) { tv ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                            .clickable {
                                                wifiManager.connectToTv(tv.host, tv.name)
                                                showConnectSheet = false
                                            },
                                        colors = CardDefaults.cardColors(containerColor = Color(0xFF252A34))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Default.Tv, contentDescription = null)
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column {
                                                Text(tv.name, fontWeight = FontWeight.Medium)
                                                Text(tv.host, fontSize = 12.sp, color = Color.Gray)
                                            }
                                        }
                                    }
                                }
                            } else {
                                items(samsungState.discoveredTvs) { tv ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                            .clickable {
                                                samsungManager.connect(tv.host, tv.name)
                                                showConnectSheet = false
                                            },
                                        colors = CardDefaults.cardColors(containerColor = Color(0xFF252A34))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Default.Tv, contentDescription = null)
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column {
                                                Text(tv.name, fontWeight = FontWeight.Medium)
                                                Text(tv.host, fontSize = 12.sp, color = Color.Gray)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Button(
                            onClick = {
                                val hasAdv = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.BLUETOOTH_ADVERTISE
                                    ) == PackageManager.PERMISSION_GRANTED
                                } else true

                                if (hasAdv) {
                                    try {
                                        val discoverable = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                                            putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
                                        }
                                        context.startActivity(discoverable)
                                    } catch (_: Exception) {}
                                } else {
                                    permLauncher.launch(btPerms)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Make Phone Discoverable (Pair on TV)")
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Paired Devices", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Spacer(modifier = Modifier.height(6.dp))
                        LazyColumn(modifier = Modifier.height(170.dp)) {
                            items(btState.bondedDevices) { dev ->
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                        .clickable {
                                            btManager.connect(dev)
                                            showConnectSheet = false
                                        },
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFF252A34))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.Bluetooth, contentDescription = null)
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(dev.name ?: "Unknown Device", fontWeight = FontWeight.Medium)
                                            Text(dev.address, fontSize = 12.sp, color = Color.Gray)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showConnectSheet = false }) { Text("Close") }
            }
        )
    }

    if (wifiState.isPairingRequired) {
        AlertDialog(
            onDismissRequest = { wifiManager.disconnect() },
            title = { Text("Enter TV Pairing Code") },
            text = {
                Column {
                    Text("Type the 6-character code displayed on your TV screen:")
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pairingCode,
                        onValueChange = { if (it.length <= 6) pairingCode = it.uppercase() },
                        label = { Text("6-char hex code") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    wifiManager.submitPairingCode(pairingCode)
                    pairingCode = ""
                }) {
                    Text("Pair")
                }
            },
            dismissButton = {
                TextButton(onClick = { wifiManager.disconnect() }) { Text("Cancel") }
            }
        )
    }

    if (showKeyboardDialog) {
        AlertDialog(
            onDismissRequest = { showKeyboardDialog = false },
            title = { Text("Send Text to TV") },
            text = {
                OutlinedTextField(
                    value = textToSend,
                    onValueChange = { textToSend = it },
                    label = { Text("Type text...") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    when (mode) {
                        ConnectionMode.ANDROID_WIFI -> wifiManager.sendText(textToSend)
                        ConnectionMode.SAMSUNG_WIFI -> samsungManager.sendText(textToSend)
                        ConnectionMode.BLUETOOTH -> btManager.sendText(textToSend)
                    }
                    textToSend = ""
                    showKeyboardDialog = false
                }) {
                    Text("Send")
                }
            },
            dismissButton = {
                TextButton(onClick = { showKeyboardDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun RoundRemoteButton(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Color(0xFF1A1E26))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = tint)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, color = Color(0xFF9CA3AF))
    }
}

@Composable
fun RockerControl(
    title: String,
    onUp: () -> Unit,
    onDown: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(64.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFF1A1E26))
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IconButton(onClick = onUp) {
            Icon(Icons.Default.Add, contentDescription = "$title Up", tint = Color.White)
        }
        Text(title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF9CA3AF))
        IconButton(onClick = onDown) {
            Icon(Icons.Default.Remove, contentDescription = "$title Down", tint = Color.White)
        }
    }
}
