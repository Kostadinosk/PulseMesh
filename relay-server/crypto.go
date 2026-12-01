// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: AGPL-3.0-only

package main

import (
	"crypto/ecdsa"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha1"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"math/big"
	"regexp"
	"strings"
	"time"
)

var usernameRe = regexp.MustCompile(`^[a-z0-9_-]{3,24}$`)

func normalizeUsername(raw string) string {
	s := strings.ToLower(strings.TrimSpace(raw))
	s = strings.TrimPrefix(s, "@")
	if idx := strings.IndexByte(s, '@'); idx > 0 {
		s = s[:idx]
	}
	var b strings.Builder
	for i := 0; i < len(s) && b.Len() < 24; i++ {
		c := s[i]
		if (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' {
			b.WriteByte(c)
		}
	}
	out := b.String()
	if !usernameRe.MatchString(out) {
		return ""
	}
	return out
}

func sha256Hex(input string) string {
	sum := sha256.Sum256([]byte(input))
	return hex.EncodeToString(sum[:])
}

func constantTimeHexEqual(a, b string) bool {
	if len(a) == 0 || len(a) != len(b) {
		return false
	}
	return subtle.ConstantTimeCompare([]byte(strings.ToLower(a)), []byte(strings.ToLower(b))) == 1
}

func randomHex(numBytes int) (string, error) {
	buf := make([]byte, numBytes)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return hex.EncodeToString(buf), nil
}

func parseECDSAP256PublicKey(spkiB64 string) (*ecdsa.PublicKey, error) {
	der, err := base64.StdEncoding.DecodeString(strings.TrimSpace(spkiB64))
	if err != nil {
		return nil, err
	}
	pub, err := x509.ParsePKIXPublicKey(der)
	if err != nil {
		return nil, err
	}
	ecPub, ok := pub.(*ecdsa.PublicKey)
	if !ok {
		return nil, errors.New("not an ECDSA public key")
	}
	return ecPub, nil
}

// verifyECDSAP256 accepts both ASN.1 DER signatures (Android JCA)
// and 64-byte IEEE P1363 r||s signatures (WebCrypto).
func verifyECDSAP256(spkiB64, message, sigB64 string) bool {
	pub, err := parseECDSAP256PublicKey(spkiB64)
	if err != nil {
		return false
	}
	sig, err := base64.StdEncoding.DecodeString(strings.TrimSpace(sigB64))
	if err != nil || len(sig) == 0 {
		return false
	}
	digest := sha256.Sum256([]byte(message))
	if len(sig) == 64 {
		r := new(big.Int).SetBytes(sig[:32])
		s := new(big.Int).SetBytes(sig[32:])
		if ecdsa.Verify(pub, digest[:], r, s) {
			return true
		}
	}
	return ecdsa.VerifyASN1(pub, digest[:], sig)
}

type TurnCredentials struct {
	IceServers []IceServer `json:"iceServers"`
	TTLSeconds int         `json:"ttlSeconds"`
}

type IceServer struct {
	URLs       []string `json:"urls"`
	Username   string   `json:"username,omitempty"`
	Credential string   `json:"credential,omitempty"`
}

// buildCoturnCredentials generates RFC-compliant coturn use-auth-secret HMAC-SHA1 credentials
// alongside configurable STUN URLs (zero dependence on Cloudflare Calls TURN).
func buildCoturnCredentials(userLabel, secret string, turnURLs, stunURLs []string, ttlSeconds int) TurnCredentials {
	if ttlSeconds <= 0 {
		ttlSeconds = 3600
	}
	servers := make([]IceServer, 0, 2)
	if len(stunURLs) > 0 {
		servers = append(servers, IceServer{URLs: stunURLs})
	}
	if secret != "" && len(turnURLs) > 0 {
		exp := time.Now().Unix() + int64(ttlSeconds)
		u := fmt.Sprintf("%d:%s", exp, userLabel)
		mac := hmac.New(sha1.New, []byte(secret))
		mac.Write([]byte(u))
		cred := base64.StdEncoding.EncodeToString(mac.Sum(nil))
		servers = append(servers, IceServer{
			URLs:       turnURLs,
			Username:   u,
			Credential: cred,
		})
	}
	return TurnCredentials{
		IceServers: servers,
		TTLSeconds: ttlSeconds,
	}
}
