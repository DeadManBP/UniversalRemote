package com.deadmanbp.universalremote

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.Input
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

object RemoteColors {
    val BgBase = Color(0xFF0A0A0E)
    val CardDark = Color(0xFF14151D)
    val CardBorder = Color(0xFF252735)
    val ButtonSurface = Color(0xFF1B1C26)
    val TextPrimary = Color(0xFFF5F6FA)
    val TextMuted = Color(0xFF8C90A0)
    val ConnectedGreen = Color(0xFF22D37A)
    val PowerRing = Color(0xFF245746)
    val DisconnectedRed = Color(0xFFE05260)
    val GradStart = Color(0xFF9155FF)
    val GradMid = Color(0xFF6B7CFF)
    val GradEnd = Color(0xFF3CC7FF)

    val AccentGradient = Brush.linearGradient(
        colors = listOf(GradStart, GradMid, GradEnd),
        start = Offset(0f, 0f),
        end = Offset(300f, 300f)
    )
}

enum class RemoteAction {
    POWER, INPUT, HDMI_CYCLE,
    HDMI_1, HDMI_2, HDMI_3, HDMI_4,
    UP, DOWN, LEFT, RIGHT, OK,
    BACK, HOME, MENU,
    CHANNEL_UP, CHANNEL_DOWN,
    REWIND, PLAY_PAUSE, FAST_FORWARD,
    VOLUME_DOWN, MUTE, VOLUME_UP,
    NUM_0, NUM_1, NUM_2, NUM_3, NUM_4, NUM_5, NUM_6, NUM_7, NUM_8, NUM_9
}

data class StreamingApp(
    val id: String,
    val name: String,
    val samsungAppId: String,
    val androidAppLink: String,
    val fallbackSamsungIds: List<String> = emptyList()
)

val DefaultStreamingApps = listOf(
    StreamingApp("xbox", "Xbox", "", ""),
    StreamingApp("canadianiptv", "IPTV Canada", "", "market://launch?id=ca.canadianiptv.app"),
    StreamingApp("tivimate", "TiviMate", "", "market://launch?id=ar.tvplayer.tv"),
    StreamingApp("prime", "Prime Video", "3201910019365", "https://app.primevideo.com"),
    StreamingApp("disney", "Disney+", "3201901017640", "https://www.disneyplus.com"),
    StreamingApp("spotify", "Spotify", "3201606009684", "https://open.spotify.com")
)

val SamsungStreamingApps = listOf(
    StreamingApp("plex", "Plex", "3201512006963", "https://app.plex.tv"),
    StreamingApp("pluto", "Pluto TV", "3201808016802", ""),
    StreamingApp("tubi", "Tubi", "3201504001965", ""),
    StreamingApp("netflix", "Netflix", "3201907018807", "https://www.netflix.com", listOf("11101200001")),
    StreamingApp("prime", "Prime Video", "3201910019365", "https://app.primevideo.com", listOf("3201512006785")),
    StreamingApp("disney", "Disney+", "3201901017640", "https://www.disneyplus.com")
)

@Composable
fun RemoteAmbientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RemoteColors.BgBase)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF472A7C).copy(alpha = 0.42f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.45f, size.height * 0.04f),
                    radius = size.width * 0.95f
                ),
                center = Offset(size.width * 0.45f, size.height * 0.04f),
                radius = size.width * 0.95f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF155666).copy(alpha = 0.34f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.92f, size.height * 0.95f),
                    radius = size.width * 0.8f
                ),
                center = Offset(size.width * 0.92f, size.height * 0.95f),
                radius = size.width * 0.8f
            )
        }
        content()
    }
}

