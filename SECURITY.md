# Security Policy

> **Audit Status**: PulseMesh has **not** been independently audited by a third-party cryptography or security firm. See [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md) and [docs/PROTOCOL.md](docs/PROTOCOL.md) for current guarantees and limitations.

---

## Supported Versions

Security fixes are released on the current minor release line (`2.1.x`) for both the **Full** and **Lite** Android flavors, the **Web/iPhone PWA** (`web-pwa/`), and the **Cloudflare Username Relay Worker** (`cloudflare-username-relay/`).

| Version | Supported | Notes |
| :--- | :---: | :--- |
| `2.1.x` | Yes | Active security maintenance (`PMDR3:`, `PV3:`, `PM3:`) |
| `2.0.x` | No | Upgrade to `2.1.6+` (fixes weak vault PINs, static-ECDH fallback, and unstretched channel topics) |
| `< 2.0.0` | No | End of life; legacy `E2EE_ECDH_V2:` DMs lack forward secrecy |

---

## Reporting a Vulnerability (Private Channel)

Please **do not** open public GitHub Issues for undisclosed security vulnerabilities.

1. **Preferred Channel (GitHub Private Security Advisories)**:
   Submit a private report at:
   [https://github.com/Kostadinosk/PulseMesh/security/advisories/new](https://github.com/Kostadinosk/PulseMesh/security/advisories/new)
2. **Fallback Contact**:
   If you cannot use GitHub Security Advisories, use the private report form at [https://kostadinosk.github.io/PulseMesh/contact.html](https://kostadinosk.github.io/PulseMesh/contact.html) and mark the subject `[SECURITY]`.

### What to Include

- Affected component (`app/`, `web-pwa/`, or `cloudflare-username-relay/`) and version (`versionName` / commit SHA)
- Step-by-step reproduction instructions or a minimal proof-of-concept test
- Impact assessment (e.g., key recovery, downgrade, metadata leak, crash/DoS)
- Suggested fix or mitigation, if known

### Response Expectations

- **Initial acknowledgment**: within 72 hours
- **Triage & severity assessment**: within 7 days
- **Coordinated disclosure**: we aim to patch confirmed critical/high vulnerabilities within 30 days and credit reporters in release notes unless anonymity is requested

---

## Out of Scope / Known Limitations

The following are documented design limitations in [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md) rather than undisclosed vulnerabilities:
- RF direction-finding or physical proximity correlation of BLE/Wi-Fi/LoRa transmissions
- Metadata visibility (IP address, timing, payload size) to `ntfy.sh` or Cloudflare when Hybrid Internet Mode is enabled
- Compromise of a rooted or malware-infected host OS
- Post-quantum adversaries (current asymmetric primitives use classical NIST `P-256`)
