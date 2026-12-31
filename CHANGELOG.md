# Changelog

All notable changes to PulseMesh are documented in this file.

## [2.5.0] - 2026-12-31

### Read this first
- **2.5.0 is a fresh install.** It is signed with a new key, so Android cannot install it over 2.4.9 or older. Uninstall the old app first. That deletes its chats, and a `.pmbackup` file made by 2.4.9 contains only your identity, emergency card and channel, not your chats, contacts or groups.

### Security
- **Calls with a contact are encrypted.** Until now the sound of a call between two phones was sent in the clear although the call page said "End-to-end encrypted". Now every call gets its own keys, each piece of sound is sealed with them, and only the two phones in the call can play it. Without keys there is no call: nothing is sent in the clear instead.
- **Only the contact can answer or end your call.** Accept, decline, busy, hang-up and the WebRTC set-up count only with the contact's signature and for this call. A sound packet no longer answers a call.
- **The app says who can listen.** Group calls and the walkie-talkie are not encrypted, and the screens now say that anyone nearby, or online with the channel's key, can listen.
- Sound of a call no longer goes to the relay inbox, which stores it, nor to guests of the hotspot page.

### Changed
- **Both phones need 2.5.0 for a private call.** A call from or to an older version is not connected, and the chat says why. Group calls and the walkie-talkie still work with older versions.
- A call that cannot carry sound ends after a few seconds with a message, instead of staying connected in silence.
- Guests of the hotspot page can use the walkie-talkie, but cannot make private calls.
- If the security key of a contact changed, check it in the chat before you call.
- The walkie-talkie cannot be used during a call.
- "Send my location" in a chat really sends it, only into that chat, and asks first. Before, "Share GPS Pin" sent nothing to that person and told everyone nearby that you are there, with your location if sharing was on.
- "iPhone / Web" on the chat list opens the two QR codes.
- The setup starts by asking for the language: English or Greek.
- "New ID" and "Rotate keys" ask before they change anything.
- A locked walkie-talkie microphone closes when you leave its page. Before, it kept sending with nothing on the screen saying so.
- Removed the unused Android push (UnifiedPush) receiver, which any app on the phone could call.
- **Web push now works** once the relay has its keys: a browser that enabled it is told that a message arrived. The push carries no message, name or key.
- **Web app:** voice notes, photos and files no longer look sent. It cannot send them, so it says they work only in the Android app, and earlier ones in your chats are marked as not sent.
- **Hotspot page:** private messages, edits, unsends and reactions from the page are no longer posted to the public channel. The phone refuses them and the page says they were not sent.
- **Web app on a plain http page:** it cannot encrypt, so it sends nothing to a private chat or to a channel with a team key. Public channel messages are marked "Not encrypted".
- **Web app:** an SOS, check-in or channel message that did not leave says "not sent".
- **Web app:** calls with 2.5.0 phones are encrypted and work over the relay again (call signals were never sent there). The web app never rings for a stranger it has not heard before.
- **Web app:** the walkie-talkie button works. It is open to everyone on the channel, and the page says so.
- **Web app:** an SOS and its cancellation from a phone now arrive over the internet relay.
- **Web app:** you can cancel your SOS, and it follows when someone cancels theirs. An SOS no longer covers the buttons of a call, and a copy of one does not alert twice. An unsigned SOS cannot replace a signed one, only the sender can cancel their SOS, and a cancelled one does not return.
- **Web app:** the walkie-talkie goes quiet when a private call starts, plays a voice once when it arrives both ways, and a clip being sent can be stopped.