@Composable
fun RemoteTopBar(
    deviceName: String,
    statusText: String,
    connected: Boolean,
    onSelectDevice: () -> Unit,
    onOpenSettings: () -> Unit,
    onPower: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val dotColor by animateColorAsState(
        targetValue = if (connected) RemoteColors.ConnectedGreen else RemoteColors.TextMuted,
        label = "statusDot"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onSelectDevice)
                .padding(vertical = 6.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "Select TV",
                tint = RemoteColors.TextMuted,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column {
                Text(
                    text = deviceName,
                    color = RemoteColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(dotColor, CircleShape)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = statusText,
                        color = RemoteColors.TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(Modifier.width(8.dp))

        IconButton(
            onClick = onOpenSettings,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = "Settings",
                tint = RemoteColors.TextMuted,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(Modifier.width(6.dp))

        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color(0xFF13181B))
                .border(
                    width = 1.2.dp,
                    color = if (connected) RemoteColors.ConnectedGreen.copy(alpha = 0.55f) else RemoteColors.PowerRing,
                    shape = CircleShape
                )
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onPower()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.PowerSettingsNew,
                contentDescription = "Power",
                tint = RemoteColors.ConnectedGreen,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun AppLauncherRow(
    apps: List<StreamingApp>,
    onLaunchApp: (StreamingApp) -> Unit,
    onCustomize: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(apps, key = { it.id }) { app ->
            AppTile(app = app) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onLaunchApp(app)
            }
        }
        item {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(RemoteColors.ButtonSurface)
                    .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(14.dp))
                    .clickable(onClick = onCustomize),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "More apps",
                    tint = RemoteColors.TextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun AppTile(app: StreamingApp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .size(50.dp)
            .clip(shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        when (app.id) {
            "youtube" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.White, shape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(30.dp)
                            .height(21.dp)
                            .background(Color(0xFFFF0000), RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "YouTube",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            "netflix" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF09090C), shape)
                        .border(1.dp, Color(0xFF22232D), shape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "N",
                        color = Color(0xFFE50914),
                        fontWeight = FontWeight.Black,
                        fontSize = 26.sp
                    )
                }
            }
            "prime" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xFF0096D6), Color(0xFF0066CC))
                            ),
                            shape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "prime",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            lineHeight = 10.sp
                        )
                        Text(
                            text = "video",
                            color = Color.White.copy(alpha = 0.92f),
                            fontWeight = FontWeight.Medium,
                            fontSize = 9.sp,
                            lineHeight = 9.sp
                        )
                    }
                }
            }
            "disney" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF052036), Color(0xFF0B697C))
                            ),
                            shape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Disney+",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                }
            }
            "spotify" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF07090B), shape)
                        .border(1.dp, Color(0xFF1A2A20), shape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .background(Color(0xFF1ED760), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.size(18.dp)) {
                            val stroke = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round)
                            drawArc(
                                color = Color(0xFF07090B),
                                startAngle = 225f,
                                sweepAngle = 90f,
                                useCenter = false,
                                topLeft = Offset(0f, size.height * 0.15f),
                                size = size,
                                style = stroke
                            )
                            drawArc(
                                color = Color(0xFF07090B),
                                startAngle = 225f,
                                sweepAngle = 90f,
                                useCenter = false,
                                topLeft = Offset(size.width * 0.12f, size.height * 0.36f),
                                size = size * 0.76f,
                                style = stroke
                            )
                            drawArc(
                                color = Color(0xFF07090B),
                                startAngle = 225f,
                                sweepAngle = 90f,
                                useCenter = false,
                                topLeft = Offset(size.width * 0.24f, size.height * 0.56f),
                                size = size * 0.52f,
                                style = stroke
                            )
                        }
                    }
                }
            }
            "plex" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF14151A), shape)
                        .border(1.dp, Color(0xFFE5A00D).copy(alpha = 0.5f), shape),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "plex",
                            color = Color.White,
                            fontWeight = FontWeight.Black,
                            fontSize = 14.sp
                        )
                        Text(
                            text = ">",
                            color = Color(0xFFE5A00D),
                            fontWeight = FontWeight.Black,
                            fontSize = 16.sp
                        )
                    }
                }
            }
            "pluto" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0A0A0D), shape)
                        .border(1.dp, Color(0xFFFFDE00).copy(alpha = 0.45f), shape),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "pluto",
                            color = Color(0xFFFFDE00),
                            fontWeight = FontWeight.Black,
                            fontSize = 12.sp,
                            lineHeight = 12.sp
                        )
                        Text(
                            text = "tv",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp,
                            lineHeight = 9.sp
                        )
                    }
                }
            }
            "tubi" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF5D13E7), Color(0xFFFF4D2D))
                            ),
                            shape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "tubi",
                        color = Color.White,
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp
                    )
                }
            }
            "xbox" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF107C10), Color(0xFF0A4D0A))
                            ),
                            shape
                        )
                        .border(1.dp, Color(0xFF2BB62B).copy(alpha = 0.5f), shape),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.SportsEsports,
                            contentDescription = "Xbox",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "XBOX",
                            color = Color.White,
                            fontWeight = FontWeight.Black,
                            fontSize = 8.sp,
                            letterSpacing = 0.6.sp
                        )
                    }
                }
            }
            "canadianiptv" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFFD80621), Color(0xFF7D0414))
                            ),
                            shape
                        )
                        .border(1.dp, Color(0xFFFF4D64).copy(alpha = 0.45f), shape),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "IPTV",
                            color = Color.White,
                            fontWeight = FontWeight.Black,
                            fontSize = 12.sp,
                            lineHeight = 12.sp
                        )
                        Text(
                            text = "CANADA",
                            color = Color.White.copy(alpha = 0.9f),
                            fontWeight = FontWeight.Bold,
                            fontSize = 6.5.sp,
                            letterSpacing = 0.5.sp,
                            lineHeight = 7.sp
                        )
                    }
                }
            }
            "tivimate" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF0D253F), Color(0xFF155384))
                            ),
                            shape
                        )
                        .border(1.dp, Color(0xFF3CC7FF).copy(alpha = 0.5f), shape),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Tivi",
                            color = Color(0xFF3CC7FF),
                            fontWeight = FontWeight.Black,
                            fontSize = 12.sp,
                            lineHeight = 12.sp
                        )
                        Text(
                            text = "MATE",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 7.5.sp,
                            letterSpacing = 0.6.sp,
                            lineHeight = 8.sp
                        )
                    }
                }
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(RemoteColors.ButtonSurface, shape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(app.name.take(2), color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

enum class NavigationMode { DPAD, TOUCHPAD, MOUSE }

@Composable
fun ModeAndToolBar(
    mode: NavigationMode,
    onSelectMode: (NavigationMode) -> Unit,
    onOpenKeyboard: () -> Unit,
    onOpenNumpad: () -> Unit,
    onOpenQuickActions: () -> Unit,
    onOpenInput: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // D-pad / Touchpad / Mouse segmented pill
        Row(
            modifier = Modifier
                .height(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(RemoteColors.CardDark)
                .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(14.dp))
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ModeSegment(
                selected = mode == NavigationMode.DPAD,
                icon = Icons.Rounded.ControlCamera,
                description = "D-Pad mode",
                onClick = { onSelectMode(NavigationMode.DPAD) }
            )
            Spacer(Modifier.width(2.dp))
            ModeSegment(
                selected = mode == NavigationMode.TOUCHPAD,
                icon = Icons.Rounded.TouchApp,
                description = "Touchpad mode",
                onClick = { onSelectMode(NavigationMode.TOUCHPAD) }
            )
            Spacer(Modifier.width(2.dp))
            ModeSegment(
                selected = mode == NavigationMode.MOUSE,
                icon = Icons.Rounded.Mouse,
                description = "Virtual mouse mode",
                onClick = { onSelectMode(NavigationMode.MOUSE) }
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ToolSquareButton(Icons.Rounded.Keyboard, "Keyboard", onOpenKeyboard)
            ToolSquareButton(Icons.Rounded.Dialpad, "Numpad", onOpenNumpad)
            ToolSquareButton(Icons.Rounded.Bolt, "Quick Actions", onOpenQuickActions)
            ToolSquareButton(Icons.AutoMirrored.Rounded.Input, "Input / Xbox", onOpenInput)
        }
    }
}

@Composable
private fun ModeSegment(
    selected: Boolean,
    icon: ImageVector,
    description: String,
    onClick: () -> Unit
) {
    val bgModifier = if (selected) {
        Modifier.background(RemoteColors.AccentGradient, RoundedCornerShape(11.dp))
    } else {
        Modifier
    }
    Box(
        modifier = Modifier
            .width(36.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(11.dp))
            .then(bgModifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (selected) Color.White else RemoteColors.TextMuted,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun ToolSquareButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(RemoteColors.CardDark)
            .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(12.dp))
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = RemoteColors.TextMuted,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
fun CircularDPad(
    onAction: (RemoteAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    fun trigger(action: RemoteAction) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        onAction(action)
    }

    Box(
        modifier = modifier
            .size(258.dp)
            .shadow(24.dp, CircleShape, ambientColor = Color.Black, spotColor = Color(0xFF4F348C))
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF282A38), Color(0xFF15161E), Color(0xFF0E0F15)),
                    radius = 420f
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF3E4257), Color(0xFF191B24))
                ),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        // Up
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
                .size(68.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { trigger(RemoteAction.UP) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowUp,
                contentDescription = "Up",
                tint = RemoteColors.TextPrimary,
                modifier = Modifier.size(30.dp)
            )
        }

        // Down
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
                .size(68.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { trigger(RemoteAction.DOWN) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "Down",
                tint = RemoteColors.TextPrimary,
                modifier = Modifier.size(30.dp)
            )
        }

        // Left
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 12.dp)
                .size(68.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { trigger(RemoteAction.LEFT) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = "Left",
                tint = RemoteColors.TextPrimary,
                modifier = Modifier.size(30.dp)
            )
        }

        // Right
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp)
                .size(68.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { trigger(RemoteAction.RIGHT) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "Right",
                tint = RemoteColors.TextPrimary,
                modifier = Modifier.size(30.dp)
            )
        }

        // Center OK Button
        Box(
            modifier = Modifier
                .size(98.dp)
                .shadow(
                    elevation = 20.dp,
                    shape = CircleShape,
                    ambientColor = RemoteColors.GradStart,
                    spotColor = RemoteColors.GradEnd
                )
                .clip(CircleShape)
                .background(RemoteColors.AccentGradient)
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.45f), Color.Transparent)
                    ),
                    shape = CircleShape
                )
                .clickable { trigger(RemoteAction.OK) },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "OK",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 23.sp,
                letterSpacing = 1.sp
            )
        }
    }
}

