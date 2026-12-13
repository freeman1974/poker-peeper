package admin

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"regexp"
	"strings"
	"time"
	"unicode/utf8"

	"golang.org/x/crypto/bcrypt"
	"peeper/backend/internal/store"
)

const (
	initialAppPassword = "12345678"
	appSessionLifetime = 24 * time.Hour
	// Match the work factor for an unknown account without storing a real user's hash.
	dummyAppHash = "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
)

var (
	appUsername = regexp.MustCompile(`^[A-Za-z0-9_.-]{1,32}$`)
	playGame    = regexp.MustCompile(`^[A-Za-z0-9_.-]{1,32}$`)
)

type appUser struct {
	Username           string `json:"username"`
	MustChangePassword bool   `json:"mustChangePassword"`
	Token              string `json:"token,omitempty"`
}

type accountRow struct {
	Username     string
	PasswordHash string
	MustChange   bool
	Status       string
	ExpiresAt    sql.NullInt64
}

func (a accountRow) expired(now time.Time) bool {
	return a.ExpiresAt.Valid && a.ExpiresAt.Int64 <= now.Unix()
}

func (a accountRow) active(now time.Time) bool {
	return a.Status == "active" && !a.expired(now)
}

func (h *Handler) activity() store.UserActivity { return h.opt.Activity }

func (h *Handler) RegisterAccounts(mux *http.ServeMux) {
	mux.HandleFunc("POST /api/v1/auth/login", h.appLogin)
	mux.HandleFunc("GET /api/v1/auth/session", h.appSession)
	mux.HandleFunc("POST /api/v1/auth/password", h.appPassword)
	mux.HandleFunc("POST /api/v1/auth/logout", h.appLogout)
	mux.HandleFunc("POST /api/v1/play/start", h.playStart)
	mux.HandleFunc("POST /api/v1/play/end", h.playEnd)
}

func (h *Handler) loadAccount(ctx context.Context, username string) (*accountRow, error) {
	row := h.opt.DB.QueryRowContext(ctx,
		`SELECT username, password_hash, must_change, status, expires_at FROM app_users WHERE username = ?`, username)
	var a accountRow
	if err := row.Scan(&a.Username, &a.PasswordHash, &a.MustChange, &a.Status, &a.ExpiresAt); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return nil, nil
		}
		return nil, err
	}
	return &a, nil
}

func accountResponse(w http.ResponseWriter, status int, data any) {
	w.Header().Set("Cache-Control", "no-store")
	if status == http.StatusNoContent {
		w.WriteHeader(status)
		return
	}
	if message, ok := data.(string); ok {
		data = map[string]string{"error": message}
	}
	writeJSON(w, status, data)
}

func accountBody(w http.ResponseWriter, r *http.Request, data any) bool {
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096))
	if err := dec.Decode(data); err != nil || dec.Decode(new(any)) != io.EOF {
		accountResponse(w, 400, "请求格式不正确")
		return false
	}
	return true
}

func sessionDigest(token string) string {
	sum := sha256.Sum256([]byte(token))
	return hex.EncodeToString(sum[:])
}

func newAppToken() (string, error) {
	var data [32]byte
	_, err := rand.Read(data[:])
	return hex.EncodeToString(data[:]), err
}

func bearerDigest(r *http.Request) string {
	scheme, token, ok := strings.Cut(r.Header.Get("Authorization"), " ")
	if !ok || !strings.EqualFold(scheme, "Bearer") || len(token) != 64 {
		return ""
	}
	return sessionDigest(token)
}