### Also in this release
- **New look** for the whole app in five styles, a new app icon, plainer words, and a new website. The "Voice" tab is now "Calls".
- **Greek** on the main screens, settings and the web app.
- **Files and photos** in private and group chats are encrypted. They go only between phones that reach each other directly (Bluetooth up to 2 MB, Wi-Fi up to 32 MB), not over the internet. They are refused in the #TacNet-Encrypted channel.
- **Contacts:** a changed key is shown, sending to a verified contact pauses until you check it, and safety numbers now match on both phones.
- **Groups:** changes are checked against members' keys. An invitation from an older version waits for you to accept it.
- **Messages:** edits, unsends and read receipts are proven. Older versions ignore edits and unsends from 2.5.0, and their messages do not show as read. Older messages can be loaded in a long chat.
- **SOS:** the signed position is used, clearing needs the sender, and the web app and hotspot page show and clear alerts.
- **Location** stays out of the public relay room, except in what you send on purpose.
- **Restoring a backup asks first** when the file is of another account, or has other keys, than the phone in use. It never changes location sharing, and never replaces the team passphrase of the phone.
- **Independent servers (experimental, off by default):** private messages between two people who scanned each other's code can travel over servers that PulseMesh does not run. Those servers cannot read them, but see your IP address and when you send.
- **Backup files hold everything:** chats, contacts, groups and photos, not only your identity. The file is read back before the app says it is saved.
- **Forgot passphrase:** set a new one with your Recovery Key when you log in, or in Settings, Profile on a phone that is still logged in. There it asks for the phone's own lock and gives you a new Recovery Key. "Change passphrase" is in the same place.
- **iPhones join the hotspot by camera:** the hotspot switch now also starts the Wi-Fi, and shows one code to join it and one to open the page. Before, it only opened the page, which an iPhone could not reach.
- **Accounts:** a Recovery Key signs in a new device, and a phone with a replaced key no longer overwrites the account backup.
- **Duress PIN:** it wipes from the lock screen when App Lock has a PIN. A duress PIN set in an older version may be turned off and must then be set again.
- **Removed:** decoy mode.
- **Relay:** stricter checks on account changes, limits per network, no stored IP addresses.
- **The map is never an unexplained grid.** Lite has no street map, so it now opens on satellite. Satellite stays visible when you zoom in or tap "Center on me"; before, it ended at zoom 14 and left a grid. When a map cannot show, a note says why and offers satellite.
- **Call sound button:** one tap switches between earpiece and speaker. With headphones or a Bluetooth device connected it opens a short list of what can play now; devices that are only paired are no longer listed.

## [2.4.9] - 2026-12-15

### Added
- **Getting-started card.** New people see a three-step card at the top of the chat list: you have a name, add one person, say hello. "Got it" closes it for good.
- **Safety number QR codes scan.** The Safety Number sheet and the web app make `pulsemesh://verify?from=..&peer=..&sn=..` codes, and the scanner now reads them (it said "not PulseMesh format" before). A match marks the contact verified.
- **Show or hide the map trail.** Settings > Safety & SOS > Map trail has "Show my trail on the map" and "Record my trail".
- **External maps by web address.** In the map sheet (expanded) you can add XYZ tiles, TMS tiles, a WMS server, or a vector style.json (Full build). You accept the server's terms; clear it with Remove.
- **Web app calls use a relay server (TURN).** Android now asks the relay for TURN credentials when it answers a web call, and the relay has a Cloudflare TURN key.

### Security
- **Call signals no longer sit in the shared channel room in the clear.** Ring, accept, hang-up and WebRTC offer, answer and ICE packets used to go into the room every PulseMesh user can read with the app-wide key, including phone addresses inside the WebRTC data. They now enter that room only sealed to one phone's public key (`SEALED_SIGNAL`), on Android and in the web app. With no key for the contact, or for a group call, they are not sent through the room at all, and plain call signals arriving from the room are ignored. Calls to a contact with an @username still use the encrypted inbox as before.
- Known limit: anyone holding a contact's public key can still seal a forged signal to them. Android signs critical packet headers; the web app does not yet.
- Older app versions (before this change) send call signals to the room unsealed, and this version ignores those. Update both phones.

- **Call signals are signed.** Ring, ringing, accept, decline, busy, hang-up and WebRTC signals carry a signature from the caller's identity key, on Android and in the web app (the two verify each other, proven with fixtures in both directions). A phone or web app now drops an unsigned or forged call signal. A browser on a phone's own hotspot portal is exempt, because the portal session already authenticates it.
- Known limit: a recorded, signed signal could be replayed within the same packet ID window; there is no freshness check yet.

### Added (store and forward)
- **Message states now show where a message is.** WAITING (no route yet, kept on your phone), SENT, ON ITS WAY (the relay or a courier phone holds it for the recipient), RECEIVED, READ. Android marks ON ITS WAY when the relay accepts the message into the recipient's inbox or a courier phone takes custody.
- **The web app keeps your chats and sends again.** Chats survive a reload, and direct messages not yet confirmed are sent again when the relay connects, when the recipient shows up, and every minute while the page is open, for up to 72 hours and 8 tries. The packet is already encrypted and receivers ignore a packet ID they have seen, so repeats are harmless.
- Android already held undelivered messages in its 72-hour courier outbox; that is unchanged.

