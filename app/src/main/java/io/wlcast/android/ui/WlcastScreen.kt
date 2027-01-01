package io.wlcast.android.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.wlcast.android.session.ConnectionStatus
import io.wlcast.android.session.WlcastSessionViewModel
import uniffi.wlcast_ffi.FfiWindowMeta

private const val BTN_LEFT: UInt = 0x110u

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WlcastScreen(viewModel: WlcastSessionViewModel) {
    val state by viewModel.uiState.collectAsState()
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    var showAppsSheet by remember { mutableStateOf(false) }
    var textDraft by remember { mutableStateOf("") }

    val screenW = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val screenH = with(density) { configuration.screenHeightDp.dp.roundToPx() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val dotColor = when (state.status) {
                            ConnectionStatus.CONNECTED -> Color(0xFF22C55E)
                            ConnectionStatus.CONNECTING -> Color(0xFFF59E0B)
                            ConnectionStatus.ERROR -> Color(0xFFEF4444)
                            ConnectionStatus.DISCONNECTED -> Color(0xFF64748B)
                        }
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "wlcast",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    if (state.status == ConnectionStatus.CONNECTED) {
                        IconButton(onClick = { viewModel.syncClipboardToRemote() }) {
                            Icon(Icons.Default.ContentPaste, contentDescription = "Sync clipboard")
                        }
                        IconButton(
                            onClick = {
                                viewModel.requestAppList()
                                showAppsSheet = true
                            },
                        ) {
                            Icon(Icons.Default.Apps, contentDescription = "Remote apps")
                        }
                        IconButton(onClick = { viewModel.disconnect() }) {
                            Icon(Icons.Default.LinkOff, contentDescription = "Disconnect")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (state.status != ConnectionStatus.CONNECTED) {
                ConnectionForm(
                    serverAddr = state.serverAddr,
                    authToken = state.authToken,
                    statusMessage = state.statusMessage,
                    isConnecting = state.status == ConnectionStatus.CONNECTING,
                    onServerAddrChange = viewModel::updateServerAddr,
                    onAuthTokenChange = viewModel::updateAuthToken,
                    onConnect = { viewModel.connect(screenW, screenH, density.density) },
                )
            } else {
                if (state.windows.isNotEmpty()) {
                    WindowStrip(
                        windows = state.windows,
                        selectedId = state.selectedWindowId,
                        onSelect = viewModel::selectWindow,
                        onClose = viewModel::closeWindow,
                    )
                }

                val selectedWindow = state.windows.firstOrNull { it.winId == state.selectedWindowId }
                val selectedFrame = state.selectedWindowId?.let { state.frames[it] }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color(0xFF0F172A)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selectedWindow != null && selectedFrame != null) {
                        RemoteWindowSurface(
                            window = selectedWindow,
                            bitmap = selectedFrame,
                            onPointerMove = { x, y ->
                                viewModel.sendPointerMove(selectedWindow.winId, x, y)
                            },
                            onPointerButton = { pressed ->
                                viewModel.sendPointerButton(selectedWindow.winId, BTN_LEFT, pressed)
                            },
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (state.windows.isEmpty()) {
                                    "Connected — launch an app from the top-right menu"
                                } else {
                                    "Waiting for H.264 keyframe…"
                                },
                                color = Color(0xFFCBD5E1),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = {
                                    viewModel.requestAppList()
                                    showAppsSheet = true
                                },
                            ) {
                                Icon(Icons.Default.Apps, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Open Remote Apps")
                            }
                        }
                    }
                }

                if (selectedWindow != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = textDraft,
                            onValueChange = { textDraft = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text("Send text to ${selectedWindow.title.ifEmpty { "window" }}") },
                        )
                        Spacer(Modifier.width(6.dp))
                        IconButton(
                            onClick = {
                                viewModel.sendText(selectedWindow.winId, textDraft)
                                textDraft = ""
                            },
                        ) {
                            Icon(Icons.Default.Send, contentDescription = "Send text")
                        }
                    }
                }
            }
        }
    }

    if (showAppsSheet) {
        ModalBottomSheet(onDismissRequest = { showAppsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text("Remote Linux Applications", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                if (state.remoteApps.isEmpty()) {
                    Text(
                        text = "No remote apps reported yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    LazyColumn(modifier = Modifier.height(360.dp)) {
                        items(state.remoteApps, key = { it.id }) { app ->
                            Surface(
                                onClick = {
                                    viewModel.launchApp(app.id)
                                    showAppsSheet = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(vertical = 10.dp)) {
                                    Text(app.name, style = MaterialTheme.typography.bodyLarge)
                                    if (app.genericName.isNotEmpty()) {
                                        Text(
                                            app.genericName,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionForm(
    serverAddr: String,
    authToken: String,
    statusMessage: String,
    isConnecting: Boolean,
    onServerAddrChange: (String) -> Unit,
    onAuthTokenChange: (String) -> Unit,
    onConnect: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Connect to wlcast-server", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Paste an iroh QUIC ticket (wlcast-iroh:…) or a WebRTC server address (host:port).",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = serverAddr,
            onValueChange = onServerAddrChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Server Address or iroh Ticket") },
            placeholder = { Text("wlcast-iroh:... or 192.168.1.10:8080") },
            singleLine = true,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = authToken,
            onValueChange = onAuthTokenChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Auth Token (optional)") },
            singleLine = true,
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onConnect,
            enabled = !isConnecting,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.Link, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (isConnecting) "Connecting…" else "Connect")
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = statusMessage,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WindowStrip(
    windows: List<FfiWindowMeta>,
    selectedId: UInt?,
    onSelect: (UInt) -> Unit,
    onClose: (UInt) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (win in windows) {
            FilterChip(
                selected = win.winId == selectedId,
                onClick = { onSelect(win.winId) },
                label = {
                    Text(
                        text = win.title.ifEmpty { win.appId.ifEmpty { "Window #${win.winId}" } },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingIcon = {
                    IconButton(
                        onClick = { onClose(win.winId) },
                        modifier = Modifier.size(18.dp),
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close window",
                            modifier = Modifier.size(14.dp),
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun RemoteWindowSurface(
    window: FfiWindowMeta,
    bitmap: Bitmap,
    onPointerMove: (Float, Float) -> Unit,
    onPointerButton: (Boolean) -> Unit,
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

    fun mapOffset(px: Float, py: Float): Pair<Float, Float> {
        if (boxSize.width <= 0 || boxSize.height <= 0) return 0f to 0f
        val winW = window.w.toFloat().coerceAtLeast(1f)
        val winH = window.h.toFloat().coerceAtLeast(1f)
        val rx = (px / boxSize.width.toFloat()).coerceIn(0f, 1f) * winW
        val ry = (py / boxSize.height.toFloat()).coerceIn(0f, 1f) * winH
        return rx to ry
    }

    Image(
        bitmap = imageBitmap,
        contentDescription = window.title,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { boxSize = it }
            .pointerInput(window.winId, window.w, window.h) {
                detectTapGestures { offset ->
                    val (rx, ry) = mapOffset(offset.x, offset.y)
                    onPointerMove(rx, ry)
                    onPointerButton(true)
                    onPointerButton(false)
                }
            }
            .pointerInput(window.winId, window.w, window.h) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val (rx, ry) = mapOffset(offset.x, offset.y)
                        onPointerMove(rx, ry)
                        onPointerButton(true)
                    },
                    onDragEnd = { onPointerButton(false) },
                    onDragCancel = { onPointerButton(false) },
                    onDrag = { change, _ ->
                        val (rx, ry) = mapOffset(change.position.x, change.position.y)
                        onPointerMove(rx, ry)
                    },
                )
            },
    )
}