@Composable
fun TouchpadSurface(
    onAction: (RemoteAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val threshold = 64f

    Box(
        modifier = modifier
            .size(width = 270.dp, height = 258.dp)
            .clip(RoundedCornerShape(32.dp))
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF212330), Color(0xFF13141C)),
                    radius = 420f
                )
            )
            .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(32.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onAction(RemoteAction.OK)
                    }
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = {
                        dragX = 0f
                        dragY = 0f
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        dragX += dragAmount.x
                        dragY += dragAmount.y
                        if (abs(dragX) > threshold || abs(dragY) > threshold) {
                            if (abs(dragX) > abs(dragY)) {
                                onAction(if (dragX > 0) RemoteAction.RIGHT else RemoteAction.LEFT)
                            } else {
                                onAction(if (dragY > 0) RemoteAction.DOWN else RemoteAction.UP)
                            }
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            dragX = 0f
                            dragY = 0f
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.TouchApp,
                contentDescription = null,
                tint = RemoteColors.TextMuted.copy(alpha = 0.5f),
                modifier = Modifier.size(34.dp)
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Swipe to navigate • Tap for OK",
                color = RemoteColors.TextMuted,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
fun NavigationPillBar(
    onAction: (RemoteAction) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    fun trigger(action: RemoteAction) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onAction(action)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(RemoteColors.CardDark)
            .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(22.dp))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        NavIconItem(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Back") { trigger(RemoteAction.BACK) }
        NavIconItem(Icons.Rounded.Home, "Home") { trigger(RemoteAction.HOME) }
        NavIconItem(Icons.Rounded.Menu, "Menu") { trigger(RemoteAction.MENU) }
        NavChannelItem("CH", Icons.Rounded.KeyboardArrowDown, "Channel Down") { trigger(RemoteAction.CHANNEL_DOWN) }
        NavChannelItem("CH", Icons.Rounded.KeyboardArrowUp, "Channel Up") { trigger(RemoteAction.CHANNEL_UP) }
    }
}

@Composable
private fun RowScope.NavIconItem(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = RemoteColors.TextPrimary,
            modifier = Modifier.size(23.dp)
        )
    }
}

