// Fails when the docs name a removed feature, use an em dash, or the version has no store changelog.
// CHANGELOG.md is not checked: it is history.
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const screens = "app/src/main/java/com/kostadinosk/pulsemesh/ui/screens";
const files = [
  "README.md",
  "SECURITY.md",
  "docs/THREAT_MODEL.md",
  "docs/RELAY_PROTOCOL.md",
  "docs/TRANSPORTS.md",
  "docs/privacy.html",
  "docs/index.html",
  "cloudflare-username-relay/README.md",
  "fastlane/metadata/android/en-US/full_description.txt",
  `${screens}/SettingsSectionSecurity.kt`,
  `${screens}/SettingsSectionPassphraseDialog.kt`,
  `${screens}/SettingsSectionHotspot.kt`,
  "web-pwa/src/i18n.js",
  "web-pwa/index.html"
];
const banned = [
  ["ntfy.sh", /ntfy\.sh/i],
  [".mobileconfig", /\.mobileconfig/i],
  ["UnifiedPush", /unifiedpush/i],
  ["em dash", /\u2014|&mdash;/]
];

const problems = [];
for (const file of files) {
  fs.readFileSync(path.join(root, file), "utf8").split("\n").forEach((line, i) => {
    for (const [name, pattern] of banned) {
      if (pattern.test(line)) problems.push(`${file}:${i + 1}: ${name}`);
    }
  });
}

const code = fs.readFileSync(path.join(root, "app/build.gradle.kts"), "utf8").match(/versionCode\s*=\s*(\d+)/)?.[1];
if (!code) {
  problems.push("app/build.gradle.kts: no versionCode");
} else if (!fs.existsSync(path.join(root, `fastlane/metadata/android/en-US/changelogs/${code}.txt`))) {
  problems.push(`fastlane/metadata/android/en-US/changelogs/${code}.txt: missing`);
}

if (problems.length) {
  console.error(problems.join("\n"));
  console.error(`Docs check failed: ${problems.length} problem(s).`);
  process.exit(1);
}
console.log("Docs check OK");
