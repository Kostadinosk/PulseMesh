// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: AGPL-3.0-only

package main

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"

	_ "github.com/lib/pq"
	_ "modernc.org/sqlite"
)

var ErrAlreadyExists = errors.New("already exists")
var ErrNotFound = errors.New("not found")

type UserRecord struct {
	Username           string `json:"username"`
	NodeID             string `json:"nodeId"`
	DisplayName        string `json:"displayName"`
	PublicKeyBase64    string `json:"publicKeyBase64"`
	SaltHex            string `json:"saltHex"`
	PinVault           string `json:"pinVault,omitempty"`
	RecoveryVault      string `json:"recoveryVault,omitempty"`
	AuthVerifierHash   string `json:"-"`
	UnlockVerifierHash string `json:"-"`
	SignatureBase64    string `json:"sig"`
	ClaimedAt          int64  `json:"claimedAt"`
	UpdatedAt          int64  `json:"updatedAt"`
	BackupBlob         string `json:"-"`
	BackupUpdatedAt    int64  `json:"-"`
}

type InboxMessage struct {
	ID        int64  `json:"id"`
	Recipient string `json:"recipient,omitempty"`
	Envelope  string `json:"envelope"`
	CreatedAt int64  `json:"createdAt"`
}

type VaultLockout struct {
	FailedAttempts int
	LockedUntil    int64
}

type PushSubscription struct {
	Username  string
	Endpoint  string
	P256DH    string
	Auth      string
	UpdatedAt int64
}

// RelayStore is the storage-independent repository contract for SQLite, Postgres, or D1.
type RelayStore interface {
	InitSchema(ctx context.Context) error
	ClaimUser(ctx context.Context, u UserRecord) error
	GetUser(ctx context.Context, username string) (*UserRecord, error)
	UpdateUser(ctx context.Context, u UserRecord) error
	DeleteUser(ctx context.Context, username string) error
	SaveBackup(ctx context.Context, username, blob string, updatedAt int64) error
	GetBackup(ctx context.Context, username string) (string, int64, error)
	EnqueueInbox(ctx context.Context, recipient, envelope string, createdAt int64) (int64, error)
	ListInbox(ctx context.Context, recipient string, afterID int64, limit int) ([]InboxMessage, error)
	AckInbox(ctx context.Context, recipient string, upToID int64) error
	CreateChallenge(ctx context.Context, nonce, username string, createdAt, expiresAt int64) error
	ConsumeChallenge(ctx context.Context, nonce, username string, nowMs int64) (bool, error)
	GetVaultLockout(ctx context.Context, username string) (VaultLockout, error)
	RecordVaultFailure(ctx context.Context, username string, nowMs int64) (VaultLockout, error)
	ClearVaultLockout(ctx context.Context, username string) error
	CheckRateLimit(ctx context.Context, bucket string, limit int, windowMs, nowMs int64) (bool, error)
	UpsertPushSubscription(ctx context.Context, sub PushSubscription) error
	DeletePushSubscription(ctx context.Context, username, endpoint string) error
	Close() error
}

type SQLStore struct {
	db         *sql.DB
	isPostgres bool
}

func OpenSQLStore(dsn string) (*SQLStore, error) {
	isPg := strings.HasPrefix(dsn, "postgres://") || strings.HasPrefix(dsn, "postgresql://")
	driver := "sqlite"
	if isPg {
		driver = "postgres"
	}
	db, err := sql.Open(driver, dsn)
	if err != nil {
		return nil, err
	}
	if !isPg {
		db.SetMaxOpenConns(1)
	}
	return &SQLStore{db: db, isPostgres: isPg}, nil
}

func (s *SQLStore) q(query string) string {
	if !s.isPostgres {
		return query
	}
	var out strings.Builder
	idx := 1
	for i := 0; i < len(query); i++ {
		if query[i] == '?' {
			out.WriteString(fmt.Sprintf("$%d", idx))
			idx++
		} else {
			out.WriteByte(query[i])
		}
	}
	return out.String()
}