@Composable
private fun RowScope.NavChannelItem(
    label: String,
    icon: ImageVector,
    description: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(
            text = label,
            color = RemoteColors.TextPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp
        )
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = RemoteColors.TextPrimary,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
fun MediaAndVolumeDock(
    onAction: (RemoteAction) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    fun trigger(action: RemoteAction) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onAction(action)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(RemoteColors.CardDark)
            .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(26.dp))
    ) {
        // Media Transport Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 18.dp, horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(RemoteColors.ButtonSurface)
                    .border(1.dp, RemoteColors.CardBorder, CircleShape)
                    .clickable { trigger(RemoteAction.REWIND) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.FastRewind,
                    contentDescription = "Rewind",
                    tint = RemoteColors.TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(64.dp)
                    .shadow(
                        elevation = 16.dp,
                        shape = CircleShape,
                        ambientColor = RemoteColors.GradStart,
                        spotColor = RemoteColors.GradEnd
                    )
                    .clip(CircleShape)
                    .background(RemoteColors.AccentGradient)
                    .clickable { trigger(RemoteAction.PLAY_PAUSE) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Play / Pause",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(RemoteColors.ButtonSurface)
                    .border(1.dp, RemoteColors.CardBorder, CircleShape)
                    .clickable { trigger(RemoteAction.FAST_FORWARD) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.FastForward,
                    contentDescription = "Fast Forward",
                    tint = RemoteColors.TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        HorizontalDivider(color = RemoteColors.CardBorder.copy(alpha = 0.7f), thickness = 1.dp)

        // Volume Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable { trigger(RemoteAction.VOLUME_DOWN) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Remove,
                    contentDescription = "Volume Down",
                    tint = RemoteColors.TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(22.dp)
                    .background(RemoteColors.CardBorder)
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable { trigger(RemoteAction.MUTE) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = "Mute",
                    tint = RemoteColors.TextPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(22.dp)
                    .background(RemoteColors.CardBorder)
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable { trigger(RemoteAction.VOLUME_UP) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Volume Up",
                    tint = RemoteColors.TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
fun NumpadDialog(
    onAction: (RemoteAction) -> Unit,
    onDismiss: () -> Unit
) {
    val rows = listOf(
        listOf("1" to RemoteAction.NUM_1, "2" to RemoteAction.NUM_2, "3" to RemoteAction.NUM_3),
        listOf("4" to RemoteAction.NUM_4, "5" to RemoteAction.NUM_5, "6" to RemoteAction.NUM_6),
        listOf("7" to RemoteAction.NUM_7, "8" to RemoteAction.NUM_8, "9" to RemoteAction.NUM_9)
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RemoteColors.CardDark,
        titleContentColor = RemoteColors.TextPrimary,
        title = { Text("Numpad", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { (label, action) ->
                            NumpadKey(label, Modifier.weight(1f)) { onAction(action) }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    NumpadKey("Back", Modifier.weight(1f)) { onAction(RemoteAction.BACK) }
                    NumpadKey("0", Modifier.weight(1f)) { onAction(RemoteAction.NUM_0) }
                    NumpadKey("OK", Modifier.weight(1f), accent = true) { onAction(RemoteAction.OK) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = RemoteColors.GradEnd)
            }
        }
    )
}

@Composable
private fun NumpadKey(
    label: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    val bgModifier = if (accent) {
        Modifier.background(RemoteColors.AccentGradient, RoundedCornerShape(14.dp))
    } else {
        Modifier
            .background(RemoteColors.ButtonSurface, RoundedCornerShape(14.dp))
            .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(14.dp))
    }
    Box(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(14.dp))
            .then(bgModifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = if (label.length == 1) 18.sp else 13.sp
        )
    }
}

@Composable
fun DevicePickerDialog(
    devices: List<FoundDevice>,
    selectedDevice: FoundDevice?,
    scanning: Boolean,
    discoveryStatus: String,
    onScan: () -> Unit,
    onSelect: (FoundDevice) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RemoteColors.CardDark,
        titleContentColor = RemoteColors.TextPrimary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Tv, contentDescription = null, tint = RemoteColors.GradEnd)
                Spacer(Modifier.width(10.dp))
                Text("Select TV", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(discoveryStatus, color = RemoteColors.TextMuted, fontSize = 12.sp)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(RemoteColors.AccentGradient)
                        .clickable(enabled = !scanning, onClick = onScan),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (scanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = Color.White,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.WifiFind,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (scanning) "Scanning Network…" else "Find My TVs",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }

                if (devices.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No TVs found yet. Tap Find My TVs to scan.",
                            color = RemoteColors.TextMuted,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    devices.forEach { device ->
                        val isSelected = selectedDevice?.host == device.host
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(RemoteColors.ButtonSurface)
                                .border(
                                    1.dp,
                                    if (isSelected) RemoteColors.GradEnd else RemoteColors.CardBorder,
                                    RoundedCornerShape(14.dp)
                                )
                                .clickable { onSelect(device) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (device.type.contains("Xbox", ignoreCase = true)) {
                                    Icons.Rounded.SportsEsports
                                } else {
                                    Icons.Rounded.Tv
                                },
                                contentDescription = null,
                                tint = if (isSelected) RemoteColors.GradEnd else RemoteColors.TextMuted,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = device.name,
                                    color = RemoteColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                )
                                Text(
                                    text = "${device.type} • ${device.host}:${device.port}",
                                    color = RemoteColors.TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = RemoteColors.ConnectedGreen,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                var showAddIp by remember { mutableStateOf(false) }
                TextButton(onClick = { showAddIp = true }) {
                    Text("Add by IP", color = RemoteColors.TextPrimary)
                }
                TextButton(onClick = onDismiss) {
                    Text("Done", color = RemoteColors.GradEnd)
                }
                if (showAddIp) {
                    AddTvByIpDialog(
                        onAdd = { device ->
                            showAddIp = false
                            onSelect(device)
                        },
                        onDismiss = { showAddIp = false }
                    )
                }
            }
        }
    )
}

@Composable
fun AddTvByIpDialog(
    onAdd: (FoundDevice) -> Unit,
    onDismiss: () -> Unit
) {
    var ip by remember { mutableStateOf("192.168.2.23") }
    var name by remember { mutableStateOf("") }
    var isSamsung by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RemoteColors.CardDark,
        titleContentColor = RemoteColors.TextPrimary,
        title = { Text("Add TV by IP", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = ip,
                    onValueChange = { ip = it.trim() },
                    label = { Text("TV IP Address") },
                    singleLine = true,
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
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name (optional)") },
                    singleLine = true,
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSamsung) RemoteColors.GradStart else RemoteColors.ButtonSurface)
                            .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(12.dp))
                            .clickable { isSamsung = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Samsung TV", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (!isSamsung) RemoteColors.GradStart else RemoteColors.ButtonSurface)
                            .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(12.dp))
                            .clickable { isSamsung = false },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Google TV", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = ip.isNotBlank(),
                onClick = {
                    val label = name.trim().ifBlank { if (isSamsung) "Samsung TV" else "Google TV" }
                    val type = if (isSamsung) "Samsung Tizen" else "Google TV"
                    val port = if (isSamsung) 8002 else 6466
                    onAdd(FoundDevice(label, type, ip.trim(), port))
                }
            ) {
                Text("Connect", color = RemoteColors.GradEnd, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = RemoteColors.TextMuted)
            }
        }
    )
}

@Composable
fun InputSwitcherDialog(
    xboxHdmiPort: Int,
    onSelectXboxPort: (Int) -> Unit,
    onAction: (RemoteAction) -> Unit,
    onDismiss: () -> Unit
) {
    val hdmiActions = listOf(
        1 to RemoteAction.HDMI_1,
        2 to RemoteAction.HDMI_2,
        3 to RemoteAction.HDMI_3,
        4 to RemoteAction.HDMI_4
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RemoteColors.CardDark,
        titleContentColor = RemoteColors.TextPrimary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.Input, contentDescription = null, tint = RemoteColors.GradEnd)
                Spacer(Modifier.width(10.dp))
                Text("TV Input & Xbox", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(RemoteColors.AccentGradient)
                            .clickable {
                                onAction(RemoteAction.INPUT)
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Source Menu",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(RemoteColors.ButtonSurface)
                            .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(14.dp))
                            .clickable {
                                onAction(RemoteAction.HDMI_CYCLE)
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "TV / Cycle HDMI",
                            color = RemoteColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF107C10), Color(0xFF0A4D0A))
                            )
                        )
                        .clickable {
                            val action = hdmiActions.firstOrNull { it.first == xboxHdmiPort }?.second ?: RemoteAction.HDMI_1
                            onAction(action)
                            onDismiss()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.SportsEsports, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Switch to Xbox (HDMI $xboxHdmiPort)",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }

                Text(
                    text = "Direct HDMI Inputs",
                    color = RemoteColors.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    hdmiActions.forEach { (port, action) ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(RemoteColors.ButtonSurface)
                                .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(12.dp))
                                .clickable {
                                    onAction(action)
                                    onDismiss()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "HDMI $port",
                                color = RemoteColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                Text(
                    text = "Xbox HDMI Port (for Xbox button)",
                    color = RemoteColors.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    (1..4).forEach { port ->
                        val isSelected = port == xboxHdmiPort
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSelected) Color(0xFF107C10) else RemoteColors.ButtonSurface)
                                .border(
                                    1.dp,
                                    if (isSelected) Color(0xFF2BB62B) else RemoteColors.CardBorder,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { onSelectXboxPort(port) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "$port",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = RemoteColors.GradEnd)
            }
        }
    )
}

