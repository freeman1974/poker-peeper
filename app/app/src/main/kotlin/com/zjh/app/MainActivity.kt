package com.zjh.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.zjh.app.ui.AccountViewModel
import com.zjh.app.ui.ZjhApp
import com.zjh.app.ui.theme.ZjhTheme

class MainActivity : ComponentActivity() {
    private val account by viewModels<AccountViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ZjhTheme {
                ZjhApp(account)
            }
        }
    }
}
