// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: AGPL-3.0-only

package main

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"strconv"
	"strings"
	"time"

	"nhooyr.io/websocket"
)

type Server struct {
	store          RelayStore
	hub            *RealtimeHub
	turnSecret     string
	turnURLs       []string
	stunURLs       []string
	vapidPublicKey string
}

func envList(key string, fallback []string) []string {
	raw := strings.TrimSpace(os.Getenv(key))
	if raw == "" {
		return fallback
	}
	parts := strings.Split(raw, ",")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		if t := strings.TrimSpace(p); t != "" {
			out = append(out, t)
		}
	}
	return out
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func clientIP(r *http.Request) string {
	if xf := strings.TrimSpace(r.Header.Get("X-Forwarded-For")); xf != "" {
		return strings.TrimSpace(strings.Split(xf, ",")[0])
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err == nil {
		return host
	}
	return r.RemoteAddr
}

func (s *Server) authenticate(ctx context.Context, r *http.Request, u *UserRecord, body map[string]any) bool {
	tok := strings.TrimSpace(r.Header.Get("X-PulseMesh-Auth"))
	if tok == "" {
		tok = strings.TrimSpace(r.Header.Get("X-PM-Auth"))
	}
	if tok == "" && body != nil {
		if v, ok := body["authToken"].(string); ok {
			tok = strings.TrimSpace(v)
		}
	}
	if tok == "" {
		tok = strings.TrimSpace(r.URL.Query().Get("token"))
	}
	if tok != "" {
		h := sha256Hex("PM_AUTH_V2:" + tok)
		if constantTimeHexEqual(h, u.AuthVerifierHash) {
			return true
		}
	}

	nonce := strings.TrimSpace(r.Header.Get("X-PM-Nonce"))
	sig := strings.TrimSpace(r.Header.Get("X-PM-Signature"))
	if nonce == "" && body != nil {
		if v, ok := body["nonce"].(string); ok {
			nonce = strings.TrimSpace(v)
		}
	}
	if sig == "" && body != nil {
		if v, ok := body["sig"].(string); ok {
			sig = strings.TrimSpace(v)
		}
	}
	if nonce == "" {
		nonce = strings.TrimSpace(r.URL.Query().Get("nonce"))
		sig = strings.TrimSpace(r.URL.Query().Get("sig"))
	}
	if nonce != "" && sig != "" {
		msg := "PM_AUTH_CHALLENGE|" + u.Username + "|" + nonce
		if verifyECDSAP256(u.PublicKeyBase64, msg, sig) {
			ok, err := s.store.ConsumeChallenge(ctx, nonce, u.Username, time.Now().UnixMilli())
			if err == nil && ok {
				return true
			}
		}
	}
	return false
}

func (s *Server) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	p := r.URL.Path

	if p == "/v1/health" || p == "/health" {
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":                   true,
			"service":              "pulsemesh-e2ee-relay",
			"version":              3,
			"realtimeWs":           true,
			"turnConfigured":       s.turnSecret != "" && len(s.turnURLs) > 0,
			"unifiedPushSupported": true,
		})
		return
	}

	if p == "/v1/users/claim" && r.Method == http.MethodPost {
		s.handleClaim(ctx, w, r)
		return
	}

	if p == "/v1/realtime/ws" && r.Method == http.MethodGet {
		s.handleRealtimeWS(ctx, w, r)
		return
	}

	if p == "/v1/turn/credentials" && r.Method == http.MethodGet {
		s.handleTurnCredentials(ctx, w, r)
		return
	}

	if p == "/v1/push/vapid-public-key" && r.Method == http.MethodGet {
		writeJSON(w, http.StatusOK, map[string]any{"vapidPublicKey": s.vapidPublicKey})
		return
	}

	if p == "/v1/push/subscribe" && (r.Method == http.MethodPost || r.Method == http.MethodDelete) {
		s.handlePushSubscribe(ctx, w, r)
		return
	}

	if strings.HasPrefix(p, "/v1/users/") {
		rest := strings.TrimPrefix(p, "/v1/users/")
		parts := strings.Split(rest, "/")
		uname := normalizeUsername(parts[0])
		if uname == "" {
			writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid username"})
			return
		}
		if len(parts) == 2 && parts[1] == "challenge" && r.Method == http.MethodPost {
			s.handleChallenge(ctx, w, uname)
			return
		}
		if len(parts) == 2 && parts[1] == "vault" && r.Method == http.MethodPost {
			s.handleVault(ctx, w, r, uname)
			return
		}
		if len(parts) == 2 && parts[1] == "backup" && (r.Method == http.MethodGet || r.Method == http.MethodPut) {
			s.handleBackup(ctx, w, r, uname)
			return
		}
		if len(parts) == 1 {
			switch r.Method {
			case http.MethodGet:
				s.handleGetUser(ctx, w, uname)
			case http.MethodPut:
				s.handleUpdateUser(ctx, w, r, uname)
			case http.MethodDelete:
				s.handleDeleteUser(ctx, w, r, uname)
			default:
				writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"error": "method not allowed"})
			}
			return
		}
	}

	if strings.HasPrefix(p, "/v1/inbox/") {
		rest := strings.TrimPrefix(p, "/v1/inbox/")
		parts := strings.Split(rest, "/")
		uname := normalizeUsername(parts[0])
		if uname == "" {
			writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid username"})
			return
		}
		if len(parts) == 2 && parts[1] == "ack" && r.Method == http.MethodPost {
			s.handleInboxAck(ctx, w, r, uname)
			return
		}
		if len(parts) == 1 {
			switch r.Method {
			case http.MethodPost:
				s.handleInboxPost(ctx, w, r, uname)
			case http.MethodGet:
				s.handleInboxGet(ctx, w, r, uname)
			default:
				writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"error": "method not allowed"})
			}
			return
		}
	}

	writeJSON(w, http.StatusNotFound, map[string]any{"error": "not found"})
}

