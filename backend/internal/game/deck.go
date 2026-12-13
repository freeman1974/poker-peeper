package game

import "math/rand"

// FullDeck returns the 52-card deck (no jokers).
func FullDeck() []Card {
	suits := []Suit{Spade, Heart, Diamond, Club}
	deck := make([]Card, 0, 52)
	for _, s := range suits {
		for r := 2; r <= 14; r++ {
			deck = append(deck, Card{Rank: r, Suit: s})
		}
	}
	return deck
}

func ShuffledDeck(rng *rand.Rand) []Card {
	deck := FullDeck()
	rng.Shuffle(len(deck), func(i, j int) { deck[i], deck[j] = deck[j], deck[i] })
	return deck
}

func containsCard(list []Card, c Card) bool {
	for _, x := range list {
		if x == c {
			return true
		}
	}
	return false
}
