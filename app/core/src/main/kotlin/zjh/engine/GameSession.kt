package zjh.engine

import zjh.ai.ActionType
import zjh.ai.Advisor
import zjh.ai.Advice
import zjh.ai.EquityEngine
import zjh.model.Card
import zjh.model.HandCategory
import zjh.model.RuleConfig
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

enum class GamePhase { BETTING, SHOWDOWN }

data class PlayerState(
    val id: Int,
    val seat: Int,
    val name: String,
    val cards: List<Card>,
    var chips: Int,
    var committed: Int = 0,
    var folded: Boolean = false,
    var seen: Boolean = true,
)

/**
 * 虚拟荷官 + 简化对局流程。
 *
 * 仅用于本地模拟/训练：所有手牌由本引擎发出，因此 UI 可以展示全部手牌。
 */
class GameSession(
    val config: RuleConfig = RuleConfig(),
    val heroSeat: Int = 0,
    private val rng: Random = Random.Default,
) {
    private val evaluator = HandEvaluator(config)
    private val equity = EquityEngine(evaluator, rng)
    private val advisor = Advisor(config)

    val players: MutableList<PlayerState> = mutableListOf()
    var pot: Int = 0
        private set
    var currentBet: Int = 0
        private set
    var round: Int = 1
        private set
    var phase: GamePhase = GamePhase.BETTING
        private set
    var winnerSeats: List<Int> = emptyList()
        private set
    var message: String = ""
        private set

    init {
        require(heroSeat in 0 until config.playerCount)
        startHand()
    }

    val hero: PlayerState get() = players[heroSeat]

    fun activePlayers(): List<PlayerState> = players.filter { !it.folded }

    fun startHand() {
        val deck = Deck.shuffled(rng)
        players.clear()
        for (i in 0 until config.playerCount) {
            val cards = deck.subList(i * 3, i * 3 + 3).toList()
            players.add(
                PlayerState(
                    id = i,
                    seat = i,
                    name = if (i == heroSeat) "我" else "玩家${i + 1}",
                    cards = cards,
                    chips = config.initialChips,
                )
            )
        }
        pot = 0
        players.forEach { p ->
            val pay = minOf(config.ante, p.chips)
            p.chips -= pay
            p.committed += pay
            pot += pay
        }
        currentBet = config.ante
        round = 1
        phase = GamePhase.BETTING
        winnerSeats = emptyList()
        message = "新一局开始，底注 ${config.ante}"
    }

    /** 当前轮到该玩家时，需要跟注的金额。 */
    fun callAmountFor(p: PlayerState): Int {
        val base = if (p.seen) currentBet else (currentBet * config.blindBetRatio).roundToInt()
        return max(0, base)
    }

    fun heroAdvice(iterations: Int = 20_000): Advice {
        val opponents = activePlayers().count { it.seat != heroSeat }.coerceAtLeast(1)
        val p = equity.winRate(hero.cards, opponents, iterations = iterations)
        return advisor.advise(
            winRate = p,
            pot = pot,
            callAmount = callAmountFor(hero),
            opponents = opponents,
            madeHand = evaluator.evaluate(hero.cards),
        )
    }

    fun heroAct(action: ActionType) {
        if (phase != GamePhase.BETTING) return
        val h = hero
        when (action) {
            ActionType.FOLD -> {
                h.folded = true
                message = "我弃牌"
            }
            ActionType.CALL -> {
                val pay = minOf(callAmountFor(h), h.chips)
                h.chips -= pay
                h.committed += pay
                pot += pay
                message = "我跟注 $pay"
            }
            ActionType.PASS -> {
                val due = callAmountFor(h)
                if (due > 0) {
                    val pay = minOf(due, h.chips)
                    h.chips -= pay
                    h.committed += pay
                    pot += pay
                    message = "我跟注 $pay"
                } else {
                    message = "我过牌"
                }
            }
        }

        if (activePlayers().count { it.seat != heroSeat } == 0) {
            showdown()
            return
        }

        // 其余玩家：简化策略（牌越强越不容易弃牌）
        for (p in activePlayers().toList()) {
            if (p.seat == heroSeat) continue
            val strength = evaluator.evaluate(p.cards)
            val foldChance = when (strength.category) {
                HandCategory.HIGH_CARD -> 0.35
                HandCategory.PAIR -> 0.15
                else -> 0.03
            }
            if (round >= 2 && rng.nextDouble() < foldChance) {
                p.folded = true
                continue
            }
            val pay = minOf(callAmountFor(p), p.chips)
            p.chips -= pay
            p.committed += pay
            pot += pay
        }

        if (round < config.maxRounds && rng.nextDouble() < 0.25) {
            val cap = config.betCap
            currentBet = if (cap != null) minOf(currentBet * 2, cap) else currentBet * 2
        }

        round++
        if (round > config.maxRounds || activePlayers().size <= 1) showdown()
    }

    private fun showdown() {
        phase = GamePhase.SHOWDOWN
        val act = activePlayers()
        if (act.isEmpty()) {
            winnerSeats = emptyList()
            message = "全部弃牌，本局结束"
            return
        }
        var best = act.first()
        var bestRank = evaluator.evaluate(best.cards)
        val winners = mutableListOf<PlayerState>()
        for (p in act) {
            val r = evaluator.evaluate(p.cards)
            val c = evaluator.compare(r, bestRank)
            if (c > 0) {
                best = p
                bestRank = r
                winners.clear()
                winners.add(p)
            } else if (c == 0) {
                winners.add(p)
            }
        }
        winnerSeats = winners.map { it.seat }
        val share = pot / winners.size
        winners.forEach { it.chips += share }
        message = "摊牌：${winnerSeats.joinToString { s -> players[s].name }} 获胜，赢得 $share"
    }
}
