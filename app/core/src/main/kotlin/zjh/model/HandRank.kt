package zjh.model

/**
 * 牌型。strength 越大越强（235 特例在比较器中单独处理）。
 */
enum class HandCategory(val strength: Int, val cnName: String) {
    HIGH_CARD(1, "单张"),
    PAIR(2, "对子"),
    STRAIGHT(3, "顺子"),
    FLUSH(4, "同花"),
    STRAIGHT_FLUSH(5, "同花顺"),
    LEOPARD(6, "豹子"),
}

/**
 * 一手牌的评估结果。
 *
 * tiebreakers 为从大到小参与比较的关键点数：
 * - 豹子：[点数]
 * - 同花顺/顺子：[顺子高点]
 * - 同花/单张：[三张点数降序]
 * - 对子：[对子点数, 单张]
 */
data class HandRank(
    val category: HandCategory,
    val tiebreakers: List<Int>,
    val isSpecial235: Boolean = false,
) {
    val cnName: String get() = if (isSpecial235) "235" else category.cnName

    override fun toString(): String = "$cnName$tiebreakers"
}