### Changed
- A chat with someone who is not connected is now titled with their name, not your own "(Self)" name.
- "Unverified" is now "Unknown", and verified contacts show no badge.
- The ATAK / WinTAK CoT switch is only in Settings > Radios > Advanced, no longer on the map.
- Wi-Fi Direct shows as on only while hosting, linked or starting; searching for peers now looks off.
- One person, one chat: the same @username or key under two node IDs is merged into one conversation with all history.

## [2.4.6] - 2026-12-13

### Changed
- **Hotspots only open when you ask.** A call no longer starts Wi-Fi Aware or asks a nearby phone to open or join a hotspot, and discovering a phone over Bluetooth no longer opens a Wi-Fi Direct group. The hotspot starts only from the hotspot button.
- **The web app and Android phones can call each other.** The web app now uses the same call steps as Android (ring, accept, then a WebRTC offer that the Android phone answers), so a web app and an Android Full phone can talk. The web app shows Accept and Decline buttons for an incoming call, and sends hang-up three times. The Android phone also accepts the offer while it is still ringing out.
- The web app no longer shows the "Upgrade Account Passphrase" popup either.

### Known gaps
- Calls with the web app need the **Full** build on the Android phone. The Lite build has no WebRTC audio.
- If the web app has no inbox key for a phone yet, call signals go through the shared channel room, which uses the public app-wide key.
- Android answers web calls with the STUN server only, so a call can fail on strict networks that need a relay server.

## [2.4.5] - 2026-12-13

### Fixed
- **Hang-up now ends the call on the other phone.** The hang-up signal is sent six times instead of three, the receiver also accepts it when the peer shows up under a second Bluetooth ID, ends the call even if only the call service still thought it was running, and throws away any audio still queued so nothing is heard after the call ends.
- **Bluetooth call audio is smoother.** The playback side waits briefly at the start of speech so uneven Bluetooth delivery does not stutter, and the Bluetooth voice queue holds 3 frames instead of 1.
- **Offline phones can see web users through a phone with internet.** The gateway that passes presence between Bluetooth/Wi-Fi and the internet no longer needs a switch turned on; it works whenever the phone has internet.
- **Web app (PWA) chat with Android.** The PWA now opens its @username inbox, reads messages Android sealed to it, and sends direct messages the same way Android does. Both directions are covered by a test with real sealed messages.

### Changed
- **No username is held on the phone while offline.** Registering a username with no connection now says "Offline. Try again later." and saves nothing.
- **The "Upgrade Account Passphrase" popup is gone.** Existing accounts keep unlocking with their current passphrase.
- **iPhone web app joins the Hybrid channel room.** The PWA now uses the same app-wide channel key and the same shared relay room as the Android app, sends a presence heartbeat every 18 seconds while open, and shows phones it hears. It needs a registered @username, and the status pill shows `CHANNEL: NEEDS @USERNAME` when there is none. The app-wide key is public, so it does not keep that channel private.

### Known gaps
- Calls between the web app and Android phones do not work yet: the web app uses WebRTC audio and Android uses its own audio frames.

## [2.4.3] - 2026-12-09

### Added
- **Hybrid tells you why it cannot find peers.** The top bar says "Hybrid: set @username" when no username is registered on the phone, and the Connection Doctor report has a new `Channel room:` line (connected or not, room, frames sent, received and unreadable) plus events for room connected, room disconnected, needs a username, and frames that could not be decrypted.
- **Relay health check** now reports `schemaOk`, so a relay database that is older than the relay code shows up on a health check instead of as a failed registration. A manual script, `relay-contract-tests/manual/room-live.mjs`, checks that two accounts in one room receive each other's messages.

## [2.4.2] - 2026-12-07

### Fixed
- **Phones on Hybrid could not see each other.** The app announced itself on an HTTP channel inbox that the relay does not have, so those announcements never arrived. This was the real cause; the 2.4.1 key change alone could not fix it. Phones now also join a shared live room on the relay for their channel. Each phone needs a registered @username.
- **Usernames could not be registered** (fixed on the relay itself, no update needed): the relay database was missing a column and three tables.

## [2.4.1] - 2026-12-06

