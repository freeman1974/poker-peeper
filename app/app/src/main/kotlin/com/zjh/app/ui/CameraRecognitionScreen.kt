package com.zjh.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.suspendCancellableCoroutine

@Composable
internal fun CameraRecognitionScreen(cameraId: String, fps: Int, limit: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var permitted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permitted = it }
    val previewView = remember(context) {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
    }
    var status by remember { mutableStateOf("正在打开摄像头…") }
    var cards by remember { mutableStateOf<List<String>?>(null) }
    var elapsedMs by remember { mutableStateOf<Long?>(null) }
    var retry by remember { mutableStateOf(0) }

    LaunchedEffect(cameraId, fps, limit, permitted, owner, retry) {
        if (!permitted) return@LaunchedEffect
        val executor = ContextCompat.getMainExecutor(context)
        val worker = Executors.newSingleThreadExecutor()
        try {
            val future = ProcessCameraProvider.getInstance(context)
            val provider = suspendCancellableCoroutine { continuation ->
                future.addListener({
                    continuation.resumeWith(runCatching { future.get() })
                }, executor)
            }
            val selector = CameraSelector.Builder().addCameraFilter { cameras ->
                cameras.filter { Camera2CameraInfo.from(it).cameraId == cameraId }
            }.build()
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                ).build())
                .build()
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                status = "正在打开摄像头…"
                cards = null
                elapsedMs = null
                val active = AtomicBoolean(true)
                var nextSampleAt = 0L
                try {
                    previewView.display?.let { analysis.targetRotation = it.rotation }
                    analysis.setAnalyzer(worker) { image ->
                        val now = SystemClock.elapsedRealtime()
                        if (!active.get() || now < nextSampleAt) {
                            image.close()
                            return@setAnalyzer
                        }
                        nextSampleAt = now + 1000L / fps
                        val started = System.nanoTime()
                        val result = try {
                            image.use { it.recognizeCards(limit) }
                        } catch (_: Exception) {
                            null
                        }
                        val elapsed = (System.nanoTime() - started) / 1_000_000
                        executor.execute {
                            if (active.get()) {
                                cards = result
                                elapsedMs = elapsed
                                status = if (result != null) "正在本机识别" else "识别失败，正在重试…"
                            }
                        }
                    }
                    provider.bindToLifecycle(owner, selector, preview, analysis)
                    awaitCancellation()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    status = "无法采集摄像头画面，请重试。"
                    cards = null
                } finally {
                    active.set(false)
                    analysis.clearAnalyzer()
                    provider.unbind(preview, analysis)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            status = "无法打开摄像头，请重试。"
        } finally {
            worker.shutdown()
        }
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedButton(onClick = onBack) { Text("停止识别并返回") }
        Text("摄像头实时识别", style = MaterialTheme.typography.headlineSmall)
        if (!permitted) {
            Text("请允许 peeper 使用摄像头。如果已拒绝且无法再次授权，请在系统设置中开启权限。")
            Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("授权摄像头") }
        } else {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f))
            FrameSnapshot(enabled = !status.startsWith("无法")) { onResult ->
                val bitmap = if (previewView.previewStreamState.value == PreviewView.StreamState.STREAMING) {
                    runCatching { previewView.bitmap }.getOrNull()
                } else null
                onResult(bitmap)
            }
            Text("目标采样频率：${fps} FPS")
            Text(status)
            elapsedMs?.let { Text("识别耗时：${it} ms") }
            if (status.startsWith("无法")) Button(onClick = { retry++ }) { Text("重试") }
            cards?.let { found ->
                Text(if (found.isEmpty()) "未识别到扑克牌" else "识别结果（${found.size} 张）：${found.joinToString("、")}")
            }
        }
    }
}

private fun ImageProxy.recognizeCards(limit: Int): List<String> {
    val crop = cropRect
    val plane = planes[0]
    val start = plane.buffer.position() + crop.top * plane.rowStride + crop.left * plane.pixelStride
    return recognizeLuma(plane.buffer, start, plane.rowStride, plane.pixelStride, crop.width(), crop.height(), imageInfo.rotationDegrees, limit)
}
