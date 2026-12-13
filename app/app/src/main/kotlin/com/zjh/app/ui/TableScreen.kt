package com.zjh.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun TableScreen(
    ui: TableUi,
    notice: String?,
    loading: Boolean,
    refreshRequired: Boolean,
    onAction: (String) -> Unit,
    onRefresh: () -> Unit,
    onNewHand: () -> Unit,
    onBack: () -> Unit,
) {
    var godView by remember { mutableStateOf(true) }
    val hero = ui.seats.firstOrNull { it.isHero }
    val opponents = ui.seats.filter { !it.isHero }
    val betting = ui.phase == "BETTING" && hero?.folded == false

    Box(Modifier.fillMaxSize()) {
        VideoBackground(Modifier.fillMaxSize())

        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xB306140F))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack, enabled = !loading) { Text("返回") }
                Text(
                    if (ui.source == "remote") "牌桌（后端）" else "牌桌（本地）",
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text("上帝视角", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Switch(checked = godView, onCheckedChange = { godView = it })
            }

            if (notice != null) {
                Text(
                    notice,
                    color = Color(0xFFFFB4AB),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0x66000000))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxSize().padding(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        opponents.forEach { p ->
                            SeatView(seat = p, reveal = godView, isWinner = ui.winners.contains(p.seat))
                        }
                    }

                    Spacer(Modifier.weight(1f))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            "底池 ${ui.pot}",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "第 ${ui.round} 轮 · 当前注 ${ui.currentBet}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(ui.message, color = MaterialTheme.colorScheme.onSurface)
                    }
                    Spacer(Modifier.weight(1f))
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xE60E241B))
                    .padding(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (hero != null) {
                        SeatView(
                            seat = hero,
                            reveal = true,
                            isWinner = ui.winners.contains(hero.seat),
                        )
                    }
                    Column {
                        Text(
                            "我的牌型：${ui.heroHandName}",
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "跟注需要 ${ui.callAmount}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                if (loading) Text("正在处理…")
                if (refreshRequired) {
                    OutlinedButton(onClick = onRefresh, enabled = !loading) { Text("刷新牌桌") }
                }
                AdvicePanel(
                    advice = ui.advice.takeIf { betting && !refreshRequired },
                    betting = betting,
                    enabled = !loading && !refreshRequired,
                    message = ui.message,
                    canPass = ui.callAmount == 0,
                    onAction = onAction,
                    onNewHand = onNewHand,
                )
            }
        }
    }
}

@Composable
private fun AdvicePanel(
    advice: AdviceUi?,
    betting: Boolean,
    enabled: Boolean,
    message: String,
    canPass: Boolean,
    onAction: (String) -> Unit,
    onNewHand: () -> Unit,
) {
    if (advice != null) {
        Text(
            "建议：${advice.actionCN}",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            "胜率 %.1f%% · 底池赔率 %.1f%% · 期望收益 %+.0f".format(
                advice.winRate * 100,
                advice.potOdds * 100,
                advice.evCall,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(advice.reason, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(8.dp))
    }

    if (betting) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onAction("CALL") }, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text("拿牌")
            }
            OutlinedButton(
                onClick = { onAction("PASS") },
                enabled = enabled && canPass,
                modifier = Modifier.weight(1f),
            ) {
                Text("过牌")
            }
            OutlinedButton(onClick = { onAction("FOLD") }, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text("弃牌")
            }
        }
    } else {
        Text(message, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(8.dp))
        Button(onClick = onNewHand, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text("再来一局")
        }
    }
}
