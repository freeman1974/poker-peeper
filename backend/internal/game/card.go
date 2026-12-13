package game

import (
	"encoding/json"
	"fmt"
)

// Suit enumerates the four suits (parameter order used by the rule sheet).
type Suit string

const (
	Spade   Suit = "SPADE"
	Heart   Suit = "HEART"
	Diamond Suit = "DIAMOND"
	Club    Suit = "CLUB"
)

func (s Suit) Symbol() string {
	switch s {
	case Spade:
		return "\u2660"
	case Heart:
		return "\u2665"
	case Diamond:
		return "\u2666"
	case Club:
		return "\u2663"
	default:
		return "?"
	}
}

// Card is a single playing card. Rank is 2..14 (11=J, 12=Q, 13=K, 14=A).
type Card struct {
	Rank int  `json:"rank"`
	Suit Suit `json:"suit"`
}

func (c Card) RankLabel() string {
	switch c.Rank {
	case 11:
		return "J"
	case 12:
		return "Q"
	case 13:
		return "K"
	case 14:
		return "A"
	default:
		return fmt.Sprintf("%d", c.Rank)
	}
}

func (c Card) Label() string { return c.RankLabel() + c.Suit.Symbol() }

func (c Card) MarshalJSON() ([]byte, error) {
	return json.Marshal(struct {
		Rank  int    `json:"rank"`
		Suit  Suit   `json:"suit"`
		Label string `json:"label"`
	}{c.Rank, c.Suit, c.Label()})
}
