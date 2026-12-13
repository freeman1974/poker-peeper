package zjh.ai

import zjh.model.HandCategory
import zjh.model.HandRank
import zjh.model.RuleConfig

/** 建议动作：拿牌（跟注/继续下注）、过牌（过）、弃牌。 */
enum class ActionType(val cnName: String) {
    CALL("拿牌"),
    PASS("过牌"),
    FOLD("弃牌"),
}

data class Advice(
    val action: ActionType,
    val confidence: Double,
    val winRate: Double,
    val potOdds: Double,
    val evCall: Double,
    val raiseSuggested: Boolean,
    val reason: String,
)

/**
 * 基于胜率 + 底池赔率 + 期望值的建议器。
 */
class Advisor(private val config: RuleConfig = RuleConfig()) {

    fun advise(
        winRate: Double,
        pot: Int,
        callAmount: Int,
        opponents: Int,
        madeHand: HandRank? = null,
    ): Advice {
        val p = winRate.coerceIn(0.0, 1.0)
        val potOdds = if (pot + callAmount > 0) callAmount.toDouble() / (pot + callAmount) else 0.0
        val evCall = p * (pot + callAmount) - (1 - p) * callAmount

        val strong = madeHand != null && (
            madeHand.category == HandCategory.LEOPARD ||
                madeHand.category == HandCategory.STRAIGHT_FLUSH ||
                madeHand.isSpecial235
            )

        val action: ActionType
        if (callAmount <= 0) {
            action = if (p >= 0.50 || strong) ActionType.CALL else ActionType.PASS
        } else {
            action = when {
                strong -> ActionType.CALL
                p >= 0.62 -> ActionType.CALL
                p >= potOdds + 0.05 -> ActionType.CALL
                p >= potOdds -> ActionType.CALL
                else -> ActionType.FOLD
            }
        }

        val raiseSuggested = action == ActionType.CALL && (strong || p >= 0.68)
        val confidence = when (action) {
            ActionType.CALL -> (0.5 + (p - potOdds)).coerceIn(0.0, 1.0)
            ActionType.PASS -> (0.5 + (0.5 - p)).coerceIn(0.0, 1.0)
            ActionType.FOLD -> (0.5 + (potOdds - p)).coerceIn(0.0, 1.0)
        }

        val reason = buildString {
            append("胜率 %.1f%%，底池赔率 %.1f%%".format(p * 100, potOdds * 100))
            if (madeHand != null) append("，牌型 ${madeHand.cnName}")
            append("；")
            append(
                when (action) {
                    ActionType.CALL ->
                        if (callAmount <= 0) "可免费继续，建议拿牌"
                        else if (evCall >= 0) "跟注期望值为正（%+.0f），建议拿牌".format(evCall)
                        else "牌力/赔率可接受，建议拿牌"
                    ActionType.PASS -> "无下注压力，建议过牌"
                    ActionType.FOLD -> "胜率低于底池赔率，建议弃牌"
                }
            )
            if (raiseSuggested) append("；可考虑加注")
        }

        return Advice(action, confidence, p, potOdds, evCall, raiseSuggested, reason)
    }
}
