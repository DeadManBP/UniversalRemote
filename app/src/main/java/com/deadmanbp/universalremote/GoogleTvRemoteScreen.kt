package com.deadmanbp.universalremote

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch

@Composable
fun GoogleTvRemoteScreen(
    context: Context,
    device: FoundDevice,
    onOpenDevicePicker: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("android_tv_remote", Context.MODE_PRIVATE) }
    val hosts = remember { prefs.getStringSet("paired_hosts", emptySet())?.toSet() ?: emptySet() }
    var paired by remember { mutableStateOf(device.host in hosts) }
    var started by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(if (paired) "Paired • Tap to connect" else "Not paired") }
    var busy by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(NavigationMode.DPAD) }
    var showNumpad by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showQuickActions by remember { mutableStateOf(false) }
    var showKeyboardInfo by remember { mutableStateOf(false) }
    var keyboardInitialText by remember { mutableStateOf("") }
    var keyboardLabel by remember { mutableStateOf("") }
    var showInputDialog by remember { mutableStateOf(false) }
    var showBluetoothMouseDialog by remember { mutableStateOf(false) }
    var btMouseConnectedName by remember { mutableStateOf<String?>(null) }
    var btMouseStatus by remember { mutableStateOf("Tap to connect Bluetooth mouse") }
    val remotePrefs = remember { context.getSharedPreferences("remote_prefs", Context.MODE_PRIVATE) }
    var xboxHdmiPort by remember { mutableIntStateOf(remotePrefs.getInt("xbox_hdmi_port", 1)) }

    val bluetoothMouse = remember {
        BluetoothHidMouse(context) { name, msg ->
            btMouseConnectedName = name
            btMouseStatus = msg
        }
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            bluetoothMouse.start()
        } else {
            btMouseStatus = "Bluetooth permission denied"
        }
    }

    LaunchedEffect(mode) {
        if (mode == NavigationMode.MOUSE) {
            if (bluetoothMouse.hasPermission() && bluetoothMouse.isBluetoothEnabled()) {
                bluetoothMouse.start()
            } else if (!bluetoothMouse.hasPermission() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                btMouseStatus = "Tap to grant Bluetooth permission"
            } else if (!bluetoothMouse.isBluetoothEnabled()) {
                btMouseStatus = "Tap to turn on Bluetooth"
            }
        }
    }

    val identity = remember { AndroidTvIdentity.load(context) }
    var pairing by remember { mutableStateOf<AndroidTvPairing?>(null) }
    var remote by remember { mutableStateOf<AndroidTvRemote?>(null) }

    fun connectTv() {
        if (busy) return
        busy = true
        status = "Connecting…"
        val client = AndroidTvRemote(
            host = device.host,
            identity = identity,
            onImeShow = { currentText, label ->
                scope.launch {
                    keyboardInitialText = currentText
                    keyboardLabel = label
                    showKeyboardInfo = true
                }
            },
            onDisconnected = { message ->
                connected = false
                status = message
            }
        )
        remote?.close()
        remote = client
        scope.launch {
            val result = client.connect()
            busy = false
            result.onSuccess {
                connected = true
                status = "Connected"
            }.onFailure { err ->
                connected = false
                val msg = err.message ?: "unknown error"
                if (msg.contains("CERTIFICATE_UNKNOWN", ignoreCase = true) ||
                    msg.contains("BAD_CERTIFICATE", ignoreCase = true) ||
                    msg.contains("SSLV3_ALERT_CERTIFICATE", ignoreCase = true)
                ) {
                    val updatedHosts = (prefs.getStringSet("paired_hosts", emptySet()) ?: emptySet()) - device.host
                    prefs.edit().putStringSet("paired_hosts", updatedHosts).apply()
                    paired = false
                    started = false
                    code = ""
                    status = "TV certificate reset • Tap Start Pairing to re-pair"
                } else {
                    status = "Connection failed: $msg"
                }
            }
        }
    }

    LaunchedEffect(device.host, paired) {
        if (paired && !connected && !busy) {
            connectTv()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, device.host, paired) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && paired && !connected && !busy) {
                connectTv()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(device.host) {
        onDispose {
            pairing?.close()
            remote?.close()
            bluetoothMouse.close()
        }
    }

    fun handleAction(action: RemoteAction) {
        val client = remote
        if (client == null || !connected) {
            if (paired && !busy) {
                connectTv()
            } else {
                status = "Not connected • Tap settings to connect"
            }
            return
        }
        when (action) {
            RemoteAction.POWER -> client.sendKey(AndroidTvKey.POWER)
            RemoteAction.INPUT -> client.sendKey(AndroidTvKey.TV_INPUT)
            RemoteAction.HDMI_CYCLE -> client.sendKey(AndroidTvKey.TV)
            RemoteAction.HDMI_1 -> client.launchApp("content://android.media.tv/passthrough/com.mediatek.tvinput%2F.hdmi.HDMIInputService%2FHW1")
            RemoteAction.HDMI_2 -> client.launchApp("content://android.media.tv/passthrough/com.mediatek.tvinput%2F.hdmi.HDMIInputService%2FHW2")
            RemoteAction.HDMI_3 -> client.launchApp("content://android.media.tv/passthrough/com.mediatek.tvinput%2F.hdmi.HDMIInputService%2FHW3")
            RemoteAction.HDMI_4 -> client.launchApp("content://android.media.tv/passthrough/com.mediatek.tvinput%2F.hdmi.HDMIInputService%2FHW4")
            RemoteAction.UP -> client.sendKey(AndroidTvKey.UP)
            RemoteAction.DOWN -> client.sendKey(AndroidTvKey.DOWN)
            RemoteAction.LEFT -> client.sendKey(AndroidTvKey.LEFT)
            RemoteAction.RIGHT -> client.sendKey(AndroidTvKey.RIGHT)
            RemoteAction.OK -> client.sendKey(AndroidTvKey.OK)
            RemoteAction.BACK -> client.sendKey(AndroidTvKey.BACK)
            RemoteAction.HOME -> client.sendKey(AndroidTvKey.HOME)
            RemoteAction.MENU -> client.sendKey(AndroidTvKey.MENU)
            RemoteAction.CHANNEL_UP -> client.sendKey(AndroidTvKey.CHANNEL_UP)
            RemoteAction.CHANNEL_DOWN -> client.sendKey(AndroidTvKey.CHANNEL_DOWN)
            RemoteAction.REWIND -> client.sendKey(AndroidTvKey.REWIND)
            RemoteAction.PLAY_PAUSE -> client.sendKey(AndroidTvKey.PLAY_PAUSE)
            RemoteAction.FAST_FORWARD -> client.sendKey(AndroidTvKey.FAST_FORWARD)
            RemoteAction.VOLUME_DOWN -> client.sendKey(AndroidTvKey.VOLUME_DOWN)
            RemoteAction.MUTE -> client.sendKey(AndroidTvKey.MUTE)
            RemoteAction.VOLUME_UP -> client.sendKey(AndroidTvKey.VOLUME_UP)
            RemoteAction.NUM_0 -> client.sendKey(AndroidTvKey.NUM_0)
            RemoteAction.NUM_1 -> client.sendKey(AndroidTvKey.NUM_1)
            RemoteAction.NUM_2 -> client.sendKey(AndroidTvKey.NUM_2)
            RemoteAction.NUM_3 -> client.sendKey(AndroidTvKey.NUM_3)
            RemoteAction.NUM_4 -> client.sendKey(AndroidTvKey.NUM_4)
            RemoteAction.NUM_5 -> client.sendKey(AndroidTvKey.NUM_5)
            RemoteAction.NUM_6 -> client.sendKey(AndroidTvKey.NUM_6)
            RemoteAction.NUM_7 -> client.sendKey(AndroidTvKey.NUM_7)
            RemoteAction.NUM_8 -> client.sendKey(AndroidTvKey.NUM_8)
            RemoteAction.NUM_9 -> client.sendKey(AndroidTvKey.NUM_9)
        }
    }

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
                onPower = { handleAction(RemoteAction.POWER) }
            )

            Spacer(Modifier.height(14.dp))

            if (!paired) {
                // Google TV Pairing Card styled to match the new dark theme
                Spacer(Modifier.weight(0.4f))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(RemoteColors.CardDark)
                        .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(26.dp))
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhonelinkSetup,
                        contentDescription = null,
                        tint = RemoteColors.GradEnd,
                        modifier = Modifier.size(38.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Pair with ${device.name}",
                        color = RemoteColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (started) "Enter the six-character code shown on your TV."
                        else "Pair once to authorize this phone. Your certificate stays in app storage.",
                        color = RemoteColors.TextMuted,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(18.dp))
                    if (started) {
                        OutlinedTextField(
                            value = code,
                            onValueChange = { value ->
                                code = value.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                            },
                            label = { Text("TV pairing code") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = RemoteColors.TextPrimary,
                                unfocusedTextColor = RemoteColors.TextPrimary,
                                focusedBorderColor = RemoteColors.GradEnd,
                                unfocusedBorderColor = RemoteColors.CardBorder,
                                focusedLabelColor = RemoteColors.GradEnd,
                                unfocusedLabelColor = RemoteColors.TextMuted
                            )
                        )
                        Spacer(Modifier.height(14.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (!busy && code.length == 6) RemoteColors.AccentGradient
                                    else androidx.compose.ui.graphics.Brush.linearGradient(
                                        listOf(RemoteColors.ButtonSurface, RemoteColors.ButtonSurface)
                                    )
                                )
                                .clickable(enabled = !busy && code.length == 6) {
                                    val session = pairing ?: return@clickable
                                    busy = true
                                    scope.launch {
                                        val result = session.finish(code)
                                        busy = false
                                        result.onSuccess {
                                            paired = true
                                            prefs.edit().putStringSet("paired_hosts", (hosts + device.host).toSet()).apply()
                                            status = "Paired • Connecting…"
                                        }.onFailure { status = it.message ?: "Pairing failed" }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (busy) "Verifying…" else "Verify Pairing Code",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(RemoteColors.AccentGradient)
                                .clickable(enabled = !busy) {
                                    busy = true
                                    val session = AndroidTvPairing(device.host, identity)
                                    pairing = session
                                    scope.launch {
                                        val result = session.begin()
                                        busy = false
                                        result.onSuccess {
                                            started = true
                                            status = "Enter the code displayed on the TV"
                                        }.onFailure {
                                            status = "Pairing could not start: " + (it.message ?: "unknown error")
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (busy) "Starting Pairing…" else "Start Pairing",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(0.6f))
            } else {
                ModeAndToolBar(
                    mode = mode,
                    onSelectMode = { mode = it },
                    onOpenKeyboard = { showKeyboardInfo = true },
                    onOpenNumpad = { showNumpad = true },
                    onOpenQuickActions = { showQuickActions = true },
                    onOpenInput = { showInputDialog = true }
                )

                Spacer(Modifier.height(10.dp))

                NavigationPillBar(onAction = ::handleAction)

                Spacer(Modifier.weight(1f))

                when (mode) {
                    NavigationMode.DPAD -> CircularDPad(onAction = ::handleAction)
                    NavigationMode.TOUCHPAD -> TouchpadSurface(onAction = ::handleAction)
                    NavigationMode.MOUSE -> VirtualMouseSurface(
                        statusLabel = btMouseStatus,
                        statusActionNeeded = btMouseConnectedName == null,
                        onStatusClick = { showBluetoothMouseDialog = true },
                        onMove = { dx, dy -> bluetoothMouse.move(dx, dy) },
                        onLeftClick = {
                            if (btMouseConnectedName == null) {
                                showBluetoothMouseDialog = true
                            } else {
                                bluetoothMouse.clickLeft()
                            }
                        },
                        onRightClick = {
                            if (btMouseConnectedName == null) {
                                showBluetoothMouseDialog = true
                            } else {
                                bluetoothMouse.clickRight()
                            }
                        }
                    )
                }

                Spacer(Modifier.weight(1f))

                MediaAndVolumeDock(onAction = ::handleAction)

                Spacer(Modifier.height(12.dp))

                AppLauncherRow(
                    apps = DefaultStreamingApps,
                    onLaunchApp = { app ->
                        if (app.id == "xbox") {
                            if (!remotePrefs.contains("xbox_hdmi_port")) {
                                showInputDialog = true
                            } else {
                                val action = when (xboxHdmiPort) {
                                    2 -> RemoteAction.HDMI_2
                                    3 -> RemoteAction.HDMI_3
                                    4 -> RemoteAction.HDMI_4
                                    else -> RemoteAction.HDMI_1
                                }
                                handleAction(action)
                            }
                        } else if (connected) {
                            remote?.launchApp(app.androidAppLink)
                        } else if (paired && !busy) {
                            connectTv()
                        } else {
                            status = "Not connected • Tap settings to connect"
                        }
                    },
                    onCustomize = { showInputDialog = true }
                )
            }
        }
    }

    if (showBluetoothMouseDialog) {
        @SuppressLint("MissingPermission")
        val bonded = bluetoothMouse.bondedDevices().map { dev ->
            val label = runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: dev.address
            label to dev
        }
        BluetoothMouseDialog(
            hasPermission = bluetoothMouse.hasPermission(),
            bluetoothEnabled = bluetoothMouse.isBluetoothEnabled(),
            connectedDeviceName = btMouseConnectedName,
            statusText = btMouseStatus,
            bondedDevices = bonded,
            onRequestPermission = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    btPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                }
            },
            onOpenBluetoothSettings = {
                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            onConnectDevice = { btDevice -> bluetoothMouse.connect(btDevice) },
            onDisconnect = { bluetoothMouse.disconnect() },
            onDismiss = { showBluetoothMouseDialog = false }
        )
    }

    if (showInputDialog) {
        InputSwitcherDialog(
            xboxHdmiPort = xboxHdmiPort,
            onSelectXboxPort = { port ->
                xboxHdmiPort = port
                remotePrefs.edit().putInt("xbox_hdmi_port", port).apply()
            },
            onAction = ::handleAction,
            onDismiss = { showInputDialog = false }
        )
    }

    if (showNumpad) {
        NumpadDialog(
            onAction = ::handleAction,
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
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = {
                            showSettings = false
                            connectTv()
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = RemoteColors.GradStart)
                    ) {
                        Text(if (connected) "Reconnect" else "Connect to TV")
                    }
                    OutlinedButton(
                        onClick = {
                            showSettings = false
                            remote?.close()
                            remote = null
                            connected = false
                            val updatedHosts = (prefs.getStringSet("paired_hosts", emptySet()) ?: emptySet()) - device.host
                            prefs.edit().putStringSet("paired_hosts", updatedHosts).apply()
                            paired = false
                            started = false
                            code = ""
                            status = "Ready to pair • Tap Start Pairing"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Re-pair TV (PIN)", color = RemoteColors.TextPrimary)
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
                            (context as? android.app.Activity)?.let {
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
                    TextButton(onClick = { handleAction(RemoteAction.POWER); showQuickActions = false }) {
                        Text("Toggle Power", color = RemoteColors.TextPrimary)
                    }
                    TextButton(onClick = { handleAction(RemoteAction.HOME); showQuickActions = false }) {
                        Text("Go Home", color = RemoteColors.TextPrimary)
                    }
                    TextButton(onClick = { handleAction(RemoteAction.MENU); showQuickActions = false }) {
                        Text("Open Menu", color = RemoteColors.TextPrimary)
                    }
                    TextButton(onClick = { handleAction(RemoteAction.MUTE); showQuickActions = false }) {
                        Text("Mute / Unmute", color = RemoteColors.TextPrimary)
                    }
                    TextButton(onClick = { showQuickActions = false; connectTv() }) {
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
            initialText = keyboardInitialText,
            fieldLabel = keyboardLabel,
            onSendText = { text ->
                if (connected) {
                    remote?.sendText(text)
                } else {
                    status = "Not connected • Tap settings to connect"
                }
            },
            onBackspace = { if (connected) remote?.sendBackspace() },
            onEnter = { if (connected) remote?.sendEnter() },
            onDismiss = {
                showKeyboardInfo = false
                keyboardInitialText = ""
                keyboardLabel = ""
            }
        )
    }
}
