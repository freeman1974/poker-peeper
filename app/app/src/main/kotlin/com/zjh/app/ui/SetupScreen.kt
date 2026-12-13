package com.zjh.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import zjh.model.RuleConfig

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun SetupScreen(
    initialConfig: RuleConfig,
    initialSeat: Int,
    loading: Boolean,
    notice: String?,
    accountBusy: Boolean,
    onBack: () -> Unit,
    onStart: (RuleConfig, Int, Boolean) -> Unit,
) {
    var playerCount by remember { mutableIntStateOf(initialConfig.playerCount) }
    var heroSeat by remember { mutableIntStateOf(initialSeat.coerceIn(0, playerCount - 1)) }
    var special235 by remember { mutableStateOf(initialConfig.special235BeatsLeopard) }
    var flushOverStraight by remember { mutableStateOf(initialConfig.flushBeatsStraight) }
    var a23Lowest by remember { mutableStateOf(initialConfig.a23IsLowestStraight) }
    var useBackend by remember { mutableStateOf(false) }

    LaunchedEffect(playerCount) {
        if (heroSeat > playerCount - 1) heroSeat = playerCount - 1
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        OutlinedButton(onClick = onBack, enabled = !loading) { Text("返回首页") }
        Text(GameKind.ZHA_JIN_HUA.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "设定人数与我的座位，虚拟荷官发牌后给出「拿牌 / 过牌 / 弃牌」建议。",
            style = MaterialTheme.typography.bodyMedium,
        )

        Spacer(Modifier.height(24.dp))
        SectionTitle("参与人数")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { if (playerCount > 2) playerCount-- }, enabled = playerCount > 2) {
                Text("-")
            }
            Text("$playerCount 人", style = MaterialTheme.typography.titleLarge)
            OutlinedButton(onClick = { if (playerCount < 8) playerCount++ }, enabled = playerCount < 8) {
                Text("+")
            }
        }

        Spacer(Modifier.height(20.dp))
        SectionTitle("我的座位")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 0 until playerCount) {
                FilterChip(
                    selected = heroSeat == i,
                    onClick = { heroSeat = i },
                    label = { Text("${i + 1}") },
                )
            }
        }

        Spacer(Modifier.height(20.dp))
        SectionTitle("规则（广东默认，可调）")
        RuleSwitch("235（不同花）吃豹子", special235) { special235 = it }
        RuleSwitch("同花大过顺子", flushOverStraight) { flushOverStraight = it }
        RuleSwitch("A23 作为最小顺子", a23Lowest) { a23Lowest = it }

        Spacer(Modifier.height(20.dp))
        SectionTitle("对局计算")
        RuleSwitch("由服务器计算", useBackend) { useBackend = it }

        Spacer(Modifier.height(28.dp))
        if (notice != null) Text(notice, color = MaterialTheme.colorScheme.error)
        Button(
            onClick = {
                onStart(
                    RuleConfig(
                        playerCount = playerCount,
                        special235BeatsLeopard = special235,
                        flushBeatsStraight = flushOverStraight,
                        a23IsLowestStraight = a23Lowest,
                    ),
                    heroSeat,
                    useBackend,
                )
            },
            enabled = !loading && !accountBusy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (loading) "启动中…" else "开始游戏")
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun RuleSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
