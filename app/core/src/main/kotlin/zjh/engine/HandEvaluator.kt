package zjh.engine

import zjh.model.Card
import zjh.model.HandCategory
import zjh.model.HandCategory.FLUSH
import zjh.model.HandCategory.HIGH_CARD
import zjh.model.HandCategory.LEOPARD
import zjh.model.HandCategory.PAIR
import zjh.model.HandCategory.STRAIGHT
import zjh.model.HandCategory.STRAIGHT_FLUSH
import zjh.model.HandRank
import zjh.model.RuleConfig

/**
 * 三张牌牌型评估与比较。
 */
class HandEvaluator(private val config: RuleConfig = RuleConfig()) {

    fun evaluate(cards: List<Card>): HandRank {
        require(cards.size == 3) { "ZhaJinHua hands have exactly 3 cards" }
        val ranksDesc = cards.map { it.rank }.sortedDescending()
        val sameSuit = cards.map { it.suit }.toSet().size == 1
        val trips = ranksDesc[0] == ranksDesc[1] && ranksDesc[1] == ranksDesc[2]
        val pair = !trips && (ranksDesc[0] == ranksDesc[1] || ranksDesc[1] == ranksDesc[2])
        val straightHigh = straightHigh(ranksDesc)

        val special235 = config.special235BeatsLeopard &&
            !sameSuit &&
            ranksDesc.sorted() == listOf(2, 3, 5)

        return when {
            trips -> HandRank(LEOPARD, listOf(ranksDesc[0]))
            sameSuit && straightHigh != null -> HandRank(STRAIGHT_FLUSH, listOf(straightHigh))
            sameSuit -> HandRank(FLUSH, ranksDesc)
            straightHigh != null -> HandRank(STRAIGHT, listOf(straightHigh))
            pair -> {
                val pairRank = if (ranksDesc[0] == ranksDesc[1]) ranksDesc[0] else ranksDesc[1]
                val kicker = if (ranksDesc[0] == ranksDesc[1]) ranksDesc[2] else ranksDesc[0]
                HandRank(PAIR, listOf(pairRank, kicker))
            }
            special235 -> HandRank(HIGH_CARD, ranksDesc, isSpecial235 = true)
            else -> HandRank(HIGH_CARD, ranksDesc)
        }
    }

    private fun straightHigh(ranksDesc: List<Int>): Int? {
        val asc = ranksDesc.sorted()
        if (asc[0] + 1 == asc[1] && asc[1] + 1 == asc[2]) return asc[2]
        if (config.a23IsLowestStraight && asc == listOf(2, 3, 14)) return 3
        return null
    }

    private fun categoryStrength(category: HandCategory): Int = when (category) {
        FLUSH -> if (config.flushBeatsStraight) 4 else 3
        STRAIGHT -> if (config.flushBeatsStraight) 3 else 4
        else -> category.strength
    }

    /** 返回 >0 表示 a 胜，<0 表示 b 胜，0 表示平。 */
    fun compare(a: HandRank, b: HandRank): Int {
        // 235 吃豹子：只对豹子生效，其余情况 235 仍按单张比较
        if (a.isSpecial235 != b.isSpecial235) {
            val special = if (a.isSpecial235) a else b
            val other = if (a.isSpecial235) b else a
            if (other.category == LEOPARD) {
                return if (special === a) 1 else -1
            }
        }

        val sa = categoryStrength(a.category)
        val sb = categoryStrength(b.category)
        if (sa != sb) return sa - sb

        val n = minOf(a.tiebreakers.size, b.tiebreakers.size)
        for (i in 0 until n) {
            val d = a.tiebreakers[i] - b.tiebreakers[i]
            if (d != 0) return d
        }
        return 0
    }
}