### Fixed
- **Phones on Hybrid could not see each other.** 2.3.9 gave every phone its own random relay channel key, and phones only meet on the relay channel when they share a key, so each phone sat on a channel of its own. All phones now use one app-wide channel key. Phones that got their own random key in 2.3.9 or 2.4.0 move to it once. A team passphrase you typed, or a team key scanned from a QR code later, still wins.

### Security note
- The app-wide key ships in the open-source app, so it is public. It lets phones find each other, but it does not keep the shared channel private: anyone running PulseMesh, and the relay, can read what is broadcast on it (presence and shared location). Direct chats, groups and calls use their own end-to-end keys and are not affected. Set your location sharing to Off or Coarse in Settings if that matters to you.

## [2.4.0] - 2026-12-06

### Fixed
- **Calls where the caller never saw the accept.** Your phone's node ID has to be the hash of its key, and other phones drop Wi-Fi packets from a phone where the two do not match. Rotate Keys kept the old ID with a new key, and Regenerate Node ID picked a random ID, so after either one the accept and every other Wi-Fi packet from that phone was thrown away. The ID now always follows the key. Regenerate Node ID now makes a new key, and a phone whose ID already drifted is repaired on start (it gets a new ID once).

## [2.3.9] - 2026-12-06

### Fixed
- **"Relay channel key missing" in Connection Doctor.** The app now makes a random 256-bit channel key by itself on first run, so there is nothing to set up. Scanning a team channel QR still replaces it.

### Changed
- **Groundwork for the iPhone app (2.4.0).** The Hybrid off-grid switch rules, the relay reconnect timing and the relay duplicate tracker now live in the shared module, with tests, so Android and the future iPhone app behave the same.

## [2.3.8] - 2026-12-05

### Changed
- **Hybrid switches to off-grid by itself.** With Hybrid on and no working internet for 6 seconds, the app stops the relay and runs on the local radios, and it resumes Hybrid as soon as internet returns. Your Hybrid setting is not changed, and Settings says when it is running off-grid.
- **Removed the Team Channel and Encryption Key card from Settings.** Direct and username chats do not use it.

## [2.3.7] - 2026-12-05

### Fixed
- **Hybrid kept dropping when idle.** The internet link had a 45 second read timeout and never sent keepalives, so a quiet connection was closed and reopened over and over, and anything sent in the gap was lost. The app now sends a keepalive after 20 seconds of silence.
- **iPhone web app after sleep.** iOS freezes the connection while the app is in the background or the phone is locked. The web app now checks the connection when you reopen it, when the page is restored, or when the network comes back, and reconnects if the relay does not answer.

## [2.3.6] - 2026-12-05

### Fixed
- **Bluetooth calls that never connected (a regression from 2.3.2).** When the first accept signal is lost, a voice frame from the person you called is meant to connect the call. 2.3.2 made that check compare the frame's address with our id exactly, which can fail over Bluetooth where a phone has more than one id, so the caller kept ringing and later saw "hung up". Any direct voice frame from the person you dialled now connects the call again.
- **Garbled or doubled call audio.** 2.3.2 mixed audio per sender id, so one person arriving by two routes under two ids was treated as two people talking at once. Mixing is now used only in group calls.
- **The map no longer slides under your location point.** On Standard and Topo the point is drawn by the map itself, in the same render pass as the basemap, instead of a separate layer on top.

## [2.3.5] - 2026-12-05

### Fixed
- **Map still slid a little under the location point on Standard and Topo.** The map now measures its scale from its own visible area, and draws in step with the point instead of a frame behind.
- **"Recipient hung up" right after the other phone accepts.** A hang-up or decline left over from an earlier call attempt (delivered late by the relay, or repeated) could end the call that was ringing now. Hang-up, decline and busy signals sent before the current call began are now ignored.
- **Ring reaches the other phone sooner.** If the first ring is lost, the app retries after 0.6 s instead of 2 s.

### Added
- Connection Doctor now logs received hang-ups (who, how, how far into the call) and how long the other phone took to start ringing, so a slow ring shows where the time went.

## [2.3.4] - 2026-12-05

### Fixed
- **Location point no longer drifts when you move the Standard and Topo maps.** The street-map background scaled with the screen density while the point and pins did not, so on most phones the map slid under them as you panned or zoomed. The map now measures its own scale and stays aligned, and moves in the same frame as the point.
- The first setup screen showed an old version number; it now shows the real one.

