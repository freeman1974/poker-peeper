package game

import "fmt"

// ActionType is the recommended next action.
type ActionType string

const (
	ActionCall ActionType = "CALL"
	ActionPass ActionType = "PASS"
	ActionFold ActionType = "FOLD"
)

func (a ActionType) CNName() string {
	switch a {
	case ActionCall:
		return "拿牌"
	case ActionPass:
		return "过牌"
	case ActionFold:
		return "弃牌"
	}
	return string(a)
}

// Advice is the recommendation returned to the app.
type Advice struct {
	Action         ActionType `json:"action"`
	ActionCN       string     `json:"actionCN"`
	Confidence     float64    `json:"confidence"`
	WinRate        float64    `json:"winRate"`
	PotOdds        float64    `json:"potOdds"`
	EvCall         float64    `json:"evCall"`
	RaiseSuggested bool       `json:"raiseSuggested"`
	Reason         string     `json:"reason"`
}

type Advisor struct {
	Config RuleConfig
}

func (ad *Advisor) Advise(winRate float64, pot, callAmount, opponents int, hand *HandRank) Advice {
	p := clamp01(winRate)
	potOdds := 0.0
	if pot+callAmount > 0 {
		potOdds = float64(callAmount) / float64(pot+callAmount)
	}
	evCall := p*float64(pot+callAmount) - (1-p)*float64(callAmount)

	strong := hand != nil && (hand.Category == Leopard || hand.Category == StraightFlush || hand.Special235)

	var action ActionType
	if callAmount <= 0 {
		if p >= 0.50 || strong {
			action = ActionCall
		} else {
			action = ActionPass
		}
	} else {
		switch {
		case strong:
			action = ActionCall
		case p >= 0.62:
			action = ActionCall
		case p >= potOdds+0.05:
			action = ActionCall
		case p >= potOdds:
			action = ActionCall
		default:
			action = ActionFold
		}
	}

	raiseSuggested := action == ActionCall && (strong || p >= 0.68)
	var confidence float64
	switch action {
	case ActionCall:
		confidence = clamp01(0.5 + (p - potOdds))
	case ActionPass:
		confidence = clamp01(0.5 + (0.5 - p))
	case ActionFold:
		confidence = clamp01(0.5 + (potOdds - p))
	}

	reason := fmt.Sprintf("胜率 %.1f%%，底池赔率 %.1f%%", p*100, potOdds*100)
	if hand != nil {
		reason += fmt.Sprintf("，牌型 %s", hand.DisplayName())
	}
	reason += "；"
	switch action {
	case ActionCall:
		if callAmount <= 0 {
			reason += "可免费继续，建议拿牌"
		} else if evCall >= 0 {
			reason += fmt.Sprintf("跟注期望值为正（%+.0f），建议拿牌", evCall)
		} else {
			reason += "牌力/赔率可接受，建议拿牌"
		}
	case ActionPass:
		reason += "无下注压力，建议过牌"
	case ActionFold:
		reason += "胜率低于底池赔率，建议弃牌"
	}

	return Advice{
		Action:         action,
		ActionCN:       action.CNName(),
		Confidence:     confidence,
		WinRate:        p,
		PotOdds:        potOdds,
		EvCall:         evCall,
		RaiseSuggested: raiseSuggested,
		Reason:         reason,
	}
}

func clamp01(v float64) float64 {
	if v < 0 {
		return 0
	}
	if v > 1 {
		return 1
	}
	return v
}
