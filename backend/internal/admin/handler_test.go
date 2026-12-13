package admin

import (
	"database/sql"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"peeper/backend/internal/store"
	"peeper/backend/internal/version"
)

func TestAPKDownload(t *testing.T) {
	dir := t.TempDir()
	db, err := OpenDB(filepath.Join(dir, "admin.sqlite3"), "test-password", dir)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	const apkName = "peeper-v0.9.1.apk"
	const apkRoute = "/admin/downloads/" + apkName
	mux := http.NewServeMux()
	New(store.NewMemory(), Options{
		User:          "admin",
		DB:            db,
		Title:         "Peeper",
		DownloadsDir:  dir,
		UploadsDir:    dir,
		PublicBaseURL: "https://example.test",
	}).Register(mux)
	request := func(path string, auth bool) *httptest.ResponseRecorder {
		r := httptest.NewRequest(http.MethodGet, path, nil)
		if auth {
			r.SetBasicAuth("admin", "test-password")
		}
		w := httptest.NewRecorder()
		mux.ServeHTTP(w, r)
		return w
	}
	if w := request(apkRoute, false); w.Code != http.StatusNotFound {
		t.Fatalf("missing APK without login: %d", w.Code)
	}
	if err := os.WriteFile(filepath.Join(dir, apkName), []byte("apk contents"), 0o600); err != nil {
		t.Fatal(err)
	}
	// APK download must not require admin login.
	if w := request(apkRoute, false); w.Code != http.StatusOK || w.Body.String() != "apk contents" ||
		w.Header().Get("Content-Type") != "application/vnd.android.package-archive" ||
		!strings.Contains(w.Header().Get("Content-Disposition"), apkName) {
		t.Fatalf("unexpected public download: %d, %v", w.Code, w.Header())
	}
	if w := request("/admin/", true); w.Code != http.StatusOK ||
		!strings.Contains(w.Body.String(), apkRoute) || !strings.Contains(w.Body.String(), version.Backend) {
		t.Fatalf("dashboard missing download link or version: %d", w.Code)
	}
}

func TestAdminPersistence(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "admin.sqlite3")
	if err := os.WriteFile(filepath.Join(dir, "peeper-v0.9.2.apk"), []byte("contents"), 0600); err != nil {
		t.Fatal(err)
	}
	open := func() (*sql.DB, *http.ServeMux) {
		db, err := OpenDB(path, "test-password", dir)
		if err != nil {
			t.Fatal(err)
		}
		h := New(store.NewMemory(), Options{User: "admin", DB: db, UploadsDir: dir, DownloadsDir: dir, PublicBaseURL: "https://example.test"})
		mux := http.NewServeMux()
		h.Register(mux)
		h.RegisterVersionPolicy(mux)
		return db, mux
	}
	db, mux := open()
	request := func(method, path, password, origin string, form url.Values) *httptest.ResponseRecorder {
		r := httptest.NewRequest(method, path, strings.NewReader(form.Encode()))
		if password != "" {
			r.SetBasicAuth("admin", password)
		}
		r.Header.Set("Origin", origin)
		r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		w := httptest.NewRecorder()
		mux.ServeHTTP(w, r)
		return w
	}
	const origin = "http://example.com"
	const next = "next-test-password"
	form := url.Values{"version": {"0.9.2"}}
	if w := request("POST", "/admin/minimum-version", "test-password", "https://other.test", form); w.Code != 403 {
		t.Fatal(w.Code)
	}
	if w := request("POST", "/admin/minimum-version", "test-password", origin, form); w.Code != 303 {
		t.Fatal(w.Code)
	}
	if w := request("POST", "/admin/password", "test-password", origin, url.Values{"current": {"test-password"}, "password": {next}, "confirmation": {next}}); w.Code != 303 {
		t.Fatal(w.Code)
	}
	if err := db.Close(); err != nil {
		t.Fatal(err)
	}
	db, mux = open()
	defer db.Close()
	if w := request("GET", "/admin/", "test-password", "", nil); w.Code != 401 {
		t.Fatal(w.Code)
	}
	if w := request("GET", "/api/v1/app/version", "", "", nil); w.Code != 200 || !strings.Contains(w.Body.String(), `"minimumVersionCode":902`) {
		t.Fatal(w.Body.String())
	}
	if w := request("GET", "/releases/peeper-v0.9.2.apk", "", "", nil); w.Code != 200 {
		t.Fatal(w.Code)
	}
}

func TestDeleteRelease(t *testing.T) {
	dir := t.TempDir()
	db, err := OpenDB(filepath.Join(dir, "admin.sqlite3"), "test-password", dir)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	mux := http.NewServeMux()
	New(store.NewMemory(), Options{User: "admin", DB: db, DownloadsDir: dir, UploadsDir: dir, PublicBaseURL: "https://example.test"}).Register(mux)
	for _, apk := range []string{"peeper-v0.9.2.apk", "peeper-v0.9.3.apk"} {
		if err := os.WriteFile(filepath.Join(dir, apk), []byte("apk"), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	request := func(path, password, origin string) *httptest.ResponseRecorder {
		r := httptest.NewRequest(http.MethodPost, path, strings.NewReader(url.Values{}.Encode()))
		if password != "" {
			r.SetBasicAuth("admin", password)
		}
		r.Header.Set("Origin", origin)
		r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		w := httptest.NewRecorder()
		mux.ServeHTTP(w, r)
		return w
	}
	const origin = "http://example.com"
	if w := request("/admin/releases/peeper-v0.9.2.apk/delete", "", origin); w.Code != http.StatusUnauthorized {
		t.Fatalf("unauthenticated delete: %d", w.Code)
	}
	if w := request("/admin/releases/peeper-v0.9.2.apk/delete", "test-password", "https://other.test"); w.Code != http.StatusForbidden {
		t.Fatalf("cross-origin delete: %d", w.Code)
	}
	if w := request("/admin/releases/peeper-v0.9.3.apk/delete", "test-password", origin); w.Code != http.StatusBadRequest {
		t.Fatalf("latest release must be protected: %d", w.Code)
	}
	if w := request("/admin/releases/peeper-v0.9.2.apk/delete", "test-password", origin); w.Code != http.StatusSeeOther {
		t.Fatalf("deleting an old release: %d", w.Code)
	}
	if _, err := os.Stat(filepath.Join(dir, "peeper-v0.9.2.apk")); !os.IsNotExist(err) {
		t.Fatal("old release file still exists")
	}
	if _, err := os.Stat(filepath.Join(dir, "peeper-v0.9.3.apk")); err != nil {
		t.Fatal("latest release file must remain")
	}
}
