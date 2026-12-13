package com.zjh.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.zjh.app.data.BackendConfig
import kotlinx.coroutines.CancellationException
import zjh.model.RuleConfig
import kotlinx.coroutines.launch

private enum class Screen { HOME, SETUP, TABLE, CAMERA, STREAM }

/** Reports play time while the table is visible, pausing when the app backgrounds. */
@Composable
private fun PlaySession(game: String, onStart: (String) -> Unit, onEnd: (String) -> Unit) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(game, owner) {
        onStart(game)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> onEnd(game)
                Lifecycle.Event.ON_START -> onStart(game)
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            onEnd(game)
        }
    }
}

@Composable
internal fun ZjhApp(account: AccountViewModel) {
    VersionGate {
        AccountGate(account) { username, busy, notice, onChangePassword, onLogout, onPlayStart, onPlayEnd ->
            GameApp(username, busy, notice, onChangePassword, onLogout, onPlayStart, onPlayEnd)
        }
    }
}

@Composable
private fun GameApp(
    username: String,
    accountBusy: Boolean,
    accountNotice: String?,
    onChangePassword: () -> Unit,
    onLogout: () -> Unit,
    onPlayStart: (String) -> Unit,
    onPlayEnd: (String) -> Unit,
) {
    var screen by remember { mutableStateOf(Screen.HOME) }
    var ui by remember { mutableStateOf<TableUi?>(null) }
    var controller by remember { mutableStateOf<GameController?>(null) }
    var loading by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var refreshRequired by remember { mutableStateOf(false) }
    var lastConfig by remember { mutableStateOf(RuleConfig()) }
    var lastSeat by remember { mutableIntStateOf(0) }
    var camera by remember { mutableStateOf<Triple<String, Int, Int>?>(null) }
    var stream by remember { mutableStateOf<Triple<String, Int, Int>?>(null) }
    val scope = rememberCoroutineScope()

    fun back() {
        if (loading) return
        notice = null
        refreshRequired = false
        screen = if (screen == Screen.TABLE) Screen.SETUP else Screen.HOME
    }

    BackHandler(enabled = screen != Screen.HOME) { back() }

    fun updateTable(actionPending: Boolean = false, update: suspend () -> TableUi) {
        if (loading || (actionPending && refreshRequired)) return
        loading = true
        notice = null
        scope.launch {
            try {
                ui = update()
                refreshRequired = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (actionPending) refreshRequired = true
                notice = if (refreshRequired) "无法确认动作结果，请刷新牌桌后再操作。"
                else "操作失败，请重试。"
            } finally {
                loading = false
            }
        }
    }

    when (screen) {
        Screen.HOME -> HomeScreen(
            username = username,
            accountBusy = accountBusy,
            accountNotice = accountNotice,
            onChangePassword = onChangePassword,
            onLogout = onLogout,
            onSelectGame = { game ->
                screen = when (game) {
                    GameKind.ZHA_JIN_HUA -> Screen.SETUP
                }
            },
            onRecognize = { source, fps, cards ->
                camera = Triple(source, fps, cards)
                screen = Screen.CAMERA
            },
            onRecognizeStream = { address, fps, cards ->
                stream = Triple(address, fps, cards)
                screen = Screen.STREAM
            },
        )

        Screen.CAMERA -> camera?.let { (source, fps, cards) -> CameraRecognitionScreen(source, fps, cards, ::back) }
        Screen.STREAM -> stream?.let { (address, fps, cards) -> NetworkRecognitionScreen(address, fps, cards, ::back) }

        Screen.SETUP -> SetupScreen(
            initialConfig = lastConfig,
            initialSeat = lastSeat,
            loading = loading,
            notice = notice,
            accountBusy = accountBusy,
            onBack = ::back,
            onStart = start@{ config, seat, useBackend ->
                if (loading) return@start
                lastConfig = config
                lastSeat = seat
                loading = true
                notice = null
                scope.launch {
                    try {
                        var active: GameController =
                            if (useBackend) RemoteController(BackendConfig.BASE_URL, config, seat)
                            else LocalController(config, seat)
                        val first = try {
                            active.start()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (useBackend) {
                                notice = "后端连接失败，已切换本地模式。"
                                active = LocalController(config, seat)
                                active.start()
                            } else {
                                throw e
                            }
                        }
                        controller = active
                        ui = first
                        screen = Screen.TABLE
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        notice = "启动失败，请重试。"
                    } finally {
                        loading = false
                    }
                }
            },
        )

        Screen.TABLE -> {
            val current = ui
            val currentController = controller
            if (current == null || currentController == null) {
                screen = Screen.SETUP
            } else {
                PlaySession(GameKind.ZHA_JIN_HUA.playKey, onPlayStart, onPlayEnd)
                TableScreen(
                    ui = current,
                    notice = notice,
                    loading = loading,
                    refreshRequired = refreshRequired,
                    onAction = { action -> updateTable(actionPending = true) { currentController.act(action) } },
                    onRefresh = { updateTable { currentController.refresh() } },
                    onNewHand = { updateTable { currentController.newHand() } },
                    onBack = ::back,
                )
            }
        }
    }
}
