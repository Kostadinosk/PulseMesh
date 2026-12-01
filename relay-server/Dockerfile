# Copyright (c) 2026 Konstantinos Kourtis
# SPDX-License-Identifier: AGPL-3.0-only

FROM golang:1.22-alpine AS builder
WORKDIR /src
COPY go.mod ./
RUN go mod download
COPY *.go ./
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/pulsemesh-relay .

FROM gcr.io/distroless/static-debian12:nonroot
WORKDIR /app
COPY --from=builder /out/pulsemesh-relay /app/pulsemesh-relay
EXPOSE 8787
ENV LISTEN_ADDR=:8787
ENV DATABASE_URL=/data/pulsemesh-relay.db
ENTRYPOINT ["/app/pulsemesh-relay"]
