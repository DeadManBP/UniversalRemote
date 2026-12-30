package com.deadmanbp.universalremote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Html
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class FoundDevice(val name: String, val type: String, val host: String, val port: Int)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppUpdater.cleanupOldApks(this)
        AppUpdater.checkForUpdates(this, silentOnStartup = true)
        setContent {
            UniversalRemoteApp(this)
            AppUpdateDialog(this)
        }
    }

    override fun onResume() {
        super.onResume()
        AppUpdater.onHostResume(this)
    }
}

@Composable
fun UniversalRemoteApp(context: Context) {
    val prefs = remember { context.getSharedPreferences("tv_tokens", Context.MODE_PRIVATE) }
    val remotePrefs = remember { context.getSharedPreferences("remote_prefs", Context.MODE_PRIVATE) }

    val initialDevice = remember {
        val autoOpen = remotePrefs.getBoolean("auto_open", false)
        val host = remotePrefs.getString("last_host", null)
        val name = remotePrefs.getString("last_name", null)
        val type = remotePrefs.getString("last_type", null)
        val port = remotePrefs.getInt("last_port", 0)
        if (autoOpen && host != null && name != null && type != null) {
            FoundDevice(name, type, host, port)
        } else null
    }

    var scanning by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(initialDevice) }
    var devices by remember { mutableStateOf(listOf<FoundDevice>()) }
    var status by remember { mutableStateOf("Ready to discover TVs on your Wi-Fi network") }
    var showRemote by remember { mutableStateOf(initialDevice != null) }
    var showDevicePicker by remember { mutableStateOf(false) }
    var remoteStatus by remember { mutableStateOf("Not connected") }
    var connected by remember { mutableStateOf(false) }

    val remoteClient = remember {
        SamsungRemoteClient(
            onStatus = { remoteStatus = it },
            onConnected = { connected = it },
            onToken = { host, token -> prefs.edit().putString(host, token).apply() }
        )
    }

    fun connectSamsungIfNeeded(device: FoundDevice, force: Boolean = false) {
        if (!device.type.contains("Samsung", ignoreCase = true)) return
        if (!force && (connected || remoteClient.isConnecting())) return
        val savedToken = prefs.getString(device.host, null)
        remoteStatus = "Connecting…"
        remoteClient.connect(device.host, savedToken)
    }

    LaunchedEffect(initialDevice) {
        if (initialDevice != null && initialDevice.type.contains("Samsung", ignoreCase = true)) {
            connectSamsungIfNeeded(initialDevice, force = true)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, showRemote, selected) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && showRemote) {
                selected?.let { device ->
                    connectSamsungIfNeeded(device)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val discoverer = remember {
        TvDiscovery(context) { device ->
            val cleanName = Html.fromHtml(device.name, Html.FROM_HTML_MODE_LEGACY).toString()
            val clean = device.copy(name = cleanName)
            devices = (devices.filterNot { it.host == clean.host } + clean)
            status = "Found ${devices.size} possible device(s)"
        }
    }

    fun startScan() {
        devices = emptyList()
        scanning = true
        status = "Searching for Samsung, Google TVs, and Xbox…"
        discoverer.start {
            scanning = false
            status = if (devices.isEmpty()) {
                "No compatible services found yet. Make sure your TV or Xbox is on and connected to Wi-Fi."
            } else {
                "Discovery finished • ${devices.size} device(s) found"
            }
        }
    }

    fun selectDevice(device: FoundDevice) {
        remoteClient.disconnect()
        connected = false
        selected = device
        showRemote = true
        showDevicePicker = false
        remotePrefs.edit()
            .putBoolean("auto_open", true)
            .putString("last_name", device.name)
            .putString("last_type", device.type)
            .putString("last_host", device.host)
            .putInt("last_port", device.port)
            .apply()
        connectSamsungIfNeeded(device, force = true)
    }

    fun exitRemote() {
        remoteClient.disconnect()
        remotePrefs.edit().putBoolean("auto_open", false).apply()
        showRemote = false
        connected = false
        remoteStatus = "Disconnected"
    }

    BackHandler(enabled = showRemote) {
        exitRemote()
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = RemoteColors.GradStart,
            background = RemoteColors.BgBase,
            surface = RemoteColors.CardDark,
            onBackground = RemoteColors.TextPrimary,
            onSurface = RemoteColors.TextPrimary
        )
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = RemoteColors.BgBase) {
            if (showRemote && selected != null) {
                val device = selected!!
                if (device.type.contains("Xbox", ignoreCase = true)) {
                    XboxRemoteScreen(
                        context = context,
                        device = device,
                        onOpenDevicePicker = { showDevicePicker = true },
                        onBack = {
                            exitRemote()
                            selected = null
                        }
                    )
                } else if (!device.type.contains("Samsung", ignoreCase = true)) {
                    GoogleTvRemoteScreen(
                        context = context,
                        device = device,
                        onOpenDevicePicker = { showDevicePicker = true },
                        onBack = {
                            exitRemote()
                            selected = null
                        }
                    )
                } else {
                    var xboxHdmiPort by remember { mutableIntStateOf(remotePrefs.getInt("xbox_hdmi_port", 1)) }
                    SamsungRemoteScreen(
                        device = device,
                        status = remoteStatus,
                        connected = connected,
                        xboxHdmiPort = xboxHdmiPort,
                        onSelectXboxPort = { port ->
                            xboxHdmiPort = port
                            remotePrefs.edit().putInt("xbox_hdmi_port", port).apply()
                        },
                        onConnect = { connectSamsungIfNeeded(device, force = true) },
                        onAction = { action ->
                            if (!connected) {
                                connectSamsungIfNeeded(device)
                                return@SamsungRemoteScreen
                            }
                            val key = when (action) {
                                RemoteAction.POWER -> "KEY_POWER"
                                RemoteAction.INPUT -> "KEY_SOURCE"
                                RemoteAction.HDMI_CYCLE -> "KEY_HDMI"
                                RemoteAction.HDMI_1 -> "KEY_HDMI1"
                                RemoteAction.HDMI_2 -> "KEY_HDMI2"
                                RemoteAction.HDMI_3 -> "KEY_HDMI3"
                                RemoteAction.HDMI_4 -> "KEY_HDMI4"
                                RemoteAction.UP -> "KEY_UP"
                                RemoteAction.DOWN -> "KEY_DOWN"
                                RemoteAction.LEFT -> "KEY_LEFT"
                                RemoteAction.RIGHT -> "KEY_RIGHT"
                                RemoteAction.OK -> "KEY_ENTER"
                                RemoteAction.BACK -> "KEY_RETURN"
                                RemoteAction.HOME -> "KEY_HOME"
                                RemoteAction.MENU -> "KEY_MENU"
                                RemoteAction.CHANNEL_UP -> "KEY_CHUP"
                                RemoteAction.CHANNEL_DOWN -> "KEY_CHDOWN"
                                RemoteAction.REWIND -> "KEY_REWIND"
                                RemoteAction.PLAY_PAUSE -> "KEY_PLAY"
                                RemoteAction.FAST_FORWARD -> "KEY_FF"
                                RemoteAction.VOLUME_DOWN -> "KEY_VOLDOWN"
                                RemoteAction.MUTE -> "KEY_MUTE"
                                RemoteAction.VOLUME_UP -> "KEY_VOLUP"
                                RemoteAction.NUM_0 -> "KEY_0"
                                RemoteAction.NUM_1 -> "KEY_1"
                                RemoteAction.NUM_2 -> "KEY_2"
                                RemoteAction.NUM_3 -> "KEY_3"
                                RemoteAction.NUM_4 -> "KEY_4"
                                RemoteAction.NUM_5 -> "KEY_5"
                                RemoteAction.NUM_6 -> "KEY_6"
                                RemoteAction.NUM_7 -> "KEY_7"
                                RemoteAction.NUM_8 -> "KEY_8"
                                RemoteAction.NUM_9 -> "KEY_9"
                            }
                            remoteClient.sendKey(key)
                        },
                        onLaunchApp = { app ->
                            if (!connected) {
                                connectSamsungIfNeeded(device)
                            } else {
                                remoteClient.launchApp(
                                    listOf(app.samsungAppId) + app.fallbackSamsungIds,
                                    app.name
                                )
                            }
                        },
                        onMouseMove = { dx, dy ->
                            if (connected) remoteClient.sendMouseMove(dx, dy)
                        },
                        onMouseClick = { right ->
                            if (!connected) {
                                connectSamsungIfNeeded(device)
                            } else {
                                remoteClient.sendMouseClick(right)
                            }
                        },
                        onSendText = { text ->
                            if (!connected) {
                                connectSamsungIfNeeded(device)
                            } else {
                                remoteClient.sendText(text)
                            }
                        },
                        onOpenDevicePicker = { showDevicePicker = true },
                        onBack = { exitRemote() }
                    )
                }
            } else {
                DiscoveryHomeScreen(
                    devices = devices,
                    selected = selected,
                    scanning = scanning,
                    status = status,
                    onScan = ::startScan,
                    onSelectDevice = ::selectDevice
                )
            }

            if (showDevicePicker) {
                DevicePickerDialog(
                    devices = devices,
                    selectedDevice = selected,
                    scanning = scanning,
                    discoveryStatus = status,
                    onScan = ::startScan,
                    onSelect = ::selectDevice,
                    onDismiss = { showDevicePicker = false }
                )
            }
        }
    }
}

