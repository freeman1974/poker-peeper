package com.zjh.app.ui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap

@Composable
internal fun FrameSnapshot(enabled: Boolean, capture: ((Bitmap?) -> Unit) -> Unit) {
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    OutlinedButton(enabled = enabled && !pending, onClick = {
        pending = true
        failed = false
        capture { result ->
            pending = false
            failed = result == null
            if (result != null) bitmap = result
        }
    }) { Text(if (pending) "正在抓图…" else "抓图") }
    if (failed) Text("未能抓取画面，请等待预览出现后重试。", color = MaterialTheme.colorScheme.error)
    bitmap?.let { snapshot ->
        Text("本地截图", style = MaterialTheme.typography.titleMedium)
        Image(
            bitmap = remember(snapshot) { snapshot.asImageBitmap() },
            contentDescription = "当前视频预览截图",
            modifier = Modifier.fillMaxWidth().aspectRatio(snapshot.width.toFloat() / snapshot.height),
        )
        OutlinedButton(onClick = { bitmap = null; failed = false }, enabled = !pending) { Text("清除截图") }
    }
}

internal fun SurfaceView.capturePreview(onResult: (Bitmap?) -> Unit) {
    val bounds = holder.surfaceFrame
    if (!holder.surface.isValid || bounds.isEmpty) {
        onResult(null)
        return
    }
    val scale = minOf(1f, 1280f / maxOf(bounds.width(), bounds.height()))
    val bitmap = Bitmap.createBitmap(
        (bounds.width() * scale).toInt().coerceAtLeast(1),
        (bounds.height() * scale).toInt().coerceAtLeast(1),
        Bitmap.Config.ARGB_8888,
    )
    try {
        PixelCopy.request(this, bitmap, { result ->
            if (result == PixelCopy.SUCCESS) onResult(bitmap)
            else {
                bitmap.recycle()
                onResult(null)
            }
        }, Handler(Looper.getMainLooper()))
    } catch (_: IllegalArgumentException) {
        bitmap.recycle()
        onResult(null)
    }
}