func (h *Handler) appLogin(w http.ResponseWriter, r *http.Request) {
	var body struct{ Username, Password string }
	if !accountBody(w, r, &body) {
		return
	}
	username := strings.ToLower(strings.TrimSpace(body.Username))
	if !appUsername.MatchString(username) || len(body.Password) == 0 || len(body.Password) > 72 {
		accountResponse(w, 401, "用户名或密码不正确")
		return
	}
	ctx := r.Context()
	account, err := h.loadAccount(ctx, username)
	if err != nil {
		accountResponse(w, 503, "登录服务暂不可用")
		return
	}
	hash := dummyAppHash
	if account != nil {
		hash = account.PasswordHash
	}
	if bcrypt.CompareHashAndPassword([]byte(hash), []byte(body.Password)) != nil || account == nil {
		accountResponse(w, 401, "用户名或密码不正确")
		return
	}
	now := time.Now()
	if !account.active(now) {
		accountResponse(w, 403, "账号已被禁用或已过期，请联系管理员")
		return
	}
	token, err := newAppToken()
	if err != nil {
		accountResponse(w, 503, "登录服务暂不可用")
		return
	}
	if _, err := h.opt.DB.ExecContext(ctx, `DELETE FROM app_sessions WHERE expires <= ?`, now.Unix()); err != nil {
		accountResponse(w, 503, "登录服务暂不可用")
		return
	}
	var loginID sql.NullInt64
	if activity := h.activity(); activity != nil {
		if id, err := activity.StartLogin(ctx, username, now); err == nil {
			loginID = sql.NullInt64{Int64: id, Valid: true}
		} else {
			log.Printf("activity: start login for %s: %v", username, err)
		}
	}
	result, err := h.opt.DB.ExecContext(ctx,
		`INSERT INTO app_sessions (digest, username, expires, login_id) SELECT ?, username, ?, ? FROM app_users WHERE username = ? AND password_hash = ? AND status = 'active'`,
		sessionDigest(token), now.Add(appSessionLifetime).Unix(), nullableInt(loginID), username, hash)
	if err != nil {
		accountResponse(w, 503, "登录服务暂不可用")
		return
	}
	if n, _ := result.RowsAffected(); n != 1 {
		accountResponse(w, 401, "用户名或密码不正确")
		return
	}
	accountResponse(w, 200, appUser{Username: username, MustChangePassword: account.MustChange, Token: token})
}

func nullableInt(v sql.NullInt64) any {
	if v.Valid {
		return v.Int64
	}
	return nil
}

func (h *Handler) authSession(w http.ResponseWriter, r *http.Request) (accountRow, string, sql.NullInt64, bool) {
	var a accountRow
	var digest string
	var loginID sql.NullInt64
	digest = bearerDigest(r)
	if digest == "" {
		accountResponse(w, 401, "登录已失效，请重新登录")
		return a, "", loginID, false
	}
	err := h.opt.DB.QueryRowContext(r.Context(), `
		SELECT u.username, u.password_hash, u.must_change, u.status, u.expires_at, s.login_id
		FROM app_sessions s JOIN app_users u ON u.username = s.username
		WHERE s.digest = ? AND s.expires > ?`, digest, time.Now().Unix(),
	).Scan(&a.Username, &a.PasswordHash, &a.MustChange, &a.Status, &a.ExpiresAt, &loginID)
	if errors.Is(err, sql.ErrNoRows) {
		accountResponse(w, 401, "登录已失效，请重新登录")
		return a, "", loginID, false
	}
	if err != nil {
		accountResponse(w, 503, "登录服务暂不可用")
		return a, "", loginID, false
	}
	now := time.Now()
	if !a.active(now) {
		accountResponse(w, 401, "登录已失效，请重新登录")
		return a, "", loginID, false
	}
	if activity := h.activity(); activity != nil && loginID.Valid {
		if err := activity.TouchLogin(r.Context(), loginID.Int64, now); err != nil {
			log.Printf("activity: touch login: %v", err)
		}
	}
	return a, digest, loginID, true
}

func (h *Handler) appSession(w http.ResponseWriter, r *http.Request) {
	if a, _, _, ok := h.authSession(w, r); ok {
		accountResponse(w, 200, appUser{Username: a.Username, MustChangePassword: a.MustChange})
	}
}

func strongAppPassword(password string) bool {
	if utf8.RuneCountInString(password) < 8 || len(password) > 72 {
		return false
	}
	var upper, lower, digit bool
	for _, c := range password {
		upper = upper || c >= 'A' && c <= 'Z'
		lower = lower || c >= 'a' && c <= 'z'
		digit = digit || c >= '0' && c <= '9'
	}
	return upper && lower && digit
}

