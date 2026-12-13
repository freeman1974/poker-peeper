package zjh.model

/**
 * 炸金花规则配置。默认值采用广东常见玩法；各地差异项均可覆盖。
 */
data class RuleConfig(
    /** 参与人数 2..8。 */
    val playerCount: Int = 6,
    /** 底注。 */
    val ante: Int = 10,
    /** 初始筹码。 */
    val initialChips: Int = 1000,
    /** 同花是否大过顺子。 */
    val flushBeatsStraight: Boolean = true,
    /** A23 作为最小顺子；QKA 为最大顺子。 */
    val a23IsLowestStraight: Boolean = true,
    /** 235（不同花）吃豹子。 */
    val special235BeatsLeopard: Boolean = true,
    /** 闷牌跟注 = 看牌跟注 × 该系数。 */
    val blindBetRatio: Double = 0.5,
    /** 加注可选倍数（相对当前注）。 */
    val raiseMultipliers: List<Int> = listOf(1, 2, 5),
    /** 从第几轮起允许比牌。 */
    val compareFromRound: Int = 2,
    /** 比牌费用 = 当前注 × 该系数。 */
    val compareCostMultiplier: Int = 2,
    /** 最大下注轮数。 */
    val maxRounds: Int = 10,
    /** 单注封顶；null 表示不封顶。 */
    val betCap: Int? = null,
    /** 是否允许看牌（闷牌/看牌机制）。 */
    val enableLook: Boolean = true,
) {
    init {
        require(playerCount in 2..8) { "playerCount must be in 2..8" }
        require(ante > 0) { "ante must be positive" }
        require(blindBetRatio > 0.0) { "blindBetRatio must be positive" }
        require(compareFromRound >= 1) { "compareFromRound must be >= 1" }
        require(maxRounds >= 1) { "maxRounds must be >= 1" }
    }
}
