package admin

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"peeper/backend/internal/store"
)

func TestAppAccountLifecycle(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "admin.sqlite3")
	open := func() (*http.ServeMux, func()) {
		t.Helper()
		db, err := OpenDB(path, "admin-test-password", dir)
		if err != nil {
			t.Fatal(err)
		}
		h := New(store.NewMemory(), Options{User: "admin", DB: db})
		mux := http.NewServeMux()
		h.Register(mux)
		h.RegisterAccounts(mux)
		return mux, func() { db.Close() }
	}
	mux, closeDB := open()
	defer func() { closeDB() }()
	request := func(r *http.Request, status int) *httptest.ResponseRecorder {
		t.Helper()
		w := httptest.NewRecorder()
		mux.ServeHTTP(w, r)
		if w.Code != status {
			t.Fatalf("%s %s: got %d, want %d (%s)", r.Method, r.URL.Path, w.Code, status, w.Body.String())
		}
		return w
	}
	create := func(admin, sameOrigin bool, status int) {
		t.Helper()
		form := url.Values{"username": {"Alice"}}
		r := httptest.NewRequest("POST", "/admin/users", strings.NewReader(form.Encode()))
		r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		if admin {
			r.SetBasicAuth("admin", "admin-test-password")
		}
		if sameOrigin {
			r.Header.Set("Origin", "http://example.com")
		}
		request(r, status)
	}
	const authPath = "/api/v1/auth/"
	call := func(method, route, token, body string, status int) appUser {
		t.Helper()
		r := httptest.NewRequest(method, authPath+route, strings.NewReader(body))
		if token != "" {
			r.Header.Set("Authorization", "Bearer "+token)
		}
		w := request(r, status)
		var user appUser
		if status == 200 {
			if err := json.Unmarshal(w.Body.Bytes(), &user); err != nil || user.Username != "alice" {
				t.Fatal("unexpected account response")
			}
		}
		return user
	}
	const initialLogin = `{"username":"Alice","password":"12345678"}`
	create(false, true, 401)
	create(true, false, 403)
	call("POST", "login", "", initialLogin, 401)
	create(true, true, 303)
	create(true, true, 409)
	first := call("POST", "login", "", initialLogin, 200)
	if first.Token == "" || !first.MustChangePassword {
		t.Fatal("new account must change the initial password")
	}
	call("POST", "password", first.Token, `{"newPassword":"abcdefgh"}`, 400)
	second := call("POST", "login", "", initialLogin, 200)
	updated := call("POST", "password", first.Token, `{"newPassword":"Strong123"}`, 200)
	if updated.Token == "" || updated.MustChangePassword {
		t.Fatal("successful password change must return an unrestricted session")
	}
	call("POST", "password", updated.Token, `{"newPassword":"Strong123"}`, 400)
	call("GET", "session", first.Token, "", 401)
	call("GET", "session", second.Token, "", 401)
	call("POST", "login", "", initialLogin, 401)
	closeDB()
	mux, closeDB = open()
	if call("GET", "session", updated.Token, "", 200).MustChangePassword {
		t.Fatal("password change did not survive reopening the database")
	}
	updated = call("POST", "password", updated.Token, `{"newPassword":"Another456"}`, 200)
	call("POST", "logout", updated.Token, "", 204)
	call("GET", "session", updated.Token, "", 401)
	call("POST", "login", "", `{"username":"alice","password":"Another456"}`, 200)
}
func TestUserStatusExpiryAndActivity(t *testing.T) {
	dir := t.TempDir()
	db, err := OpenDB(filepath.Join(dir, "admin.sqlite3"), "admin-test-password", dir)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	activity := store.NewMemoryActivity()
	h := New(store.NewMemory(), Options{User: "admin", DB: db, Activity: activity})
	mux := http.NewServeMux()
	h.Register(mux)
	h.RegisterAccounts(mux)
	do := func(r *http.Request, status int) *httptest.ResponseRecorder {
		t.Helper()
		w := httptest.NewRecorder()
		mux.ServeHTTP(w, r)
		if w.Code != status {
			t.Fatalf("%s %s: got %d want %d (%s)", r.Method, r.URL.Path, w.Code, status, w.Body.String())
		}
		return w
	}
	adminForm := func(path string, form url.Values, status int) {
		r := httptest.NewRequest("POST", path, strings.NewReader(form.Encode()))
		r.SetBasicAuth("admin", "admin-test-password")
		r.Header.Set("Origin", "http://example.com")
		r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		do(r, status)
	}
	login := func(password string, status int) appUser {
		r := httptest.NewRequest("POST", "/api/v1/auth/login", strings.NewReader(`{"username":"bob","password":"`+password+`"}`))
		w := do(r, status)
		var u appUser
		if status == 200 {
			if err := json.Unmarshal(w.Body.Bytes(), &u); err != nil {
				t.Fatal(err)
			}
		}
		return u
	}
	session := func(token string, status int) {
		r := httptest.NewRequest("GET", "/api/v1/auth/session", nil)
		r.Header.Set("Authorization", "Bearer "+token)
		do(r, status)
	}
	adminForm("/admin/users", url.Values{"username": {"bob"}}, 303)
	first := login("12345678", 200)

	adminForm("/admin/users/bob/disable", nil, 303)
	session(first.Token, 401)
	login("12345678", 403)
	adminForm("/admin/users/bob/activate", nil, 303)
	active := login("12345678", 200)

	yesterday := time.Now().AddDate(0, 0, -1).Format("2006-01-02")
	adminForm("/admin/users/bob/expiry", url.Values{"expiry": {yesterday}}, 303)
	login("12345678", 403)
	adminForm("/admin/users/bob/expiry", url.Values{"expiry": {""}}, 303)
	login("12345678", 200)

	play := func(action, token string) {
		r := httptest.NewRequest("POST", "/api/v1/play/"+action, strings.NewReader(`{"game":"zhajinhua"}`))
		r.Header.Set("Authorization", "Bearer "+token)
		do(r, 204)
	}
	play("start", active.Token)
	time.Sleep(1100 * time.Millisecond)
	play("end", active.Token)
	totals, err := activity.PlayTotals(context.Background())
	if err != nil || len(totals) != 1 || totals[0].Game != "zhajinhua" || totals[0].Seconds < 1 {
		t.Fatalf("play totals: %+v err=%v", totals, err)
	}

	adminForm("/admin/users/bob/delete", nil, 303)
	login("12345678", 401)
}
