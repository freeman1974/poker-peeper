package com.zjh.app.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.zjh.app.data.WhepReceiver
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.EglBase
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoFrame
import zjh.vision.CardRecognizer

@Composable
internal fun NetworkRecognitionScreen(address: String, fps: Int, limit: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var status by remember { mutableStateOf("正在连接网络视频流…") }
    var cards by remember { mutableStateOf<List<String>?>(null) }
    var elapsedMs by remember { mutableStateOf<Long?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf(0) }
    val renderer = remember(context, retry) { SurfaceViewRenderer(context) }

    LaunchedEffect(address, fps, limit, owner, retry) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            status = "正在连接网络视频流…"
            cards = null
            elapsedMs = null
            failed = false
            var egl: EglBase? = null
            var receiver: WhepReceiver? = null
            val frames = Channel<VideoFrame>(Channel.CONFLATED, onUndeliveredElement = { it.release() })
            var nextSampleAt = 0L
            try {
                val eglContext = EglBase.create().also { egl = it }.eglBaseContext
                renderer.init(eglContext, null)
                receiver = WhepReceiver(context, eglContext, onFrame = { frame ->
                    renderer.onFrame(frame)
                    val now = SystemClock.elapsedRealtime()
                    if (now >= nextSampleAt) {
                        nextSampleAt = now + 1000L / fps
                        frame.retain()
                        if (frames.trySend(frame).isFailure) frame.release()
                    }
                })
                receiver.connect(address)
                status = "等待视频画面…"
                while (true) {
                    // Process an owned frame on the worker; cancellation must not leak it.
                    val (result, elapsed) = withContext(Dispatchers.Default) {
                        withTimeoutOrNull(12_000) {
                            val frame = frames.receive()
                            try {
                                val image = frame.buffer.toI420() ?: error("I420 conversion failed")
                                try {
                                    val buffer = image.dataY
                                    val started = System.nanoTime()
                                    val found = recognizeLuma(buffer, buffer.position(), image.strideY, 1, image.width, image.height, frame.rotation, limit)
                                    found to (System.nanoTime() - started) / 1_000_000
                                } finally {
                                    image.release()
                                }
                            } finally {
                                frame.release()
                            }
                        }
                    } ?: error("No video frames")
                    cards = result
                    elapsedMs = elapsed
                    status = "正在本机识别"
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                cards = null
                status = "无法接收或处理视频，请检查 WHEP 地址和网络后重试。"
                failed = true
            } finally {
                frames.cancel()
                receiver?.close()
                withContext(NonCancellable) {
                    receiver?.awaitClosed()
                    renderer.release()
                    egl?.release()
                }
            }
        }
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedButton(onClick = onBack) { Text("停止识别并返回") }
        Text("网络视频流实时识别", style = MaterialTheme.typography.headlineSmall)
        key(renderer) {
            AndroidView(factory = { renderer }, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        }
        FrameSnapshot(enabled = !failed, capture = renderer::capturePreview)
        Text("目标采样频率：$fps FPS")
        Text(status)
        elapsedMs?.let { Text("识别耗时：${it} ms") }
        if (failed) Button(onClick = { retry++ }) { Text("重试") }
        cards?.let { found ->
            Text(if (found.isEmpty()) "未识别到扑克牌" else "识别结果（${found.size} 张）：${found.joinToString("、")}")
        }
    }
}

internal fun recognizeLuma(buffer: ByteBuffer, start: Int, rowStride: Int, pixelStride: Int, width: Int, height: Int, rotation: Int, limit: Int): List<String> {
    val quarterTurn = rotation == 90 || rotation == 270
    val luma = ByteArray(width * height)
    for (y in 0 until height) {
        for (x in 0 until width) {
            val target = when (rotation) {
                90 -> x * height + (height - 1 - y)
                180 -> (height - 1 - y) * width + (width - 1 - x)
                270 -> (width - 1 - x) * height + y
                else -> y * width + x
            }
            luma[target] = buffer.get(start + y * rowStride + x * pixelStride)
        }
    }
    return CardRecognizer.recognize(luma, if (quarterTurn) height else width, if (quarterTurn) width else height)
        .map { it.label }
        .take(limit)
}
