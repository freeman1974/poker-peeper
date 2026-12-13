package config

import (
	"bufio"
	"os"
	"path/filepath"
	"strings"
	"time"

	"gopkg.in/yaml.v3"
)

// Config is the fully resolved runtime configuration.
// Secrets come from .env / process env, general settings from conf/peeper.{APP_ENV}.yml.
type Config struct {
	AppEnv     string
	RuntimeDir string

	Addr          string
	PublicBaseURL string
	ReadTimeout   time.Duration
	WriteTimeout  time.Duration

	VisionURL string

	MySQLDSN string

	DBMaxOpen         int
	DBMaxIdle         int
	DBConnMaxLifetime time.Duration

	AdminEnabled bool
	AdminUser    string
	AdminPass    string
	AdminTitle   string
}

type fileConfig struct {
	Server struct {
		Addr                string `yaml:"addr"`
		PublicBaseURL       string `yaml:"public_base_url"`
		ReadTimeoutSeconds  int    `yaml:"read_timeout_seconds"`
		WriteTimeoutSeconds int    `yaml:"write_timeout_seconds"`
	} `yaml:"server"`
	Vision struct {
		URL string `yaml:"url"`
	} `yaml:"vision"`
	Database struct {
		MaxOpenConns           int `yaml:"max_open_conns"`
		MaxIdleConns           int `yaml:"max_idle_conns"`
		ConnMaxLifetimeMinutes int `yaml:"conn_max_lifetime_minutes"`
	} `yaml:"database"`
	Admin struct {
		Enabled  *bool  `yaml:"enabled"`
		Username string `yaml:"username"`
		Title    string `yaml:"title"`
	} `yaml:"admin"`
}

func Load() Config {
	root := findRoot()
	dotenv := loadDotEnv(filepath.Join(root, ".env"))

	lookup := func(key string) (string, bool) {
		if v, ok := os.LookupEnv(key); ok {
			return v, true
		}
		v, ok := dotenv[key]
		return v, ok
	}

	appEnv := "local"
	if v, ok := lookup("APP_ENV"); ok && strings.TrimSpace(v) != "" {
		appEnv = strings.TrimSpace(v)
	}

	var fc fileConfig
	if b, err := os.ReadFile(filepath.Join(root, "conf", "peeper."+appEnv+".yml")); err == nil {
		_ = yaml.Unmarshal(b, &fc)
	}

	cfg := Config{
		AppEnv:            appEnv,
		RuntimeDir:        root,
		Addr:              ":8080",
		PublicBaseURL:     "http://127.0.0.1:8080",
		VisionURL:         "http://127.0.0.1:18081",
		ReadTimeout:       20 * time.Second,
		WriteTimeout:      20 * time.Second,
		DBMaxOpen:         10,
		DBMaxIdle:         5,
		DBConnMaxLifetime: 3 * time.Minute,
		AdminEnabled:      true,
		AdminUser:         "admin",
		AdminTitle:        "Peeper 管理后台",
	}

	if fc.Server.Addr != "" {
		cfg.Addr = fc.Server.Addr
	}
	if fc.Server.PublicBaseURL != "" {
		cfg.PublicBaseURL = fc.Server.PublicBaseURL
	}
	if fc.Vision.URL != "" {
		cfg.VisionURL = fc.Vision.URL
	}
	if fc.Server.ReadTimeoutSeconds > 0 {
		cfg.ReadTimeout = time.Duration(fc.Server.ReadTimeoutSeconds) * time.Second
	}
	if fc.Server.WriteTimeoutSeconds > 0 {
		cfg.WriteTimeout = time.Duration(fc.Server.WriteTimeoutSeconds) * time.Second
	}
	if fc.Database.MaxOpenConns > 0 {
		cfg.DBMaxOpen = fc.Database.MaxOpenConns
	}
	if fc.Database.MaxIdleConns > 0 {
		cfg.DBMaxIdle = fc.Database.MaxIdleConns
	}
	if fc.Database.ConnMaxLifetimeMinutes > 0 {
		cfg.DBConnMaxLifetime = time.Duration(fc.Database.ConnMaxLifetimeMinutes) * time.Minute
	}
	if fc.Admin.Enabled != nil {
		cfg.AdminEnabled = *fc.Admin.Enabled
	}
	if fc.Admin.Username != "" {
		cfg.AdminUser = fc.Admin.Username
	}
	if fc.Admin.Title != "" {
		cfg.AdminTitle = fc.Admin.Title
	}

	// Secrets / overrides from .env or process environment.
	if v, ok := lookup("ADDR"); ok && strings.TrimSpace(v) != "" {
		cfg.Addr = strings.TrimSpace(v)
	}
	if v, ok := lookup("MYSQL_DSN"); ok {
		cfg.MySQLDSN = strings.TrimSpace(v)
	}
	if v, ok := lookup("PUBLIC_BASE_URL"); ok && strings.TrimSpace(v) != "" {
		cfg.PublicBaseURL = strings.TrimSpace(v)
	}
	if v, ok := lookup("VISION_URL"); ok && strings.TrimSpace(v) != "" {
		cfg.VisionURL = strings.TrimSpace(v)
	}
	if v, ok := lookup("ADMIN_USER"); ok && strings.TrimSpace(v) != "" {
		cfg.AdminUser = strings.TrimSpace(v)
	}
	if v, ok := lookup("ADMIN_PASSWORD"); ok {
		cfg.AdminPass = v
	}

	return cfg
}

func findRoot() string {
	if v := os.Getenv("PEEPER_HOME"); v != "" {
		return v
	}
	var candidates []string
	if exe, err := os.Executable(); err == nil {
		candidates = append(candidates, filepath.Dir(exe))
	}
	if wd, err := os.Getwd(); err == nil {
		candidates = append(candidates,
			wd,
			filepath.Join(wd, "backend", "bin"),
			filepath.Join(wd, "bin"),
			filepath.Join(wd, "backend"),
		)
	}
	for _, c := range candidates {
		if fileExists(filepath.Join(c, ".env")) || dirExists(filepath.Join(c, "conf")) {
			return c
		}
	}
	if len(candidates) > 0 {
		return candidates[0]
	}
	return "."
}

func loadDotEnv(path string) map[string]string {
	out := make(map[string]string)
	f, err := os.Open(path)
	if err != nil {
		return out
	}
	defer f.Close()

	scanner := bufio.NewScanner(f)
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		if strings.HasPrefix(line, "export ") {
			line = strings.TrimSpace(strings.TrimPrefix(line, "export "))
		}
		idx := strings.Index(line, "=")
		if idx <= 0 {
			continue
		}
		key := strings.TrimSpace(line[:idx])
		val := strings.TrimSpace(line[idx+1:])
		val = strings.Trim(val, `"'`)
		out[key] = val
	}
	return out
}

func fileExists(p string) bool {
	info, err := os.Stat(p)
	return err == nil && !info.IsDir()
}

func dirExists(p string) bool {
	info, err := os.Stat(p)
	return err == nil && info.IsDir()
}
