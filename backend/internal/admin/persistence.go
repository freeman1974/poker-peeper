package admin

import (
	"context"
	"database/sql"
	"errors"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"

	"golang.org/x/crypto/bcrypt"
	_ "modernc.org/sqlite"
)

func OpenDB(path, initialPassword, uploadsDir string) (*sql.DB, error) {
	file, err := os.OpenFile(path, os.O_CREATE|os.O_RDONLY, 0600)
	if err != nil {
		return nil, err
	}
	if err := file.Close(); err != nil {
		return nil, err
	}
	db, err := sql.Open("sqlite", path)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1)
	if err := initDB(db, initialPassword, uploadsDir); err != nil {
		db.Close()
		return nil, err
	}
	return db, nil
}

func initDB(db *sql.DB, initialPassword, uploadsDir string) error {
	if _, err := db.Exec(`
		CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL);
		CREATE TABLE IF NOT EXISTS replays (name TEXT PRIMARY KEY, original TEXT NOT NULL, size INTEGER NOT NULL, created TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP);
		CREATE TABLE IF NOT EXISTS app_users (username TEXT PRIMARY KEY, password_hash TEXT NOT NULL, must_change INTEGER NOT NULL, status TEXT NOT NULL DEFAULT 'active', expires_at INTEGER);
		CREATE TABLE IF NOT EXISTS app_sessions (digest TEXT PRIMARY KEY, username TEXT NOT NULL, expires INTEGER NOT NULL, login_id INTEGER);
		CREATE TABLE IF NOT EXISTS wallets (username TEXT PRIMARY KEY, currency TEXT NOT NULL DEFAULT 'USDT', balance_micros INTEGER NOT NULL DEFAULT 60000000, last_charge_date TEXT);
		CREATE TABLE IF NOT EXISTS wallet_ledger (id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL, kind TEXT NOT NULL, amount_micros INTEGER NOT NULL, currency TEXT NOT NULL, reference TEXT, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP);
		CREATE TABLE IF NOT EXISTS recharge_requests (id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL, network TEXT NOT NULL, amount_micros INTEGER NOT NULL, tx_hash TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'PENDING', created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, reviewed_at TEXT, UNIQUE(network, tx_hash));
		CREATE TABLE IF NOT EXISTS payment_addresses (network TEXT PRIMARY KEY, address TEXT NOT NULL);
		CREATE INDEX IF NOT EXISTS app_sessions_username ON app_sessions (username);
		INSERT OR IGNORE INTO settings VALUES ('minimum_version', '0.9.0');
	`); err != nil {
		return err
	}
	if err := ensureColumn(db, "app_users", "status", `ALTER TABLE app_users ADD COLUMN status TEXT NOT NULL DEFAULT 'active'`); err != nil {
		return err
	}
	if err := ensureColumn(db, "app_users", "expires_at", `ALTER TABLE app_users ADD COLUMN expires_at INTEGER`); err != nil {
		return err
	}
	if err := ensureColumn(db, "app_sessions", "login_id", `ALTER TABLE app_sessions ADD COLUMN login_id INTEGER`); err != nil {
		return err
	}
	var initialized string
	err := db.QueryRow(`SELECT value FROM settings WHERE key = 'password_hash'`).Scan(&initialized)
	if errors.Is(err, sql.ErrNoRows) && initialPassword != "" {
		hash, err := bcrypt.GenerateFromPassword([]byte(initialPassword), bcrypt.DefaultCost)
		if err != nil {
			return err
		}
		if _, err := db.Exec(`INSERT INTO settings VALUES ('password_hash', ?)`, string(hash)); err != nil {
			return err
		}
	} else if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return err
	}
	entries, err := os.ReadDir(uploadsDir)
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	if err != nil {
		return err
	}
	for _, entry := range entries {
		if !entry.Type().IsRegular() || !mediaName.MatchString(entry.Name()) {
			continue
		}
		info, err := entry.Info()
		if err != nil {
			return err
		}
		if _, err := db.Exec(`INSERT OR IGNORE INTO replays (name, original, size, created) VALUES (?, ?, ?, ?)`, entry.Name(), entry.Name(), info.Size(), info.ModTime().UTC().Format("2006-01-02 15:04:05")); err != nil {
			return err
		}
	}
	return nil
}

// ensureColumn adds a column to an existing SQLite table when missing.
func ensureColumn(db *sql.DB, table, column, alter string) error {
	rows, err := db.Query(`PRAGMA table_info(` + table + `)`)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var cid, notNull, pk int
		var name, ctype string
		var dflt sql.NullString
		if err := rows.Scan(&cid, &name, &ctype, &notNull, &dflt, &pk); err != nil {
			return err
		}
		if name == column {
			return nil
		}
	}
	if err := rows.Err(); err != nil {
		return err
	}
	_, err = db.Exec(alter)
	return err
}

type release struct {
	Name, Version string
	Code          int
}

var releaseName = regexp.MustCompile(`^peeper-v((?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]?)\.(?:0|[1-9][0-9]?))\.apk$`)