@Composable
private fun SamsungRemoteScreen(
    device: FoundDevice,
    status: String,
    connected: Boolean,
    xboxHdmiPort: Int,
    onSelectXboxPort: (Int) -> Unit,
    onConnect: () -> Unit,
    onAction: (RemoteAction) -> Unit,
    onLaunchApp: (StreamingApp) -> Unit,
    onMouseMove: (Int, Int) -> Unit,
    onMouseClick: (Boolean) -> Unit,
    onSendText: (String) -> Unit,
    onOpenDevicePicker: () -> Unit,
    onBack: () -> Unit
) {
    var mode by remember { mutableStateOf(NavigationMode.DPAD) }
    var showNumpad by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showQuickActions by remember { mutableStateOf(false) }
    var showKeyboardInfo by remember { mutableStateOf(false) }
    var showInputDialog by remember { mutableStateOf(false) }
    val screenContext = LocalContext.current

    RemoteAmbientBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            RemoteTopBar(
                deviceName = device.name,
                statusText = status,
                connected = connected,
                onSelectDevice = onOpenDevicePicker,
                onOpenSettings = { showSettings = true },
                onPower = { onAction(RemoteAction.POWER) }
            )

            Spacer(Modifier.height(14.dp))

            ModeAndToolBar(
                mode = mode,
                onSelectMode = { mode = it },
                onOpenKeyboard = { showKeyboardInfo = true },
                onOpenNumpad = { showNumpad = true },
                onOpenQuickActions = { showQuickActions = true },
                onOpenInput = { showInputDialog = true }
            )

            Spacer(Modifier.height(10.dp))

            NavigationPillBar(onAction = onAction)

            Spacer(Modifier.weight(1f))

            when (mode) {
                NavigationMode.DPAD -> CircularDPad(onAction = onAction)
                NavigationMode.TOUCHPAD -> TouchpadSurface(onAction = onAction)
                NavigationMode.MOUSE -> VirtualMouseSurface(
                    statusLabel = if (connected) "Wi-Fi Mouse • Drag to move, tap to click" else "Not connected • Tap to connect",
                    statusActionNeeded = !connected,
                    onStatusClick = if (!connected) onConnect else null,
                    onMove = onMouseMove,
                    onLeftClick = { onMouseClick(false) },
                    onRightClick = { onMouseClick(true) }
                )
            }

            Spacer(Modifier.weight(1f))

            MediaAndVolumeDock(onAction = onAction)

            Spacer(Modifier.height(12.dp))

            AppLauncherRow(
                apps = SamsungStreamingApps,
                onLaunchApp = onLaunchApp,
                onCustomize = { showInputDialog = true }
            )
        }
    }

    if (showInputDialog) {
        InputSwitcherDialog(
            xboxHdmiPort = xboxHdmiPort,
            onSelectXboxPort = onSelectXboxPort,
            onAction = onAction,
            onDismiss = { showInputDialog = false }
        )
    }

    if (showNumpad) {
        NumpadDialog(
            onAction = onAction,
            onDismiss = { showNumpad = false }
        )
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            containerColor = RemoteColors.CardDark,
            titleContentColor = RemoteColors.TextPrimary,
            title = { Text("Connection & TV", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${device.name} (${device.type})", color = RemoteColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text("${device.host}:${device.port}", color = RemoteColors.TextMuted, fontSize = 12.sp)
                    Text("Status: $status", color = RemoteColors.TextMuted, fontSize = 12.sp)
                    Text(
                        "Approve the connection prompt on your Samsung TV if it appears.",
                        color = RemoteColors.TextMuted,
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = {
                            showSettings = false
                            onConnect()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = RemoteColors.GradStart)
                    ) {
                        Text(if (connected) "Reconnect" else "Connect to TV")
                    }
                    OutlinedButton(
                        onClick = {
                            showSettings = false
                            onOpenDevicePicker()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Switch or Scan TVs", color = RemoteColors.TextPrimary)
                    }
                    OutlinedButton(
                        onClick = {
                            showSettings = false
                            (screenContext as? android.app.Activity)?.let {
                                AppUpdater.checkForUpdates(it, silentOnStartup = false)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Check for Updates", color = RemoteColors.GradEnd)
                    }
                    TextButton(
                        onClick = {
                            showSettings = false
                            onBack()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Back to TV List", color = RemoteColors.TextMuted)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettings = false }) {
                    Text("Close", color = RemoteColors.GradEnd)
                }
            }
        )
    }

    if (showQuickActions) {
        AlertDialog(
            onDismissRequest = { showQuickActions = false },
            containerColor = RemoteColors.CardDark,
            titleContentColor = RemoteColors.TextPrimary,
            title = { Text("Quick Actions", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onAction(RemoteAction.POWER); showQuickActions = false }) {
                        Text("Toggle Power", color = RemoteColors.TextPrimary)
                    }
                    TextButton(onClick = { onAction(RemoteAction.HOME); showQuickActions = false }) {
                        Text("Go Home", color = RemoteColors.TextPrimary)
                    }
                    TextButton(onClick = { onAction(RemoteAction.MENU); showQuickActions = false }) {
                        Text("Open Menu", color = RemoteColors.TextPrimary)
                    }
                    TextButton(onClick = { onAction(RemoteAction.MUTE); showQuickActions = false }) {
                        Text("Mute / Unmute", color = RemoteColors.TextPrimary)
                    }
                    TextButton(onClick = { showQuickActions = false; onConnect() }) {
                        Text("Reconnect TV", color = RemoteColors.GradEnd)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQuickActions = false }) {
                    Text("Close", color = RemoteColors.GradEnd)
                }
            }
        )
    }

    if (showKeyboardInfo) {
        KeyboardInputDialog(
            onSendText = onSendText,
            onBackspace = { onAction(RemoteAction.BACK) },
            onEnter = { onAction(RemoteAction.OK) },
            onDismiss = { showKeyboardInfo = false }
        )
    }
}

@Composable
private fun DiscoveryHomeScreen(
    devices: List<FoundDevice>,
    selected: FoundDevice?,
    scanning: Boolean,
    status: String,
    onScan: () -> Unit,
    onSelectDevice: (FoundDevice) -> Unit
) {
    RemoteAmbientBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(RemoteColors.AccentGradient),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Tv, null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("UNIVERSAL", fontSize = 18.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp, color = RemoteColors.TextPrimary)
                    Text("REMOTE CONTROL", fontSize = 11.sp, color = RemoteColors.TextMuted, letterSpacing = 2.sp)
                }
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .background(if (devices.isNotEmpty()) RemoteColors.ConnectedGreen else RemoteColors.GradEnd, CircleShape)
                )
            }

            Spacer(Modifier.height(24.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(RemoteColors.CardDark)
                    .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(22.dp))
                    .padding(18.dp)
            ) {
                Text("CURRENT DEVICE", color = RemoteColors.TextMuted, fontSize = 10.sp, letterSpacing = 1.6.sp)
                Spacer(Modifier.height(6.dp))
                Text(selected?.name ?: "No TV selected", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = RemoteColors.TextPrimary)
                Spacer(Modifier.height(2.dp))
                Text(status, color = RemoteColors.TextMuted, fontSize = 12.sp)
            }

            Spacer(Modifier.height(16.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(RemoteColors.AccentGradient)
                    .clickable(enabled = !scanning, onClick = onScan),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (scanning) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.WifiFind, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (scanning) "SCANNING NETWORK…" else "FIND MY TVS",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            var showAddByIp by remember { mutableStateOf(false) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(RemoteColors.CardDark)
                    .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(14.dp))
                    .clickable { showAddByIp = true },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "ADD TV BY IP",
                    color = RemoteColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    letterSpacing = 0.8.sp
                )
            }
            if (showAddByIp) {
                AddTvByIpDialog(
                    onAdd = { device ->
                        showAddByIp = false
                        onSelectDevice(device)
                    },
                    onDismiss = { showAddByIp = false }
                )
            }

            Spacer(Modifier.height(18.dp))

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("DISCOVERED DEVICES", color = RemoteColors.TextMuted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                Spacer(Modifier.weight(1f))
                Text("${devices.size}", color = RemoteColors.GradEnd, fontWeight = FontWeight.Bold)
            }

            Spacer(Modifier.height(10.dp))

            if (devices.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(RemoteColors.CardDark.copy(alpha = 0.6f))
                        .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.TvOff, null, tint = RemoteColors.TextMuted, modifier = Modifier.size(38.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("No televisions found", color = RemoteColors.TextPrimary, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        Text("Tap Find My TVs to scan your network", color = RemoteColors.TextMuted, fontSize = 12.sp)
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    devices.forEach { device ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(RemoteColors.CardDark)
                                .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(18.dp))
                                .clickable { onSelectDevice(device) }
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(RemoteColors.ButtonSurface),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Tv, null, tint = RemoteColors.GradEnd, modifier = Modifier.size(20.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(device.name, fontWeight = FontWeight.Bold, color = RemoteColors.TextPrimary)
                                Text("${device.type} • ${device.host}:${device.port}", color = RemoteColors.TextMuted, fontSize = 11.sp)
                            }
                            Icon(Icons.Rounded.ChevronRight, null, tint = RemoteColors.TextMuted)
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            val homeContext = LocalContext.current
            val versionLabel = remember(homeContext) { AppUpdater.getVersionName(homeContext) }
            TextButton(
                onClick = {
                    (homeContext as? android.app.Activity)?.let {
                        AppUpdater.checkForUpdates(it, silentOnStartup = false)
                    }
                }
            ) {
                Text(
                    "BUILD $versionLabel • CHECK FOR UPDATES",
                    color = Color(0xFF7B8094),
                    fontSize = 9.sp,
                    letterSpacing = 1.2.sp
                )
            }
        }
    }
}

