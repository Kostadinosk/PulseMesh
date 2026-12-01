# Contributing to PulseMesh

Thank you for contributing to PulseMesh! Because PulseMesh is a 100% FOSS off-grid and hybrid mesh messenger, all contributions must adhere strictly to the licensing, security, and cross-platform rules below.

---

## Hard Project Rules

1. **100% FOSS / `GPL-3.0-only`**:
   - Never add proprietary SDKs, Google Play Services, Firebase, crash-reporting SDKs, or analytics/telemetry libraries.
   - Keep `dependenciesInfo.includeInApk = false` and `dependenciesInfo.includeInBundle = false` in `app/build.gradle.kts`.
2. **Zero Fake Data & Zero Silent Downgrades**:
   - Never add simulated peers or mock bot traffic to production code.
   - Never silently fall back from a stronger cryptographic primitive or protocol (`PMDR3:`, `PM3:`, `PV3:`, `PBKDF2-HMAC-SHA256`) to a weaker one (`PMDR2:`, `E2EE_ECDH_V2:`, `PBKDF2-HMAC-SHA1`, or plaintext). Fail closed or display an explicit UI warning.
3. **Cross-Platform Crypto Lockstep**:
   - Any wire format or KDF change in Android (`app/src/main/java/com/kostadinosk/pulsemesh/crypto/`) MUST be mirrored byte-for-byte in `web-pwa/src/crypto/` and (where applicable) `cloudflare-username-relay/worker.js`, accompanied by deterministic cross-platform interop test vectors.
4. **Android 15/16 `16KB` Page Alignment**:
   - Any native `.so` library packaged in release APKs must be stored uncompressed with ELF `PT_LOAD p_align = 0x4000`, and APKs must pass `zipalign -c -P 16 4`.
5. **Secrets & CI Hygiene**:
   - Never commit keystores, passwords, API tokens, or `local.properties`.
   - Do not modify `.github/workflows/` in automated tooling; CI template updates belong in `ci/github-actions-ci-release.yml`.

---

## Local Development & Verification

```bash
# 1. Build & test the Vite Web/iPhone PWA and verify Android asset parity
npm --prefix web-pwa ci
npm --prefix web-pwa run build:sync
npm --prefix web-pwa test
diff -q app/src/main/assets/pulsemesh_web.html docs/web/index.html

# 2. Syntax-check Cloudflare Worker and Service Worker
node --check cloudflare-username-relay/worker.js
node --check docs/web/sw.js

# 3. Run Android Lite and Full unit test suites sequentially (both bind port 8080)
./gradlew :app:testLiteDebugUnitTest --no-daemon
./gradlew :app:testFullDebugUnitTest --no-daemon
```

---

## Pull Request Checklist

- [ ] All Android Lite & Full unit tests and `npm --prefix web-pwa test` pass.
- [ ] New cryptographic or wire changes include regression and cross-platform interop tests.
- [ ] Zero proprietary dependencies added.
- [ ] Documentation (`README.md`, `docs/PROTOCOL.md`, `docs/THREAT_MODEL.md`) updated if behavior changed.
- [ ] Security vulnerabilities are reported privately via [SECURITY.md](SECURITY.md) rather than in public PRs or issues.