## [2.3.3] - 2026-12-05

### Added
- **Call tracing in Connection Doctor:** a received ring or accept, and every reason a ring is ignored (call just ended, already busy, addressed to another phone), are now logged, so a "never rings" report shows the cause.

### Fixed
- **Calls from a phone with a wrong clock.** The 2.3.2 filter that drops late call and voice packets compared the sender's clock with ours, so a phone whose clock was off by more than 45 s (calls) or 15 s (voice) could never ring or be heard. The app now learns each peer's clock offset from its heartbeats and allows for it, while still dropping genuinely late packets.

## [2.3.2] - 2026-12-04

### Fixed
- **A walkie-talkie press can no longer answer a call.** While you were ringing someone, any incoming voice frame (including a walkie-talkie broadcast from anyone nearby) switched the call to "in call". Now only a fresh voice frame addressed to you alone, from the person you called, can do that (a fallback for a lost accept signal).
- **Late call signals and voice are dropped.** A ring, accept, end or voice frame that arrives more than 45 s (signals) or 15 s (voice) after it was sent, for example after waiting in a queue, is ignored instead of ringing or answering a call minutes later. Chat is never affected.
- **Group-call sound:** when two or more people talked at once, their audio went into one queue and played back to back, with chunks skipped when it backed up. Simultaneous speakers are now mixed together with a soft limiter; a single speaker plays exactly as before.

### Added
- **New app icon**: the project's octagon bezel, mesh lattice, pulse waveform and nodes on a vivid violet, blue and aqua base, for the launcher, the web app, the website and the store listing.
- **Bluetooth-off banner** on every tab with a one-tap "Turn on" button. Nearby discovery, calls, off-grid mode and the Wi-Fi Direct invite all depend on Bluetooth.
- **Change password** in Settings > Account: asks for the current password, then re-wraps your account vault with the new one and updates the relay. The recovery key stays the same.
- **Username picker** in setup: live "available / taken" check and up to three free alternatives when a name is taken.
- **Privacy policy** page on the website (`privacy.html`), linked from the footer and README.
- Unverified chats: the Wi-Fi button now asks for confirmation with a warning before connecting.
- Fresh installs share an approximate location (rounded to about 1 km) by default; existing installs keep their choice.
- **Share your internet (guide):** Settings > Radios has a step-by-step guide with a live "this phone has internet" check and shortcuts to the hotspot and Wi-Fi settings. Android does not let apps switch the hotspot on themselves.

### Changed
- **Smarter relaying:** when your phone repeats someone else's chat or group message, it now waits according to signal strength: weak-signal phones (the farthest ones) repeat first, strong-signal phones wait up to about 0.35 s and skip the repeat if they hear another phone already did it. SOS, calls, voice, keys and directed messages keep the short delay and are never skipped.
- **iOS groundwork:** the packet duplicate filter, the connection checklist and the safety-number code now live in the shared module, with tests that run on every build. The iOS-specific parts are written but not yet built in CI.
- **Simpler setup:** the "pick a setup" screen is gone. Setup opens straight on step 1 (name, optional @username), then permissions, then done. The full field-ready setup (offline map, emergency card) is a link under step 1.
- **Maps work again without any setup.** Satellite (Lite and Full) uses EOX Sentinel-2 cloudless; Street and Topo in Full use OpenFreeMap vector tiles, with Topo adding hillshade from open terrain data. No account or API key, and the attribution is shown on the map. In Lite, Street and Topo still need an offline pack or a custom tile source (no vector renderer). There is no custom tile-server setting any more (the web app field was removed). See `docs/THIRD_PARTY.md`.
- **Hop counts** shown for peers now go up to 15 instead of stopping at 7, matching the new relay reach.
- **Relay reach:** new packets start with 10 hops (was 7). The binary frame stores hops in 4 bits, so 15 is the hard maximum; lower the default if the network grows.
- Developer notes moved from `docs/` to `docs/dev/`; the README no longer carries distribution instructions.

### Known problems
- Reported on Full: off-grid discovery, calls that do not ring and the automatic Wi-Fi Direct invite. These need retesting with Bluetooth switched on (it was off during the earlier reports); the new Bluetooth banner now warns about it. Send the Connection Doctor log if they still fail.
- The iOS parts of the shared module (SHA-512, lock, clock) are written but not yet built in CI.

