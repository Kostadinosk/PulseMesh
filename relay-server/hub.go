// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: AGPL-3.0-only

package main

import (
	"context"
	"encoding/json"
	"sync"
	"time"

	"nhooyr.io/websocket"
)

type RealtimeHub struct {
	mu    sync.RWMutex
	conns map[string]map[*websocket.Conn]struct{}
}

func NewRealtimeHub() *RealtimeHub {
	return &RealtimeHub{
		conns: make(map[string]map[*websocket.Conn]struct{}),
	}
}

func (h *RealtimeHub) Register(username string, c *websocket.Conn) {
	h.mu.Lock()
	defer h.mu.Unlock()
	if h.conns[username] == nil {
		h.conns[username] = make(map[*websocket.Conn]struct{})
	}
	h.conns[username][c] = struct{}{}
}

func (h *RealtimeHub) Unregister(username string, c *websocket.Conn) {
	h.mu.Lock()
	defer h.mu.Unlock()
	if set, ok := h.conns[username]; ok {
		delete(set, c)
		if len(set) == 0 {
			delete(h.conns, username)
		}
	}
}

func (h *RealtimeHub) NotifyInbox(username string, msg InboxMessage) {
	payload, err := json.Marshal(map[string]any{
		"type":      "inbox_message",
		"id":        msg.ID,
		"envelope":  msg.Envelope,
		"createdAt": msg.CreatedAt,
	})
	if err != nil {
		return
	}
	h.mu.RLock()
	targets := make([]*websocket.Conn, 0, len(h.conns[username]))
	for c := range h.conns[username] {
		targets = append(targets, c)
	}
	h.mu.RUnlock()

	for _, c := range targets {
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		_ = c.Write(ctx, websocket.MessageText, payload)
		cancel()
	}
}
