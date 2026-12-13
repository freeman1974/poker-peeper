package com.zjh.app.ui

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.zjh.app.R
import com.zjh.app.ui.theme.peeperTextFieldColors
import java.net.URI

internal enum class GameKind(val title: String, val playKey: String) {
    ZHA_JIN_HUA("炸金花", "zhajinhua"),
}

private enum class Source(val title: String) {
    FRONT("本机前置摄像头"), BACK("本机后置摄像头"), CAMERA("本机摄像头"), NETWORK("网络视频流"),
}

@Composable
internal fun HomeScreen(
    username: String,
    accountBusy: Boolean,
    accountNotice: String?,
    onChangePassword: () -> Unit,
    onLogout: () -> Unit,
    onSelectGame: (GameKind) -> Unit,
    onRecognize: (String, Int, Int) -> Unit,
    onRecognizeStream: (String, Int, Int) -> Unit,
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("video_source", Context.MODE_PRIVATE) }
    val cameras = remember(context) { cameraSources(context) }
    val sources = cameras.keys.sorted() + Source.NETWORK
    var source by remember(preferences) {
        mutableStateOf(sources.firstOrNull { it.name == preferences.getString("source", null) } ?: Source.NETWORK)
    }
    var address by remember(preferences) {
        mutableStateOf(preferences.getString("address", null).orEmpty())
    }
    var fpsText by remember(preferences) { mutableStateOf(preferences.getInt("fps", 2).toString()) }
    val fps = fpsText.toIntOrNull()?.takeIf { it in 1..5 }
    var cardsText by remember(preferences) { mutableStateOf(preferences.getInt("cards", 6).toString()) }
    val cards = cardsText.toIntOrNull()?.takeIf { it in 1..10 }
    var saved by remember { mutableStateOf(false) }
    var addressError by remember { mutableStateOf(false) }

    fun saveSource(): Boolean {
        val rate = fps ?: return false
        val count = cards ?: return false
        val url = address.trim()
        if (source == Source.NETWORK) {
            val uri = runCatching { URI(url) }.getOrNull()
            if (uri?.host == null || uri.scheme?.lowercase() !in listOf("http", "https") ||
                uri.rawUserInfo != null || uri.rawFragment != null
            ) {
                addressError = true
                return false
            }
        }
        preferences.edit().putString("source", source.name).putInt("fps", rate).putInt("cards", count).apply {
            if (source == Source.NETWORK) putString("address", url)
        }.apply()
        return true
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        Text("当前账号：$username")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onChangePassword, enabled = !accountBusy) { Text("修改密码") }
            OutlinedButton(onClick = onLogout, enabled = !accountBusy) {
                Text(if (accountBusy) "正在退出…" else "退出登录")
            }
        }
        if (accountNotice != null) Text(accountNotice, color = MaterialTheme.colorScheme.error)

        HorizontalDivider()
        Text("游戏", style = MaterialTheme.typography.titleLarge)
        GameKind.entries.forEach { game ->
            Button(onClick = { onSelectGame(game) }, enabled = !accountBusy, modifier = Modifier.fillMaxWidth()) {
                Text(game.title)
            }
        }

        HorizontalDivider()
        Text("数据来源", style = MaterialTheme.typography.titleLarge)
        if (sources.size == 1) Text("未检测到本机摄像头。")
        Column(Modifier.selectableGroup()) {
            sources.forEach { option ->
                Row(
                    Modifier.fillMaxWidth().selectable(
                        selected = source == option,
                        enabled = !accountBusy,
                        role = Role.RadioButton,
                    ) {
                        source = option
                        saved = false
                        addressError = false
                    }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioButton(selected = source == option, onClick = null, enabled = !accountBusy)
                    Text(option.title)
                }
            }
        }
        if (source == Source.NETWORK) {
            OutlinedTextField(
                value = address,
                onValueChange = {
                    address = it
                    saved = false
                    addressError = false
                },
                label = { Text("WebRTC 播放地址（WHEP）") },
                supportingText = { Text(if (addressError) "请输入不含用户名、密码或片段的 HTTP(S) 地址。" else "例如：https://example.com/live/stream/whep") },
                singleLine = true,
                enabled = !accountBusy,
                isError = addressError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                colors = peeperTextFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = fpsText,
            onValueChange = {
                fpsText = it
                saved = false
            },
            label = { Text("识别频率（FPS）") },
            supportingText = { Text("可设为 1 至 5 FPS，默认 2 FPS。") },
            singleLine = true,
            enabled = !accountBusy,
            isError = fps == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            colors = peeperTextFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = cardsText,
            onValueChange = {
                cardsText = it
                saved = false
            },
            label = { Text("一次识别的扑克牌数量") },
            supportingText = { Text("从上往下取牌，可设为 1 至 10 张，默认 6 张。") },
            singleLine = true,
            enabled = !accountBusy,
            isError = cards == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            colors = peeperTextFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )
        Text("画面在本机识别，不会上传。")
        Button(onClick = {
            val rate = fps ?: return@Button
            val count = cards ?: return@Button
            if (!saveSource()) return@Button
            if (source == Source.NETWORK) onRecognizeStream(address.trim(), rate, count)
            else cameras[source]?.let { onRecognize(it, rate, count) }
        }, enabled = !accountBusy && fps != null && cards != null) {
            Text("开始实时识别")
        }
        OutlinedButton(
            onClick = { saved = saveSource() },
            enabled = !accountBusy && fps != null && cards != null,
        ) { Text("保存数据来源") }
        if (saved) Text("配置已保存。")
    }
}

private fun cameraSources(context: Context): Map<Source, String> {
    val manager = context.getSystemService(CameraManager::class.java) ?: return emptyMap()
    val ids = runCatching { manager.cameraIdList }.getOrDefault(emptyArray())
    return buildMap {
        for (id in ids) {
            val source = when (runCatching { manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) }.getOrNull()) {
                CameraCharacteristics.LENS_FACING_FRONT -> Source.FRONT
                CameraCharacteristics.LENS_FACING_BACK -> Source.BACK
                else -> Source.CAMERA
            }
            if (source !in this) put(source, id)
        }
    }
}
