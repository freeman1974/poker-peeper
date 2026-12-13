package store

import (
	"context"
	"sort"
	"sync"
	"time"
)

// GameRecord is the persisted metadata for a game.
type GameRecord struct {
	ID         string    `json:"id"`
	ConfigJSON string    `json:"config"`
	HeroSeat   int       `json:"heroSeat"`
	Seed       int64     `json:"seed"`
	CreatedAt  time.Time `json:"createdAt"`
}

// ActionRecord is a single persisted action.
type ActionRecord struct {
	Seq       int       `json:"seq"`
	Action    string    `json:"action"`
	CreatedAt time.Time `json:"createdAt"`
}

// Stats is the aggregate used by the admin dashboard.
type Stats struct {
	Games   int `json:"games"`
	Actions int `json:"actions"`
}

// Store persists game metadata and actions and exposes read APIs for admin.
type Store interface {
	SaveGame(ctx context.Context, r GameRecord) error
	SaveAction(ctx context.Context, gameID string, seq int, action string) error

	ListGames(ctx context.Context, limit int) ([]GameRecord, error)
	GetGame(ctx context.Context, id string) (*GameRecord, error)
	ListActions(ctx context.Context, gameID string, limit int) ([]ActionRecord, error)
	Stats(ctx context.Context) (Stats, error)

	Close() error
}

// Memory is a no-dependency fallback store (used when MYSQL_DSN is empty).
type Memory struct {
	mu      sync.Mutex
	games   map[string]GameRecord
	actions map[string][]ActionRecord
}

func NewMemory() *Memory {
	return &Memory{
		games:   make(map[string]GameRecord),
		actions: make(map[string][]ActionRecord),
	}
}

func (m *Memory) SaveGame(_ context.Context, r GameRecord) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if r.CreatedAt.IsZero() {
		r.CreatedAt = time.Now()
	}
	m.games[r.ID] = r
	return nil
}

func (m *Memory) SaveAction(_ context.Context, gameID string, seq int, action string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.actions[gameID] = append(m.actions[gameID], ActionRecord{
		Seq:       seq,
		Action:    action,
		CreatedAt: time.Now(),
	})
	return nil
}

func (m *Memory) ListGames(_ context.Context, limit int) ([]GameRecord, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	out := make([]GameRecord, 0, len(m.games))
	for _, g := range m.games {
		out = append(out, g)
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].CreatedAt.Equal(out[j].CreatedAt) {
			return out[i].ID > out[j].ID
		}
		return out[i].CreatedAt.After(out[j].CreatedAt)
	})
	if limit > 0 && len(out) > limit {
		out = out[:limit]
	}
	return out, nil
}

func (m *Memory) GetGame(_ context.Context, id string) (*GameRecord, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	g, ok := m.games[id]
	if !ok {
		return nil, nil
	}
	return &g, nil
}

func (m *Memory) ListActions(_ context.Context, gameID string, limit int) ([]ActionRecord, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	src := m.actions[gameID]
	out := make([]ActionRecord, len(src))
	copy(out, src)
	sort.Slice(out, func(i, j int) bool { return out[i].Seq < out[j].Seq })
	if limit > 0 && len(out) > limit {
		out = out[:limit]
	}
	return out, nil
}

func (m *Memory) Stats(_ context.Context) (Stats, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	actions := 0
	for _, list := range m.actions {
		actions += len(list)
	}
	return Stats{Games: len(m.games), Actions: actions}, nil
}

func (m *Memory) Close() error { return nil }
