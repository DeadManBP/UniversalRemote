package com.deadmanbp.universalremote

import android.content.Context
import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.launch

@Composable
fun GoogleTvRemoteScreen(context: Context, device: FoundDevice, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("android_tv_remote", Context.MODE_PRIVATE) }
    val hosts = remember { prefs.getStringSet("paired_hosts", emptySet())?.toSet() ?: emptySet() }
    var paired by remember { mutableStateOf(device.host in hosts) }
    var started by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(if (paired) "Paired identity saved" else "Not paired") }
    var busy by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var audioDeviceId by remember { mutableStateOf<Long?>(null) }
    var textInputReady by remember { mutableStateOf(false) }
    var typedText by remember { mutableStateOf("") }
    val identity = remember { AndroidTvIdentity.load(context) }
    var pairing by remember { mutableStateOf<AndroidTvPairing?>(null) }
    var remote by remember { mutableStateOf<AndroidTvRemote?>(null) }

    DisposableEffect(context) {
        val window = (context as? Activity)?.window
        if (window != null) WindowCompat.getInsetsController(window, window.decorView)
            .hide(WindowInsetsCompat.Type.navigationBars())
        onDispose {
            if (window != null) WindowCompat.getInsetsController(window, window.decorView)
                .show(WindowInsetsCompat.Type.navigationBars())
        }
    }

    DisposableEffect(device.host) {
        onDispose { pairing?.close(); remote?.close() }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(device.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("PHILIPS GOOGLE TV REMOTE", color = Color(0xFF92959E), fontSize = 10.sp)
            }
            Box(Modifier.size(10.dp).background(if (connected) Color(0xFF4CAF50) else Color(0xFFE04444), CircleShape))
        }
        Spacer(Modifier.height(12.dp))
        Text(status, color = Color(0xFF92959E), fontSize = 12.sp)

        if (!paired) {
            Spacer(Modifier.height(26.dp))
            Text("PAIR WITH YOUR TV", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Spacer(Modifier.height(10.dp))
            Text(
                if (started) "A six-character code should now be showing on your Philips TV."
                else "Pair once to authorize this phone. The certificate is saved in app storage.",
                color = Color(0xFF92959E), fontSize = 12.sp
            )
            Spacer(Modifier.height(16.dp))
            if (started) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { value -> code = value.uppercase().filter { it in "0123456789ABCDEF" }.take(6) },
                    label = { Text("TV pairing code") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        val session = pairing ?: return@Button
                        busy = true
                        scope.launch {
                            val result = session.finish(code)
                            busy = false
                            result.onSuccess {
                                paired = true
                                prefs.edit().putStringSet("paired_hosts", (hosts + device.host).toSet()).apply()
                                status = "Pairing successful. Connect to the TV."
                            }.onFailure { status = it.message ?: "Pairing failed" }
                        }
                    },
                    enabled = !busy && code.length == 6,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE04444))
                ) { Text(if (busy) "VERIFYING…" else "VERIFY PAIRING CODE") }
            } else {
                Button(
                    onClick = {
                        busy = true
                        val session = AndroidTvPairing(device.host, identity)
                        pairing = session
                        scope.launch {
                            val result = session.begin()
                            busy = false
                            result.onSuccess {
                                started = true
                                status = "Enter the code displayed on the TV"
                            }.onFailure { status = "Pairing could not start: " + (it.message ?: "unknown error") }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE04444))
                ) { Text(if (busy) "STARTING PAIRING…" else "START PAIRING") }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("●", color = if (connected) Color(0xFF4CAF50) else Color(0xFFE04444), fontSize = 12.sp)
                Spacer(Modifier.width(8.dp))
                Text(if (connected) "CONNECTED" else status, color = Color(0xFF92959E), fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1)
                Surface(
                    onClick = { remote?.sendKey(AndroidTvKey.POWER) },
                    shape = CircleShape,
                    color = Color(0xFF1B1D22),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("⏻", color = Color.White, fontSize = 25.sp)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(292.dp).background(Color(0xFF1B1D22), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        onClick = { remote?.sendKey(AndroidTvKey.OK) },
                        shape = CircleShape,
                        color = Color(0xFF303238),
                        modifier = Modifier.size(116.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("OK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        }
                    }
                    TvButton("⌃", Modifier.align(Alignment.TopCenter).padding(top = 13.dp).size(66.dp), shape = CircleShape) { remote?.sendKey(AndroidTvKey.UP) }
                    TvButton("‹", Modifier.align(Alignment.CenterStart).padding(start = 13.dp).size(58.dp), shape = CircleShape) { remote?.sendKey(AndroidTvKey.LEFT) }
                    TvButton("›", Modifier.align(Alignment.CenterEnd).padding(end = 13.dp).size(58.dp), shape = CircleShape) { remote?.sendKey(AndroidTvKey.RIGHT) }
                    TvButton("⌄", Modifier.align(Alignment.BottomCenter).padding(bottom = 13.dp).size(58.dp), shape = CircleShape) { remote?.sendKey(AndroidTvKey.DOWN) }
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton("←  BACK", Modifier.weight(1f).height(62.dp)) { remote?.sendKey(AndroidTvKey.BACK) }
                TvButton("⌂  HOME", Modifier.weight(1f).height(62.dp)) { remote?.sendKey(AndroidTvKey.HOME) }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvButton("MUTE", Modifier.weight(1f).height(62.dp)) { remote?.sendKey(AndroidTvKey.MUTE) }
                TvButton("VOL −", Modifier.weight(1f).height(62.dp)) { remote?.sendKey(AndroidTvKey.VOLUME_DOWN) }
                TvButton("VOL +", Modifier.weight(1f).height(62.dp)) { remote?.sendKey(AndroidTvKey.VOLUME_UP) }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvButton("PLAY", Modifier.weight(1f).height(46.dp)) { remote?.sendKey(AndroidTvKey.PLAY) }
                TvButton("PAUSE", Modifier.weight(1f).height(46.dp)) { remote?.sendKey(AndroidTvKey.PAUSE) }
                TvButton("SETTINGS", Modifier.weight(1.2f).height(46.dp)) { remote?.sendKey(AndroidTvKey.SETTINGS) }
            }
            Spacer(Modifier.height(14.dp))
            AppShortcutsRow(isSamsung = false) { app ->
                remote?.launchApp(app.googlePackage, app.googleAppLink)
                status = "Sent " + app.name + " launch request"
            }
            Spacer(Modifier.height(16.dp))
            Text("PHONE KEYBOARD", color = Color(0xFF92959E), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = typedText,
                onValueChange = { typedText = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = connected,
                singleLine = true,
                label = { Text("Type here, then send to TV") },
                placeholder = { Text(if (textInputReady) "TV text field is ready" else "Select a search or text box on TV first") }
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val sent = remote?.sendText(typedText) == true
                    if (sent) typedText = ""
                    status = if (sent) "Text sent to Google TV" else "No active TV text field"
                },
                enabled = connected && textInputReady && typedText.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF303238))
            ) { Text("SEND TEXT TO TV", fontWeight = FontWeight.Bold) }
            Text(
                if (textInputReady) "TV is ready for text input." else "Open a text field on the TV to enable sending.",
                color = Color(0xFF92959E), fontSize = 10.sp
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    busy = true
                    val client = AndroidTvRemote(device.host, identity, onDisconnected = { message ->
                        connected = false
                        status = message
                    }, onAudioDeviceChanged = { id -> audioDeviceId = id },
                        onTextFieldChanged = { readyForText -> textInputReady = readyForText })
                    remote?.close()
                    remote = client
                    scope.launch {
                        val result = client.connect()
                        busy = false
                        result.onSuccess {
                            connected = true
                            status = "Connected to Philips Google TV"
                        }.onFailure { status = "Connection failed: " + (it.message ?: "unknown error") }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(58.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE04444))
            ) { Text(if (busy) "CONNECTING…" else if (connected) "RECONNECT" else "CONNECT TO TV", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            Text("Your pairing certificate stays on this phone.", color = Color(0xFF92959E), fontSize = 10.sp)
        }
    }
}

@Composable
private fun TvButton(label: String, modifier: Modifier, accent: Boolean = false, shape: Shape = RoundedCornerShape(16.dp), onClick: () -> Unit) {
    Surface(
        modifier = modifier,
        onClick = onClick,
        shape = shape,
        color = if (accent) Color(0xFFE04444) else Color(0xFF1B1D22)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
}