class SamsungRemoteClient(
    private val onStatus: (String) -> Unit,
    private val onConnected: (Boolean) -> Unit,
    private val onToken: (String, String) -> Unit
) {
    private var socket: WebSocket? = null
    private var currentHost: String = ""
    @Volatile private var connecting: Boolean = false
    private val client: OkHttpClient by lazy {
        val trustManager = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
        }
        val ssl = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }
        OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trustManager)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }

    fun isConnecting(): Boolean = connecting

    fun connect(host: String, token: String?) {
        currentHost = host
        disconnect()
        connecting = true
        onConnected(false)
        onStatus("Connecting… approve on TV")
        val name = Base64.encodeToString("Universal Remote".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val tokenPart = token?.let { "&token=$it" } ?: ""
        val request = Request.Builder()
            .url("wss://$host:8002/api/v2/channels/samsung.remote.control?name=$name$tokenPart")
            .build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onStatus("Waiting for authorization…")
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val root = JSONObject(text)
                    when (root.optString("event")) {
                        "ms.channel.connect" -> {
                            connecting = false
                            val data = root.optJSONObject("data")
                            val newToken = data?.optString("token")?.takeIf { it.isNotBlank() && it != "null" }
                            if (newToken != null) onToken(currentHost, newToken)
                            onConnected(true)
                            onStatus("Connected")
                        }
                        "ms.channel.unauthorized" -> onStatus("Allow Universal Remote on TV…")
                        else -> {
                            connecting = false
                            onConnected(true)
                            onStatus("Connected")
                        }
                    }
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                connecting = false
                socket = null
                onConnected(false)
                onStatus("Connection failed: ${t.message ?: "check TV settings"}")
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                connecting = false
                socket = null
                onConnected(false)
                onStatus("Disconnected")
            }
        })
    }

    fun sendKey(key: String) {
        val payload = JSONObject().put("method", "ms.remote.control")
            .put("params", JSONObject()
                .put("Cmd", "Click")
                .put("DataOfCmd", key)
                .put("Option", "false")
                .put("TypeOfRemote", "SendRemoteKey"))
        val sent = socket?.send(payload.toString()) ?: false
        if (!sent) {
            onConnected(false)
            onStatus("Not connected • Tap settings to connect")
        }
    }

    fun sendText(text: String) {
        if (text.isEmpty()) return
        val textReceivedBroadcast = JSONObject().put("method", "ms.channel.emit")
            .put("params", JSONObject()
                .put("event", "custom.remote.textReceived")
                .put("to", "broadcast"))
        socket?.send(textReceivedBroadcast.toString())

        val encoded = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val payload = JSONObject().put("method", "ms.remote.control")
            .put("params", JSONObject()
                .put("Cmd", encoded)
                .put("DataOfCmd", "base64")
                .put("TypeOfRemote", "SendInputString"))
        val sent = socket?.send(payload.toString()) ?: false
        if (!sent) {
            onConnected(false)
            onStatus("Not connected • Tap settings to connect")
            return
        }

        val endPayload = JSONObject().put("method", "ms.remote.control")
            .put("params", JSONObject()
                .put("TypeOfRemote", "SendInputEnd"))
        socket?.send(endPayload.toString())
    }

    fun launchApp(appIds: List<String>, appName: String = "App") {
        val candidates = appIds.filter { it.isNotBlank() }.distinct()
        if (candidates.isEmpty()) return
        val host = currentHost
        if (host.isNotBlank()) {
            onStatus("Launching $appName…")
            Thread {
                val restClient = client.newBuilder()
                    .readTimeout(4, TimeUnit.SECONDS)
                    .build()
                var launchedViaRest = false
                for (id in candidates) {
                    val req = Request.Builder()
                        .url("http://$host:8001/api/v2/applications/$id")
                        .post(okhttp3.RequestBody.Companion.run { "".toRequestBody(null) })
                        .build()
                    val ok = runCatching {
                        restClient.newCall(req).execute().use { resp ->
                            resp.isSuccessful
                        }
                    }.getOrDefault(false)
                    if (ok) {
                        launchedViaRest = true
                        onStatus("Launched $appName")
                        break
                    }
                }
                if (!launchedViaRest) {
                    val wsOk = sendWsAppLaunch(candidates.first(), "DEEP_LINK")
                    if (wsOk) {
                        for (id in candidates.drop(1)) {
                            sendWsAppLaunch(id, "DEEP_LINK")
                        }
                        onStatus("Sent launch for $appName")
                    } else {
                        onConnected(false)
                        onStatus("Not connected • Tap settings to connect")
                    }
                }
            }.start()
        } else {
            val wsOk = sendWsAppLaunch(candidates.first(), "DEEP_LINK")
            if (!wsOk) {
                onConnected(false)
                onStatus("Not connected • Tap settings to connect")
            }
        }
    }

    private fun sendWsAppLaunch(appId: String, actionType: String): Boolean {
        val payload = JSONObject().put("method", "ms.channel.emit")
            .put("params", JSONObject()
                .put("event", "ed.apps.launch")
                .put("to", "host")
                .put("data", JSONObject()
                    .put("appId", appId)
                    .put("action_type", actionType)))
        return socket?.send(payload.toString()) ?: false
    }

    fun sendMouseMove(dx: Int, dy: Int) {
        val payload = JSONObject().put("method", "ms.remote.control")
            .put("params", JSONObject()
                .put("Cmd", "Move")
                .put("Position", JSONObject()
                    .put("x", dx)
                    .put("y", dy)
                    .put("Time", System.currentTimeMillis().toString()))
                .put("TypeOfRemote", "ProcessMouseDevice"))
        socket?.send(payload.toString())
    }

    fun sendMouseClick(right: Boolean = false) {
        val payload = JSONObject().put("method", "ms.remote.control")
            .put("params", JSONObject()
                .put("Cmd", if (right) "RightClick" else "LeftClick")
                .put("TypeOfRemote", "ProcessMouseDevice"))
        val sent = socket?.send(payload.toString()) ?: false
        if (!sent) {
            onConnected(false)
            onStatus("Not connected • Tap settings to connect")
        }
    }

    fun disconnect() {
        connecting = false
        socket?.close(1000, "User disconnected")
        socket = null
        onConnected(false)
    }
}

