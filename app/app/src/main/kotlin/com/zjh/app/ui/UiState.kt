package com.zjh.app.ui

import com.zjh.app.data.AdviceDto
import com.zjh.app.data.CardDto
import com.zjh.app.data.StateDto
import zjh.model.Card
import zjh.model.Suit

data class CardUi(val rankLabel: String, val suitSymbol: String, val red: Boolean)

data class SeatUi(
    val seat: Int,
    val name: String,
    val cards: List<CardUi>,
    val chips: Int,
    val folded: Boolean,
    val isHero: Boolean,
)

data class AdviceUi(
    val action: String,
    val actionCN: String,
    val winRate: Double,
    val potOdds: Double,
    val evCall: Double,
    val reason: String,
    val confidence: Double,
)

data class TableUi(
    val heroSeat: Int,
    val seats: List<SeatUi>,
    val pot: Int,
    val currentBet: Int,
    val round: Int,
    val phase: String,
    val winners: Set<Int>,
    val message: String,
    val heroHandName: String,
    val callAmount: Int,
    val advice: AdviceUi?,
    val source: String,
)

private fun suitSymbol(suit: String): String = when (suit) {
    "SPADE" -> "\u2660"
    "HEART" -> "\u2665"
    "DIAMOND" -> "\u2666"
    "CLUB" -> "\u2663"
    else -> "?"
}

private fun isRed(suit: String): Boolean = suit == "HEART" || suit == "DIAMOND"

fun CardDto.toUi(): CardUi = CardUi(
    rankLabel = label.dropLast(1).ifEmpty { rank.toString() },
    suitSymbol = suitSymbol(suit),
    red = isRed(suit),
)

fun Card.toUi(): CardUi = CardUi(
    rankLabel = rankLabel,
    suitSymbol = suit.symbol,
    red = suit == Suit.HEART || suit == Suit.DIAMOND,
)

fun AdviceDto.toUi(): AdviceUi = AdviceUi(
    action = action,
    actionCN = actionCN,
    winRate = winRate,
    potOdds = potOdds,
    evCall = evCall,
    reason = reason,
    confidence = confidence,
)

fun StateDto.toTableUi(advice: AdviceDto?): TableUi = TableUi(
    heroSeat = heroSeat,
    seats = players.map { p ->
        SeatUi(
            seat = p.seat,
            name = p.name,
            cards = p.cards.map { it.toUi() },
            chips = p.chips,
            folded = p.folded,
            isHero = p.seat == heroSeat,
        )
    },
    pot = pot,
    currentBet = currentBet,
    round = round,
    phase = phase,
    winners = winners.toSet(),
    message = message,
    heroHandName = heroHand.name,
    callAmount = callAmount,
    advice = advice?.toUi(),
    source = "remote",
)