func (s *SQLStore) InitSchema(ctx context.Context) error {
	idCol := "INTEGER PRIMARY KEY AUTOINCREMENT"
	if s.isPostgres {
		idCol = "BIGSERIAL PRIMARY KEY"
	}
	stmts := []string{
		`CREATE TABLE IF NOT EXISTS users (
			username TEXT PRIMARY KEY,
			node_id TEXT NOT NULL,
			display_name TEXT NOT NULL,
			public_key_b64 TEXT NOT NULL,
			salt_hex TEXT NOT NULL,
			pin_vault TEXT NOT NULL,
			recovery_vault TEXT NOT NULL,
			auth_verifier_hash TEXT NOT NULL,
			unlock_verifier_hash TEXT NOT NULL DEFAULT '',
			signature_b64 TEXT NOT NULL,
			claimed_at BIGINT NOT NULL,
			updated_at BIGINT NOT NULL,
			backup_blob TEXT NOT NULL DEFAULT '',
			backup_updated_at BIGINT NOT NULL DEFAULT 0
		)`,
		fmt.Sprintf(`CREATE TABLE IF NOT EXISTS inbox (
			id %s,
			recipient TEXT NOT NULL,
			envelope TEXT NOT NULL,
			created_at BIGINT NOT NULL
		)`, idCol),
		`CREATE INDEX IF NOT EXISTS idx_inbox_recipient_id ON inbox (recipient, id)`,
		`CREATE TABLE IF NOT EXISTS rate_limits (
			bucket TEXT PRIMARY KEY,
			hits INTEGER NOT NULL,
			window_start BIGINT NOT NULL
		)`,
		`CREATE TABLE IF NOT EXISTS auth_challenges (
			nonce TEXT PRIMARY KEY,
			username TEXT NOT NULL,
			created_at BIGINT NOT NULL,
			expires_at BIGINT NOT NULL
		)`,
		`CREATE INDEX IF NOT EXISTS idx_auth_challenges_expires_at ON auth_challenges (expires_at)`,
		`CREATE INDEX IF NOT EXISTS idx_auth_challenges_username ON auth_challenges (username)`,
		`CREATE TABLE IF NOT EXISTS vault_lockouts (
			username TEXT PRIMARY KEY,
			failed_attempts INTEGER NOT NULL DEFAULT 0,
			locked_until BIGINT NOT NULL DEFAULT 0
		)`,
		fmt.Sprintf(`CREATE TABLE IF NOT EXISTS push_subscriptions (
			id %s,
			username TEXT NOT NULL,
			endpoint TEXT NOT NULL UNIQUE,
			p256dh TEXT NOT NULL,
			auth TEXT NOT NULL,
			created_at BIGINT NOT NULL,
			updated_at BIGINT NOT NULL
		)`, idCol),
		`CREATE INDEX IF NOT EXISTS idx_push_subscriptions_username ON push_subscriptions (username)`,
	}
	for _, st := range stmts {
		if _, err := s.db.ExecContext(ctx, st); err != nil {
			return err
		}
	}
	return nil
}

func (s *SQLStore) ClaimUser(ctx context.Context, u UserRecord) error {
	_, err := s.db.ExecContext(ctx, s.q(`
		INSERT INTO users (
			username, node_id, display_name, public_key_b64, salt_hex,
			pin_vault, recovery_vault, auth_verifier_hash, unlock_verifier_hash,
			signature_b64, claimed_at, updated_at
		) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
	`), u.Username, u.NodeID, u.DisplayName, u.PublicKeyBase64, u.SaltHex,
		u.PinVault, u.RecoveryVault, u.AuthVerifierHash, u.UnlockVerifierHash,
		u.SignatureBase64, u.ClaimedAt, u.UpdatedAt)
	if err != nil {
		msg := strings.ToLower(err.Error())
		if strings.Contains(msg, "unique") || strings.Contains(msg, "duplicate") || strings.Contains(msg, "constraint") {
			return ErrAlreadyExists
		}
		return err
	}
	return nil
}

