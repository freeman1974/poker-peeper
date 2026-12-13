package store

import (
	"context"
	"database/sql"
	"log"
	"time"

	_ "github.com/go-sql-driver/mysql"
)

// MySQL persists game metadata and actions in MySQL 8.
type MySQL struct {
	db *sql.DB
}

func OpenMySQL(dsn string, maxOpen, maxIdle int, lifetime time.Duration) (*MySQL, error) {
	db, err := sql.Open("mysql", dsn)
	if err != nil {
		return nil, err
	}
	if maxOpen > 0 {
		db.SetMaxOpenConns(maxOpen)
	}
	if maxIdle > 0 {
		db.SetMaxIdleConns(maxIdle)
	}
	if lifetime > 0 {
		db.SetConnMaxLifetime(lifetime)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if err := db.PingContext(ctx); err != nil {
		_ = db.Close()
		return nil, err
	}
	if err := ensureActivitySchema(ctx, db); err != nil {
		log.Printf("warning: could not create user activity tables: %v", err)
	}
	return &MySQL{db: db}, nil
}

func (m *MySQL) SaveGame(ctx context.Context, r GameRecord) error {
	_, err := m.db.ExecContext(ctx,
		`INSERT INTO games (id, config_json, hero_seat, seed) VALUES (?, ?, ?, ?)`,
		r.ID, r.ConfigJSON, r.HeroSeat, r.Seed,
	)
	return err
}

func (m *MySQL) SaveAction(ctx context.Context, gameID string, seq int, action string) error {
	_, err := m.db.ExecContext(ctx,
		`INSERT INTO game_actions (game_id, seq, action) VALUES (?, ?, ?)`,
		gameID, seq, action,
	)
	return err
}

func (m *MySQL) ListGames(ctx context.Context, limit int) ([]GameRecord, error) {
	if limit <= 0 || limit > 200 {
		limit = 50
	}
	rows, err := m.db.QueryContext(ctx,
		`SELECT id, config_json, hero_seat, seed, created_at FROM games ORDER BY created_at DESC LIMIT ?`,
		limit,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	out := make([]GameRecord, 0, limit)
	for rows.Next() {
		var g GameRecord
		if err := rows.Scan(&g.ID, &g.ConfigJSON, &g.HeroSeat, &g.Seed, &g.CreatedAt); err != nil {
			return nil, err
		}
		out = append(out, g)
	}
	return out, rows.Err()
}

func (m *MySQL) GetGame(ctx context.Context, id string) (*GameRecord, error) {
	row := m.db.QueryRowContext(ctx,
		`SELECT id, config_json, hero_seat, seed, created_at FROM games WHERE id = ?`, id)
	var g GameRecord
	if err := row.Scan(&g.ID, &g.ConfigJSON, &g.HeroSeat, &g.Seed, &g.CreatedAt); err != nil {
		if err == sql.ErrNoRows {
			return nil, nil
		}
		return nil, err
	}
	return &g, nil
}

func (m *MySQL) ListActions(ctx context.Context, gameID string, limit int) ([]ActionRecord, error) {
	if limit <= 0 || limit > 1000 {
		limit = 200
	}
	rows, err := m.db.QueryContext(ctx,
		`SELECT seq, action, created_at FROM game_actions WHERE game_id = ? ORDER BY seq ASC LIMIT ?`,
		gameID, limit,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	out := make([]ActionRecord, 0, limit)
	for rows.Next() {
		var a ActionRecord
		if err := rows.Scan(&a.Seq, &a.Action, &a.CreatedAt); err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

func (m *MySQL) Stats(ctx context.Context) (Stats, error) {
	var s Stats
	if err := m.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM games`).Scan(&s.Games); err != nil {
		return s, err
	}
	if err := m.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM game_actions`).Scan(&s.Actions); err != nil {
		return s, err
	}
	return s, nil
}

func (m *MySQL) Close() error { return m.db.Close() }