func (h *Handler) appPassword(w http.ResponseWriter, r *http.Request) {
	account, _, loginID, ok := h.authSession(w, r)
	if !ok {
		return
	}
	var body struct{ NewPassword string }
	if !accountBody(w, r, &body) {
		return
	}
	if !strongAppPassword(body.NewPassword) {
		accountResponse(w, 400, "新密码至少 8 个字符，须包含大小写英文字母和数字，且不超过 72 字节")
		return
	}
	if bcrypt.CompareHashAndPassword([]byte(account.PasswordHash), []byte(body.NewPassword)) == nil {
		accountResponse(w, 400, "新密码不能与当前密码相同")
		return
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(body.NewPassword), bcrypt.DefaultCost)
	if err != nil {
		accountResponse(w, 503, "暂时无法修改密码")
		return
	}
	token, err := newAppToken()
	if err != nil {
		accountResponse(w, 503, "暂时无法修改密码")
		return
	}
	ctx := r.Context()
	tx, err := h.opt.DB.BeginTx(ctx, nil)
	if err != nil {
		accountResponse(w, 503, "暂时无法修改密码")
		return
	}
	defer tx.Rollback()
	now := time.Now()
	result, err := tx.ExecContext(ctx,
		`UPDATE app_users SET password_hash = ?, must_change = 0 WHERE username = ? AND password_hash = ?`,
		string(hash), account.Username, account.PasswordHash)
	if err == nil {
		if n, _ := result.RowsAffected(); n != 1 {
			accountResponse(w, 401, "登录已失效，请重新登录")
			return
		}
		_, err = tx.ExecContext(ctx, `DELETE FROM app_sessions WHERE username = ?`, account.Username)
	}
	if err == nil {
		_, err = tx.ExecContext(ctx, `INSERT INTO app_sessions (digest, username, expires, login_id) VALUES (?, ?, ?, ?)`,
			sessionDigest(token), account.Username, now.Add(appSessionLifetime).Unix(), nullableInt(loginID))
	}
	if err == nil {
		err = tx.Commit()
	}
	if err != nil {
		accountResponse(w, 503, "暂时无法修改密码")
		return
	}
	accountResponse(w, 200, appUser{Username: account.Username, Token: token})
}

func (h *Handler) appLogout(w http.ResponseWriter, r *http.Request) {
	digest := bearerDigest(r)
	if digest == "" {
		accountResponse(w, 204, nil)
		return
	}
	ctx := r.Context()
	var username string
	var loginID sql.NullInt64
	_ = h.opt.DB.QueryRowContext(ctx, `SELECT username, login_id FROM app_sessions WHERE digest = ?`, digest).Scan(&username, &loginID)
	if _, err := h.opt.DB.ExecContext(ctx, `DELETE FROM app_sessions WHERE digest = ?`, digest); err != nil {
		accountResponse(w, 503, "暂时无法退出登录")
		return
	}
	now := time.Now()
	if activity := h.activity(); activity != nil && username != "" {
		if loginID.Valid {
			if err := activity.EndLogin(ctx, loginID.Int64, now); err != nil {
				log.Printf("activity: end login: %v", err)
			}
		}
		if err := activity.EndAllPlays(ctx, username, now); err != nil {
			log.Printf("activity: end plays: %v", err)
		}
	}
	accountResponse(w, 204, nil)
}

func (h *Handler) playStart(w http.ResponseWriter, r *http.Request) {
	account, _, _, ok := h.authSession(w, r)
	if !ok {
		return
	}
	game, ok := playBody(w, r)
	if !ok {
		return
	}
	if activity := h.activity(); activity != nil {
		if err := activity.StartPlay(r.Context(), account.Username, game, time.Now()); err != nil {
			log.Printf("activity: start play: %v", err)
		}
	}
	accountResponse(w, 204, nil)
}

func (h *Handler) playEnd(w http.ResponseWriter, r *http.Request) {
	account, _, _, ok := h.authSession(w, r)
	if !ok {
		return
	}
	game, ok := playBody(w, r)
	if !ok {
		return
	}
	if activity := h.activity(); activity != nil {
		if err := activity.EndPlay(r.Context(), account.Username, game, time.Now()); err != nil {
			log.Printf("activity: end play: %v", err)
		}
	}
	accountResponse(w, 204, nil)
}