func (s *SQLStore) GetUser(ctx context.Context, username string) (*UserRecord, error) {
	row := s.db.QueryRowContext(ctx, s.q(`
		SELECT username, node_id, display_name, public_key_b64, salt_hex,
		       pin_vault, recovery_vault, auth_verifier_hash, unlock_verifier_hash,
		       signature_b64, claimed_at, updated_at, backup_blob, backup_updated_at
		FROM users WHERE username = ?
	`), username)
	var u UserRecord
	err := row.Scan(
		&u.Username, &u.NodeID, &u.DisplayName, &u.PublicKeyBase64, &u.SaltHex,
		&u.PinVault, &u.RecoveryVault, &u.AuthVerifierHash, &u.UnlockVerifierHash,
		&u.SignatureBase64, &u.ClaimedAt, &u.UpdatedAt, &u.BackupBlob, &u.BackupUpdatedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	return &u, nil
}

func (s *SQLStore) UpdateUser(ctx context.Context, u UserRecord) error {
	res, err := s.db.ExecContext(ctx, s.q(`
		UPDATE users
		SET node_id = ?, display_name = ?, public_key_b64 = ?, salt_hex = ?,
		    pin_vault = ?, recovery_vault = ?, auth_verifier_hash = ?, unlock_verifier_hash = ?,
		    signature_b64 = ?, updated_at = ?
		WHERE username = ?
	`), u.NodeID, u.DisplayName, u.PublicKeyBase64, u.SaltHex,
		u.PinVault, u.RecoveryVault, u.AuthVerifierHash, u.UnlockVerifierHash,
		u.SignatureBase64, u.UpdatedAt, u.Username)
	if err != nil {
		return err
	}
	n, _ := res.RowsAffected()
	if n == 0 {
		return ErrNotFound
	}
	return nil
}

func (s *SQLStore) DeleteUser(ctx context.Context, username string) error {
	_, _ = s.db.ExecContext(ctx, s.q(`DELETE FROM inbox WHERE recipient = ?`), username)
	_, _ = s.db.ExecContext(ctx, s.q(`DELETE FROM auth_challenges WHERE username = ?`), username)
	_, _ = s.db.ExecContext(ctx, s.q(`DELETE FROM vault_lockouts WHERE username = ?`), username)
	_, _ = s.db.ExecContext(ctx, s.q(`DELETE FROM push_subscriptions WHERE username = ?`), username)
	res, err := s.db.ExecContext(ctx, s.q(`DELETE FROM users WHERE username = ?`), username)
	if err != nil {
		return err
	}
	n, _ := res.RowsAffected()
	if n == 0 {
		return ErrNotFound
	}
	return nil
}

func (s *SQLStore) SaveBackup(ctx context.Context, username, blob string, updatedAt int64) error {
	_, err := s.db.ExecContext(ctx, s.q(`UPDATE users SET backup_blob = ?, backup_updated_at = ? WHERE username = ?`), blob, updatedAt, username)
	return err
}

func (s *SQLStore) GetBackup(ctx context.Context, username string) (string, int64, error) {
	u, err := s.GetUser(ctx, username)
	if err != nil {
		return "", 0, err
	}
	return u.BackupBlob, u.BackupUpdatedAt, nil
}

func (s *SQLStore) EnqueueInbox(ctx context.Context, recipient, envelope string, createdAt int64) (int64, error) {
	if s.isPostgres {
		var id int64
		err := s.db.QueryRowContext(ctx, s.q(`INSERT INTO inbox (recipient, envelope, created_at) VALUES (?, ?, ?) RETURNING id`), recipient, envelope, createdAt).Scan(&id)
		return id, err
	}
	res, err := s.db.ExecContext(ctx, `INSERT INTO inbox (recipient, envelope, created_at) VALUES (?, ?, ?)`, recipient, envelope, createdAt)
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

func (s *SQLStore) ListInbox(ctx context.Context, recipient string, afterID int64, limit int) ([]InboxMessage, error) {
	if limit <= 0 || limit > 200 {
		limit = 100
	}
	rows, err := s.db.QueryContext(ctx, s.q(`
		SELECT id, envelope, created_at
		FROM inbox
		WHERE recipient = ? AND id > ?
		ORDER BY id ASC
		LIMIT ?
	`), recipient, afterID, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]InboxMessage, 0)
	for rows.Next() {
		var m InboxMessage
		if err := rows.Scan(&m.ID, &m.Envelope, &m.CreatedAt); err != nil {
			return nil, err
		}
		out = append(out, m)
	}
	return out, rows.Err()
}

func (s *SQLStore) AckInbox(ctx context.Context, recipient string, upToID int64) error {
	_, err := s.db.ExecContext(ctx, s.q(`DELETE FROM inbox WHERE recipient = ? AND id <= ?`), recipient, upToID)
	return err
}

func (s *SQLStore) CreateChallenge(ctx context.Context, nonce, username string, createdAt, expiresAt int64) error {
	_, _ = s.db.ExecContext(ctx, s.q(`DELETE FROM auth_challenges WHERE expires_at < ?`), createdAt)
	_, err := s.db.ExecContext(ctx, s.q(`INSERT INTO auth_challenges (nonce, username, created_at, expires_at) VALUES (?, ?, ?, ?)`), nonce, username, createdAt, expiresAt)
	return err
}

func (s *SQLStore) ConsumeChallenge(ctx context.Context, nonce, username string, nowMs int64) (bool, error) {
	res, err := s.db.ExecContext(ctx, s.q(`DELETE FROM auth_challenges WHERE nonce = ? AND username = ? AND expires_at >= ?`), nonce, username, nowMs)
	if err != nil {
		return false, err
	}
	n, _ := res.RowsAffected()
	return n == 1, nil
}

func (s *SQLStore) GetVaultLockout(ctx context.Context, username string) (VaultLockout, error) {
	var l VaultLockout
	err := s.db.QueryRowContext(ctx, s.q(`SELECT failed_attempts, locked_until FROM vault_lockouts WHERE username = ?`), username).Scan(&l.FailedAttempts, &l.LockedUntil)
	if errors.Is(err, sql.ErrNoRows) {
		return VaultLockout{}, nil
	}
	return l, err
}

func (s *SQLStore) RecordVaultFailure(ctx context.Context, username string, nowMs int64) (VaultLockout, error) {
	cur, err := s.GetVaultLockout(ctx, username)
	if err != nil {
		return VaultLockout{}, err
	}
	cur.FailedAttempts++
	if cur.FailedAttempts >= 5 {
		shift := cur.FailedAttempts - 5
		if shift > 4 {
			shift = 4
		}
		lockMs := int64(15*60*1000) << shift
		cur.LockedUntil = nowMs + lockMs
	}
	_, err = s.db.ExecContext(ctx, s.q(`
		INSERT INTO vault_lockouts (username, failed_attempts, locked_until)
		VALUES (?, ?, ?)
		ON CONFLICT (username) DO UPDATE SET failed_attempts = excluded.failed_attempts, locked_until = excluded.locked_until
	`), username, cur.FailedAttempts, cur.LockedUntil)
	return cur, err
}

func (s *SQLStore) ClearVaultLockout(ctx context.Context, username string) error {
	_, err := s.db.ExecContext(ctx, s.q(`DELETE FROM vault_lockouts WHERE username = ?`), username)
	return err
}

func (s *SQLStore) CheckRateLimit(ctx context.Context, bucket string, limit int, windowMs, nowMs int64) (bool, error) {
	var hits int
	var start int64
	err := s.db.QueryRowContext(ctx, s.q(`SELECT hits, window_start FROM rate_limits WHERE bucket = ?`), bucket).Scan(&hits, &start)
	if errors.Is(err, sql.ErrNoRows) || nowMs-start >= windowMs {
		_, err = s.db.ExecContext(ctx, s.q(`
			INSERT INTO rate_limits (bucket, hits, window_start)
			VALUES (?, 1, ?)
			ON CONFLICT (bucket) DO UPDATE SET hits = 1, window_start = excluded.window_start
		`), bucket, nowMs)
		return err == nil, err
	}
	if err != nil {
		return false, err
	}
	if hits >= limit {
		return false, nil
	}
	_, err = s.db.ExecContext(ctx, s.q(`UPDATE rate_limits SET hits = hits + 1 WHERE bucket = ?`), bucket)
	return err == nil, err
}

func (s *SQLStore) UpsertPushSubscription(ctx context.Context, sub PushSubscription) error {
	_, err := s.db.ExecContext(ctx, s.q(`
		INSERT INTO push_subscriptions (username, endpoint, p256dh, auth, created_at, updated_at)
		VALUES (?, ?, ?, ?, ?, ?)
		ON CONFLICT (endpoint) DO UPDATE SET username = excluded.username, p256dh = excluded.p256dh, auth = excluded.auth, updated_at = excluded.updated_at
	`), sub.Username, sub.Endpoint, sub.P256DH, sub.Auth, sub.UpdatedAt, sub.UpdatedAt)
	return err
}

func (s *SQLStore) DeletePushSubscription(ctx context.Context, username, endpoint string) error {
	_, err := s.db.ExecContext(ctx, s.q(`DELETE FROM push_subscriptions WHERE username = ? AND endpoint = ?`), username, endpoint)
	return err
}

func (s *SQLStore) Close() error {
	return s.db.Close()
}
