package zjh.engine

import zjh.model.Card
import zjh.model.Suit
import kotlin.random.Random

object Deck {
    /** 52 张无王。 */
    fun full(): List<Card> =
        Suit.values().flatMap { suit -> (2..14).map { rank -> Card(rank, suit) } }

    fun shuffled(rng: Random = Random.Default): List<Card> = full().shuffled(rng)
}
