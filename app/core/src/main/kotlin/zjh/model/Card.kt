package zjh.model

/** 花色。 */
enum class Suit(val symbol: String) {
    SPADE("\u2660"),
    HEART("\u2665"),
    DIAMOND("\u2666"),
    CLUB("\u2663"),
}

/**
 * 一张扑克牌。rank: 2..14，其中 11=J、12=Q、13=K、14=A。
 */
data class Card(val rank: Int, val suit: Suit) : Comparable<Card> {
    init {
        require(rank in 2..14) { "rank must be in 2..14, got $rank" }
    }

    val rankLabel: String
        get() = when (rank) {
            11 -> "J"
            12 -> "Q"
            13 -> "K"
            14 -> "A"
            else -> rank.toString()
        }

    val label: String get() = rankLabel + suit.symbol

    override fun compareTo(other: Card): Int = rank.compareTo(other.rank)

    override fun toString(): String = label
}
