package httpapi

import (
	"bytes"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"

	"peeper/backend/internal/game"
	"peeper/backend/internal/store"
	"peeper/backend/internal/version"
)

// Server exposes the HTTP API consumed by the Android app.
type Server struct {
	store store.Store

	mu    sync.RWMutex
	games map[string]*game.GameSession
	seq   map[string]int

	visionURL string
	client    *http.Client
}

func New(st store.Store, visionURL string) *Server {
	return &Server{
		store:     st,
		games:     make(map[string]*game.GameSession),
		seq:       make(map[string]int),
		visionURL: visionURL,
		client:    &http.Client{Timeout: 30 * time.Second},
	}
}

// Register adds all API routes to the given mux.
func (s *Server) Register(mux *http.ServeMux) {
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok", "version": version.Backend})
	})
	mux.HandleFunc("POST /api/v1/games", s.createGame)
	mux.HandleFunc("GET /api/v1/games/{id}", s.getGame)
	mux.HandleFunc("GET /api/v1/games/{id}/advice", s.getAdvice)
	mux.HandleFunc("POST /api/v1/games/{id}/actions", s.postAction)
	mux.HandleFunc("POST /api/v1/recognize", s.recognize)
}

// recognize forwards a JPEG frame to the local vision service and returns the
// recognized cards. The client controls how many top cards it wants via ?n=.
func (s *Server) recognize(w http.ResponseWriter, r *http.Request) {
	if s.visionURL == "" {
		writeError(w, http.StatusServiceUnavailable, "vision service not configured")
		return
	}
	n := r.URL.Query().Get("n")
	if n == "" {
		n = "5"
	}
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 16<<20))
	if err != nil || len(body) == 0 {
		writeError(w, http.StatusBadRequest, "empty image body")
		return
	}
	target := strings.TrimRight(s.visionURL, "/") + "/recognize?n=" + url.QueryEscape(n)
	req, err := http.NewRequestWithContext(r.Context(), http.MethodPost, target, bytes.NewReader(body))
	if err != nil {
		writeError(w, http.StatusInternalServerError, "cannot build vision request")
		return
	}
	req.Header.Set("Content-Type", "image/jpeg")
	resp, err := s.client.Do(req)
	if err != nil {
		writeError(w, http.StatusBadGateway, "vision service unavailable")
		return
	}
	defer resp.Body.Close()
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(resp.StatusCode)
	_, _ = io.Copy(w, resp.Body)
}

// Handler returns a standalone handler (useful for tests).
func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	s.Register(mux)
	return WithCORS(mux)
}

type createReq struct {
	PlayerCount            int   `json:"playerCount"`
	HeroSeat               int   `json:"heroSeat"`
	Ante                   *int  `json:"ante"`
	InitialChips           *int  `json:"initialChips"`
	Special235BeatsLeopard *bool `json:"special235BeatsLeopard"`
	FlushBeatsStraight     *bool `json:"flushBeatsStraight"`
	A23IsLowestStraight    *bool `json:"a23IsLowestStraight"`
}

func (s *Server) createGame(w http.ResponseWriter, r *http.Request) {
	var req createReq
	if r.Body != nil {
		_ = json.NewDecoder(r.Body).Decode(&req)
	}
	cfg := game.DefaultRuleConfig()
	if req.PlayerCount != 0 {
		cfg.PlayerCount = req.PlayerCount
	}
	if req.Ante != nil && *req.Ante > 0 {
		cfg.Ante = *req.Ante
	}
	if req.InitialChips != nil && *req.InitialChips > 0 {
		cfg.InitialChips = *req.InitialChips
	}
	if req.Special235BeatsLeopard != nil {
		cfg.Special235BeatsLeopard = *req.Special235BeatsLeopard
	}
	if req.FlushBeatsStraight != nil {
		cfg.FlushBeatsStraight = *req.FlushBeatsStraight
	}
	if req.A23IsLowestStraight != nil {
		cfg.A23IsLowestStraight = *req.A23IsLowestStraight
	}

	seed := randomInt64()
	id := randomID()
	sess := game.NewSession(cfg, req.HeroSeat, seed)

	s.mu.Lock()
	s.games[id] = sess
	s.seq[id] = 0
	s.mu.Unlock()

	cfgJSON, _ := json.Marshal(cfg)
	_ = s.store.SaveGame(r.Context(), store.GameRecord{
		ID:         id,
		ConfigJSON: string(cfgJSON),
		HeroSeat:   req.HeroSeat,
		Seed:       seed,
	})

	writeJSON(w, http.StatusCreated, map[string]any{
		"gameId": id,
		"state":  sess.State(),
	})
}

func (s *Server) getGame(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	sess, ok := s.lookup(id)
	if !ok {
		writeError(w, http.StatusNotFound, "game not found")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"gameId": id,
		"state":  sess.State(),
	})
}

func (s *Server) getAdvice(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	sess, ok := s.lookup(id)
	if !ok {
		writeError(w, http.StatusNotFound, "game not found")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"gameId": id,
		"advice": sess.Advice(),
	})
}

type actionReq struct {
	Action string `json:"action"`
}

func (s *Server) postAction(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	sess, ok := s.lookup(id)
	if !ok {
		writeError(w, http.StatusNotFound, "game not found")
		return
	}
	var req actionReq
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid body")
		return
	}
	action := game.ActionType(req.Action)
	switch action {
	case game.ActionCall, game.ActionPass, game.ActionFold:
	default:
		writeError(w, http.StatusBadRequest, "action must be CALL|PASS|FOLD")
		return
	}

	state, advice := sess.Act(action)

	s.mu.Lock()
	s.seq[id]++
	seq := s.seq[id]
	s.mu.Unlock()
	_ = s.store.SaveAction(r.Context(), id, seq, string(action))

	writeJSON(w, http.StatusOK, map[string]any{
		"gameId": id,
		"state":  state,
		"advice": advice,
	})
}

func (s *Server) lookup(id string) (*game.GameSession, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	sess, ok := s.games[id]
	return sess, ok
}

// WithCORS wraps a handler with permissive CORS headers.
func WithCORS(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Access-Control-Allow-Origin", "*")
		w.Header().Set("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
		w.Header().Set("Access-Control-Allow-Headers", "Content-Type")
		if r.Method == http.MethodOptions {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		next.ServeHTTP(w, r)
	})
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func writeError(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]string{"error": msg})
}

func randomID() string {
	b := make([]byte, 8)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

func randomInt64() int64 {
	b := make([]byte, 8)
	_, _ = rand.Read(b)
	var v int64
	for _, x := range b {
		v = (v << 8) | int64(x)
	}
	return v
}
