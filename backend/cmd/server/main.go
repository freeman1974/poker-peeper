package main

import (
	"log"
	"net/http"
	"path/filepath"

	"peeper/backend/internal/admin"
	"peeper/backend/internal/config"
	"peeper/backend/internal/httpapi"
	"peeper/backend/internal/store"
	"peeper/backend/internal/version"
)

func main() {
	cfg := config.Load()
	log.Printf("version=%s app_env=%s addr=%s", version.Backend, cfg.AppEnv, cfg.Addr)

	var st store.Store
	var activity store.UserActivity = store.NewMemoryActivity()
	if cfg.MySQLDSN != "" {
		my, err := store.OpenMySQL(cfg.MySQLDSN, cfg.DBMaxOpen, cfg.DBMaxIdle, cfg.DBConnMaxLifetime)
		if err != nil {
			log.Fatalf("connect mysql: %v", err)
		}
		st = my
		activity = my
		log.Println("storage: mysql")
	} else {
		st = store.NewMemory()
		log.Println("storage: memory (MYSQL_DSN empty)")
	}
	defer st.Close()

	downloadsDir := filepath.Join(cfg.RuntimeDir, "downloads")
	uploadsDir := filepath.Join(cfg.RuntimeDir, "uploads")

	mux := http.NewServeMux()
	httpapi.New(st, cfg.VisionURL).Register(mux)
	mux.HandleFunc("GET /media/{name}", admin.MediaHandler(uploadsDir))

	db, err := admin.OpenDB(filepath.Join(cfg.RuntimeDir, "admin.sqlite3"), cfg.AdminPass, uploadsDir)
	if err != nil {
		log.Fatalf("open admin database: %v", err)
	}
	defer db.Close()
	dashboard := admin.New(st, admin.Options{
		User:          cfg.AdminUser,
		DB:            db,
		Activity:      activity,
		Title:         cfg.AdminTitle,
		DownloadsDir:  downloadsDir,
		UploadsDir:    uploadsDir,
		PublicBaseURL: cfg.PublicBaseURL,
	})
	dashboard.RegisterVersionPolicy(mux)
	dashboard.RegisterAccounts(mux)
	if cfg.AdminEnabled {
		dashboard.Register(mux)
		log.Printf("admin enabled user=%s", cfg.AdminUser)
	} else {
		log.Println("admin disabled (admin.enabled=false)")
	}
	log.Printf("vision service: %s", cfg.VisionURL)

	srv := &http.Server{
		Addr:         cfg.Addr,
		Handler:      httpapi.WithCORS(mux),
		ReadTimeout:  cfg.ReadTimeout,
		WriteTimeout: cfg.WriteTimeout,
	}

	log.Printf("listening on %s", cfg.Addr)
	if err := srv.ListenAndServe(); err != nil {
		log.Fatal(err)
	}
}
