package game

import (
	"math/rand"
	"sync"
	"time"
)

type PlayerState struct {
	ID     int    `json:"id"`
	Seat   int    `json:"seat"`
	Name   string `json:"name"`
	Cards  []Card `json:"cards"`
	Chips  int    `json:"chips"`
	Folded bool   `json:"folded"`
	Seen   bool   `json:"seen"`
}

type GamePhase string

const (
	PhaseBetting  GamePhase = "BETTING"
	PhaseShowdown GamePhase = "SHOWDOWN"
)

// GameSession is the virtual dealer + simplified table state.
type GameSession struct {
	mu         sync.Mutex
	Config     RuleConfig
	HeroSeat   int
	Players    []*PlayerState
	Pot        int
	CurrentBet int
	Round      int
	Phase      GamePhase
	Winners    []int
	Message    string

	seed      int64
	evaluator *Evaluator
	rng       *rand.Rand
}

func NewSession(cfg RuleConfig, heroSeat int, seed int64) *GameSession {
	if cfg.PlayerCount < 2 {
		cfg.PlayerCount = 2
	}
	if cfg.PlayerCount > 8 {
		cfg.PlayerCount = 8
	}
	if heroSeat < 0 || heroSeat >= cfg.PlayerCount {
		heroSeat = 0
	}
	s := &GameSession{
		Config:    cfg,
		HeroSeat:  heroSeat,
		seed:      seed,
		evaluator: NewEvaluator(cfg),
		rng:       rand.New(rand.NewSource(seed)),
	}
	s.startHandLocked()
	return s
}

func (s *GameSession) Seed() int64 { return s.seed }

func (s *GameSession) startHandLocked() {
	deck := ShuffledDeck(s.rng)
	s.Players = make([]*PlayerState, 0, s.Config.PlayerCount)
	for i := 0; i < s.Config.PlayerCount; i++ {
		name := "玩家" + itoa(i+1)
		if i == s.HeroSeat {
			name = "我"
		}
		s.Players = append(s.Players, &PlayerState{
			ID:    i,
			Seat:  i,
			Name:  name,
			Cards: append([]Card(nil), deck[i*3:i*3+3]...),
			Chips: s.Config.InitialChips,
			Seen:  true,
		})
	}
	s.Pot = 0
	for _, p := range s.Players {
		pay := s.Config.Ante
		if pay > p.Chips {
			pay = p.Chips
		}
		p.Chips -= pay
		s.Pot += pay
	}
	s.CurrentBet = s.Config.Ante
	s.Round = 1
	s.Phase = PhaseBetting
	s.Winners = nil
	s.Message = "新一局开始，底注 " + itoa(s.Config.Ante)
}

// StartHand deals a fresh hand.
func (s *GameSession) StartHand() StateView {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.startHandLocked()
	return s.stateLocked()
}

func (s *GameSession) activeLocked() []*PlayerState {
	out := make([]*PlayerState, 0, len(s.Players))
	for _, p := range s.Players {
		if !p.Folded {
			out = append(out, p)
		}
	}
	return out
}

func (s *GameSession) heroLocked() *PlayerState { return s.Players[s.HeroSeat] }

func (s *GameSession) callAmountLocked(p *PlayerState) int {
	base := float64(s.CurrentBet)
	if !p.Seen {
		base *= s.Config.BlindBetRatio
	}
	v := int(base + 0.5)
	if v < 0 {
		return 0
	}
	return v
}

type StateView struct {
	Config     RuleConfig     `json:"config"`
	HeroSeat   int            `json:"heroSeat"`
	Players    []*PlayerState `json:"players"`
	Pot        int            `json:"pot"`
	CurrentBet int            `json:"currentBet"`
	Round      int            `json:"round"`
	Phase      GamePhase      `json:"phase"`
	Winners    []int          `json:"winners"`
	Message    string         `json:"message"`
	HeroCards  []Card         `json:"heroCards"`
	CallAmount int            `json:"callAmount"`
	HeroHand   *HandRank      `json:"heroHand"`
}

func (s *GameSession) State() StateView {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.stateLocked()
}

func (s *GameSession) stateLocked() StateView {
	h := s.heroLocked()
	hand := s.evaluator.Evaluate(h.Cards)
	return StateView{
		Config:     s.Config,
		HeroSeat:   s.HeroSeat,
		Players:    s.Players,
		Pot:        s.Pot,
		CurrentBet: s.CurrentBet,
		Round:      s.Round,
		Phase:      s.Phase,
		Winners:    s.Winners,
		Message:    s.Message,
		HeroCards:  h.Cards,
		CallAmount: s.callAmountLocked(h),
		HeroHand:   &hand,
	}
}