## [2.3.1] - 2026-12-04

### Added
- **Pause and resume app updates.** The update banner has Pause while downloading and Resume afterwards. A download continues from where it stopped (HTTP Range), also after a lost connection or a restart, instead of starting again.
- The downloaded update is kept in the app's storage (not the cache, which Android may empty) and is removed only after it is installed or fails its checksum or signature check. The file name includes the version, so an old download is never reused for a newer release.
- iPhone groundwork: `:shared` can build an iOS framework with `-Ppulsemesh.ios=true` (off by default). See `docs/IOS_APP.md`.

### Changed
- The Wi-Fi (hotspot) button in a private chat now shows only when that person is close (heard over Bluetooth recently) and you are not already on Wi-Fi together. Contacts reached only through the internet no longer show it. Tapping it now shows a message saying that it asked the other phone.
- `MeshViewModel`: the update flow moved to `VmUpdateOps.kt`; the Wi-Fi button rule moved to `:shared` with tests.

### Known problems (not fixed here)
- Reported on Full: off-grid discovery, calls that do not ring, and Wi-Fi Direct not sending its invite automatically. They also failed in 2.2.8, and no code path changed in 2.3.x explains them. They need a Connection Doctor log from both phones.

## [2.3.0] - 2026-12-04

### Removed
- **Self-hosted relays.** The app now uses one relay, the PulseMesh Cloudflare relay. The custom relay URL field, the relay import link and the relay list are gone; the Go relay server and its self-host guide were removed (the code is kept on the `archive/go-relay` branch). Anyone who had saved a custom relay is moved to the PulseMesh relay once and told so. A username claimed on a custom relay is not on the PulseMesh relay, so it may need to be claimed again.

### Added
- A shared Kotlin Multiplatform module (`:shared`) for platform-neutral logic: call quality, Reed-Solomon error correction and the battery rules moved into it, followed by the packet model, node id rules, the multi-hop relay filter and the chat-list preview text (all with unit tests that run without Android). See `docs/SHARED_MODULE.md`. No change for users.

### Changed
- Settings > Internet relay is now an on/off switch for the PulseMesh relay.
- Docs and the website no longer mention ntfy.sh, which the app stopped using in 2.1.8.

## [2.2.8] - 2026-12-04

### Changed
- Chat list: reads only the newest message per thread instead of copying whole threads, looks peers up through a map, and parses saved username claims once instead of once per person.
- Expired-message cleanup runs at most once per second; it ran on every thread read.
- Message loading dedupes with a set instead of scanning each list.

### Fixed
- Scanning a QR code with the camera (Full): frames are decoded with the camera's row stride, which previously sheared the picture on many phones. The camera now analyses at 1280x720 (was 640x480), reads QR codes only with extra effort, retries inverted codes, shows a hint when it sees a code that isn't a PulseMesh one, and releases the camera when the sheet closes. Picking a QR image from the gallery gets the same decoder settings.
- Web app: the message you typed comes back into the box when sending fails (missing key, failed session, no channel passphrase).

### Added
- Database v2 with indexes on `messages.timestamp` and `messages.expiresAtMs`, applied by a non-destructive migration.
- Relay server: indexes on `auth_challenges` (expires_at, username) and `push_subscriptions` (username).

## [2.2.7] - 2026-12-03

### Fixed
- **Maps no longer hit the public OpenStreetMap, OpenTopoMap or Esri servers.** Their policies forbid app use and they answered 403 blocked. The web app has a new Settings > Map tiles field for your own tile server, and the Android Full map uses a configured tile source or an offline map. Without one the map still shows positions, waypoints and the ruler.

### Added
- **New look for the web and iPhone app (Calm Glass)**: floating glass tab bar, messenger-style bubbles, a rounded message bar, quieter buttons and clearer focus outlines. Same features, same layout logic; checked on a phone-width screen with every theme preset, dark and light, and Greek.
- **Verified / Unverified in the chat list**: each person-to-person chat now says VERIFIED or UNVERIFIED, in Simple mode too.
- **SOS countdown**: after you hold and confirm, SOS waits 5 seconds on a big countdown with a Cancel button, so a pocket press cannot send a real alert.

## [2.2.6] - 2026-12-03

