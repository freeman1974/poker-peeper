package game

import "sort"

// HandCategory enumerates the ZhaJinHua hand types.
type HandCategory string

const (
	HighCard      HandCategory = "HIGH_CARD"
	Pair          HandCategory = "PAIR"
	Straight      HandCategory = "STRAIGHT"
	Flush         HandCategory = "FLUSH"
	StraightFlush HandCategory = "STRAIGHT_FLUSH"
	Leopard       HandCategory = "LEOPARD"
)

// RuleConfig mirrors the Guangdong defaults (overridable by the client).
type RuleConfig struct {
	PlayerCount            int     `json:"playerCount"`
	Ante                   int     `json:"ante"`
	InitialChips           int     `json:"initialChips"`
	FlushBeatsStraight     bool    `json:"flushBeatsStraight"`
	A23IsLowestStraight    bool    `json:"a23IsLowestStraight"`
	Special235BeatsLeopard bool    `json:"special235BeatsLeopard"`
	BlindBetRatio          float64 `json:"blindBetRatio"`
	CompareFromRound       int     `json:"compareFromRound"`
	CompareCostMultiplier  int     `json:"compareCostMultiplier"`
	MaxRounds              int     `json:"maxRounds"`
	BetCap                 int     `json:"betCap"` // 0 = no cap
}

func DefaultRuleConfig() RuleConfig {
	return RuleConfig{
		PlayerCount:            6,
		Ante:                   10,
		InitialChips:           1000,
		FlushBeatsStraight:     true,
		A23IsLowestStraight:    true,
		Special235BeatsLeopard: true,
		BlindBetRatio:          0.5,
		CompareFromRound:       2,
		CompareCostMultiplier:  2,
		MaxRounds:              10,
	}
}

// HandRank is an evaluated three-card hand.
type HandRank struct {
	Category    HandCategory `json:"category"`
	Name        string       `json:"name"`
	Tiebreakers []int        `json:"tiebreakers"`
	Special235  bool         `json:"special235"`
}

func (r HandRank) DisplayName() string {
	if r.Special235 {
		return "235"
	}
	return r.Name
}

var categoryCN = map[HandCategory]string{
	HighCard:      "单张",
	Pair:          "对子",
	Straight:      "顺子",
	Flush:         "同花",
	StraightFlush: "同花顺",
	Leopard:       "豹子",
}

// Evaluator evaluates and compares hands under a rule configuration.
type Evaluator struct {
	Config RuleConfig
}

func NewEvaluator(cfg RuleConfig) *Evaluator { return &Evaluator{Config: cfg} }

func (e *Evaluator) straightHigh(ranksDesc [3]int) (int, bool) {
	asc := []int{ranksDesc[2], ranksDesc[1], ranksDesc[0]}
	if asc[0]+1 == asc[1] && asc[1]+1 == asc[2] {
		return asc[2], true
	}
	if e.Config.A23IsLowestStraight && asc[0] == 2 && asc[1] == 3 && asc[2] == 14 {
		return 3, true
	}
	return 0, false
}

func (e *Evaluator) Evaluate(cards []Card) HandRank {
	if len(cards) != 3 {
		panic("ZhaJinHua hands have exactly 3 cards")
	}
	ranks := []int{cards[0].Rank, cards[1].Rank, cards[2].Rank}
	sort.Sort(sort.Reverse(sort.IntSlice(ranks)))
	rd := [3]int{ranks[0], ranks[1], ranks[2]}

	sameSuit := cards[0].Suit == cards[1].Suit && cards[1].Suit == cards[2].Suit
	trips := rd[0] == rd[1] && rd[1] == rd[2]
	pair := !trips && (rd[0] == rd[1] || rd[1] == rd[2])
	sh, isStraight := e.straightHigh(rd)

	asc := []int{rd[2], rd[1], rd[0]}
	special := e.Config.Special235BeatsLeopard && !sameSuit &&
		asc[0] == 2 && asc[1] == 3 && asc[2] == 5

	switch {
	case trips:
		return HandRank{Category: Leopard, Name: categoryCN[Leopard], Tiebreakers: []int{rd[0]}}
	case sameSuit && isStraight:
		return HandRank{Category: StraightFlush, Name: categoryCN[StraightFlush], Tiebreakers: []int{sh}}
	case sameSuit:
		return HandRank{Category: Flush, Name: categoryCN[Flush], Tiebreakers: ranks}
	case isStraight:
		return HandRank{Category: Straight, Name: categoryCN[Straight], Tiebreakers: []int{sh}}
	case pair:
		var pairRank, kicker int
		if rd[0] == rd[1] {
			pairRank, kicker = rd[0], rd[2]
		} else {
			pairRank, kicker = rd[1], rd[0]
		}
		return HandRank{Category: Pair, Name: categoryCN[Pair], Tiebreakers: []int{pairRank, kicker}}
	case special:
		return HandRank{Category: HighCard, Name: "235", Tiebreakers: ranks, Special235: true}
	default:
		return HandRank{Category: HighCard, Name: categoryCN[HighCard], Tiebreakers: ranks}
	}
}

func (e *Evaluator) categoryStrength(c HandCategory) int {
	switch c {
	case HighCard:
		return 1
	case Pair:
		return 2
	case Straight:
		if e.Config.FlushBeatsStraight {
			return 3
		}
		return 4
	case Flush:
		if e.Config.FlushBeatsStraight {
			return 4
		}
		return 3
	case StraightFlush:
		return 5
	case Leopard:
		return 6
	}
	return 0
}

// Compare returns >0 if a wins, <0 if b wins, 0 for a tie.
func (e *Evaluator) Compare(a, b HandRank) int {
	if a.Special235 != b.Special235 {
		other := b
		if b.Special235 {
			other = a
		}
		if other.Category == Leopard {
			if a.Special235 {
				return 1
			}
			return -1
		}
	}
	sa, sb := e.categoryStrength(a.Category), e.categoryStrength(b.Category)
	if sa != sb {
		return sa - sb
	}
	n := len(a.Tiebreakers)
	if len(b.Tiebreakers) < n {
		n = len(b.Tiebreakers)
	}
	for i := 0; i < n; i++ {
		if d := a.Tiebreakers[i] - b.Tiebreakers[i]; d != 0 {
			return d
		}
	}
	return 0
}
