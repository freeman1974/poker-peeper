package zjh.ai

import zjh.engine.Deck
import zjh.engine.HandEvaluator
import zjh.model.Card
import kotlin.random.Random

/**
 * 胜率计算。
 *
 * 默认使用蒙特卡洛：只看自己的牌 + 对手数量，未知牌随机补全，符合真实玩家视角。
 * （虚拟荷官知道所有牌，但“建议”按玩家视角更合理；上帝视角只用于展示。）
 */
class EquityEngine(
    private val evaluator: HandEvaluator,
    private val rng: Random = Random.Default,
) {
    fun winRate(
        myCards: List<Card>,
        opponents: Int,
        deadCards: List<Card> = emptyList(),
        iterations: Int = 20_000,
    ): Double {
        require(myCards.size == 3) { "myCards must have 3 cards" }
        require(opponents >= 1) { "opponents must be >= 1" }
        require(iterations > 0) { "iterations must be positive" }

        val myRank = evaluator.evaluate(myCards)
        val pool = Deck.full().filter { it !in myCards && it !in deadCards }
        val need = opponents * 3
        require(pool.size >= need) { "not enough unknown cards" }

        val idx = IntArray(pool.size) { it }
        var score = 0.0

        repeat(iterations) {
            // 部分 Fisher-Yates，抽取 need 张未知牌作为所有对手手牌
            for (i in 0 until need) {
                val j = i + rng.nextInt(pool.size - i)
                val tmp = idx[i]
                idx[i] = idx[j]
                idx[j] = tmp
            }

            var ties = 0
            var lost = false
            for (o in 0 until opponents) {
                val base = o * 3
                val oppCards = listOf(pool[idx[base]], pool[idx[base + 1]], pool[idx[base + 2]])
                val cmp = evaluator.compare(myRank, evaluator.evaluate(oppCards))
                if (cmp < 0) {
                    lost = true
                    break
                }
                if (cmp == 0) ties++
            }
            if (!lost) score += 1.0 / (1 + ties)
        }
        return score / iterations
    }
}
