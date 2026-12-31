# Private messages over independent servers

> **Status**: new, off by default (`ServerSettings.ENABLED_BY_DEFAULT`), Android only. Tested against relays that run inside the tests. It has never been tried with a real relay.

Two people who scanned each other's code can write to each other over the internet without the PulseMesh server. Their phones leave sealed messages at several Nostr relays (NIP-01 over `wss`), run by strangers or by themselves. Both must turn it on and share at least one server. There is no "no server at all": two phones behind mobile networks cannot reach each other directly, and one of them is often off.

The code is in `service/servers/`. `viewmodel/IndependentServersOps.kt` connects it to the app.

## What goes this way

| Goes | Stays |
| :--- | :--- |
| Private messages closed by the ratchet (`PMDR3:`), their edits, reactions and unsends | Public chat, groups, SOS, positions, calls, chunks of files, presence |
| Receipts of private messages that carry a proof | Receipts without a proof |
| "I could not open this" (`KEY_RESYNC`) and the signed prekey a contact needs | Anything not closed by the ratchet, and `PMDR2:`, which waits until the contact's signed prekey is here |

`ServerLetter.fit` is the only place that decides this. Position, battery, addresses and user names are not even copied into the letter. A message over about 43 KB does not fit. It waits for another connection, and the chat says so.

## Mailboxes

For two contacts, `S` is the P-256 ECDH secret of their identity keys. For each direction and each day (UTC, days since 1970):

```
info = "<use>|" + hex(SHA-256(public key of the sender)) + "|" + day
tag  = HKDF-SHA256(S, salt "PULSEMESH_SERVERS_V1", "tag|...", 16 bytes), as hex
key  = HKDF-SHA256(S, salt "PULSEMESH_SERVERS_V1", "key|...", 32 bytes)
```

The letter (JSON) is padded to 1, 2, 4, 8, 16, 32 or 44 KiB and closed with AES-256-GCM under `key`, with a random nonce and the tag as associated data. So it cannot be moved to another day, or sent back to its writer.

The event has kind 4477 (not in the registry of Nostr kinds at the time of writing), the tag as `x`, an `expiration` of 9 days (NIP-40), a `created_at` up to 6 hours too early, and a new secp256k1 key that signs this one event. The signature code (`ThrowawaySchnorr`) is our own and not constant time. It is used for these keys only and protects no message and no identity.

A phone asks for the days from 8 days ago to tomorrow. That covers a week without a connection and clocks that are a day apart. A relay may refuse events of a phone whose clock is fast.

## Sending and receiving

- A message goes to every server on the list. One that is down gets it later, because it may be the only one both phones use. The built-in list has four, so that a message is kept in at least three places when one fails.
- "Waiting" is shown until the first OK, then "on its way". "Received" and "read" come only from the contact's own proven receipt. If a phone near this one may take the message, it is shown as "sent", as before.
- Without a receipt the message is sent again after a day, as long as it is in the app's own queue (72 hours). Receipts and changes wait up to 7 days.
- Event ID and signature are checked before the content is looked at. Then the envelope has to open, and what is in it has to be of a kind that may go this way. The sender is who the mailbox says, whatever the letter claims.
- A server that sends junk, floods or breaks the protocol is left alone for an hour. Limits: 6000 messages and 48 MB in 10 minutes, 10 pieces of junk. A text over 96 KB is skipped, one over 2 MB ends the connection.
- Only what a server alone can cause counts as junk: events nobody asked for, a wrong ID or signature, broken JSON. What a stranger can post under a tag (too new, too large, other tags, does not open) is ignored, but counts as traffic.
- With the battery profile "Expedition" the phone asks every 15 minutes and does not stay connected.
- The app has no rule for metered connections, so there is none here.

## What the operator of a server can see

- The **IP address** of both phones, and when each is connected. The app uses no proxy.
- **When** something is posted and read, and in which **size step**.
- Which mailboxes one phone asks for. They come in one request, so the operator can count **about how many contacts** it has, and can tell that they belong to one phone. The same tags are asked for on many days, so the days can be linked too.
- Which address posts into a mailbox and which one reads it. **So an operator can link two IP addresses that talk to each other**, without names. Operators who work together see the same tag at each of them.
- That it is this app, from the event kind and the pattern.

It cannot see names, IDs, keys, texts, or whether something is a message or a receipt, except by guessing from size and timing.

An operator can also lose, delay, repeat or hold back events and say OK to something it does not keep. `expiration` is a request: assume that **everything is kept forever**.

## Limits you should know

- **The envelope has no forward secrecy.** Its keys come from the two identity keys. Who gets one of those later, and kept the events, can open old envelopes and see IDs, display names, times, receipts and that a message was sent. The text inside stays closed by the ratchet.
- **A stranger can hide or delay messages at a server.** Whoever sees a tag, first of all the operator, but on many relays anyone who asks for all events of our kind, can post junk under it. The junk does not open, but it costs data and battery.
  - A small flood only delays: it is read through, 200 events or fewer at a time.
  - More than 6000 events or 48 MB in 10 minutes count as a flood by the server. The phone leaves it for an hour, then starts again with the newest events. A phone reads at most 41 pages, so where a relay gives less at once, fewer events are enough.
  - Real messages that are older than such a flood stay **hidden at that server** as long as the junk is there and in the days being read (up to about 9 days). This hits **all contacts** of the phone, not only the one whose tag was flooded, because they are asked for together.
  - Junk that fills one second does not hide what is older. Real messages from that same second can stay hidden.
  - The other servers are not affected. Someone who floods all shared servers can stop delivery. The sender then sees "on its way" and never "received". The app does not say that a flood is the reason.
- A contact that changed their ID (for example by signing up) can still write, but their receipts count only once this phone knows the new ID. Until then a message stays "on its way".
- It serves the 150 contacts talked to last. A contact is someone whose code was scanned or safety number checked, or to whom this phone wrote.
- It uses the phone's default network only.

## The list of servers

The user can add and remove servers, up to 8. The built-in list is **unverified**: nobody has tried these relays from this app, and we know nothing about how private or reliable they are.

| Server | Where the name comes from |
| :--- | :--- |
| `relay.primal.net`, `nostr.bitcoiner.social`, `nostr.data.haus` | built-in list of BitChat, `NostrRelayManager.swift` in github.com/permissionlesstech/bitchat |
| `relay.damus.io` | examples in the README of github.com/nbd-wtf/nostr-tools |

## "Do not use the PulseMesh server"

The address of the relay is then empty everywhere, open connections to it end, and `NetworkGuard` refuses its host name to all code of the app. What stops: user names, account backup, notifications of the web app, and everything to people far away that is not in the table above, also SOS, groups and calls. What is stored on the relay stays there. Calls on the local network may still ask public STUN servers for an address, one of which belongs to Cloudflare. Update checks and map tiles go to other servers and have their own rules.

## Tests

| What | Test |
| :--- | :--- |
| All 19 BIP-340 vectors, event IDs, envelopes | `ServersCryptoTest` |
| Relays that are down, silent, lose, repeat, shuffle, flood, send junk or never finish; a stranger who injects, replays, changes, posts what this app would not make or fills one second; a week off; restarts; wipe | `IndependentServersTest` |
| Two whole apps, three relays with one down, five days apart, a restart, an attacker; no traffic to the PulseMesh server | `ServersEndToEndTest` |
| The settings block | `IndependentServersBlockTest` |