### Changed
- **Hybrid mode is on by default for new installs**: a fresh install starts in Hybrid Internet Mode with the PulseMesh community blind relay already set up, so people farther away can be reached when there is internet. A first-run notice explains it and offers **Off-grid only** in one tap, and the same switch stays in Settings, Radios. The relay only sees encrypted data. Existing installs are not changed: anyone who already chose off-grid, or has their own relay, keeps it.

### Added
- **Silent-call notice**: if no sound arrives from the other phone for 8 seconds, the call screen says so and points to voice notes. The call is never ended automatically.
- **Live call quality**: the call screen shows CALL: GOOD, WEAK or POOR, updated every 5 seconds from how many voice frames the link could not send.

## [2.2.5] - 2026-12-03

### Fixed
- **Phantom people in Nearby and Chats**: any device on the same Wi-Fi network could appear as a nearby person and post messages by claiming a name and ID. A Wi-Fi sender now has to prove who it is: a public key that hashes to its node ID plus a valid signature. Unverified senders create no peer, get no reply, cannot feed audio into a call and cannot trigger SOS or call alerts. Wi-Fi Direct name announcements and mDNS announcements can no longer create new peers either. They only refresh peers that are already known.
- **Unit tests could reach real networks**: test runs could broadcast fake peers and test messages onto a real Wi-Fi network. Every real socket and HTTP call is now blocked while tests run, and a test scans the source so a new unguarded call fails the build.

### Changed
- **Both phones must update**: a phone on 2.2.4 or older does not send the identity proof, so it no longer appears over Wi-Fi alone on 2.2.5 phones. Bluetooth discovery is unchanged.
- **Radios settings**: Wi-Fi Direct and Background Mesh Relay stay visible. Internet relay, long range Bluetooth, auto-join Wi-Fi, 2.1.x compatibility, Wi-Fi Aware, the hotspot portal, ATAK and LoRa now sit under a collapsed "Advanced radios" section. No setting was removed.

### Added
- **Call link in the Connection Doctor**: it now shows whether calls use Wi-Fi Aware, Wi-Fi Direct or hotspot, or Bluetooth only.

## [2.2.4] - 2026-12-03

### Fixed
- **Bluetooth pairing prompts**: BLE connections no longer ask Android to pair. GATT permissions are plain, L2CAP sockets are the no-pairing kind, and `createBond()` is never called. Messages stay protected by the app's own signing and end-to-end encryption.
- **Headset picker**: no longer starts a classic Bluetooth scan. It lists only Bluetooth audio outputs Android already reports as connected.
- **Auto low power**: the "below 20%" setting now works. At 20% or less, when not charging, the app switches to the Expedition power profile and shows a notice. It restores your profile at 30% or when charging. The change is not saved, so it never sticks.

### Added
- **Connection check**: the Connection Doctor now starts with plain steps (OK, CHECK, FIX) and a hint for each, such as "Turn Bluetooth on" or "Using the slower link, so voice calls may be choppy".
- **Call diagnostics**: `VOICE_STATS` lines (queued, L2CAP, GATT and dropped voice frames every 5 s) and a log line for every L2CAP step, so call problems show their cause.
- **Call wake lock**: a partial wake lock is held only while a call rings or is active, so the CPU does not stall voice frames with the screen off.

## [2.2.3] - 2026-12-03

### Fixed
- **BLE peer discovery**: A failed or dropped GATT connect now frees its handshake slot. Before, three failures (Android status 133 is common) filled the concurrency cap and every new peer was refused until the app restarted. Leaked slots are also reclaimed after 90 seconds.
- **BLE reconnects and battery**: Reconnect after a drop now backs off per peer (2 s up to 60 s) and gives up after 8 consecutive failures, instead of retrying every 2 s forever. The per-peer handshake backoff cap is now 1 minute (was 5).
- **Themes**: Settings sections, the tactical map, the telemetry card and the map area selector now use the selected theme's colors instead of fixed dark colors, and map controls stay readable in the light and Aero themes.

### Changed
- **UI spacing and text**: Padding and gaps snapped to the 4 pt grid, and labels smaller than 10 sp raised to 10 sp.
- **Code structure**: `MeshViewModel`, `SettingsScreen` and `MeshChatScreen` were split into smaller files with no behavior change. Unused imports were removed.

## [2.2.2] - 2026-12-02

