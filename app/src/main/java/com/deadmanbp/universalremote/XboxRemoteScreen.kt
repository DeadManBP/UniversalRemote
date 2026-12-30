package com.deadmanbp.universalremote

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
fun XboxRemoteScreen(
    context: Context,
    device: FoundDevice,
    onOpenDevicePicker: () -> Unit,
    onBack: () -> Unit
) {
    val prefs = remember { context.getSharedPreferences("remote_prefs", Context.MODE_PRIVATE) }
    val authManager = remember { XboxAuthManager(context) }
    var authState by remember { mutableStateOf(authManager.getState()) }
    var liveId by remember(device.host) {
        mutableStateOf(prefs.getString("xbox_live_id_${device.host}", "") ?: "")
    }
    var status by remember {
        mutableStateOf(
            if (authState.isSignedIn) "Connecting to Xbox…" else "Sign in with your Xbox account"
        )
    }
    var connected by remember { mutableStateOf(false) }
    var mediaState by remember { mutableStateOf(XboxMediaState()) }
    var showSettings by remember { mutableStateOf(false) }
    var showSignIn by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    val client = remember(device.host) {
        XboxRemoteClient(
            onStatus = { status = it },
            onConnected = { connected = it },
            onMediaState = { mediaState = it },
            onLiveId = { id ->
                liveId = id
                prefs.edit().putString("xbox_live_id_${device.host}", id).apply()
            }
        )
    }

    val authSupplier: () -> XboxAuthState? = {
        val res = authManager.ensureValidTokens()
        res.onSuccess { updated -> authState = updated }
        res.onFailure { err -> status = err.message ?: "Xbox sign-in required" }
        res.getOrNull()
    }

    fun connectWithAuth() {
        val current = authManager.getState()
        authState = current
        if (!current.isSignedIn) {
            status = "Sign in with your Xbox account"
            return
        }
        client.connect(
            host = device.host,
            savedLiveId = liveId,
            authSupplier = authSupplier
        )
    }

    LaunchedEffect(device.host) {
        if (authState.isSignedIn) {
            connectWithAuth()
        } else {
            showSignIn = true
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, device.host) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && !connected && !client.isConnecting() && authManager.getState().isSignedIn) {
                connectWithAuth()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            client.disconnect()
        }
    }

    RemoteAmbientBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            RemoteTopBar(
                deviceName = device.name,
                statusText = status,
                connected = connected,
                onSelectDevice = onOpenDevicePicker,
                onOpenSettings = { showSettings = true },
                onPower = {
                    if (connected) {
                        client.powerOff()
                    } else {
                        client.powerOnAndConnect(device.host, liveId, authSupplier = authSupplier)
                    }
                }
            )

            Spacer(Modifier.height(12.dp))

            if (!connected) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(RemoteColors.CardDark)
                        .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (!authState.isSignedIn) {
                            "Sign in with Xbox to connect"
                        } else if (liveId.isNotBlank()) {
                            "Console asleep or disconnected"
                        } else {
                            "Tap Reconnect to connect"
                        },
                        color = RemoteColors.TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    if (!authState.isSignedIn) {
                        TextButton(onClick = { showSignIn = true }) {
                            Text("Sign In", color = RemoteColors.ConnectedGreen, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        if (liveId.isNotBlank()) {
                            TextButton(onClick = {
                                client.powerOnAndConnect(device.host, liveId, authSupplier = authSupplier)
                            }) {
                                Text("Wake", color = RemoteColors.ConnectedGreen, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        TextButton(onClick = { connectWithAuth() }) {
                            Text("Reconnect", color = RemoteColors.GradEnd, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // Bumpers + View / Xbox Guide / Menu row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                XboxPillButton(
                    label = "LB",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.pressButton(XboxGamepadButtons.LEFT_SHOULDER)
                    }
                )
                XboxPillButton(
                    label = "View",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.pressButton(XboxGamepadButtons.VIEW)
                    }
                )
                // Glowing Xbox Guide button
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF102419))
                        .border(1.5.dp, RemoteColors.ConnectedGreen.copy(alpha = 0.7f), CircleShape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            client.pressButton(XboxGamepadButtons.NEXUS)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SportsEsports,
                        contentDescription = "Xbox Guide",
                        tint = RemoteColors.ConnectedGreen,
                        modifier = Modifier.size(26.dp)
                    )
                }
                XboxPillButton(
                    label = "Menu",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.pressButton(XboxGamepadButtons.MENU)
                    }
                )
                XboxPillButton(
                    label = "RB",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.pressButton(XboxGamepadButtons.RIGHT_SHOULDER)
                    }
                )
            }

            Spacer(Modifier.height(14.dp))

            // Face buttons: A / B / X / Y
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                XboxFaceButton(
                    letter = "A",
                    accent = Color(0xFF22D37A),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.pressButton(XboxGamepadButtons.A)
                    }
                )
                XboxFaceButton(
                    letter = "B",
                    accent = Color(0xFFE05260),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.pressButton(XboxGamepadButtons.B)
                    }
                )
                XboxFaceButton(
                    letter = "X",
                    accent = Color(0xFF3CC7FF),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.pressButton(XboxGamepadButtons.X)
                    }
                )
                XboxFaceButton(
                    letter = "Y",
                    accent = Color(0xFFF5B731),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.pressButton(XboxGamepadButtons.Y)
                    }
                )
            }

            Spacer(Modifier.height(20.dp))

            // D-Pad (Center OK sends A)
            CircularDPad(
                onAction = { action ->
                    val btn = when (action) {
                        RemoteAction.UP -> XboxGamepadButtons.DPAD_UP
                        RemoteAction.DOWN -> XboxGamepadButtons.DPAD_DOWN
                        RemoteAction.LEFT -> XboxGamepadButtons.DPAD_LEFT
                        RemoteAction.RIGHT -> XboxGamepadButtons.DPAD_RIGHT
                        RemoteAction.OK -> XboxGamepadButtons.A
                        else -> null
                    }
                    if (btn != null) {
                        client.pressButton(btn)
                    }
                }
            )

            Spacer(Modifier.height(18.dp))

            if (mediaState.title.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(RemoteColors.CardDark)
                        .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = RemoteColors.ConnectedGreen,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mediaState.title,
                            color = RemoteColors.TextPrimary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (mediaState.subtitle.isNotBlank()) {
                            Text(
                                text = mediaState.subtitle,
                                color = RemoteColors.TextMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // Extra Media Track Controls (Prev / Stop / Next)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                XboxMediaIconPill(
                    icon = Icons.Rounded.SkipPrevious,
                    label = "Prev",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.sendMediaCommand(XboxMediaCommands.PREVIOUS_TRACK)
                    }
                )
                XboxMediaIconPill(
                    icon = Icons.Rounded.Stop,
                    label = "Stop",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.sendMediaCommand(XboxMediaCommands.STOP)
                    }
                )
                XboxMediaIconPill(
                    icon = Icons.Rounded.SkipNext,
                    label = "Next",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        client.sendMediaCommand(XboxMediaCommands.NEXT_TRACK)
                    }
                )
            }

            Spacer(Modifier.height(12.dp))

            // Main Media & Volume Dock (Rewind / Play-Pause / Fast-Forward + Vol-/Mute/Vol+)
            MediaAndVolumeDock(
                onAction = { action ->
                    when (action) {
                        RemoteAction.REWIND -> client.sendMediaCommand(XboxMediaCommands.REWIND)
                        RemoteAction.PLAY_PAUSE -> client.sendMediaCommand(XboxMediaCommands.PLAY_PAUSE)
                        RemoteAction.FAST_FORWARD -> client.sendMediaCommand(XboxMediaCommands.FAST_FORWARD)
                        RemoteAction.VOLUME_DOWN -> client.sendStumpKey("btn.vol_down")
                        RemoteAction.MUTE -> client.sendStumpKey("btn.vol_mute")
                        RemoteAction.VOLUME_UP -> client.sendStumpKey("btn.vol_up")
                        else -> {}
                    }
                }
            )
        }
    }

    if (showSignIn) {
        XboxSignInDialog(
            authManager = authManager,
            onSuccess = { newState ->
                authState = newState
                showSignIn = false
                connectWithAuth()
            },
            onDismiss = { showSignIn = false }
        )
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            containerColor = RemoteColors.CardDark,
            titleContentColor = RemoteColors.TextPrimary,
            textContentColor = RemoteColors.TextMuted,
            title = { Text("Xbox Remote Settings", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Console: ${device.name}", color = RemoteColors.TextPrimary, fontSize = 14.sp)
                    Text("IP: ${device.host}:${device.port}", fontSize = 12.sp)
                    if (liveId.isNotBlank()) {
                        Text("Live ID: $liveId", fontSize = 12.sp)
                    }
                    Text(
                        text = if (authState.isSignedIn) {
                            "Signed in as: ${authState.gamertag.ifBlank { "Xbox Live Account" }}"
                        } else {
                            "Account: Not signed in"
                        },
                        color = if (authState.isSignedIn) RemoteColors.ConnectedGreen else RemoteColors.TextMuted,
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = {
                            showSettings = false
                            if (authState.isSignedIn) {
                                authManager.signOut()
                                authState = authManager.getState()
                                client.disconnect()
                                status = "Signed out • Sign in with Xbox"
                            } else {
                                showSignIn = true
                            }
                        },
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text(
                            text = if (authState.isSignedIn) "Sign Out Xbox Account" else "Sign In with Xbox",
                            color = if (authState.isSignedIn) RemoteColors.DisconnectedRed else RemoteColors.ConnectedGreen,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showSettings = false
                    connectWithAuth()
                }) {
                    Text("Reconnect", color = RemoteColors.GradEnd)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showSettings = false
                    onBack()
                }) {
                    Text("Disconnect", color = RemoteColors.TextMuted)
                }
            }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun XboxSignInDialog(
    authManager: XboxAuthManager,
    onSuccess: (XboxAuthState) -> Unit,
    onDismiss: () -> Unit
) {
    var session by remember { mutableStateOf<SisuAuthSession?>(null) }
    var loadingText by remember { mutableStateOf("Preparing Xbox sign-in…") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var completing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        Thread({
            val res = authManager.startSisuAuth()
            res.onSuccess { session = it }
            res.onFailure { errorText = it.message ?: "Failed to start Xbox sign-in" }
        }, "Xbox-Auth-Init").start()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.85f)
                .clip(RoundedCornerShape(22.dp))
                .background(RemoteColors.CardDark)
                .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(22.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.SportsEsports,
                        contentDescription = null,
                        tint = RemoteColors.ConnectedGreen,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Sign in with Xbox",
                        color = RemoteColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = RemoteColors.TextMuted)
                }
            }

            HorizontalDivider(color = RemoteColors.CardBorder)

            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val activeSession = session
                when {
                    errorText != null -> {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(errorText!!, color = RemoteColors.DisconnectedRed, fontSize = 13.sp)
                            Spacer(Modifier.height(12.dp))
                            TextButton(onClick = onDismiss) {
                                Text("Close", color = RemoteColors.GradEnd)
                            }
                        }
                    }
                    activeSession == null || completing -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = RemoteColors.ConnectedGreen)
                            Spacer(Modifier.height(12.dp))
                            Text(loadingText, color = RemoteColors.TextMuted, fontSize = 13.sp)
                        }
                    }
                    else -> {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                CookieManager.getInstance().setAcceptCookie(true)
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    webViewClient = object : WebViewClient() {
                                        private fun handleRedirect(url: String?): Boolean {
                                            if (url != null && url.startsWith(XboxAuthManager.REDIRECT_URI)) {
                                                if (!completing) {
                                                    completing = true
                                                    loadingText = "Finishing Xbox sign-in…"
                                                    Thread({
                                                        val res = authManager.completeSisuAuth(activeSession, url)
                                                        res.onSuccess { state ->
                                                            post { onSuccess(state) }
                                                        }
                                                        res.onFailure { err ->
                                                            post {
                                                                completing = false
                                                                errorText = err.message ?: "Sign-in failed"
                                                            }
                                                        }
                                                    }, "Xbox-Auth-Complete").start()
                                                }
                                                return true
                                            }
                                            return false
                                        }

                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean = handleRedirect(request?.url?.toString())

                                        override fun onPageStarted(
                                            view: WebView?,
                                            url: String?,
                                            favicon: Bitmap?
                                        ) {
                                            handleRedirect(url)
                                        }
                                    }
                                    loadUrl(activeSession.authUrl)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun XboxPillButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(RemoteColors.ButtonSurface)
            .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = RemoteColors.TextPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun XboxFaceButton(
    letter: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(RemoteColors.ButtonSurface)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = letter,
            color = accent,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp
        )
    }
}

@Composable
private fun XboxMediaIconPill(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(RemoteColors.ButtonSurface)
            .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = RemoteColors.TextPrimary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = RemoteColors.TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
