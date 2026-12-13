package com.zjh.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.zjh.app.BuildConfig
import com.zjh.app.data.Api
import com.zjh.app.data.BackendConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Blocking upgrade screen shown when the running version is below the forced minimum. */
@Composable
internal fun ForcedUpgrade(policy: Api.VersionPolicy, onRetry: (() -> Unit)? = null) {
    val context = LocalContext.current
    var launchFailed by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text("请升级后继续使用", style = MaterialTheme.typography.headlineSmall)
        Text("当前版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
        Text("最低要求 ${policy.minimumVersion}（${policy.minimumVersionCode}）")
        val link = policy.downloadUrl
        if (link.startsWith(BackendConfig.BASE_URL + "/releases/")) {
            Button(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                    .onFailure { launchFailed = true }
            }) { Text("下载新版安装包") }
        } else {
            Text("暂时没有可用的升级包，请联系管理员。")
        }
        if (launchFailed) Text("无法打开下载链接，请手动访问管理后台。")
        if (onRetry != null) Button(onClick = onRetry) { Text("重新检查") }
    }
}

@Composable
fun VersionGate(content: @Composable () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var policy by remember { mutableStateOf<Api.VersionPolicy?>(null) }
    var failed by remember { mutableStateOf(false) }
    var resumedOnce by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current

    LaunchedEffect(attempt) {
        try {
            policy = withContext(Dispatchers.IO) { Api.versionPolicy() }
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }

    // Re-check whenever the app returns to the foreground so a raised minimum version
    // blocks an already-running client without waiting for a cold start.
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (resumedOnce) attempt++ else resumedOnce = true
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val currentPolicy = policy
    if (currentPolicy != null && BuildConfig.VERSION_CODE >= currentPolicy.minimumVersionCode) {
        content()
        return
    }
    if (currentPolicy != null) {
        ForcedUpgrade(currentPolicy) { attempt++ }
        return
    }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(
            if (failed) "无法检查版本，请联网重试" else "正在检查版本…",
            style = MaterialTheme.typography.headlineSmall,
        )
        Text("当前版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
        if (failed) Button(onClick = { attempt++ }) { Text("重新检查") }
    }
}