func (s *Server) handleClaim(ctx context.Context, w http.ResponseWriter, r *http.Request) {
	now := time.Now().UnixMilli()
	allowed, err := s.store.CheckRateLimit(ctx, "claim:"+clientIP(r), 30, 60*60*1000, now)
	if err == nil && !allowed {
		writeJSON(w, http.StatusTooManyRequests, map[string]any{"error": "rate limit exceeded"})
		return
	}
	var req struct {
		Username           string `json:"username"`
		NodeID             string `json:"nodeId"`
		DisplayName        string `json:"displayName"`
		PublicKeyBase64    string `json:"publicKeyBase64"`
		SaltHex            string `json:"saltHex"`
		PinVault           string `json:"pinVault"`
		RecoveryVault      string `json:"recoveryVault"`
		AuthVerifierHash   string `json:"authVerifierHash"`
		UnlockVerifierHash string `json:"unlockVerifierHash"`
		Sig                string `json:"sig"`
		ClaimedAt          int64  `json:"claimedAt"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 128*1024)).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid json"})
		return
	}
	uname := normalizeUsername(req.Username)
	if uname == "" || req.NodeID == "" || req.PublicKeyBase64 == "" || req.AuthVerifierHash == "" {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "missing required fields"})
		return
	}
	transcript := "PM_CLAIM_V2|" + uname + "|" + req.NodeID + "|" + req.PublicKeyBase64 + "|" + strconv.FormatInt(req.ClaimedAt, 10)
	if !verifyECDSAP256(req.PublicKeyBase64, transcript, req.Sig) {
		writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "invalid claim signature"})
		return
	}
	u := UserRecord{
		Username:           uname,
		NodeID:             req.NodeID,
		DisplayName:        req.DisplayName,
		PublicKeyBase64:    req.PublicKeyBase64,
		SaltHex:            req.SaltHex,
		PinVault:           req.PinVault,
		RecoveryVault:      req.RecoveryVault,
		AuthVerifierHash:   strings.ToLower(req.AuthVerifierHash),
		UnlockVerifierHash: strings.ToLower(req.UnlockVerifierHash),
		SignatureBase64:    req.Sig,
		ClaimedAt:          req.ClaimedAt,
		UpdatedAt:          now,
	}
	if err := s.store.ClaimUser(ctx, u); err != nil {
		if errors.Is(err, ErrAlreadyExists) {
			writeJSON(w, http.StatusConflict, map[string]any{"error": "username already claimed"})
			return
		}
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "storage error"})
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"ok": true, "username": uname})
}

func (s *Server) handleGetUser(ctx context.Context, w http.ResponseWriter, uname string) {
	u, err := s.store.GetUser(ctx, uname)
	if errors.Is(err, ErrNotFound) {
		writeJSON(w, http.StatusNotFound, map[string]any{"error": "user not found"})
		return
	}
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "storage error"})
		return
	}
	// Never return pinVault or recoveryVault on public lookup.
	writeJSON(w, http.StatusOK, map[string]any{
		"username":        u.Username,
		"nodeId":          u.NodeID,
		"displayName":     u.DisplayName,
		"publicKeyBase64": u.PublicKeyBase64,
		"saltHex":         u.SaltHex,
		"sig":             u.SignatureBase64,
		"claimedAt":       u.ClaimedAt,
		"updatedAt":       u.UpdatedAt,
	})
}

func (s *Server) handleChallenge(ctx context.Context, w http.ResponseWriter, uname string) {
	if _, err := s.store.GetUser(ctx, uname); errors.Is(err, ErrNotFound) {
		writeJSON(w, http.StatusNotFound, map[string]any{"error": "user not found"})
		return
	}
	nonce, err := randomHex(32)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "rng error"})
		return
	}
	now := time.Now().UnixMilli()
	exp := now + 60_000
	if err := s.store.CreateChallenge(ctx, nonce, uname, now, exp); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "storage error"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"nonce": nonce, "expiresAt": exp})
}

func (s *Server) handleVault(ctx context.Context, w http.ResponseWriter, r *http.Request, uname string) {
	u, err := s.store.GetUser(ctx, uname)
	if errors.Is(err, ErrNotFound) {
		writeJSON(w, http.StatusNotFound, map[string]any{"error": "user not found"})
		return
	}
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "storage error"})
		return
	}
	now := time.Now().UnixMilli()
	lock, _ := s.store.GetVaultLockout(ctx, uname)
	if lock.LockedUntil > now {
		writeJSON(w, http.StatusLocked, map[string]any{
			"error":        "vault locked due to repeated failed attempts",
			"retryAfterMs": lock.LockedUntil - now,
		})
		return
	}

	var body map[string]any
	_ = json.NewDecoder(io.LimitReader(r.Body, 32*1024)).Decode(&body)

	proof := strings.TrimSpace(r.Header.Get("X-PulseMesh-Unlock-Proof"))
	legacyProof := ""
	nonce := strings.TrimSpace(r.Header.Get("X-PM-Nonce"))
	sig := strings.TrimSpace(r.Header.Get("X-PM-Signature"))
	if body != nil {
		if proof == "" {
			if v, ok := body["unlockProof"].(string); ok {
				proof = strings.TrimSpace(v)
			}
		}
		if v, ok := body["legacyUnlockProof"].(string); ok {
			legacyProof = strings.TrimSpace(v)
		}
		if nonce == "" {
			if v, ok := body["nonce"].(string); ok {
				nonce = strings.TrimSpace(v)
			}
		}
		if sig == "" {
			if v, ok := body["sig"].(string); ok {
				sig = strings.TrimSpace(v)
			}
		}
	}

	authorized := false
	if proof != "" && constantTimeHexEqual(sha256Hex("PM_VAULT_PROOF_V3:"+proof), u.UnlockVerifierHash) {
		authorized = true
	}
	if !authorized && legacyProof != "" && constantTimeHexEqual(sha256Hex("PM_VAULT_PROOF_V3:"+legacyProof), u.UnlockVerifierHash) {
		authorized = true
	}
	if !authorized && nonce != "" && sig != "" {
		msg := "PM_VAULT_CHALLENGE|" + u.Username + "|" + nonce
		if verifyECDSAP256(u.PublicKeyBase64, msg, sig) {
			if ok, err := s.store.ConsumeChallenge(ctx, nonce, u.Username, now); err == nil && ok {
				authorized = true
			}
		}
	}
	if !authorized {
		updatedLock, _ := s.store.RecordVaultFailure(ctx, uname, now)
		if updatedLock.LockedUntil > now {
			writeJSON(w, http.StatusLocked, map[string]any{
				"error":        "vault locked due to repeated failed attempts",
				"retryAfterMs": updatedLock.LockedUntil - now,
			})
			return
		}
		writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "invalid vault proof"})
		return
	}
	_ = s.store.ClearVaultLockout(ctx, uname)
	writeJSON(w, http.StatusOK, map[string]any{
		"username":      u.Username,
		"saltHex":       u.SaltHex,
		"pinVault":      u.PinVault,
		"recoveryVault": u.RecoveryVault,
	})
}

func (s *Server) handleUpdateUser(ctx context.Context, w http.ResponseWriter, r *http.Request, uname string) {
	u, err := s.store.GetUser(ctx, uname)
	if errors.Is(err, ErrNotFound) {
		writeJSON(w, http.StatusNotFound, map[string]any{"error": "user not found"})
		return
	}
	var body map[string]any
	if err := json.NewDecoder(io.LimitReader(r.Body, 128*1024)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid json"})
		return
	}
	if !s.authenticate(ctx, r, u, body) {
		writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "unauthorized"})
		return
	}
	if v, ok := body["displayName"].(string); ok && v != "" {
		u.DisplayName = v
	}
	if v, ok := body["saltHex"].(string); ok && v != "" {
		u.SaltHex = v
	}
	if v, ok := body["pinVault"].(string); ok && v != "" {
		u.PinVault = v
	}
	if v, ok := body["recoveryVault"].(string); ok && v != "" {
		u.RecoveryVault = v
	}
	if v, ok := body["unlockVerifierHash"].(string); ok && v != "" {
		u.UnlockVerifierHash = strings.ToLower(v)
	}
	if v, ok := body["authVerifierHash"].(string); ok && v != "" {
		u.AuthVerifierHash = strings.ToLower(v)
	}
	u.UpdatedAt = time.Now().UnixMilli()
	if err := s.store.UpdateUser(ctx, *u); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "storage error"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "username": u.Username, "updatedAt": u.UpdatedAt})
}

func (s *Server) handleDeleteUser(ctx context.Context, w http.ResponseWriter, r *http.Request, uname string) {
	u, err := s.store.GetUser(ctx, uname)
	if errors.Is(err, ErrNotFound) {
		writeJSON(w, http.StatusNotFound, map[string]any{"error": "user not found"})
		return
	}
	if !s.authenticate(ctx, r, u, nil) {
		writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "unauthorized"})
		return
	}
	if err := s.store.DeleteUser(ctx, uname); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "storage error"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "deleted": uname})
}

func (s *Server) handleInboxPost(ctx context.Context, w http.ResponseWriter, r *http.Request, uname string) {
	raw, err := io.ReadAll(io.LimitReader(r.Body, 128*1024))
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid body"})
		return
	}
	envelope := strings.TrimSpace(string(raw))
	if strings.HasPrefix(envelope, "{") {
		var obj map[string]any
		if json.Unmarshal(raw, &obj) == nil {
			if e, ok := obj["envelope"].(string); ok && strings.TrimSpace(e) != "" {
				envelope = strings.TrimSpace(e)
			}
		}
	}
	if envelope == "" {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "empty envelope"})
		return
	}
	now := time.Now().UnixMilli()
	id, err := s.store.EnqueueInbox(ctx, uname, envelope, now)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "storage error"})
		return
	}
	s.hub.NotifyInbox(uname, InboxMessage{ID: id, Envelope: envelope, CreatedAt: now})
	writeJSON(w, http.StatusCreated, map[string]any{"ok": true, "id": id})
}

func (s *Server) handleInboxGet(ctx context.Context, w http.ResponseWriter, r *http.Request, uname string) {
	u, err := s.store.GetUser(ctx, uname)
	if errors.Is(err, ErrNotFound) {
		writeJSON(w, http.StatusNotFound, map[string]any{"error": "user not found"})
		return
	}
	if !s.authenticate(ctx, r, u, nil) {
		writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "unauthorized"})
		return
	}
	afterID, _ := strconv.ParseInt(r.URL.Query().Get("after"), 10, 64)
	msgs, err := s.store.ListInbox(ctx, uname, afterID, 100)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "storage error"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"messages": msgs})
}

func (s *Server) handleInboxAck(ctx context.Context, w http.ResponseWriter, r *http.Request, uname string) {
	u, err := s.store.GetUser(ctx, uname)
	if errors.Is(err, ErrNotFound) {
		writeJSON(w, http.StatusNotFound, map[string]any{"error": "user not found"})
		return
	}
	var body map[string]any
	_ = json.NewDecoder(io.LimitReader(r.Body, 16*1024)).Decode(&body)
	if !s.authenticate(ctx, r, u, body) {
		writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "unauthorized"})
		return
	}
	var upToID int64
	if body != nil {
		if v, ok := body["upToId"].(float64); ok {
			upToID = int64(v)
		}
	}
	if err := s.store.AckInbox(ctx, uname, upToID); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "storage error"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleBackup(ctx context.Context, w http.ResponseWriter, r *http.Request, uname string) {
	u, err := s.store.GetUser(ctx, uname)
	if errors.Is(err, ErrNotFound) {
		writeJSON(w, http.StatusNotFound, map[string]any{"error": "user not found"})
		return
	}
	if r.Method == http.MethodGet {
		if !s.authenticate(ctx, r, u, nil) {
			writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "unauthorized"})
			return
		}
		blob, ts, _ := s.store.GetBackup(ctx, uname)
		writeJSON(w, http.StatusOK, map[string]any{"backupBlob": blob, "updatedAt": ts})
		return
	}
	var body map[string]any
	if err := json.NewDecoder(io.LimitReader(r.Body, 512*1024)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid json"})
		return
	}
	if !s.authenticate(ctx, r, u, body) {
		writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "unauthorized"})
		return
	}
	blob, _ := body["backupBlob"].(string)
	blob = strings.TrimSpace(blob)
	if !strings.HasPrefix(blob, "PMB1:") && !strings.HasPrefix(blob, "PMB2:") {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid encrypted backup prefix"})
		return
	}
	now := time.Now().UnixMilli()
	if err := s.store.SaveBackup(ctx, uname, blob, now); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "storage error"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "updatedAt": now})
}

func (s *Server) handleTurnCredentials(ctx context.Context, w http.ResponseWriter, r *http.Request) {
	uname := normalizeUsername(r.URL.Query().Get("username"))
	if uname != "" {
		u, err := s.store.GetUser(ctx, uname)
		if err != nil || !s.authenticate(ctx, r, u, nil) {
			writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "unauthorized"})
			return
		}
	}
	creds := buildCoturnCredentials(uname, s.turnSecret, s.turnURLs, s.stunURLs, 3600)
	writeJSON(w, http.StatusOK, creds)
}

func (s *Server) handlePushSubscribe(ctx context.Context, w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := json.NewDecoder(io.LimitReader(r.Body, 16*1024)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid json"})
		return
	}
	uname := normalizeUsername(stringField(body, "username"))
	u, err := s.store.GetUser(ctx, uname)
	if err != nil || !s.authenticate(ctx, r, u, body) {
		writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "unauthorized"})
		return
	}
	endpoint := stringField(body, "endpoint")
	p256dh := ""
	auth := ""
	if sub, ok := body["subscription"].(map[string]any); ok {
		if e := stringField(sub, "endpoint"); e != "" {
			endpoint = e
		}
		if keys, ok := sub["keys"].(map[string]any); ok {
			p256dh = stringField(keys, "p256dh")
			auth = stringField(keys, "auth")
		}
	}
	if endpoint == "" {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "missing endpoint"})
		return
	}
	if r.Method == http.MethodDelete {
		_ = s.store.DeletePushSubscription(ctx, uname, endpoint)
		writeJSON(w, http.StatusOK, map[string]any{"ok": true})
		return
	}
	if err := s.store.UpsertPushSubscription(ctx, PushSubscription{
		Username:  uname,
		Endpoint:  endpoint,
		P256DH:    p256dh,
		Auth:      auth,
		UpdatedAt: time.Now().UnixMilli(),
	}); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "storage error"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleRealtimeWS(ctx context.Context, w http.ResponseWriter, r *http.Request) {
	uname := normalizeUsername(r.URL.Query().Get("username"))
	u, err := s.store.GetUser(ctx, uname)
	if err != nil || !s.authenticate(ctx, r, u, nil) {
		writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "unauthorized"})
		return
	}
	conn, err := websocket.Accept(w, r, &websocket.AcceptOptions{InsecureSkipVerify: true})
	if err != nil {
		return
	}
	defer conn.Close(websocket.StatusNormalClosure, "")
	s.hub.Register(uname, conn)
	defer s.hub.Unregister(uname, conn)
	for {
		_, _, err := conn.Read(ctx)
		if err != nil {
			return
		}
	}
}

func stringField(m map[string]any, k string) string {
	if m == nil {
		return ""
	}
	v, _ := m[k].(string)
	return strings.TrimSpace(v)
}

func main() {
	dsn := strings.TrimSpace(os.Getenv("DATABASE_URL"))
	if dsn == "" {
		dsn = "./data/pulsemesh-relay.db"
	}
	store, err := OpenSQLStore(dsn)
	if err != nil {
		log.Fatalf("open store: %v", err)
	}
	defer store.Close()
	if err := store.InitSchema(context.Background()); err != nil {
		log.Fatalf("init schema: %v", err)
	}
	srv := &Server{
		store:          store,
		hub:            NewRealtimeHub(),
		turnSecret:     strings.TrimSpace(os.Getenv("COTURN_SHARED_SECRET")),
		turnURLs:       envList("TURN_URLS", nil),
		stunURLs:       envList("STUN_URLS", []string{"stun:stun.l.google.com:19302"}),
		vapidPublicKey: strings.TrimSpace(os.Getenv("VAPID_PUBLIC_KEY")),
	}
	addr := strings.TrimSpace(os.Getenv("LISTEN_ADDR"))
	if addr == "" {
		addr = ":8787"
	}
	log.Printf("PulseMesh AGPL-3.0 blind relay listening on %s", addr)
	log.Fatal(http.ListenAndServe(addr, srv))
}
