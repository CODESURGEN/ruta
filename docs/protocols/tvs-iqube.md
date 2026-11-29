# TVS iQube BLE link: Ruta interoperability spec (experimental)

Status: **draft, nothing confirmed on our own hardware yet.** This is the only document the iQube
implementer reads (clean-room rule, see "Process" below). It lists facts as tables; it is not a
how-to and contains no code from anyone.

> TVS iQube protocol facts (GATT layout, frame format) were first published by Muthu Kumar in iqube-ble-app (https://github.com/Mkumar0802/iqube-ble-app). Ruta's implementation is independent and contains no code, text, tables or assets from that project.

> Not affiliated with, endorsed by or supported by TVS Motor Company Ltd. "TVS", "iQube", "TVS Connect" and "SmartXonnect" are trademarks of their respective owners, used only to describe compatibility.

## 0. How to read this

**Row IDs** (D1, G2, F4, ...) are stable. Tests and fixtures cite them (`// spec F4`).

**Provenance** (where the fact comes from):

| Tag | Meaning |
|---|---|
| `upstream-public-notes` | Stated in a public third-party write-up, observed there on one scooter with one cluster software version. Restated here in our own words |
| `upstream-source (vendor-app-derived)` | Not in the public write-up. Taken from the upstream project's source code (e.g. the H1 hello header bytes) or from its DataId constant list, which upstream says came from the vendor app (TVS Connect); upstream also credits the C8 layout to the vendor's code. Treat every such row as vendor-app data |
| `own-capture` | Seen in a Bluetooth HCI snoop log or a Ruta frame log taken on a tester's own scooter |
| `own-cluster-test` | Sent by Ruta and checked by a tester on a real iQube cluster |

**Confidence**:

| Tag | Meaning |
|---|---|
| `verified` | Confirmed by `own-capture` or `own-cluster-test`. **No row has this yet** |
| `single-source` | One public source reports it as observed; we have not confirmed it |
| `guess` | The source marks it unverified, conflicting or inferred, or it is our own inference |

Upgrade rule: when a tester capture confirms a row, change its provenance to `own-capture` (or
`own-cluster-test`) and its confidence to `verified`, and note the capture date in section 13.
Leaving Experimental needs these rows `verified`: G1-G3, F1-F6, H1-H4, T1-T5.

**Vendor-app-derived rule.** A row tagged `upstream-source (vendor-app-derived)` that describes a
frame Ruta would *send* (H1/W1 hello; C6-C8, C11, C12 and W6-W8) must be upgraded to
`own-capture` or `own-cluster-test` before any phase ships code that sends that frame kind
(H1/W1 in P1; the C and W rows in P2), so the owner's "no vendor-app data" rule can be applied
row by row. Until then the codec may hold such an encoder only behind a test, never wired to the
radio. Never-send rows (N1-N11) only *deny*; their DataIds may stay in the deny list on this
provenance, but their names and purposes are not facts we rely on.

**Notation.** Offsets are 0-based. `frame[n]` = byte n of the whole 20-byte frame.
`p[n]` = payload byte n = `frame[n + 2]`. Hex without `0x` inside byte strings. BE = big-endian.

**Words.** The phone-to-scooter masking in F5 is **obfuscation, not encryption**: one fixed byte,
no key exchange, no per-device or per-session value. Do not call it a key, cipher or encryption
in code, comments or docs.

## 1. Rules for the implementation (Ruta policy, not protocol facts)

- No pairing secrets, no vendor-app data, no TVS backend, no account. UUIDs are the ones in
  section 3, found by GATT discovery on a scooter; never fetched.
- No new permissions and no network use. `Iqube*.kt` must not use `HttpURLConnection`, `URL(`,
  `Socket` or any other network API (a source lint enforces it).
- No reflection.
- Write only the frame kinds in the allowlist (section 10). Everything else throws before it
  reaches the radio.
- Never touch Hero service two (`0x0201`-`0x0203`). The iQube code must not mention any Hero UUID.
- Message card carries the **sender only**, never message text (Ruta privacy rule).
- No weather (needs network). No vehicle or accessory control, ever.
- Example values in tests come from section 12 or are computed from these rules. Never paste
  third-party test vectors or captures.

## 2. Discovery and advertising

| ID | Fact | Value | Provenance | Confidence |
|---|---|---|---|---|
| D1 | Advertised local name | `TVSiQUBE` followed by a per-vehicle alphanumeric suffix. Treat the suffix as personal data: log brand + last 2 chars only. Tests use synthetic names such as `TVSiQUBETEST00` | upstream-public-notes | single-source |
| D2 | Name match for candidate rows | Case-insensitive name contains `TVS` or `IQUBE`. This also matches other TVS models (petrol bikes with a connected cluster), whose GATT layout differs. A name-only match is shown as "TVS (unverified)"; the "iQube" chip needs D3 or a passing G-check after connect | upstream-public-notes | single-source |
| D3 | Service UUID present in advertisement | Unknown (U5). If present, match on G1 | upstream-public-notes | guess |
| D4 | Scan filter needed | None observed; an unfiltered scan found the scooter by name. Our `neverForLocation` scan flag may hide some adverts (U5) | upstream-public-notes | single-source |
| D5 | Address type / MAC stability | Unknown (U12). With no bond, a resolvable random address would change over time | upstream-public-notes | guess |
| D6 | Other TVS models | Use different, per-model GATT UUIDs that the vendor app gets from its backend. Out of scope; only G1-G3 are supported | upstream-public-notes | single-source |

## 3. GATT layout

| ID | Role | UUID | Properties | Provenance | Confidence |
|---|---|---|---|---|---|
| G1 | Primary service | `5456534d-5647-5341-5342-454e544f5251` (its 16 bytes are printable ASCII) | - | upstream-public-notes | single-source |
| G2 | Scooter -> phone frames | 16-bit `0x5354` (`00005354-0000-1000-8000-00805f9b34fb`) | notify | upstream-public-notes | single-source |
| G3 | Phone -> scooter frames | 16-bit `0x5352` (`00005352-0000-1000-8000-00805f9b34fb`) | write | upstream-public-notes | single-source |
| G4 | Notification enable | Standard CCCD `0x2902` on G2, value `01 00` | - | upstream-public-notes | single-source |
| G5 | Write type on G3 | Write **with** response worked. Whether write-without-response is offered: unknown. Read the characteristic properties at discovery and log them | upstream-public-notes | guess |
| G6 | Validation after discovery | G1 with both G2 and G3 must be present. Otherwise: "This scooter isn't supported yet", disconnect, nothing written | upstream-public-notes | single-source |

## 4. Session and link behaviour

| ID | Fact | Value | Provenance | Confidence |
|---|---|---|---|---|
| S1 | Pairing / bonding / PIN | None observed: plain connect, no SMP, no PIN, no challenge. If the scooter ever starts SMP pairing, Ruta does not answer it (the PIN responder must never answer for an iQube address), aborts and logs it (U1) | upstream-public-notes | single-source |
| S2 | Auth / login / token | None. No cloud step | upstream-public-notes | single-source |
| S3 | Connect timeout | 15 s worked | upstream-public-notes | single-source |
| S4 | Connect sequence | connect -> discover -> G6 -> enable notify (G4) -> listen 5 s with **no writes** (U2) -> only if no telemetry arrived: hello (H1) -> heartbeat (H3) | upstream-public-notes | guess |
| S5 | Whether telemetry needs hello/heartbeat | Source says the periodic heartbeat keeps the scooter streaming. Unproven whether streaming starts without any write (U2). If the heartbeat turns out mandatory, telemetry depends on H3's partly guessed bytes | upstream-public-notes | guess |
| S6 | Hello acknowledgement | Scooter answers hello with DataId `0x54`. Log whether it ever arrives | upstream-public-notes | single-source |
| S7 | ATT MTU | Not negotiated. A 20-byte frame fits the default ATT MTU of 23 (23 - 3 = 20 bytes of value). Do not request a larger MTU; do not rely on one | upstream-public-notes | single-source |
| S8 | Clients at a time | One. A second central (e.g. TVS Connect running) cannot connect. Hint: "Close TVS Connect" (U10) | upstream-public-notes | single-source |
| S9 | Charger plugged in + ignition on | Scooter drops the BLE client about 1.5 s after connect (U9) | upstream-public-notes | single-source |
| S10 | Charging with ignition off | Scooter keeps streaming | upstream-public-notes | single-source |
| S11 | Telemetry rate | `0x10` arrives about 3 times per second, also while parked | upstream-public-notes | single-source |
| S12 | Bonded / PIN state for auto-connect | An iQube is never bonded and has no PIN. Auto-connect must accept an Open-pairing scooter that is neither bonded nor has a PIN | upstream-public-notes | single-source |

## 5. Frame format

Both directions use one fixed-size frame:

| frame byte | 0 | 1 | 2 .. 18 | 19 |
|---|---|---|---|---|
| content | start byte | DataId | payload, 17 bytes | terminator |

| ID | Fact | Value | Provenance | Confidence |
|---|---|---|---|---|
| F1 | Frame length | Exactly 20 bytes. Drop (and count) anything else | upstream-public-notes | single-source |
| F2 | Terminator | `frame[19] = FF`. Drop frames without it | upstream-public-notes | single-source |
| F3 | Start byte, scooter -> phone | `5A` observed. Accept `5A` or `5B`; drop others | upstream-public-notes | single-source |
| F4 | Start byte, phone -> scooter | `5A` for hello (H1) and nav control (C8); `5B` for every other phone frame. Whether the cluster checks it: unknown, follow this pattern | upstream-public-notes | guess |
| F5 | Payload masking, phone -> scooter | Each of the 17 payload bytes is XORed with the fixed byte `EB`. Start byte, DataId and terminator are not masked. Same value on every frame; seen on one scooter only (U3) | upstream-public-notes | single-source |
| F6 | Payload masking, scooter -> phone | None. Payload is plain | upstream-public-notes | single-source |
| F7 | Unused payload bytes | Zero before masking, so `EB` on the wire for phone frames | upstream-public-notes | single-source |
| F8 | Multi-frame content | No continuation mechanism known; each frame stands alone | upstream-public-notes | guess |

## 6. Hello and heartbeat (phone -> scooter)

Both are guesses about meaning; byte values come from one source's captures of the vendor app.
The hello shares DataId `0x53` with the message card (C4), so the codec needs a separate
encoder per frame kind; a DataId-only allowlist cannot tell them apart.

| ID | Fact | Value | Provenance | Confidence |
|---|---|---|---|---|
| H1 | Hello frame | Start `5A`, DataId `53`, payload per table H1 below. Shows nothing on the cluster. Meaning of every header byte unknown (U4) | upstream-source (vendor-app-derived) | single-source |
| H2 | Quiet period after hello | Cluster ignores content sent right after hello. Send no cluster content for 3 s after hello | upstream-public-notes | single-source |
| H3 | Heartbeat / clock frame | Start `5B`, DataId `4A`, payload per table H3 below, every 2 s (K1). Sets the cluster clock from the phone | upstream-public-notes | single-source |
| H4 | Hour encoding | 12-hour clock, values 1..12. 12:xx PM -> `0C`. Midnight hour 00:xx -> `0C` with the AM pattern | upstream-public-notes | guess |
| H5 | AM/PM split | AM pattern for 00:00-11:59, PM pattern for 12:00-23:59 | upstream-public-notes | guess |
| H6 | PM pattern `p[9]` | `04` per most of the source; one note says `05`. Conflict, unresolved (U4) | upstream-public-notes | guess |
| H7 | Clock persistence | Unknown whether the cluster keeps the time after the link drops | upstream-public-notes | guess |

**Table H1, hello payload: withheld.** The byte values are known only from vendor-app-derived
source and are not published here (spec §0 rule, CONTRIBUTING). Ruta never sends a hello. This
table will be filled from our own capture of the link (U4) if a tester shows the scooter needs it.

**Table H3, heartbeat payload (before masking):**

| p[] | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10..16 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| AM | `30` | `78` | `00` | `02` | hour 1..12 | minute 0..59 | second 0..59 | `00` | `00` | `05` | `00` |
| PM | `43` | `78` | `00` | `02` | hour 1..12 | minute 0..59 | second 0..59 | `01` | `10` | `04` (H6) | `00` |
| meaning | unknown | unknown | unknown | unknown | binary | binary | binary | likely PM flag (guess) | unknown | unknown | zero |

## 7. Telemetry (scooter -> phone, notify G2, plain payload)

| ID | Field | DataId | p[] off | len | endian | scale | unit | validity / notes | Provenance | Confidence |
|---|---|---|---|---|---|---|---|---|---|---|
| T1 | Battery state of charge | `13` | 0 | 1 | - | 1 | % | 0..100, else drop. Reported matching the cluster | upstream-public-notes | single-source |
| T2 | Battery SoC, second copy | `11` | 4 | 1 | - | 1 | % | Same value as T1; use only when no `13` frame seen | upstream-public-notes | single-source |
| T3 | Range to empty (cluster figure) | `13` | 1 | 2 | BE | /10 | km | Reported matching the cluster. Plausible 0..300 | upstream-public-notes | single-source |
| T4 | Odometer | `10` | 0 | 4 | BE | /10 | km | Reported matching the cluster. Must never decrease; drop a lower value | upstream-public-notes | single-source |
| T5 | Ignition | `11` | 3 | 1 | - | - | bool | `01` on, `00` off; other values: drop | upstream-public-notes | single-source |
| T6 | Handlebar button | `10` | 10 | 1 | - | - | code | See section 8 | upstream-public-notes | single-source |
| T7 | Hello acknowledgement | `54` | - | - | - | - | - | Presence only | upstream-public-notes | single-source |
| T8 | Unknown frame | `7D` | - | - | - | - | - | Seen, not decoded. Log, never crash (U8) | upstream-public-notes | single-source |
| T9 | Charging state | none | - | - | - | - | - | No charging field exists. Ruta infers charging (ignition off + SoC rising), marked INFERRED | upstream-public-notes | single-source |
| T10 | Not available | - | - | - | - | - | - | Speed, trip meters, pack voltage/current/temperature, ride mode, fault codes: not decoded (U8) | upstream-public-notes | single-source |
| T11 | Any other DataId | - | - | - | - | - | - | Ignore (log in frame log only). Never crash | upstream-public-notes | single-source |

## 8. Handlebar buttons (T6)

Value = `p[10] AND 7F` of a `0x10` frame. A press shows as a non-zero value for about 0.3 s, so
act on the change from `00` to non-zero only (rising edge), once per press.

| ID | Code | Meaning | Ruta action | Provenance | Confidence |
|---|---|---|---|---|---|
| B1 | `01` | Right or centre button | NEXT | upstream-public-notes | single-source |
| B2 | `02` | Left button | PREVIOUS | upstream-public-notes | single-source |
| B3 | `03` | Volume up | VOLUME_UP | upstream-public-notes | single-source |
| B4 | (none) | Volume down sends no code | - | upstream-public-notes | single-source |
| B5 | `04` | Voice-assistant button | ASSISTANT | upstream-public-notes | single-source |
| B6 | `05` | Seen early, meaning unknown (maybe long press) | log only, not mapped | upstream-public-notes | guess |
| B7 | bit `80` of `p[10]` | Ignition-off flag | ignore for buttons; not used for ignition (T5 is) | upstream-public-notes | guess |
| B8 | pulse length | about 0.3 s | rising-edge detector | upstream-public-notes | single-source |

## 9. Cluster outputs (phone -> scooter)

All frames below: start byte per F4, payload masked per F5.

**Text rule (C1)**: characters U+0020..U+007E are sent as their ASCII byte; any other character
becomes `?` (`3F`) (one `?` per code point). Cut to 17 characters. Pad with `00`.

| ID | Frame kind | Start | DataId | Payload | Cluster shows | Provenance | Confidence |
|---|---|---|---|---|---|---|---|
| C1 | Text rule | - | - | ASCII printable only, other -> `?`, max 17, zero pad. Cluster cannot draw emoji or non-Latin script | - | upstream-public-notes | single-source |
| C2 | Field limit, all text frames | - | - | 17 characters, one frame | - | upstream-public-notes | single-source |
| C3 | Incoming call | `5B` | `43` | Caller name (or number), text rule | "Incoming call" popup with the text; popup hides itself after a few seconds | upstream-public-notes | single-source |
| C4 | Message card | `5B` | `53` | Ruta: `"App: Sender"`, text rule, sender only | "Text Message" card | upstream-public-notes | single-source |
| C5 | Music card | `5B` | `63` | `"Title - Artist"`, text rule | music card | upstream-public-notes | single-source |
| C6 | Place line (optional, plan Q6) | `5B` | `5C` | Place name, text rule | current location line | upstream-source (vendor-app-derived) | guess |
| C7 | Nav text | `5B` | `4F` | Road name if known (else a short instruction), text rule. The cluster does not show it on the turn screen | (not shown on turn screen) | upstream-source (vendor-app-derived) | single-source |
| C8 | Nav control | `5A` | `4E` | Table C8 below | turn arrow, distance to turn, km left; cluster computes ETA itself and shows whole km | upstream-source (vendor-app-derived) | single-source |
| C9 | Nav order | - | - | Send C7, then C8 400 ms later, as a pair | - | upstream-public-notes | single-source |
| C10 | Missing distance | - | - | When the instruction has no distance (first "Head ..." step), send 0 m | shows 0 m | upstream-public-notes | single-source |
| C11 | Nav DataId `50` | - | `50` | Named as a second nav-data frame; meaning unknown; not sent | - | upstream-source (vendor-app-derived) | guess |
| C12 | Banner DataId `4C` | - | `4C` | Expected a banner; showed nothing on the iQube; not sent | nothing | upstream-source (vendor-app-derived) | single-source |

**Table C8, nav control payload: withheld.** The field layout is known only from vendor-app-derived
source and is not published here (spec §0 rule, CONTRIBUTING). Ruta does not send directions to an
iQube. Semantics only: the frame carries the distance to the next turn, the time and distance
remaining, an arrow code (C13) and a text-length flag; offsets and sizes will be documented from our
own cluster tests (U7).

**C13, arrow code (`p[7]`): to be built from our own cluster tests.** No code values are listed
here on purpose. Known semantics only: one byte, selects the turn pictogram the cluster draws.
Whether it is the cluster's own pictogram id or a map-provider maneuver id is **not settled**
(sources disagree); our ARROW_SWEEP test decides it (U7). Rules until then:
- Ruta's `Maneuver -> code` map contains only codes a tester confirmed on a real cluster.
- An unconfirmed maneuver falls back to the nearest confirmed one (e.g. SHARP_LEFT -> LEFT), else
  STRAIGHT.
- Do not assume roundabout-exit codes form a contiguous run.
- ARROW_SWEEP: tester-started only, codes 0..63 only, scooter parked with ignition off, warning
  shown first, records what the cluster displayed for each code.

Provenance/confidence of C13: upstream-public-notes / guess.

## 10. Write allowlist and never-send list

The codec builds frames only through one encoder per kind below; any other request throws.

**Allowlist (only these may be written to G3):**

| ID | Kind | Start | DataId | Phase | Provenance | Confidence |
|---|---|---|---|---|---|---|
| W1 | Hello (fixed payload H1) | `5A` | `53` | P1, only if needed (S4) | upstream-source (vendor-app-derived) | single-source |
| W2 | Heartbeat / clock | `5B` | `4A` | P1, only if needed (S5) | upstream-public-notes | single-source |
| W3 | Incoming call | `5B` | `43` | P2 | upstream-public-notes | single-source |
| W4 | Message card (sender only) | `5B` | `53` | P2 | upstream-public-notes | single-source |
| W5 | Music card | `5B` | `63` | P2 | upstream-public-notes | single-source |
| W6 | Nav text | `5B` | `4F` | P2 | upstream-source (vendor-app-derived) | single-source |
| W7 | Nav control | `5A` | `4E` | P2, after U6 | upstream-source (vendor-app-derived) | single-source |
| W8 | Place line (optional, owner decision) | `5B` | `5C` | P2 | upstream-source (vendor-app-derived) | guess |

**Never send (vehicle, accessory or phone-identity control; enforced by test):**

| ID | DataId | Named purpose | Why never | Provenance | Confidence |
|---|---|---|---|---|---|
| N1 | `F1` | Vehicle control | Vehicle control is out of scope, always | upstream-source (vendor-app-derived) | single-source |
| N2 | `57` | Accessory control | Same | upstream-source (vendor-app-derived) | single-source |
| N3 | `12` | Disconnect command | Control of the scooter's link state; not needed (we just disconnect) | upstream-source (vendor-app-derived) | single-source |
| N4 | `80` | Phone settings | Writes scooter-side settings | upstream-source (vendor-app-derived) | single-source |
| N5 | `81` | Phone number | Personal data to the scooter; not needed | upstream-source (vendor-app-derived) | single-source |
| N6 | `52` | Name | Personal data to the scooter; not needed | upstream-source (vendor-app-derived) | single-source |

**Not allowlisted (unknown effect or against Ruta policy; also rejected):**

| ID | DataId | Reason | Provenance | Confidence |
|---|---|---|---|---|
| N7 | `5D` | Weather line; needs network data, out of policy | upstream-source (vendor-app-derived) | single-source |
| N8 | `4C` | Showed nothing (C12) | upstream-source (vendor-app-derived) | single-source |
| N9 | `50` | Meaning unknown (C11) | upstream-source (vendor-app-derived) | guess |
| N10 | `60`, `61`, `62`, `65` | Named as track playback/album/title/artist frames for other TVS models; iQube uses `63` instead | upstream-source (vendor-app-derived) | guess |
| N11 | `6B` | Music playback frame of other TVS models; iQube does not use it | upstream-source (vendor-app-derived) | single-source |
| N12 | any other | Default deny | - | - |

## 11. Timing and keepalive

| ID | Item | Value | Provenance | Confidence |
|---|---|---|---|---|
| K1 | Heartbeat period (H3) | every 2 s while connected | upstream-public-notes | single-source |
| K2 | Quiet after hello (H2) | 3 s | upstream-public-notes | single-source |
| K3 | Call (C3) | send on ring, resend every 2 s while ringing, at most 60 s; stop on answer or end | upstream-public-notes | single-source |
| K4 | Message (C4) | once per unique card; suppress repeats for 30 s | upstream-public-notes | single-source |
| K5 | Music (C5) | once per track change while playing, and again after reconnect | upstream-public-notes | single-source |
| K6 | Place (C6) | resend every 10 s | upstream-public-notes | guess |
| K7 | Nav pair (C9) | repeat every 3 s while guidance is active; cluster drops directions it stops receiving. Stop after 60 s without a Maps update or when guidance ends | upstream-public-notes | single-source |
| K8 | Write serialisation | one GATT write at a time (queue); nav pair has priority | upstream-public-notes | single-source |
| K9 | Liveness (Ruta rule) | no notify frame for 10 s -> end link (S11 rate makes this safe) | upstream-public-notes | guess |
| K10 | Charger reconnect storm (Ruta rule) | 3 drops within 5 s of ready -> show "Unplug the charger or switch the ignition off", back off 60 s (S9) | upstream-public-notes | guess |
| K11 | Parked policy (Ruta rule) | Streaming continues while parked and heartbeats may keep the scooter's electronics awake. Disconnect N minutes after ignition off unless charging (N set in P1); stop the liveness/reconnect loop in that state | upstream-public-notes | guess |

## 12. Our own example frames

Computed by us from the rows above (not captures, not anyone else's vectors). Use these, or
others computed the same way, as test fixtures.

Phone -> scooter (wire bytes, after F5 masking):

| Example | Plain payload (17 B) | Wire frame (20 B) | Rows |
|---|---|---|---|
| Heartbeat 09:05:30 | `30 78 00 02 09 05 1E 00 00 05 00 00 00 00 00 00 00` | `5B 4A DB 93 EB E9 E2 EE F5 EB EB EE EB EB EB EB EB EB EB FF` | H3, F4, F5 |
| Heartbeat 16:20:15 | `43 78 00 02 04 14 0F 01 10 04 00 00 00 00 00 00 00` | `5B 4A A8 93 EB E9 EF FF E4 EA FB EF EB EB EB EB EB EB EB FF` | H3-H6 |
| Call "Asha" | `41 73 68 61` + 13 x `00` | `5B 43 AA 98 83 8A` + 13 x `EB` + `FF` | C3 |
| Message "SMS: Asha" | `53 4D 53 3A 20 41 73 68 61` + 8 x `00` | `5B 53 B8 A6 B8 D1 CB AA 98 83 8A` + 8 x `EB` + `FF` | C4 |
| Message "SMS: Zoë" (non-ASCII -> `?`) | `53 4D 53 3A 20 5A 6F 3F` + 9 x `00` | `5B 53 B8 A6 B8 D1 CB B1 84 D4` + 9 x `EB` + `FF` | C1 |
| Message "Telegram: Priyanka Sharma" (cut at 17) | `54 65 6C 65 67 72 61 6D 3A 20 50 72 69 79 61 6E 6B` | `5B 53 BF 8E 87 8E 8C 99 8A 86 D1 CB BB 99 82 92 8A 85 80 FF` | C1, C2 |
| Music "Blue Sky - Nila" | `42 6C 75 65 20 53 6B 79 20 2D 20 4E 69 6C 61 00 00` | `5B 63 A9 87 9E 8E CB B8 80 92 CB C6 CB A5 82 87 8A EB EB FF` | C5 |
| Nav text "Ring Rd" | `52 69 6E 67 20 52 64` + 10 x `00` | `5B 4F B9 82 85 8C CB B9 8F` + 10 x `EB` + `FF` | C7 |

Scooter -> phone (plain, our own values; unknown bytes shown as `00`):

| Example | Frame (20 B) | Decodes to | Rows |
|---|---|---|---|
| SoC + range | `5A 13 3C 02 58` + 14 x `00` + `FF` | SoC 60 %, range 60.0 km | T1, T3 |
| Odometer + left button | `5A 10 00 00 30 39 00 00 00 00 00 00 02` + 6 x `00` + `FF` | 1234.5 km, PREVIOUS (on rising edge) | T4, T6, B2 |
| Button with bit 80 set | `p[10] = 83` | VOLUME_UP (`83 AND 7F = 03`) | B3, B7 |
| Ignition on + SoC copy | `5A 11 00 00 00 01 3C` + 12 x `00` + `FF` | ignition on, SoC 60 % | T2, T5 |
| Reject: bad terminator | `5A 13 3C 02 58` + 14 x `00` + `00` | dropped | F2 |
| Reject: SoC out of range | `5A 13 C8 ...` | dropped (200 %) | T1 |
| Reject: 19-byte frame | any | dropped | F1 |

## 13. Unknowns

| # | Unknown | Why it matters | Resolved by |
|---|---|---|---|
| U1 | Whether other iQube variants or firmware ask for SMP bonding or a PIN | If yes: user-supplied PIN only, otherwise stop. Never brute-force or extract one | First tester connect, P1 |
| U2 | Whether the scooter streams telemetry before the hello and heartbeat | If yes, P1 can be notify-only (zero writes) and the clock write can be opt-in | P1 diagnostics capture |
| U3 | Whether `EB` is the same on every scooter and firmware | Masking vs key question; if it varies per device or session, we stop | Two or more testers' captures |
| U4 | What the hello header bytes, the heartbeat's non-time bytes and the PM flag mean (`04` vs `05`) | We may send wrong bytes. Low risk: a display clock | Own captures of the vendor app's traffic on a tester's scooter |
| U5 | Whether advertisements carry the service UUID; whether our `neverForLocation` scan flag hides iQube adverts | Scan matching by name vs UUID; may need a ScanFilter | P1 scan log |
| U6 | Whether cluster navigation is a paid TVS feature on any variant | No-paid-entitlement-bypass rule | Owner/tester check, before P2 ships nav |
| U7 | Arrow codes and what the arrow byte means | Third-party mapping is vendor-derived; we build our own | P2 ARROW_SWEEP on a real cluster |
| U8 | Speed, trip meters, charging flag, `0x7D`, `0x50` | Not decoded; features degrade | Ongoing captures with "Mark" notes |
| U9 | Charger plugged in + ignition on drops the link after ~1.5 s | Reconnect storms | K10 backoff, P1 |
| U10 | Only one BLE client at a time; TVS Connect must be closed | Onboarding copy, failure hints | P1 copy |
| U11 | Which variants have the connected cluster at all (base vs S/ST) | Who we can promise support to | Testers |
| U12 | Whether the iQube's BLE address is stable (public/static vs resolvable random) | MAC keys the saved scooter, DB rows and direct connects. Fallback: find by scan (name or G1) before each connect | Address type in the P1 scan log |

Other open points (spec author): G5 write type; F4 whether the start byte matters; F8
continuation of long text; H7 clock persistence; whether `0x54` arrives (S6).

## 14. Provenance log

| Date | Who | Read | Produced |
|---|---|---|---|
| 2026-11-28 | Spec author (agent session) | Ruta's internal research notes on the iQube link and licence; the public README and project summary of iqube-ble-app; its constant list (for DataId names only) | This file. No code, comments, prose, test vectors, arrow table or maneuver table carried over. All example bytes in section 12 computed by us |

| 2026-11-28 | Review (finding A3) | This file only | Reclassified rows whose facts came from upstream source or its vendor-decompiled constant list, not its public notes: H1 (and table H1), W1, C6-C8 (and table C8), C11, C12, W6-W8, N1-N11 now carry `upstream-source (vendor-app-derived)`; added the vendor-app-derived rule in section 0. The earlier row says "constant list (for DataId names only)"; the H1 header bytes also came from upstream source |
| 2026-11-28 | Review (finding A4) | Directory listing of the research folder only (no file contents) | Moved the upstream code copies (`src/`, `iq/`, `feat-src/`), `upstream_*.txt` and the research note `iqube-protocol.md` out of the research folder out of the working area; they are not part of this repository before any P1 implementer session (MULTIBRAND-PLAN §2.2 step 5, critic 16). Kept there: the design note, the Ruta coupling note, the feature matrix and the legal note |

Captures confirming any row are added here (date, tester handle, variant, cluster software, rows
confirmed). Raw logs never go in the repo; only scrubbed, minimal fixtures.