func (h *Handler) releases() []release {
	entries, _ := os.ReadDir(h.opt.DownloadsDir)
	var result []release
	for _, entry := range entries {
		match := releaseName.FindStringSubmatch(entry.Name())
		if entry.Type().IsRegular() && match != nil {
			result = append(result, release{entry.Name(), match[1], versionCode(match[1])})
		}
	}
	sort.Slice(result, func(i, j int) bool { return result[i].Code > result[j].Code })
	return result
}

func versionCode(v string) int {
	if !releaseName.MatchString("peeper-v" + v + ".apk") {
		return -1
	}
	code := 0
	for _, part := range strings.Split(v, ".") {
		n, _ := strconv.Atoi(part)
		code = code*100 + n
	}
	return code
}

func (h *Handler) minimum(ctx context.Context) (string, error) {
	var v string
	err := h.opt.DB.QueryRowContext(ctx, `SELECT value FROM settings WHERE key = 'minimum_version'`).Scan(&v)
	return v, err
}

func (h *Handler) versionPolicy(w http.ResponseWriter, r *http.Request) {
	v, err := h.minimum(r.Context())
	if err != nil {
		http.Error(w, "version policy unavailable", 503)
		return
	}
	data := map[string]any{"minimumVersion": v, "minimumVersionCode": versionCode(v)}
	if list := h.releases(); len(list) > 0 && list[0].Code >= versionCode(v) {
		data["downloadUrl"] = strings.TrimRight(h.opt.PublicBaseURL, "/") + "/releases/" + list[0].Name
	}
	w.Header().Set("Cache-Control", "no-store")
	writeJSON(w, 200, data)
}

func (h *Handler) changeMinimum(w http.ResponseWriter, r *http.Request) {
	if !h.managementForm(w, r) {
		return
	}
	v := r.FormValue("version")
	for _, apk := range h.releases() {
		if apk.Version == v {
			if _, err := h.opt.DB.ExecContext(r.Context(), `UPDATE settings SET value = ? WHERE key = 'minimum_version'`, v); err != nil {
				http.Error(w, "could not save minimum version", 500)
				return
			}
			http.Redirect(w, r, "/admin/", 303)
			return
		}
	}
	http.Error(w, "select a published APK version", 400)
}

func (h *Handler) deleteRelease(w http.ResponseWriter, r *http.Request) {
	if !h.managementForm(w, r) {
		return
	}
	name := r.PathValue("name")
	if !releaseName.MatchString(name) {
		http.NotFound(w, r)
		return
	}
	list := h.releases()
	if len(list) > 0 && list[0].Name == name {
		http.Error(w, "不能删除最新版本", 400)
		return
	}
	if err := os.Remove(filepath.Join(h.opt.DownloadsDir, name)); err != nil && !errors.Is(err, os.ErrNotExist) {
		http.Error(w, "could not delete release", 500)
		return
	}
	http.Redirect(w, r, "/admin/", 303)
}

func (h *Handler) changePassword(w http.ResponseWriter, r *http.Request) {
	if !h.managementForm(w, r) {
		return
	}
	_, current, _ := r.BasicAuth()
	if r.FormValue("current") != current {
		http.Error(w, "current password is incorrect", 400)
		return
	}
	next := r.FormValue("password")
	if len(next) < 12 || len(next) > 72 || next != r.FormValue("confirmation") {
		http.Error(w, "use a matching new password of 12 to 72 bytes", 400)
		return
	}
	var old string
	if err := h.opt.DB.QueryRowContext(r.Context(), `SELECT value FROM settings WHERE key = 'password_hash'`).Scan(&old); err != nil || bcrypt.CompareHashAndPassword([]byte(old), []byte(current)) != nil {
		http.Error(w, "administrator credentials changed; sign in again", 409)
		return
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(next), bcrypt.DefaultCost)
	if err != nil {
		http.Error(w, "could not hash password", 500)
		return
	}
	res, err := h.opt.DB.ExecContext(r.Context(), `UPDATE settings SET value = ? WHERE key = 'password_hash' AND value = ?`, string(hash), old)
	if err != nil {
		http.Error(w, "could not save password", 500)
		return
	}
	if n, _ := res.RowsAffected(); n != 1 {
		http.Error(w, "administrator credentials changed; sign in again", 409)
		return
	}
	http.Redirect(w, r, "/admin/", 303)
}

func (h *Handler) managementForm(w http.ResponseWriter, r *http.Request) bool {
	if !h.authorized(w, r) || !sameOrigin(w, r) {
		return false
	}
	r.Body = http.MaxBytesReader(w, r.Body, 4096)
	if err := r.ParseForm(); err != nil {
		http.Error(w, "invalid form", 400)
		return false
	}
	return true
}

func sameOrigin(w http.ResponseWriter, r *http.Request) bool {
	if origin := r.Header.Get("Origin"); origin != "https://"+r.Host && origin != "http://"+r.Host {
		http.Error(w, "same-origin request required", 403)
		return false
	}
	return true
}