class TvDiscovery(context: Context, private val onDevice: (FoundDevice) -> Unit) {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val serviceTypes = listOf("_androidtvremote2._tcp.", "_samsungmsf._tcp.", "_smartview._tcp.")
    private val mainHandler = Handler(Looper.getMainLooper())

    fun start(onFinished: () -> Unit) {
        stop()
        val finished = AtomicBoolean(false)
        fun finishScan() {
            if (finished.compareAndSet(false, true)) {
                stop()
                mainHandler.post { onFinished() }
            }
        }

        serviceTypes.forEach { serviceType ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(type: String) {}
                override fun onServiceFound(service: NsdServiceInfo) {
                    if (finished.get()) return
                    runCatching {
                        manager.resolveService(service, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(info: NsdServiceInfo) {
                                if (finished.get()) return
                                val label = if (serviceType.contains("androidtv")) "Google TV" else "Samsung TV"
                                val found = FoundDevice(info.serviceName, label, info.host?.hostAddress ?: "unknown", info.port)
                                mainHandler.post { if (!finished.get()) onDevice(found) }
                            }
                        })
                    }
                }
                override fun onServiceLost(service: NsdServiceInfo) {}
                override fun onDiscoveryStopped(type: String) {}
                override fun onStartDiscoveryFailed(type: String, errorCode: Int) {
                    runCatching { manager.stopServiceDiscovery(this) }
                }
                override fun onStopDiscoveryFailed(type: String, errorCode: Int) {}
            }
            listeners.add(listener)
            runCatching { manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener) }
        }

        // Samsung sets do not always advertise an mDNS service. Also probe the
        // local Wi-Fi subnet for Samsung's documented Smart TV HTTP API on port 8001.
        Thread({ scanSamsungSubnet() }, "Samsung-TV-Subnet-Scan").start()

        // Discover Xbox consoles on local Wi-Fi via SmartGlass UDP port 5050.
        Thread({ scanXboxConsoles(finished) }, "Xbox-SmartGlass-Scan").start()

        // Keep DNS-SD discovery alive long enough to receive delayed announcements.
        mainHandler.postDelayed({ finishScan() }, 12000)
    }

    private fun scanXboxConsoles(finished: AtomicBoolean) {
        val remotePrefs = appContext.getSharedPreferences("remote_prefs", Context.MODE_PRIVATE)
        val knownXboxHosts = remotePrefs.all.keys
            .filter { it.startsWith("xbox_live_id_") }
            .map { it.removePrefix("xbox_live_id_") }
        val lastHost = remotePrefs.getString("last_host", null)
        val targets = (knownXboxHosts + listOfNotNull(lastHost)).filter { it.isNotBlank() }.distinct()

        XboxDiscovery.discover(knownHosts = targets, timeoutMs = 4000) { console ->
            if (finished.get()) return@discover
            remotePrefs.edit()
                .putString("xbox_live_id_${console.host}", console.liveId)
                .apply()
            mainHandler.post {
                if (!finished.get()) {
                    onDevice(FoundDevice(console.name, "Xbox", console.host, 5050))
                }
            }
        }
    }

    private fun scanSamsungSubnet() {
        val executor = Executors.newFixedThreadPool(48)
        val probed = HashSet<String>()

        // Probe previously paired/selected hosts first in case they sit on a larger subnet.
        val tokenHosts = appContext.getSharedPreferences("tv_tokens", Context.MODE_PRIVATE).all.keys
        val lastHost = appContext.getSharedPreferences("remote_prefs", Context.MODE_PRIVATE)
            .getString("last_host", null)
        (tokenHosts + listOfNotNull(lastHost))
            .filter { it.isNotBlank() && it.count { c -> c == '.' } == 3 }
            .forEach { host ->
                if (probed.add(host)) {
                    executor.submit { probeSamsungApi(host) }
                }
            }

        for ((network, prefix, ownAddress) in findWifiSubnets()) {
            val hostCount = 1 shl (32 - prefix)
            for (host in 1 until hostCount - 1) {
                val addressInt = network or host
                if (addressInt == ownAddress) continue
                val address = intToAddress(addressInt)
                if (probed.add(address)) {
                    executor.submit { probeSamsungApi(address) }
                }
            }
        }
        executor.shutdown()
        runCatching { executor.awaitTermination(11, TimeUnit.SECONDS) }
        executor.shutdownNow()
    }

    private fun findWifiSubnets(): List<Triple<Int, Int, Int>> {
        val results = mutableListOf<Triple<Int, Int, Int>>()
        val seenNetworks = HashSet<Int>()

        fun addIpv4(ipv4: Inet4Address, prefixLength: Int) {
            if (ipv4.isLoopbackAddress || ipv4.isLinkLocalAddress) return
            val prefix = prefixLength.coerceIn(24, 30)
            val bytes = ipv4.address
            val own = ((bytes[0].toInt() and 255) shl 24) or
                ((bytes[1].toInt() and 255) shl 16) or
                ((bytes[2].toInt() and 255) shl 8) or
                (bytes[3].toInt() and 255)
            val mask = -1 shl (32 - prefix)
            val network = own and mask
            if (seenNetworks.add(network)) {
                results.add(Triple(network, prefix, own))
            }
        }

        // 1. Prefer the active Wi-Fi network from ConnectivityManager.
        runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            @Suppress("DEPRECATION")
            val networks = cm?.allNetworks ?: emptyArray()
            for (net in networks) {
                val caps = cm?.getNetworkCapabilities(net) ?: continue
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
                val props = cm.getLinkProperties(net) ?: continue
                for (linkAddr in props.linkAddresses) {
                    val ipv4 = linkAddr.address as? Inet4Address ?: continue
                    addIpv4(ipv4, linkAddr.prefixLength)
                }
            }
        }

        // 2. Fallback to NetworkInterface enumeration (wlan/wifi first).
        val interfaces = runCatching { Collections.list(NetworkInterface.getNetworkInterfaces()) }.getOrNull().orEmpty()
        val active = interfaces.filter { iface ->
            runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)
        }.sortedBy { iface ->
            when {
                iface.name.startsWith("wlan", ignoreCase = true) ||
                    iface.name.startsWith("wifi", ignoreCase = true) -> 0
                iface.name.startsWith("eth", ignoreCase = true) -> 1
                else -> 2
            }
        }

        for (iface in active) {
            if (iface.name.startsWith("rmnet", ignoreCase = true) ||
                iface.name.startsWith("tun", ignoreCase = true) ||
                iface.name.startsWith("ppp", ignoreCase = true)) continue
            for (entry in iface.interfaceAddresses) {
                val ipv4 = entry.address as? Inet4Address ?: continue
                addIpv4(ipv4, entry.networkPrefixLength.toInt())
            }
        }
        return results
    }

    private fun intToAddress(value: Int): String =
        "${(value ushr 24) and 255}.${(value ushr 16) and 255}.${(value ushr 8) and 255}.${value and 255}"

    private val trustAllSsl by lazy {
        val trustManager = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
        }
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }.socketFactory
    }

    private fun probeSamsungApi(host: String) {
        if (probeSamsungPort(host, 8001, https = false)) return
        probeSamsungPort(host, 8002, https = true)
    }

    private fun probeSamsungPort(host: String, port: Int, https: Boolean): Boolean {
        val open = runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 600)
            }
            true
        }.getOrDefault(false)
        if (!open) return false

        val scheme = if (https) "https" else "http"
        val connection = runCatching {
            (URL("$scheme://$host:$port/api/v2/").openConnection() as HttpURLConnection).apply {
                if (this is HttpsURLConnection) {
                    sslSocketFactory = trustAllSsl
                    setHostnameVerifier { _, _ -> true }
                }
                requestMethod = "GET"
                connectTimeout = 900
                readTimeout = 1200
                useCaches = false
            }
        }.getOrNull() ?: return false

        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return false
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            val device = root.optJSONObject("device") ?: return false
            val name = device.optString("name").takeIf { it.isNotBlank() }
                ?: device.optString("model").takeIf { it.isNotBlank() }
                ?: "Samsung Smart TV"
            mainHandler.post {
                onDevice(FoundDevice(name, "Samsung Tizen", host, port))
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            connection.disconnect()
        }
    }

    fun stop() {
        listeners.toList().forEach { listener ->
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        listeners.clear()
    }
}