func playBody(w http.ResponseWriter, r *http.Request) (string, bool) {
	var body struct{ Game string }
	if !accountBody(w, r, &body) {
		return "", false
	}
	if !playGame.MatchString(body.Game) {
		accountResponse(w, 400, "game 参数不正确")
		return "", false
	}
	return body.Game, true
}

// ---- admin user management ----

func (h *Handler) createAppUser(w http.ResponseWriter, r *http.Request) {
	if !h.managementForm(w, r) {
		return
	}
	username := strings.ToLower(strings.TrimSpace(r.PostForm.Get("username")))
	if !appUsername.MatchString(username) {
		http.Error(w, "用户名须为 1 至 32 个英文字母、数字、点、下划线或连字符", 400)
		return
	}
	expires, ok := parseExpiry(r.PostForm.Get("expiry"))
	if !ok {
		http.Error(w, "有效期格式应为 YYYY-MM-DD，留空表示永久", 400)
		return
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(initialAppPassword), bcrypt.DefaultCost)
	if err != nil {
		http.Error(w, "无法创建用户", 500)
		return
	}
	result, err := h.opt.DB.ExecContext(r.Context(),
		`INSERT INTO app_users (username, password_hash, must_change, status, expires_at) VALUES (?, ?, 1, 'active', ?) ON CONFLICT(username) DO NOTHING`,
		username, string(hash), expires)
	if err != nil {
		http.Error(w, "无法创建用户", 500)
		return
	}
	if n, _ := result.RowsAffected(); n != 1 {
		http.Error(w, "用户名已存在", 409)
		return
	}
	http.Redirect(w, r, "/admin/", 303)
}

func (h *Handler) disableAppUser(w http.ResponseWriter, r *http.Request) {
	h.mutateUser(w, r, func(ctx context.Context, username string) error {
		if _, err := h.opt.DB.ExecContext(ctx, `UPDATE app_users SET status = 'disabled' WHERE username = ?`, username); err != nil {
			return err
		}
		_, err := h.opt.DB.ExecContext(ctx, `DELETE FROM app_sessions WHERE username = ?`, username)
		return err
	})
}

func (h *Handler) activateAppUser(w http.ResponseWriter, r *http.Request) {
	h.mutateUser(w, r, func(ctx context.Context, username string) error {
		_, err := h.opt.DB.ExecContext(ctx, `UPDATE app_users SET status = 'active' WHERE username = ?`, username)
		return err
	})
}

func (h *Handler) deleteAppUser(w http.ResponseWriter, r *http.Request) {
	h.mutateUser(w, r, func(ctx context.Context, username string) error {
		if _, err := h.opt.DB.ExecContext(ctx, `DELETE FROM app_sessions WHERE username = ?`, username); err != nil {
			return err
		}
		_, err := h.opt.DB.ExecContext(ctx, `DELETE FROM app_users WHERE username = ?`, username)
		return err
	})
}

func (h *Handler) setAppUserExpiry(w http.ResponseWriter, r *http.Request) {
	h.mutateUser(w, r, func(ctx context.Context, username string) error {
		expires, ok := parseExpiry(r.PostForm.Get("expiry"))
		if !ok {
			return errBadExpiry
		}
		_, err := h.opt.DB.ExecContext(ctx, `UPDATE app_users SET expires_at = ? WHERE username = ?`, expires, username)
		return err
	})
}

var errBadExpiry = errors.New("bad expiry")

func (h *Handler) mutateUser(w http.ResponseWriter, r *http.Request, apply func(context.Context, string) error) {
	if !h.managementForm(w, r) {
		return
	}
	username := strings.ToLower(strings.TrimSpace(r.PathValue("name")))
	if !appUsername.MatchString(username) {
		http.NotFound(w, r)
		return
	}
	if err := apply(r.Context(), username); err != nil {
		if errors.Is(err, errBadExpiry) {
			http.Error(w, "有效期格式应为 YYYY-MM-DD，留空表示永久", 400)
			return
		}
		http.Error(w, "无法更新用户", 500)
		return
	}
	http.Redirect(w, r, "/admin/", 303)
}

