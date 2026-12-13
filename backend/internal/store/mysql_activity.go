package store

import (
	"context"
	"database/sql"
	"time"
)

const activityLoginsSchema = `
CREATE TABLE IF NOT EXISTS user_logins (
    id        BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    username  VARCHAR(32)  NOT NULL,
    login_at  DATETIME     NOT NULL,
    logout_at DATETIME     NULL,
    last_seen DATETIME     NOT NULL,
    KEY idx_user_logins_user (username, login_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;`

const activityPlaysSchema = `
CREATE TABLE IF NOT EXISTS game_plays (
    id         BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    username   VARCHAR(32)  NOT NULL,
    game       VARCHAR(32)  NOT NULL,
    started_at DATETIME     NOT NULL,
    ended_at   DATETIME     NULL,
    KEY idx_game_plays_user (username, game, started_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;`

func ensureActivitySchema(ctx context.Context, db *sql.DB) error {
	if _, err := db.ExecContext(ctx, activityLoginsSchema); err != nil {
		return err
	}
	_, err := db.ExecContext(ctx, activityPlaysSchema)
	return err
}

func (m *MySQL) StartLogin(ctx context.Context, username string, at time.Time) (int64, error) {
	res, err := m.db.ExecContext(ctx,
		`INSERT INTO user_logins (username, login_at, last_seen) VALUES (?, ?, ?)`,
		username, at, at,
	)
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

func (m *MySQL) EndLogin(ctx context.Context, id int64, at time.Time) error {
	_, err := m.db.ExecContext(ctx,
		`UPDATE user_logins SET logout_at = ?, last_seen = GREATEST(last_seen, ?) WHERE id = ?`,
		at, at, id,
	)
	return err
}

func (m *MySQL) TouchLogin(ctx context.Context, id int64, at time.Time) error {
	_, err := m.db.ExecContext(ctx,
		`UPDATE user_logins SET last_seen = ? WHERE id = ? AND last_seen < ?`,
		at, id, at,
	)
	return err
}

func (m *MySQL) StartPlay(ctx context.Context, username, game string, at time.Time) error {
	if _, err := m.db.ExecContext(ctx,
		`UPDATE game_plays SET ended_at = ? WHERE username = ? AND game = ? AND ended_at IS NULL`,
		at, username, game,
	); err != nil {
		return err
	}
	_, err := m.db.ExecContext(ctx,
		`INSERT INTO game_plays (username, game, started_at) VALUES (?, ?, ?)`,
		username, game, at,
	)
	return err
}

func (m *MySQL) EndPlay(ctx context.Context, username, game string, at time.Time) error {
	_, err := m.db.ExecContext(ctx,
		`UPDATE game_plays SET ended_at = ? WHERE username = ? AND game = ? AND ended_at IS NULL`,
		at, username, game,
	)
	return err
}

func (m *MySQL) EndAllPlays(ctx context.Context, username string, at time.Time) error {
	_, err := m.db.ExecContext(ctx,
		`UPDATE game_plays SET ended_at = ? WHERE username = ? AND ended_at IS NULL`,
		at, username,
	)
	return err
}

func (m *MySQL) OnlineTotals(ctx context.Context) (map[string]int64, error) {
	rows, err := m.db.QueryContext(ctx, `
		SELECT username, SUM(GREATEST(0, TIMESTAMPDIFF(SECOND, login_at, COALESCE(logout_at, last_seen))))
		FROM user_logins GROUP BY username`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make(map[string]int64)
	for rows.Next() {
		var username string
		var seconds int64
		if err := rows.Scan(&username, &seconds); err != nil {
			return nil, err
		}
		out[username] = seconds
	}
	return out, rows.Err()
}

func (m *MySQL) PlayTotals(ctx context.Context) ([]GamePlayTotal, error) {
	now := time.Now()
	rows, err := m.db.QueryContext(ctx, `
		SELECT username, game, SUM(GREATEST(0, TIMESTAMPDIFF(SECOND, started_at, COALESCE(ended_at, ?))))
		FROM game_plays GROUP BY username, game ORDER BY username, game`, now)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []GamePlayTotal
	for rows.Next() {
		var item GamePlayTotal
		if err := rows.Scan(&item.Username, &item.Game, &item.Seconds); err != nil {
			return nil, err
		}
		out = append(out, item)
	}
	return out, rows.Err()
}

func (m *MySQL) RecentLogins(ctx context.Context, limit int) ([]UserLogin, error) {
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	rows, err := m.db.QueryContext(ctx,
		`SELECT username, login_at, logout_at, last_seen FROM user_logins ORDER BY login_at DESC LIMIT ?`,
		limit,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []UserLogin
	for rows.Next() {
		var item UserLogin
		var logout sql.NullTime
		if err := rows.Scan(&item.Username, &item.LoginAt, &logout, &item.LastSeen); err != nil {
			return nil, err
		}
		if logout.Valid {
			t := logout.Time
			item.LogoutAt = &t
		}
		out = append(out, item)
	}
	return out, rows.Err()
}