func (s *GameSession) Advice() Advice {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.adviceLocked()
}

func (s *GameSession) adviceLocked() Advice {
	h := s.heroLocked()
	opponents := 0
	for _, p := range s.activeLocked() {
		if p.Seat != s.HeroSeat {
			opponents++
		}
	}
	if opponents < 1 {
		opponents = 1
	}
	eq := &Equity{Evaluator: s.evaluator}
	rng := rand.New(rand.NewSource(time.Now().UnixNano()))
	iterations := 20000
	if s.Config.PlayerCount <= 4 {
		iterations = 30000
	}
	win := eq.WinRate(h.Cards, opponents, nil, iterations, rng)
	ad := &Advisor{Config: s.Config}
	hand := s.evaluator.Evaluate(h.Cards)
	return ad.Advise(win, s.Pot, s.callAmountLocked(h), opponents, &hand)
}

// Act applies the hero action, then runs the simplified opponent policy.
func (s *GameSession) Act(action ActionType) (StateView, Advice) {
	s.mu.Lock()
	defer s.mu.Unlock()

	if s.Phase != PhaseBetting {
		return s.stateLocked(), s.adviceLocked()
	}
	h := s.heroLocked()
	switch action {
	case ActionFold:
		h.Folded = true
		s.Message = "我弃牌"
	case ActionCall:
		pay := s.callAmountLocked(h)
		if pay > h.Chips {
			pay = h.Chips
		}
		h.Chips -= pay
		s.Pot += pay
		s.Message = "我跟注 " + itoa(pay)
	case ActionPass:
		due := s.callAmountLocked(h)
		if due > 0 {
			pay := due
			if pay > h.Chips {
				pay = h.Chips
			}
			h.Chips -= pay
			s.Pot += pay
			s.Message = "我跟注 " + itoa(pay)
		} else {
			s.Message = "我过牌"
		}
	}

	others := 0
	for _, p := range s.activeLocked() {
		if p.Seat != s.HeroSeat {
			others++
		}
	}
	if others == 0 {
		s.showdownLocked()
		adv := s.adviceLocked()
		return s.stateLocked(), adv
	}

	for _, p := range s.activeLocked() {
		if p.Seat == s.HeroSeat {
			continue
		}
		rank := s.evaluator.Evaluate(p.Cards)
		foldChance := 0.35
		switch rank.Category {
		case Pair:
			foldChance = 0.15
		case Straight, Flush, StraightFlush, Leopard:
			foldChance = 0.03
		}
		if s.Round >= 2 && s.rng.Float64() < foldChance {
			p.Folded = true
			continue
		}
		pay := s.callAmountLocked(p)
		if pay > p.Chips {
			pay = p.Chips
		}
		p.Chips -= pay
		s.Pot += pay
	}

	if s.Round < s.Config.MaxRounds && s.rng.Float64() < 0.25 {
		next := s.CurrentBet * 2
		if s.Config.BetCap > 0 && next > s.Config.BetCap {
			next = s.Config.BetCap
		}
		s.CurrentBet = next
	}

	s.Round++
	if s.Round > s.Config.MaxRounds || len(s.activeLocked()) <= 1 {
		s.showdownLocked()
	}
	adv := s.adviceLocked()
	return s.stateLocked(), adv
}

func (s *GameSession) showdownLocked() {
	s.Phase = PhaseShowdown
	act := s.activeLocked()
	if len(act) == 0 {
		s.Winners = nil
		s.Message = "全部弃牌，本局结束"
		return
	}
	best := act[0]
	bestRank := s.evaluator.Evaluate(best.Cards)
	winners := []*PlayerState{best}
	for _, p := range act[1:] {
		r := s.evaluator.Evaluate(p.Cards)
		c := s.evaluator.Compare(r, bestRank)
		if c > 0 {
			best = p
			bestRank = r
			winners = []*PlayerState{p}
		} else if c == 0 {
			winners = append(winners, p)
		}
	}
	s.Winners = make([]int, 0, len(winners))
	for _, w := range winners {
		s.Winners = append(s.Winners, w.Seat)
	}
	share := s.Pot / len(winners)
	names := ""
	for i, w := range winners {
		w.Chips += share
		if i > 0 {
			names += "、"
		}
		names += w.Name
	}
	s.Message = "摊牌：" + names + " 获胜，赢得 " + itoa(share)
}

func itoa(v int) string {
	if v == 0 {
		return "0"
	}
	neg := v < 0
	if neg {
		v = -v
	}
	var buf [20]byte
	i := len(buf)
	for v > 0 {
		i--
		buf[i] = byte('0' + v%10)
		v /= 10
	}
	if neg {
		i--
		buf[i] = '-'
	}
	return string(buf[i:])
}
