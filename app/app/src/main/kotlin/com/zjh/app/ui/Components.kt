package com.zjh.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

@Composable
fun PlayingCard(card: CardUi?, faceDown: Boolean = false, compact: Boolean = false) {
    val width: Dp = if (compact) 30.dp else 46.dp
    val height: Dp = if (compact) 42.dp else 64.dp
    val rankSize = if (compact) 13.sp else 20.sp
    val suitSize = if (compact) 11.sp else 16.sp
    val color = if (card != null && card.red) Color(0xFFD32F2F) else Color(0xFF111827)

    Box(
        modifier = Modifier
            .size(width, height)
            .clip(RoundedCornerShape(6.dp))
            .background(if (faceDown) Color(0xFF1B3A6B) else Color(0xFFF8FAFC))
            .border(1.dp, Color(0xFF94A3B8), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (faceDown || card == null) {
            Text("?", color = Color(0xFF93C5FD), fontSize = rankSize, fontWeight = FontWeight.Bold)
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(card.rankLabel, color = color, fontSize = rankSize, fontWeight = FontWeight.Bold)
                Text(card.suitSymbol, color = color, fontSize = suitSize)
            }
        }
    }
}

@Composable
fun SeatView(seat: SeatUi, reveal: Boolean, isWinner: Boolean) {
    val borderColor = when {
        isWinner -> Color(0xFFFFC857)
        seat.isHero -> MaterialTheme.colorScheme.primary
        else -> Color(0xFF2F5645)
    }
    Column(
        modifier = Modifier
            .width(if (seat.isHero) 220.dp else 108.dp)
            .alpha(if (seat.folded) 0.4f else 1f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xCC0E241B))
            .border(if (seat.isHero) 2.dp else 1.dp, borderColor, RoundedCornerShape(14.dp))
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            seat.name,
            color = if (seat.isHero) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontSize = if (seat.isHero) 15.sp else 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            seat.cards.forEach { card ->
                PlayingCard(card = card, faceDown = !reveal && !seat.isHero, compact = !seat.isHero)
            }
        }
        Text(
            if (seat.folded) "已弃牌" else "筹码 ${seat.chips}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
        )
    }
}

@Composable
fun VideoBackground(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val hasVideo = remember {
        runCatching { context.assets.list("")?.contains("table_loop.mp4") == true }
            .getOrDefault(false)
    }

    Box(modifier) {
        if (hasVideo) {
            val exoPlayer = remember {
                ExoPlayer.Builder(context).build().apply {
                    setMediaItem(MediaItem.fromUri("asset:///table_loop.mp4"))
                    repeatMode = Player.REPEAT_MODE_ALL
                    playWhenReady = true
                    prepare()
                }
            }
            DisposableEffect(Unit) {
                onDispose { exoPlayer.release() }
            }
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = false
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            listOf(Color(0xFF14503A), Color(0xFF06140F)),
                        )
                    ),
            )
        }
        Box(Modifier.fillMaxSize().background(Color(0x33000000)))
    }
}
