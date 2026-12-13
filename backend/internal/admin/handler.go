package admin

import (
	"crypto/subtle"
	"database/sql"
	"encoding/json"
	"html/template"
	"net/http"
	"os"
	"path/filepath"
	"regexp"

	"golang.org/x/crypto/bcrypt"
	"peeper/backend/internal/store"
	"peeper/backend/internal/version"
)

var mediaName = regexp.MustCompile(`^[a-f0-9]{32}\.mp4$`)

// Options configures the admin handler.
type Options struct {
	User          string
	DB            *sql.DB
	Activity      store.UserActivity
	Title         string
	DownloadsDir  string
	UploadsDir    string
	PublicBaseURL string
}

// Handler serves the admin dashboard, JSON APIs and replay uploads.
type Handler struct {
	store store.Store
	opt   Options
	tmpl  *template.Template
}

func New(st store.Store, opt Options) *Handler {
	return &Handler{
		store: st,
		opt:   opt,
		tmpl:  template.Must(template.New("dashboard").Parse(dashboardHTML)),
	}
}

func (h *Handler) Register(mux *http.ServeMux) {
	mux.HandleFunc("GET /admin/", h.dashboard)
	mux.HandleFunc("POST /admin/releases/{name}/delete", h.deleteRelease)
	mux.HandleFunc("POST /admin/password", h.changePassword)
	mux.HandleFunc("POST /admin/users", h.createAppUser)
	mux.HandleFunc("POST /admin/users/{name}/disable", h.disableAppUser)
	mux.HandleFunc("POST /admin/users/{name}/activate", h.activateAppUser)
	mux.HandleFunc("POST /admin/users/{name}/delete", h.deleteAppUser)
	mux.HandleFunc("POST /admin/users/{name}/expiry", h.setAppUserExpiry)
	mux.HandleFunc("POST /admin/minimum-version", h.changeMinimum)
	mux.HandleFunc("GET /admin/downloads/{name}", h.serveAPK)
}

func (h *Handler) RegisterVersionPolicy(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/app/version", h.versionPolicy)
	mux.HandleFunc("GET /releases/{name}", h.serveAPK)
}

// MediaHandler serves uploaded replay files publicly (random file names).
func MediaHandler(uploadsDir string) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		name := r.PathValue("name")
		if !mediaName.MatchString(name) {
			http.NotFound(w, r)
			return
		}
		path := filepath.Join(uploadsDir, name)
		info, err := os.Stat(path)
		if err != nil || !info.Mode().IsRegular() {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "video/mp4")
		w.Header().Set("Cache-Control", "no-store")
		http.ServeFile(w, r, path)
	}
}

func (h *Handler) authorized(w http.ResponseWriter, r *http.Request) bool {
	u, p, ok := r.BasicAuth()
	var hash string
	if !ok ||
		subtle.ConstantTimeCompare([]byte(u), []byte(h.opt.User)) != 1 ||
		len(p) > 72 ||
		h.opt.DB.QueryRowContext(r.Context(), `SELECT value FROM settings WHERE key = 'password_hash'`).Scan(&hash) != nil ||
		bcrypt.CompareHashAndPassword([]byte(hash), []byte(p)) != nil {
		w.Header().Set("WWW-Authenticate", `Basic realm="peeper-admin", charset="UTF-8"`)
		http.Error(w, "unauthorized", http.StatusUnauthorized)
		return false
	}
	return true
}

type dashboardData struct {
	Title      string
	Version    string
	APKs       []release
	LatestCode int
	Minimum    string
	Users      []userView
	Logins     []loginView
}

