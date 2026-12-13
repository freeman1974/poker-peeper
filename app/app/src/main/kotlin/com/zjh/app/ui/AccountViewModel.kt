package com.zjh.app.ui

import android.app.Application
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zjh.app.BuildConfig
import com.zjh.app.data.Api
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

internal class AccountViewModel(application: Application) : AndroidViewModel(application) {
    private val tokenFile = AtomicFile(File(application.noBackupFilesDir, "account-token"))

    var checking by mutableStateOf(true)
        private set
    var account by mutableStateOf<Api.AccountSession?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    /** Set when the running version is below the forced minimum; blocks login until upgraded. */
    var updateRequired by mutableStateOf<Api.VersionPolicy?>(null)
        private set
    private var versionChecking by mutableStateOf(false)

    fun checkVersion() {
        if (versionChecking) return
        versionChecking = true
        viewModelScope.launch {
            try {
                val policy = withContext(Dispatchers.IO) { Api.versionPolicy() }
                updateRequired = if (BuildConfig.VERSION_CODE < policy.minimumVersionCode) policy else null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Cannot reach the version policy; leave it to the login request to fail.
            } finally {
                versionChecking = false
            }
        }
    }

    fun checkSession() {
        if (!checking) return
        checkVersion()
        runRequest("无法验证登录状态，请联网重试。") {
            try {
                account = withContext(Dispatchers.IO) {
                    val token = try {
                        tokenFile.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
                    } catch (e: FileNotFoundException) {
                        if (tokenFile.baseFile.exists()) throw e
                        return@withContext null
                    }
                    saveSession(Api.session(token), token)
                }
            } catch (e: Api.AuthError) {
                if (e.status != 401) throw e
                clearSession()
                notice = e.detail ?: "登录已失效，请重新登录。"
            }
            checking = false
        }
    }

    fun login(username: String, password: String) = runRequest("登录失败，请重试。", "用户名或密码错误。") {
        val policy = withContext(Dispatchers.IO) { Api.versionPolicy() }
        if (BuildConfig.VERSION_CODE < policy.minimumVersionCode) {
            updateRequired = policy
            return@runRequest
        }
        account = withContext(Dispatchers.IO) { saveSession(Api.login(username, password)) }
    }

    fun changePassword(new: String) = withAccount("修改密码失败，请重试。") { token ->
        account = withContext(Dispatchers.IO) { saveSession(Api.changePassword(token, new)) }
    }

    fun logout() = withAccount("退出登录失败，请联网重试。") { token ->
        withContext(Dispatchers.IO) { Api.logout(token) }
        clearSession()
    }

    fun startPlay(game: String) = reportPlay(start = true, game = game)
    fun endPlay(game: String) = reportPlay(start = false, game = game)

    private fun reportPlay(start: Boolean, game: String) {
        val token = account?.token ?: return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (start) Api.playStart(token, game) else Api.playEnd(token, game)
                }
            }
        }
    }

    fun clearNotice() {
        notice = null
    }

    private fun withAccount(fallback: String, block: suspend (String) -> Unit) {
        val token = account?.token ?: return
        runRequest(fallback) {
            try {
                block(token)
            } catch (e: Api.AuthError) {
                if (e.status != 401) throw e
                clearSession()
                notice = e.detail ?: "登录已失效，请重新登录。"
            }
        }
    }

    private suspend fun clearSession() {
        account = null
        withContext(Dispatchers.IO) {
            tokenFile.delete()
            check(!tokenFile.baseFile.exists())
        }
    }

    private fun saveSession(session: Api.AccountSession, previousToken: String? = null): Api.AccountSession {
        val token = session.token ?: checkNotNull(previousToken)
        if (token != previousToken) {
            val bytes = token.toByteArray(Charsets.UTF_8)
            val output = tokenFile.startWrite()
            try {
                output.write(bytes)
                tokenFile.finishWrite(output)
            } catch (e: Exception) {
                tokenFile.failWrite(output)
                throw e
            }
            check(tokenFile.readFully().contentEquals(bytes))
        }
        return session.copy(token = token)
    }

    private fun runRequest(fallback: String, unauthorized: String = fallback, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Api.AuthError) {
                notice = e.detail ?: if (e.status == 401) unauthorized else fallback
            } catch (_: Exception) {
                notice = fallback
            } finally {
                busy = false
            }
        }
    }
}
