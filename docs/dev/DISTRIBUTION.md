# PulseMesh Distribution, F-Droid, Mirrors & Static PWA Hosting (`docs/dev/DISTRIBUTION.md`)

PulseMesh is designed to be distributed without depending on Google Play, GitHub, Cloudflare, or any single hosting provider.

## 1. F-Droid (Primary Android Channel)

F-Droid builds use the dedicated `fdroid` Gradle build type:

```bash
./gradlew :app:assembleFullFdroid :app:assembleLiteFdroid --no-daemon
```

Compared to sideloaded `release` builds, `fdroid` builds:
- Set `BuildConfig.SELF_UPDATER_ENABLED = false` (disabling outbound update checks).
- Strip `android.permission.REQUEST_INSTALL_PACKAGES` via `app/src/fdroid/AndroidManifest.xml`.
- Keep `dependenciesInfo.includeInApk = false` and `includeInBundle = false` for reproducible builds.

### Self-Hosted F-Droid Repository (`fdroidserver`)
Teams can host their own signed F-Droid repo on any static web server:
```bash
mkdir pulsemesh-fdroid && cd pulsemesh-fdroid
fdroid init
cp /path/to/app-full-fdroid.apk /path/to/app-lite-fdroid.apk repo/
fdroid update --create-metadata
# Serve ./repo/ over HTTPS (Caddy, Nginx, or local hotspot)
```

## 2. Official Release Signing Certificate Fingerprint

Verify any sideloaded APK with `apksigner verify --print-certs app-full-release.apk`:

```text
SHA-256 (2.5.0 and later):    01c222644c9e243b42dcd3d2e2e3f8a5530a7ad9e7f5986fb40440bc295de8c6
SHA-256 (2.4.9 and earlier):  d50c0a5f22027b7e44f79f53f7775f38887e4b531de58a078d174aae0845e0f6
```

## 3. Configurable Update Feed JSON (GitHub, Codeberg, or Custom HTTPS Server)

Sideloaded `release` builds query `customUpdateFeedUrl` (defaulting to GitHub Releases `https://api.github.com/repos/Kostadinosk/PulseMesh/releases/latest`). Any mirror (including **Codeberg** Releases API or a static JSON file) works out of the box if it serves:

```json
{
  "tag_name": "v2.2.0",
  "name": "PulseMesh v2.2.0",
  "html_url": "https://codeberg.org/example/PulseMesh/releases/tag/v2.2.0",
  "body": "Release notes...",
  "assets": [
    {
      "name": "app-full-release.apk",
      "browser_download_url": "https://mirror.example.org/pulsemesh/app-full-release.apk",
      "size": 105000000
    },
    {
      "name": "app-full-release.apk.sha256",
      "browser_download_url": "https://mirror.example.org/pulsemesh/app-full-release.apk.sha256"
    }
  ]
}
```

## 4. Codeberg Mirror Setup

```bash
git remote add codeberg https://codeberg.org/<org>/PulseMesh.git
git push codeberg main --tags
```

## 5. Static PWA Hosting (Zero GitHub Pages Dependence)

Build the single-file Web/iPhone PWA:
```bash
npm --prefix web-pwa ci
npm --prefix web-pwa run build:sync
```
Serve `docs/web/` (`index.html`, `sw.js`, `manifest.webmanifest`, icons) from any static HTTPS host (Caddy, Nginx, Apache, IPFS gateway, or local LAN server). No backend or Cloudflare Pages is required.
