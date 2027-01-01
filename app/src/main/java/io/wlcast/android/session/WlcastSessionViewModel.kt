package io.wlcast.android.session

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.wlcast.android.video.MediaCodecAtlasDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uniffi.wlcast_ffi.FfiAppEntry
import uniffi.wlcast_ffi.FfiAudioOutputMode
import uniffi.wlcast_ffi.FfiConnectConfig
import uniffi.wlcast_ffi.FfiDecodedFrame
import uniffi.wlcast_ffi.FfiDisplayInfo
import uniffi.wlcast_ffi.FfiLayoutSnapshot
import uniffi.wlcast_ffi.FfiSessionEffect
import uniffi.wlcast_ffi.FfiVideoOutputMode
import uniffi.wlcast_ffi.FfiWindowMeta
import uniffi.wlcast_ffi.WlcastClient
import uniffi.wlcast_ffi.WlcastEventHandler

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR,
}

data class WlcastUiState(
    val serverAddr: String = "",
    val authToken: String = "",
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val statusMessage: String = "Disconnected",
    val windows: List<FfiWindowMeta> = emptyList(),
    val selectedWindowId: UInt? = null,
    val frames: Map<UInt, Bitmap> = emptyMap(),
    val remoteApps: List<FfiAppEntry> = emptyList(),
    val lastNotification: String? = null,
)

/**
 * Bridges [WlcastClient] UniFFI callbacks and [MediaCodecAtlasDecoder] into
 * Compose-friendly [StateFlow] state.
 */
class WlcastSessionViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(WlcastUiState())
    val uiState: StateFlow<WlcastUiState> = _uiState.asStateFlow()

    private val decoder = MediaCodecAtlasDecoder()

    @Volatile
    private var client: WlcastClient? = null

    fun updateServerAddr(addr: String) {
        _uiState.update { it.copy(serverAddr = addr) }
    }

    fun updateAuthToken(token: String) {
        _uiState.update { it.copy(authToken = token) }
    }

    fun connect(displayWidthPx: Int, displayHeightPx: Int, density: Float) {
        val trimmedAddr = _uiState.value.serverAddr.trim()
        if (trimmedAddr.isEmpty()) {
            _uiState.update {
                it.copy(
                    status = ConnectionStatus.ERROR,
                    statusMessage = "Enter a server address or wlcast-iroh: ticket",
                )
            }
            return
        }

        disconnect()
        _uiState.update {
            it.copy(
                status = ConnectionStatus.CONNECTING,
                statusMessage = if (trimmedAddr.startsWith("wlcast-iroh:")) {
                    "Connecting via iroh QUIC…"
                } else {
                    "Connecting to $trimmedAddr…"
                },
            )
        }

        val token = _uiState.value.authToken.trim().ifEmpty { null }
        val config = FfiConnectConfig(
            serverAddr = trimmedAddr,
            localIp = null,
            authToken = token,
            tls = null,
            videoOutput = FfiVideoOutputMode.ENCODED_ANNEX_B,
            audioOutput = FfiAudioOutputMode.DISABLED,
        )

        val handler = object : WlcastEventHandler {
            override fun onConnected() {
                viewModelScope.launch(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(
                            status = ConnectionStatus.CONNECTED,
                            statusMessage = "Connected",
                        )
                    }
                    runCatching {
                        val w = displayWidthPx.coerceIn(320, 65535).toUShort()
                        val h = displayHeightPx.coerceIn(320, 65535).toUShort()
                        client?.sendClientHello(
                            displays = listOf(FfiDisplayInfo(w = w, h = h, scale = density)),
                            resumeSessionId = null,
                        )
                        client?.requestAppList()
                    }
                }
            }

            override fun onDisconnected() {
                viewModelScope.launch(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(
                            status = ConnectionStatus.DISCONNECTED,
                            statusMessage = "Disconnected",
                            windows = emptyList(),
                            selectedWindowId = null,
                            frames = emptyMap(),
                        )
                    }
                }
            }

            override fun onEffect(effect: FfiSessionEffect) {
                viewModelScope.launch(Dispatchers.Main) {
                    handleEffect(effect)
                }
            }

            override fun onEncodedVideo(
                epoch: UInt?,
                layout: FfiLayoutSnapshot?,
                annexb: ByteArray,
            ) {
                decoder.decode(
                    annexB = annexb,
                    layout = layout,
                    onWindows = { updated ->
                        viewModelScope.launch(Dispatchers.Main) {
                            _uiState.update { state ->
                                val merged = state.frames.toMutableMap()
                                merged.putAll(updated)
                                state.copy(frames = merged)
                            }
                        }
                    },
                    onNeedsKeyframe = {
                        runCatching { client?.requestKeyframe() }
                    },
                )
            }

            override fun onDecodedFrame(
                epoch: UInt?,
                layout: FfiLayoutSnapshot?,
                frame: FfiDecodedFrame,
            ) {
                // EncodedAnnexB mode uses MediaCodecAtlasDecoder directly.
            }

            override fun onAudioPcmu(pcmu: ByteArray) {
                // Audio playback disabled in initial client configuration.
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val connected = WlcastClient.connect(config, handler)
                client = connected
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        status = ConnectionStatus.ERROR,
                        statusMessage = "Connect failed: ${t.message ?: t.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    fun disconnect() {
        val active = client
        client = null
        if (active != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { active.disconnect() }
                runCatching { active.close() }
            }
        }
        _uiState.update {
            it.copy(
                status = ConnectionStatus.DISCONNECTED,
                statusMessage = "Disconnected",
                windows = emptyList(),
                selectedWindowId = null,
                frames = emptyMap(),
            )
        }
    }

    fun selectWindow(winId: UInt) {
        _uiState.update { it.copy(selectedWindowId = winId) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { client?.sendWindowFocus(winId, true) }
        }
    }

    fun closeWindow(winId: UInt) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { client?.sendWindowClose(winId) }
        }
    }

    fun launchApp(appId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { client?.launchApp(appId) }
        }
    }

    fun requestAppList() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { client?.requestAppList() }
        }
    }

    fun sendPointerMove(winId: UInt, x: Float, y: Float) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { client?.sendPointerMove(winId, x, y) }
        }
    }

    fun sendPointerButton(winId: UInt, button: UInt, pressed: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { client?.sendPointerButton(winId, button, pressed) }
        }
    }

    fun sendPointerScroll(winId: UInt, dx: Float, dy: Float) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { client?.sendPointerScroll(winId, dx, dy) }
        }
    }

    fun sendText(winId: UInt, text: String) {
        if (text.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { client?.sendImeCommit(winId, text) }
        }
    }

    fun syncClipboardToRemote() {
        val cm = getApplication<Application>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(getApplication())?.toString()
        if (!text.isNullOrEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { client?.sendClipboardText(text) }
            }
        }
    }

    private fun handleEffect(effect: FfiSessionEffect) {
        when (effect) {
            is FfiSessionEffect.WindowCreated -> {
                _uiState.update { state ->
                    val next = state.windows.filterNot { it.winId == effect.window.winId } + effect.window
                    state.copy(
                        windows = next,
                        selectedWindowId = state.selectedWindowId ?: effect.window.winId,
                    )
                }
            }

            is FfiSessionEffect.WindowUpdated -> {
                _uiState.update { state ->
                    val next = state.windows.map {
                        if (it.winId == effect.window.winId) effect.window else it
                    }
                    state.copy(windows = next)
                }
            }

            is FfiSessionEffect.WindowRemoved -> {
                _uiState.update { state ->
                    val next = state.windows.filterNot { it.winId == effect.winId }
                    val nextFrames = state.frames.toMutableMap().apply { remove(effect.winId) }
                    val nextSelected = if (state.selectedWindowId == effect.winId) {
                        next.firstOrNull()?.winId
                    } else {
                        state.selectedWindowId
                    }
                    state.copy(
                        windows = next,
                        frames = nextFrames,
                        selectedWindowId = nextSelected,
                    )
                }
            }

            is FfiSessionEffect.AppList -> {
                _uiState.update { it.copy(remoteApps = effect.apps) }
            }

            is FfiSessionEffect.ClipboardText -> {
                val cm = getApplication<Application>()
                    .getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("wlcast", effect.text))
            }

            is FfiSessionEffect.OpenUrl -> {
                runCatching {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(effect.url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    getApplication<Application>().startActivity(intent)
                }
            }

            is FfiSessionEffect.DesktopNotification -> {
                _uiState.update {
                    it.copy(lastNotification = "${effect.appName}: ${effect.summary}")
                }
            }

            else -> Unit
        }
    }

    override fun onCleared() {
        super.onCleared()
        disconnect()
        decoder.release()
    }
}