@Composable
fun VirtualMouseSurface(
    statusLabel: String,
    statusActionNeeded: Boolean = false,
    onStatusClick: (() -> Unit)? = null,
    onMove: (dx: Int, dy: Int) -> Unit,
    onLeftClick: () -> Unit,
    onRightClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(258.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF212330), Color(0xFF13141C)),
                    radius = 520f
                )
            )
            .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(28.dp))
    ) {
        // Trackpad area
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLeftClick()
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val dx = (dragAmount.x * 1.15f).toInt()
                        val dy = (dragAmount.y * 1.15f).toInt()
                        if (dx != 0 || dy != 0) {
                            onMove(dx, dy)
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Rounded.Mouse,
                    contentDescription = null,
                    tint = RemoteColors.TextMuted.copy(alpha = 0.55f),
                    modifier = Modifier.size(32.dp)
                )
                Spacer(Modifier.height(8.dp))
                if (onStatusClick != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (statusActionNeeded) RemoteColors.GradStart.copy(alpha = 0.28f)
                                else RemoteColors.ButtonSurface
                            )
                            .border(
                                1.dp,
                                if (statusActionNeeded) RemoteColors.GradEnd else RemoteColors.CardBorder,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable(onClick = onStatusClick)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = statusLabel,
                            color = if (statusActionNeeded) Color.White else RemoteColors.TextMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                } else {
                    Text(
                        text = statusLabel,
                        color = RemoteColors.TextMuted,
                        fontSize = 12.sp
                    )
                }
            }
        }

        HorizontalDivider(color = RemoteColors.CardBorder.copy(alpha = 0.7f), thickness = 1.dp)

        // Left / Right mouse buttons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onLeftClick()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Left Click",
                    color = RemoteColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(22.dp)
                    .background(RemoteColors.CardBorder)
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onRightClick()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Right Click",
                    color = RemoteColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun BluetoothMouseDialog(
    hasPermission: Boolean,
    bluetoothEnabled: Boolean,
    connectedDeviceName: String?,
    statusText: String,
    bondedDevices: List<Pair<String, android.bluetooth.BluetoothDevice>>,
    onRequestPermission: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onConnectDevice: (android.bluetooth.BluetoothDevice) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RemoteColors.CardDark,
        titleContentColor = RemoteColors.TextPrimary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Mouse, contentDescription = null, tint = RemoteColors.GradEnd)
                Spacer(Modifier.width(10.dp))
                Text("Bluetooth Virtual Mouse", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(statusText, color = RemoteColors.TextMuted, fontSize = 12.sp)

                if (!hasPermission) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(RemoteColors.AccentGradient)
                            .clickable(onClick = onRequestPermission),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Grant Bluetooth Permission", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                } else if (!bluetoothEnabled) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(RemoteColors.AccentGradient)
                            .clickable(onClick = onOpenBluetoothSettings),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Turn On Bluetooth", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                } else {
                    if (connectedDeviceName != null) {
                        OutlinedButton(
                            onClick = onDisconnect,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Disconnect ($connectedDeviceName)", color = RemoteColors.TextPrimary)
                        }
                    }

                    Text(
                        text = "Select your paired TV. If connected with no cursor, unpair this phone on the TV and pair again while Mouse mode is open.",
                        color = RemoteColors.TextMuted,
                        fontSize = 12.sp
                    )

                    if (bondedDevices.isEmpty()) {
                        Text(
                            text = "No paired Bluetooth devices found.",
                            color = RemoteColors.TextMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        bondedDevices.forEach { (name, device) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(RemoteColors.ButtonSurface)
                                    .border(1.dp, RemoteColors.CardBorder, RoundedCornerShape(12.dp))
                                    .clickable {
                                        onConnectDevice(device)
                                        onDismiss()
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Tv, contentDescription = null, tint = RemoteColors.GradEnd, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(name, color = RemoteColors.TextPrimary, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    TextButton(
                        onClick = onOpenBluetoothSettings,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Open Bluetooth Settings", color = RemoteColors.GradEnd)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = RemoteColors.GradEnd)
            }
        }
    )
}

@Composable
fun KeyboardInputDialog(
    initialText: String = "",
    fieldLabel: String = "",
    onSendText: (String) -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RemoteColors.CardDark,
        titleContentColor = RemoteColors.TextPrimary,
        title = {
            Text(
                text = if (fieldLabel.isNotBlank()) "Keyboard • $fieldLabel" else "TV Keyboard",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Type text below and tap Send to enter it on your TV screen.",
                    color = RemoteColors.TextMuted,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    placeholder = { Text("Type here…", color = RemoteColors.TextMuted) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (text.isNotEmpty()) {
                                onSendText(text)
                            }
                        }
                    ),
                    trailingIcon = {
                        if (text.isNotEmpty()) {
                            IconButton(onClick = { text = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = RemoteColors.TextMuted)
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = RemoteColors.TextPrimary,
                        unfocusedTextColor = RemoteColors.TextPrimary,
                        focusedBorderColor = RemoteColors.GradEnd,
                        unfocusedBorderColor = RemoteColors.CardBorder,
                        cursorColor = RemoteColors.GradEnd
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onBackspace,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Backspace,
                            contentDescription = "Backspace",
                            tint = RemoteColors.TextPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Backsp", color = RemoteColors.TextPrimary, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            onEnter()
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Enter / Go", color = RemoteColors.GradEnd, fontSize = 12.sp)
                    }
                }
                Button(
                    onClick = {
                        if (text.isNotEmpty()) {
                            onSendText(text)
                        }
                    },
                    enabled = text.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = RemoteColors.GradStart)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Send Text")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = RemoteColors.TextMuted)
            }
        }
    )
}

