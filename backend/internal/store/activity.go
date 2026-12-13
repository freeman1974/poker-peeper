package store

import (
	"context"
	"sort"
	"sync"
	"time"
)

// UserLogin is one persisted login session used for online-time reporting.
type UserLogin struct {
	Username string     `json:"username"`
	LoginAt  time.Time  `json:"loginAt"`
	LogoutAt *time.Time `json:"logoutAt,omitempty"`
	LastSeen time.Time  `json:"lastSeen"`
}

// GamePlayTotal is accumulated play time for one user and game.
type GamePlayTotal struct {
	Username string `json:"username"`
	Game     string `json:"game"`
	Seconds  int64  `json:"seconds"`
}

// UserActivity persists login/logout and per-game play time. Implementations must
// be safe for concurrent use. Tracking is best-effort: callers may ignore errors.
type UserActivity interface {
	StartLogin(ctx context.Context, username string, at time.Time) (int64, error)
	EndLogin(ctx context.Context, id int64, at time.Time) error
	TouchLogin(ctx context.Context, id int64, at time.Time) error

	StartPlay(ctx context.Context, username, game string, at time.Time) error
	EndPlay(ctx context.Context, username, game string, at time.Time) error
	EndAllPlays(ctx context.Context, username string, at time.Time) error

	OnlineTotals(ctx context.Context) (map[string]int64, error)
	PlayTotals(ctx context.Context) ([]GamePlayTotal, error)
	RecentLogins(ctx context.Context, limit int) ([]UserLogin, error)
}

type memLogin struct {
	id       int64
	username string
	loginAt  time.Time
	logoutAt *time.Time
	lastSeen time.Time
}

type memPlay struct {
	username  string
	game      string
	startedAt time.Time
	endedAt   *time.Time
}

// MemoryActivity is an in-memory UserActivity used when MySQL is unavailable.
type MemoryActivity struct {
	mu     sync.Mutex
	logins []memLogin
	plays  []memPlay
	nextID int64
	now    func() time.Time
}

func NewMemoryActivity() *MemoryActivity {
	return &MemoryActivity{now: time.Now}
}

func (m *MemoryActivity) StartLogin(_ context.Context, username string, at time.Time) (int64, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.nextID++
	id := m.nextID
	m.logins = append(m.logins, memLogin{id: id, username: username, loginAt: at, lastSeen: at})
	return id, nil
}

func (m *MemoryActivity) EndLogin(_ context.Context, id int64, at time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	for i := range m.logins {
		if m.logins[i].id == id {
			t := at
			m.logins[i].logoutAt = &t
			if at.After(m.logins[i].lastSeen) {
				m.logins[i].lastSeen = at
			}
			return nil
		}
	}
	return nil
}

func (m *MemoryActivity) TouchLogin(_ context.Context, id int64, at time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	for i := range m.logins {
		if m.logins[i].id == id && at.After(m.logins[i].lastSeen) {
			m.logins[i].lastSeen = at
			return nil
		}
	}
	return nil
}

func (m *MemoryActivity) StartPlay(_ context.Context, username, game string, at time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	for i := range m.plays {
		if m.plays[i].username == username && m.plays[i].game == game && m.plays[i].endedAt == nil {
			t := at
			m.plays[i].endedAt = &t
		}
	}
	m.plays = append(m.plays, memPlay{username: username, game: game, startedAt: at})
	return nil
}

func (m *MemoryActivity) EndPlay(_ context.Context, username, game string, at time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	for i := range m.plays {
		if m.plays[i].username == username && m.plays[i].game == game && m.plays[i].endedAt == nil {
			t := at
			m.plays[i].endedAt = &t
		}
	}
	return nil
}

func (m *MemoryActivity) EndAllPlays(_ context.Context, username string, at time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	for i := range m.plays {
		if m.plays[i].username == username && m.plays[i].endedAt == nil {
			t := at
			m.plays[i].endedAt = &t
		}
	}
	return nil
}

func (m *MemoryActivity) OnlineTotals(_ context.Context) (map[string]int64, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	out := make(map[string]int64)
	for _, l := range m.logins {
		end := l.lastSeen
		if l.logoutAt != nil {
			end = *l.logoutAt
		}
		if d := int64(end.Sub(l.loginAt).Seconds()); d > 0 {
			out[l.username] += d
		}
	}
	return out, nil
}

func (m *MemoryActivity) PlayTotals(_ context.Context) ([]GamePlayTotal, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	now := m.now()
	agg := make(map[[2]string]int64)
	for _, p := range m.plays {
		end := now
		if p.endedAt != nil {
			end = *p.endedAt
		}
		if d := int64(end.Sub(p.startedAt).Seconds()); d > 0 {
			agg[[2]string{p.username, p.game}] += d
		}
	}
	out := make([]GamePlayTotal, 0, len(agg))
	for key, seconds := range agg {
		out = append(out, GamePlayTotal{Username: key[0], Game: key[1], Seconds: seconds})
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Username != out[j].Username {
			return out[i].Username < out[j].Username
		}
		return out[i].Game < out[j].Game
	})
	return out, nil
}

func (m *MemoryActivity) RecentLogins(_ context.Context, limit int) ([]UserLogin, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	out := make([]UserLogin, 0, len(m.logins))
	for _, l := range m.logins {
		var logout *time.Time
		if l.logoutAt != nil {
			t := *l.logoutAt
			logout = &t
		}
		out = append(out, UserLogin{Username: l.username, LoginAt: l.loginAt, LogoutAt: logout, LastSeen: l.lastSeen})
	}
	sort.Slice(out, func(i, j int) bool { return out[i].LoginAt.After(out[j].LoginAt) })
	if limit > 0 && len(out) > limit {
		out = out[:limit]
	}
	return out, nil
}
