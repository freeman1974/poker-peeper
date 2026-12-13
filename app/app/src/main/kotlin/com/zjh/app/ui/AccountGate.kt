package com.zjh.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.zjh.app.BuildConfig
import com.zjh.app.R
import com.zjh.app.ui.theme.peeperTextFieldColors

@Composable
internal fun AccountGate(
    model: AccountViewModel,
    game: @Composable (String, Boolean, String?, () -> Unit, () -> Unit, (String) -> Unit, (String) -> Unit) -> Unit,
) {
    LaunchedEffect(model) { model.checkSession() }
    val account = model.account
    val busy = model.busy
    val notice = model.notice
    var changingPassword by remember(account?.token) { mutableStateOf(false) }

    val forced = model.updateRequired
    if (forced != null) {
        ForcedUpgrade(forced, onRetry = model::checkVersion)
        return
    }

    if (account != null && !account.mustChangePassword && !changingPassword) {
        game(account.username, busy, notice, {
            model.clearNotice()
            changingPassword = true
        }, model::logout, model::startPlay, model::endPlay)
        return
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Text("版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）", style = MaterialTheme.typography.bodySmall)
            when {
                model.checking -> {
                    Text(notice ?: "正在验证登录状态…")
                    if (notice != null) Button(onClick = model::checkSession, enabled = !busy) { Text("重试") }
                }
                account == null -> LoginForm(busy, notice, model::login)
                else -> key(account.token) {
                    val onBack = {
                        if (!busy) {
                            model.clearNotice()
                            changingPassword = false
                        }
                    }
                    BackHandler(enabled = !account.mustChangePassword, onBack = onBack)
                    PasswordForm(
                        username = account.username,
                        required = account.mustChangePassword,
                        busy = busy,
                        notice = notice,
                        onSubmit = model::changePassword,
                        onCancel = if (account.mustChangePassword) null else onBack,
                        onLogout = model::logout,
                    )
                }
            }
        }
    }
}

@Composable
private fun LoginForm(busy: Boolean, notice: String?, onSubmit: (String, String) -> Unit) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Text("登录", style = MaterialTheme.typography.titleLarge)
    OutlinedTextField(
        value = username,
        onValueChange = { username = it },
        label = { Text("用户名") },
        enabled = !busy,
        singleLine = true,
        colors = peeperTextFieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
    PasswordField("密码", password, !busy) { password = it }
    if (notice != null) Text(notice, color = MaterialTheme.colorScheme.error)
    Button(onClick = { onSubmit(username.trim(), password) }, enabled = !busy && username.isNotBlank() && password.isNotEmpty()) {
        Text(if (busy) "正在登录…" else "登录")
    }
}

@Composable
private fun PasswordForm(
    username: String,
    required: Boolean,
    busy: Boolean,
    notice: String?,
    onSubmit: (String) -> Unit,
    onCancel: (() -> Unit)?,
    onLogout: () -> Unit,
) {
    var new by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var validation by remember { mutableStateOf<String?>(null) }
    Text(if (required) "首次登录，请先修改密码" else "修改密码", style = MaterialTheme.typography.titleLarge)
    Text("当前账号：$username")
    val passwordRule = "新密码至少包含 8 个字符，须包含英文字母大写、小写和数字，最多 72 字节。"
    Text(passwordRule)
    PasswordField("新密码", new, !busy) {
        new = it
        validation = null
    }
    PasswordField("确认新密码", confirmation, !busy) {
        confirmation = it
        validation = null
    }
    (validation ?: notice)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button(
        onClick = {
            validation = when {
                new.codePointCount(0, new.length) < 8 || new.toByteArray(Charsets.UTF_8).size > 72 ||
                    new.none { it in 'A'..'Z' } || new.none { it in 'a'..'z' } || new.none { it in '0'..'9' } -> passwordRule
                new != confirmation -> "两次输入的新密码不一致。"
                else -> null
            }
            if (validation == null) onSubmit(new)
        },
        enabled = !busy && new.isNotEmpty() && confirmation.isNotEmpty(),
    ) { Text(if (busy) "正在处理…" else "保存新密码") }
    if (onCancel != null) TextButton(onClick = onCancel, enabled = !busy) { Text("返回") }
    else TextButton(onClick = {
        validation = null
        onLogout()
    }, enabled = !busy) { Text("退出登录") }
}

@Composable
private fun PasswordField(label: String, password: String, enabled: Boolean, onChange: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = password,
        onValueChange = onChange,
        label = { Text(label) },
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }, enabled = enabled) {
                Icon(
                    painter = painterResource(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                    contentDescription = if (visible) "隐藏密码" else "显示密码",
                )
            }
        },
        colors = peeperTextFieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}
