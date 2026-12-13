package game

import "math/rand"

// Equity computes a Monte-Carlo win rate from the player's point of view:
// only the hero cards are known, unknown cards are sampled for the opponents.
type Equity struct {
	Evaluator *Evaluator
}

func (eq *Equity) WinRate(myCards []Card, opponents int, dead []Card, iterations int, rng *rand.Rand) float64 {
	if opponents < 1 {
		opponents = 1
	}
	if iterations <= 0 {
		iterations = 20000
	}
	myRank := eq.Evaluator.Evaluate(myCards)

	pool := make([]Card, 0, 52)
	for _, c := range FullDeck() {
		if containsCard(myCards, c) || containsCard(dead, c) {
			continue
		}
		pool = append(pool, c)
	}
	need := opponents * 3
	if len(pool) < need {
		return 0
	}

	var score float64
	idx := make([]int, len(pool))
	for i := range idx {
		idx[i] = i
	}
	for it := 0; it < iterations; it++ {
		for i := 0; i < need; i++ {
			j := i + rng.Intn(len(pool)-i)
			idx[i], idx[j] = idx[j], idx[i]
		}
		ties := 0
		lost := false
		for o := 0; o < opponents; o++ {
			base := o * 3
			opp := []Card{pool[idx[base]], pool[idx[base+1]], pool[idx[base+2]]}
			cmp := eq.Evaluator.Compare(myRank, eq.Evaluator.Evaluate(opp))
			if cmp < 0 {
				lost = true
				break
			}
			if cmp == 0 {
				ties++
			}
		}
		if !lost {
			score += 1.0 / float64(1+ties)
		}
	}
	return score / float64(iterations)
}