### Added
- **Connection Doctor (Advanced Diagnostics)**: Added a privacy-safe diagnostics ledger and card in Settings > Radio Lab reporting BLE advertising/scanning state, last `onStartFailure` code, active `ScanFilter`s, 60-second scan counters (`total`, `v2Uuid`, `legacy`, `unresolvedV2`), GATT/L2CAP link counts, Wi-Fi Aware/Direct state and failure reasons, relay status, and safe log copy/export (no keys, no message bodies, truncated IDs).
- **2.1.x BLE Compatibility Mode & Privacy Notice**: Added time-multiplexed V2 (21 B / 27 B) + legacy `0xCAFE` (19 B / 16 B) advertising (default ON in `2.2.2`, planned default OFF in `2.3.0`) with a one-time privacy notice and toggle in Settings > Radios. Legacy `0xCAFE`/`0xCAFF` receive is enabled by default with `Legacy peer (unauthenticated)` labeling and strict blocks on unsigned SOS alarms and cleartext Wi-Fi auto-join.
- **Manual Wi-Fi Connect & Verified Auto-Join**: Added a 1-tap `Connect via Wi-Fi` button on 1-to-1 DM headers, background-compatible Wi-Fi Direct invite notifications (Android 10-15), Android `WifiP2pManager.connect` system fallback for legacy/unencrypted peers, and an opt-in `"Auto-join Wi-Fi (Verified contacts only)"` setting (default OFF).
- **v2.2.2 Regression Test Suite (`V222HotfixRegressionTest`)**: Added `FakeBleRadio` scan-filter tests, `BleHandshakeGuard` rate/blacklist tests, 2-node E2E discovery/DM/call/SOS/Wi-Fi simulation, 2.1.x upgrade migration tests, and Connection Doctor redaction tests.

### Fixed
- **BLE V2 Peer Discovery & GATT Links**: Added `OffGridBleMeshEngine.buildScanFilters(legacyEnabled)` so `MESH_SERVICE_PARCEL_UUID_V2` is always present in both extended and standard scan paths, added a 15-second screen-on unfiltered software fallback, routed unresolved V2 beacons into rate-limited authenticated handshakes (`BleHandshakeGuard`), and fixed all three GATT service/characteristic lookups to prefer `MESH_SERVICE_UUID_V2` / `MESH_CHAR_UUID_V2` with legacy fallback.
- **Wi-Fi Direct / Hotspot Credential Exchange**: Restored encrypted per-session `HOTSPOT_CRED_V2` sharing (30-minute expiration) to newly handshaken peers over Double Ratchet DMs, displaying peer callsign and trust state (`Verified contact` vs `Unverified contact`) in the Join / Not now dialog.
- **Wire Packet Signatures, Messaging & Calls**: Preserved `headerSig` (`sig`), `srcEphemeralId` (`ep`), and original `timestamp` (`ts`) across BLE GATT, `CompactMeshProtocol`, and relay JSON serialization; signed outgoing `CALL_RING` / `CALL_*` bursts; accepted signed critical packets from newly handshaken peers while strictly blocking unsigned `SOS` alarms; surfaced explicit DM/call queue and offline reasons (`Waiting for key exchange`, `Peer offline (queued)`, `No route (queued)`).
- **Hybrid Mode & 2.1.x Relay Migration**: Migrated upgrading 2.1.x users with a claimed `@username` or active Hybrid mode to the explicit Cloudflare blind relay with a one-time notice; kept fresh installs at zero silent default relay while clearly displaying `Internet relay: not configured` and a 1-step setup card instead of misleading `Hybrid` / `Set Channel Key` messages.

## [2.2.1] - 2026-12-01

### Fixed
- Removed foreground `RenderEffect` blur from `Modifier.glass` so cards and UI text remain crisp across Liquid Glass and Frutiger Aero themes.

## [2.2.0] - 2026-12-01

### Added
- Completed UI reform (`docs/UI_REFORM.md`), press-and-hold SOS control, plain-language top status bar, collapsible map self-chip with night tiles, unified onboarding, and Liquid Glass / Frutiger Aero themes with reduce-motion and accessibility contrast improvements.

## [2.1.8] - 2026-11-30

### Added
- Transport hardening release: authenticated local web portal tokens + short-lived Keystore TLS leaf certs, rotating 8-byte HMAC BLE V2 beacons, secure L2CAP/GATT links, signed mesh headers (`PM_HDR_V2`) with flood control, zero silent default relay, and hardened LoRa/acoustic codecs.