func (h *Handler) dashboard(w http.ResponseWriter, r *http.Request) {
	if !h.authorized(w, r) {
		return
	}
	minimum, err := h.minimum(r.Context())
	if err != nil {
		http.Error(w, "version policy unavailable", 503)
		return
	}
	users, err := h.userViews(r.Context())
	if err != nil {
		http.Error(w, "无法读取应用用户", 503)
		return
	}
	logins, err := h.loginViews(r.Context())
	if err != nil {
		http.Error(w, "无法读取登录记录", 503)
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	apks := h.releases()
	latestCode := 0
	if len(apks) > 0 {
		latestCode = apks[0].Code
	}
	_ = h.tmpl.ExecuteTemplate(w, "dashboard", dashboardData{
		Title:      h.opt.Title,
		Version:    version.Backend,
		APKs:       apks,
		LatestCode: latestCode,
		Minimum:    minimum,
		Users:      users,
		Logins:     logins,
	})
}

func (h *Handler) serveAPK(w http.ResponseWriter, r *http.Request) {
	apkName := r.PathValue("name")
	if !releaseName.MatchString(apkName) {
		http.NotFound(w, r)
		return
	}
	path := filepath.Join(h.opt.DownloadsDir, apkName)
	info, err := os.Stat(path)
	if err != nil || !info.Mode().IsRegular() {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Cache-Control", "private, no-store")
	w.Header().Set("Content-Type", "application/vnd.android.package-archive")
	w.Header().Set("Content-Disposition", `attachment; filename="`+apkName+`"`)
	http.ServeFile(w, r, path)
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

const dashboardHTML = `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Peeper 管理后台</title>
<style>
  body{font-family:-apple-system,Segoe UI,Roboto,Helvetica,Arial,sans-serif;margin:0;background:#0b1220;color:#e8eef7}
  header{padding:20px 28px;background:#111a2e;border-bottom:1px solid #22304a}
  h1{margin:0;font-size:20px}
  main{padding:24px 28px}
  .cards{display:flex;gap:16px;margin-bottom:24px}
  .card{background:#111a2e;border:1px solid #22304a;border-radius:10px;padding:16px 22px;min-width:140px}
  .card .num{font-size:30px;font-weight:700;color:#ffc857}
  .card .lbl{color:#93a4bd;font-size:13px}
  table{width:100%;border-collapse:collapse;background:#111a2e;border:1px solid #22304a;border-radius:10px;overflow:hidden}
  th,td{padding:10px 12px;text-align:left;border-bottom:1px solid #1c2a42;font-size:13px}
  th{color:#93a4bd;font-weight:600}
  tr:last-child td{border-bottom:none}
  a{color:#7fd1ae;text-decoration:none}
  code{color:#ffd479}
  section{margin:24px 0}
  #msg{color:#7fd1ae;word-break:break-all}
</style>
</head>
<body>
<header><h1>{{.Title}}</h1></header>
<main>
  <p>后端版本：{{.Version}}</p>
  <section>
    <h2>Android 发布与最低版本</h2>
    <p>当前最低版本：{{.Minimum}}</p>
    {{if .APKs}}<form method="post" action="/admin/minimum-version">
      <label>最低版本 <select name="version">{{range .APKs}}<option value="{{.Version}}" {{if eq .Version $.Minimum}}selected{{end}}>{{.Version}}</option>{{end}}</select></label>
      <button type="submit">保存</button>
    </form>{{end}}
    <ul>{{range .APKs}}<li>{{.Version}} ({{.Code}}) · <a href="/admin/downloads/{{.Name}}">{{.Name}}</a>{{if ne .Code $.LatestCode}} · <form method="post" action="/admin/releases/{{.Name}}/delete" style="display:inline" onsubmit="return confirm('删除 {{.Name}}？该版本将无法下载。')"><button type="submit">删除</button></form>{{end}}</li>{{else}}<li>暂无 APK</li>{{end}}</ul>
  </section>
  <section>
    <h2>修改管理员密码</h2>
    <form method="post" action="/admin/password">
      <label>当前密码 <input name="current" type="password" autocomplete="current-password" required></label>
      <label>新密码 <input name="password" type="password" autocomplete="new-password" minlength="12" required></label>
      <label>确认密码 <input name="confirmation" type="password" autocomplete="new-password" required></label>
      <button type="submit">修改密码</button>
    </form>
  </section>
  <section>
    <h2>应用用户</h2>
    <form method="post" action="/admin/users">
      <label>用户名 <input name="username" required maxlength="32" pattern="[A-Za-z0-9_.\-]{1,32}" autocomplete="off"></label>
      <label>有效期 <input name="expiry" type="date" title="留空表示永久"></label>
      <button type="submit">创建用户</button>
    </form>
    <p>初始密码为 <code>12345678</code>，请私下通知用户并让其立即登录修改。到期后自动禁用。</p>
    <table><thead><tr><th>用户名</th><th>状态</th><th>有效期</th><th>在线时长</th><th>游戏时长</th><th>操作</th></tr></thead><tbody>
    {{range .Users}}<tr>
      <td>{{.Username}}</td>
      <td>{{.Status}}</td>
      <td>{{.Expires}}</td>
      <td>{{.Online}}</td>
      <td>{{range .Plays}}{{.Game}} {{.Duration}}<br>{{else}}-{{end}}</td>
      <td>
        <form method="post" action="/admin/users/{{.Username}}/expiry" style="display:inline">
          <input name="expiry" type="date" title="留空表示永久"><button type="submit">设有效期</button>
        </form>
        {{if .Active}}<form method="post" action="/admin/users/{{.Username}}/disable" style="display:inline" onsubmit="return confirm('禁用该用户？当前登录会立即失效。')"><button type="submit">禁用</button></form>
        {{else}}<form method="post" action="/admin/users/{{.Username}}/activate" style="display:inline"><button type="submit">激活</button></form>{{end}}
        <form method="post" action="/admin/users/{{.Username}}/delete" style="display:inline" onsubmit="return confirm('删除用户 {{.Username}}？')"><button type="submit">删除</button></form>
      </td>
    </tr>{{else}}<tr><td colspan="6">暂无用户</td></tr>{{end}}
    </tbody></table>
  </section>
  <section>
    <h2>最近登录</h2>
    <table><thead><tr><th>用户名</th><th>登录时间</th><th>登出时间</th><th>本次在线</th></tr></thead><tbody>
    {{range .Logins}}<tr><td>{{.Username}}</td><td>{{.Login}}</td><td>{{.Logout}}</td><td>{{.Duration}}</td></tr>{{else}}<tr><td colspan="4">暂无登录记录</td></tr>{{end}}
    </tbody></table>
  </section>
</main>
</body>
</html>`