// parseExpiry returns unix seconds for end of the given local day, or nil for blank.
func parseExpiry(value string) (any, bool) {
	value = strings.TrimSpace(value)
	if value == "" {
		return nil, true
	}
	day, err := time.ParseInLocation("2006-01-02", value, time.Local)
	if err != nil {
		return nil, false
	}
	end := time.Date(day.Year(), day.Month(), day.Day(), 23, 59, 59, 0, time.Local)
	return end.Unix(), true
}

// ---- dashboard views ----

type playView struct {
	Game     string
	Duration string
}

type userView struct {
	Username string
	Status   string
	Active   bool
	Expires  string
	Online   string
	Plays    []playView
}

type loginView struct {
	Username string
	Login    string
	Logout   string
	Duration string
	Active   bool
}

func gameTitle(game string) string {
	switch game {
	case "zhajinhua":
		return "炸金花"
	default:
		return game
	}
}

func humanDuration(seconds int64) string {
	if seconds < 0 {
		seconds = 0
	}
	h := seconds / 3600
	m := (seconds % 3600) / 60
	s := seconds % 60
	if h > 0 {
		return fmt.Sprintf("%d小时%02d分", h, m)
	}
	if m > 0 {
		return fmt.Sprintf("%d分%02d秒", m, s)
	}
	return fmt.Sprintf("%d秒", s)
}

func (h *Handler) userViews(ctx context.Context) ([]userView, error) {
	rows, err := h.opt.DB.QueryContext(ctx, `SELECT username, must_change, status, expires_at FROM app_users ORDER BY username`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	now := time.Now()
	online := map[string]int64{}
	plays := map[string][]playView{}
	if activity := h.activity(); activity != nil {
		if totals, err := activity.OnlineTotals(ctx); err == nil {
			online = totals
		}
		if totals, err := activity.PlayTotals(ctx); err == nil {
			for _, t := range totals {
				plays[t.Username] = append(plays[t.Username], playView{Game: gameTitle(t.Game), Duration: humanDuration(t.Seconds)})
			}
		}
	}
	var out []userView
	for rows.Next() {
		var view userView
		var mustChange bool
		var status string
		var expires sql.NullInt64
		if err := rows.Scan(&view.Username, &mustChange, &status, &expires); err != nil {
			return nil, err
		}
		switch {
		case status != "active":
			view.Status = "禁用"
		case expires.Valid && expires.Int64 <= now.Unix():
			view.Status = "已过期"
		default:
			view.Status = "激活"
			view.Active = true
		}
		if mustChange {
			view.Status += "（待改密）"
		}
		if expires.Valid {
			view.Expires = time.Unix(expires.Int64, 0).Local().Format("2006-01-02")
		} else {
			view.Expires = "永久"
		}
		view.Online = humanDuration(online[view.Username])
		view.Plays = plays[view.Username]
		out = append(out, view)
	}
	return out, rows.Err()
}

func (h *Handler) loginViews(ctx context.Context) ([]loginView, error) {
	activity := h.activity()
	if activity == nil {
		return nil, nil
	}
	logins, err := activity.RecentLogins(ctx, 100)
	if err != nil {
		return nil, err
	}
	now := time.Now()
	out := make([]loginView, 0, len(logins))
	for _, l := range logins {
		view := loginView{
			Username: l.Username,
			Login:    l.LoginAt.Local().Format("2006-01-02 15:04"),
		}
		end := l.LastSeen
		if l.LogoutAt != nil {
			view.Logout = l.LogoutAt.Local().Format("2006-01-02 15:04")
			end = *l.LogoutAt
		} else {
			view.Logout = "在线"
			view.Active = true
			if now.After(end) {
				end = now
			}
		}
		view.Duration = humanDuration(int64(end.Sub(l.LoginAt).Seconds()))
		out = append(out, view)
	}
	return out, nil
}
