package zjh

import zjh.ai.ActionType
import zjh.ai.Advisor
import zjh.ai.EquityEngine
import zjh.engine.Deck
import zjh.engine.HandEvaluator
import zjh.model.Card
import zjh.model.HandCategory
import zjh.model.RuleConfig
import zjh.model.Suit
import kotlin.random.Random
import kotlin.system.exitProcess

private var passed = 0
private var failed = 0

private fun check(name: String, condition: Boolean, detail: () -> String = { "" }) {
    if (condition) {
        passed++
        println("PASS  $name")
    } else {
        failed++
        println("FAIL  $name  ${detail()}")
    }
}

private fun parseCard(label: String): Card {
    val rankPart = label.dropLast(1)
    val suit = when (label.last()) {
        '\u2660' -> Suit.SPADE
        '\u2665' -> Suit.HEART
        '\u2666' -> Suit.DIAMOND
        '\u2663' -> Suit.CLUB
        else -> error("bad suit in $label")
    }
    val rank = when (rankPart) {
        "A" -> 14
        "K" -> 13
        "Q" -> 12
        "J" -> 11
        else -> rankPart.toInt()
    }
    return Card(rank, suit)
}

private fun hand(vararg labels: String): List<Card> = labels.map(::parseCard)

fun main() {
    val config = RuleConfig()
    val evaluator = HandEvaluator(config)

    // --- 牌型识别 ---
    check("豹子识别", evaluator.evaluate(hand("A\u2660", "A\u2665", "A\u2666")).category == HandCategory.LEOPARD)
    check("同花顺识别", evaluator.evaluate(hand("K\u2660", "Q\u2660", "J\u2660")).category == HandCategory.STRAIGHT_FLUSH)
    check("同花识别", evaluator.evaluate(hand("2\u2660", "4\u2660", "9\u2660")).category == HandCategory.FLUSH)
    check("顺子识别", evaluator.evaluate(hand("5\u2665", "6\u2663", "7\u2666")).category == HandCategory.STRAIGHT)
    check("对子识别", evaluator.evaluate(hand("9\u2660", "9\u2666", "2\u2663")).category == HandCategory.PAIR)
    check("单张识别", evaluator.evaluate(hand("A\u2660", "K\u2666", "9\u2663")).category == HandCategory.HIGH_CARD)

    // --- 大小比较 ---
    val leopard = evaluator.evaluate(hand("A\u2660", "A\u2665", "A\u2666"))
    val sf = evaluator.evaluate(hand("K\u2660", "Q\u2660", "J\u2660"))
    val flush = evaluator.evaluate(hand("2\u2660", "4\u2660", "9\u2660"))
    val straight = evaluator.evaluate(hand("5\u2665", "6\u2663", "7\u2666"))
    val pair = evaluator.evaluate(hand("9\u2660", "9\u2666", "2\u2663"))
    val high = evaluator.evaluate(hand("A\u2660", "K\u2666", "9\u2663"))
    check("豹子 > 同花顺", evaluator.compare(leopard, sf) > 0)
    check("同花顺 > 同花", evaluator.compare(sf, flush) > 0)
    check("同花 > 顺子", evaluator.compare(flush, straight) > 0)
    check("顺子 > 对子", evaluator.compare(straight, pair) > 0)
    check("对子 > 单张", evaluator.compare(pair, high) > 0)

    // --- 235 特例 ---
    val special235 = evaluator.evaluate(hand("2\u2660", "3\u2665", "5\u2666"))
    check("235(不同花) 识别为特例", special235.isSpecial235)
    check("235 吃豹子", evaluator.compare(special235, leopard) > 0)
    check("235 不吃同花顺", evaluator.compare(special235, sf) < 0)

    val sameSuit235 = evaluator.evaluate(hand("2\u2660", "3\u2660", "5\u2660"))
    check("同花235 是金花而非特例", sameSuit235.category == HandCategory.FLUSH && !sameSuit235.isSpecial235)
    check("豹子 > 同花235", evaluator.compare(leopard, sameSuit235) > 0)

    // --- A23 / QKA 顺子 ---
    val a23 = evaluator.evaluate(hand("A\u2660", "2\u2666", "3\u2663"))
    val s456 = evaluator.evaluate(hand("4\u2665", "5\u2663", "6\u2666"))
    val qka = evaluator.evaluate(hand("Q\u2660", "K\u2666", "A\u2663"))
    check("A23 是最小顺子", evaluator.compare(s456, a23) > 0)
    check("QKA 是最大顺子", evaluator.compare(qka, s456) > 0)

    // --- 对子比 kicker ---
    val pairA = evaluator.evaluate(hand("9\u2660", "9\u2665", "A\u2663"))
    val pairK = evaluator.evaluate(hand("9\u2666", "9\u2663", "K\u2665"))
    check("对子相同比 kicker", evaluator.compare(pairA, pairK) > 0)

    // --- 穷举 22100 组合，校验牌型数量 ---
    val deck = Deck.full()
    val counts = mutableMapOf<HandCategory, Int>()
    var specialCount = 0
    var total = 0
    for (i in 0 until deck.size) {
        for (j in i + 1 until deck.size) {
            for (k in j + 1 until deck.size) {
                val rank = evaluator.evaluate(listOf(deck[i], deck[j], deck[k]))
                counts[rank.category] = (counts[rank.category] ?: 0) + 1
                if (rank.isSpecial235) specialCount++
                total++
            }
        }
    }
    check("组合总数 22100", total == 22100) { "got $total" }
    check("豹子 52", counts[HandCategory.LEOPARD] == 52) { "got ${counts[HandCategory.LEOPARD]}" }
    check("同花顺 48", counts[HandCategory.STRAIGHT_FLUSH] == 48) { "got ${counts[HandCategory.STRAIGHT_FLUSH]}" }
    check("同花 1096", counts[HandCategory.FLUSH] == 1096) { "got ${counts[HandCategory.FLUSH]}" }
    check("顺子 720", counts[HandCategory.STRAIGHT] == 720) { "got ${counts[HandCategory.STRAIGHT]}" }
    check("对子 3744", counts[HandCategory.PAIR] == 3744) { "got ${counts[HandCategory.PAIR]}" }
    check("单张 16440", counts[HandCategory.HIGH_CARD] == 16440) { "got ${counts[HandCategory.HIGH_CARD]}" }
    check("235 特例 60", specialCount == 60) { "got $specialCount" }

    // --- 胜率（蒙特卡洛，固定种子） ---
    val equity = EquityEngine(HandEvaluator(config), Random(42))
    val pAces = equity.winRate(hand("A\u2660", "A\u2665", "A\u2666"), opponents = 1, iterations = 4000)
    val pWeak = equity.winRate(hand("2\u2660", "7\u2665", "9\u2666"), opponents = 5, iterations = 4000)
    check("AAA 对 1 家胜率 > 90%", pAces > 0.90) { "got %.1f%%".format(pAces * 100) }
    check("弱牌对 5 家胜率 < 35%", pWeak < 0.35) { "got %.1f%%".format(pWeak * 100) }

    // --- 建议器 ---
    val advisor = Advisor(config)
    check(
        "强牌建议拿牌",
        advisor.advise(0.80, pot = 300, callAmount = 100, opponents = 5, madeHand = leopard).action == ActionType.CALL,
    )
    check(
        "弱牌大注建议弃牌",
        advisor.advise(0.15, pot = 100, callAmount = 200, opponents = 5).action == ActionType.FOLD,
    )
    check(
        "免费过牌建议过牌",
        advisor.advise(0.30, pot = 100, callAmount = 0, opponents = 5).action == ActionType.PASS,
    )
    check(
        "赔率合适建议拿牌",
        advisor.advise(0.55, pot = 300, callAmount = 100, opponents = 5).action == ActionType.CALL,
    )
    val adv = advisor.advise(0.80, pot = 300, callAmount = 100, opponents = 5, madeHand = leopard)
    check("建议置信度在 0..1", adv.confidence in 0.0..1.0) { "got ${adv.confidence}" }

    // --- 演示 ---
    println("\n--- 演示：随机发牌 6 人，我是 0 号位 ---")
    val shuffled = Deck.shuffled(Random(7))
    val seats = (0 until 6).map { seat -> shuffled.subList(seat * 3, seat * 3 + 3) }
    seats.forEachIndexed { i, cards ->
        val rank = evaluator.evaluate(cards)
        println("座位 $i: ${cards.joinToString(" ")}  =>  ${rank.cnName}")
    }
    val myCards = seats[0]
    val myRank = evaluator.evaluate(myCards)
    val wr = EquityEngine(HandEvaluator(config), Random(11))
        .winRate(myCards, opponents = 5, iterations = 20_000)
    val advice = advisor.advise(wr, pot = 120, callAmount = 20, opponents = 5, madeHand = myRank)
    println(
        "建议：${advice.action.cnName}（胜率 %.1f%%，底池赔率 %.1f%%，置信度 %.0f%%）".format(
            advice.winRate * 100, advice.potOdds * 100, advice.confidence * 100
        )
    )
    println("理由：${advice.reason}")

    println("\n结果：$passed passed, $failed failed")
    if (failed > 0) exitProcess(1)
}
