# AirMesh & Air Games v4.1.0 — Milestone 2 Audit & Verification Report

> **Milestone:** Milestone 2 (`v4.1.0`, `versionCode = 8`) — COVID Viral Party Pack (7 Browser + Native Hybrid Games)
> **Repository:** `https://github.com/aBITnav/air-games`
> **Verification Status:** **PASS** (Gate 1: 51/51 JVM unit & integration tests + signed 588,565-byte APK; Gate 2: all 3 verifiers returned PASS with zero unresolved CRITICAL/HIGH/MEDIUM findings)

---

## 1. Per-Milestone Audit-and-Fix Checklist

| Audit Area | Verification Evidence & Status | Result |
|---|---|---|
| **1. Build, Signing & Upgrade Compatibility** | `./gradlew --no-daemon assembleRelease` succeeded cleanly with `applicationId = "com.airgames"`, `minSdk = 26`, `targetSdk = 34`, `versionCode = 8`, `versionName = "4.1.0"`. Signed with `keystore/airgames.jks` (`apksigner verify --verbose` PASS), producing `app/build/outputs/apk/release/app-release.apk` (**588,565 bytes / ~0.56 MB**, well below the 45 MB ceiling) for seamless upgrade over `v4.0.0` (`versionCode = 7`). `app/proguard-rules.pro` keeps `@android.webkit.JavascriptInterface` bridge methods under R8 minify. | **PASS** |
| **2. Automated Unit & Integration Tests (51/51)** | `./gradlew --no-daemon testReleaseUnitTest` passed **51 / 51** tests across 9 suites: all 35 M1 tests plus `PartyRoomEngineTest` (8 tests covering all 7 games + WS snapshot/disconnect bot takeover) and `PartyRoomEngineRegressionTest` (8 tests locking in secret isolation, authorization, validation, and concurrency). | **PASS** |
| **3. Zero-Install Safari/Chrome Shared-Wi-Fi & Hotspot Sync** | All 7 cartridges (`assets/airmesh/games/{impostor,sketch,telephone,spygrid,bombword,bluff,mafia}/`) are registered in `HttpServer` (`/api/games`, `/api/cartridge/<id>/manifest.json`, `/api/cartridge/<id>/chunk/<i>`, `/games/<id>/*`) and backed by server-authoritative `PartyRoomEngine` over `WsServer` (`:8081`). Guests in iOS Safari / Android Chrome join rooms over plain `http://` Wi-Fi or Hotspot (`LocalOnlyHotspot` owned by `AirMeshService`), sync live state/strokes/prompts/votes, and degrade cleanly via bot takeover on disconnect. Native players launch identically via `PartyWebGame` awaiting `AirMeshService.awaitReady()` and sandboxing requests to `localhost`/`127.0.0.1`/LAN. | **PASS** |
| **4. Game Feel, Audio & Haptics** | Shared `party-common.js` / `party-common.css` + `@JavascriptInterface AirGamesNative` bridge routes `playSfx(name)`, `haptic(heavy)`, `recordResult(score, won)`, and `exitGame()` onto `Looper.getMainLooper()`, triggering `SoundEngine` v2 SFX, device haptics, `Progression.awardGame`, and `GameStats` / Flight Missions telemetry. Cartridges include animations (airlock ejection, podium confetti, comic-strip slideshow, card-flip/Assassin shake, sizzling bomb shockwave, hype meter, night/day role reveals). | **PASS** |
| **5. Galaxy Fold `configChanges`, Keyboard & Cover Responsiveness** | `AndroidManifest.xml` preserves `android:resizeableActivity="true"`, `android:usesCleartextTraffic="true"`, and full `configChanges` (`orientation\|screenSize\|screenLayout\|smallestScreenSize\|keyboardHidden\|keyboard\|density\|uiMode\|navigation`) on `.MainActivity`. `MainActivity.onPlatformViewSizeChanged` resizes the mounted `WebView` cleanly across Fold cover (~21:9), unfolded (~5:4), and soft-keyboard resize events without Activity recreation; responsive viewport/CSS layouts fit narrow cover and wide unfolded panes without clipping. | **PASS** |
| **6. License & Integrity (`EASL-1.0` / `demo`)** | Pure Kotlin stdlib + Android SDK + custom `WebView` + pure-HTML5/CSS/Canvas/JS cartridges only (zero third-party core libraries or copied OSS code; `junit:junit:4.13.2` used strictly in `testImplementation`). `EASL-1.0` copyright headers verified on all new Kotlin, JS, CSS, and HTML files; `GameRegistry.games` updated to **83 flagship games** (76 M1 + 7 M2 Viral Party). | **PASS** |

---

## 2. Bugs Caught & Resolved During Pre-Tag Audit

Eight issues uncovered during Gate 1 / Gate 2 verification were resolved and locked in with regression tests in `PartyRoomEngineRegressionTest.kt` prior to tagging `v4.1.0`:

1. **Secret State Leakage on Late-Join & Sync Snapshots (`PartyRoomEngine`)**: Ensure per-recipient state projection so late-joiners and reconnect snapshots never leak Impostor identities, Sketch Rush target words, Spy Grid Spymaster keycards, or Nightfall Mafia roles to unauthorized players.
2. **Broken Phone (`telephone`) Late-Join Out-of-Bounds**: Guarded active-round prompt/drawing chain indexing in `telephone` so late-joining players during an in-progress game do not trigger `IndexOutOfBoundsException`.
3. **Cross-Room `game_msg` & Outsider Vote Authorization (`WsServer` / `PartyRoomEngine`)**: Enforced room membership checks in `WsServer` for `game_msg` routing and rejected `bluff` votes submitted by non-member/outsider peers.
4. **Nightfall Mafia Multi-Inspect Exploit (`PartyRoomEngine`)**: Restricted the Detective role to a single night-phase inspection per night round, rejecting subsequent inspect actions in the same phase.
5. **Duplicate & Invalid Target Votes (`impostor`, `mafia`, `bluff`)**: Prevented double-voting in the same voting round and rejected votes targeting unknown/eliminated player IDs.
6. **Bomb Word Validation Edge Cases (`bombword`)**: Normalized case and trimmed whitespace on submitted words, rejected empty inputs, missing-syllable words, and already-used words cleanly.
7. **Malformed JSON & Bad Action Payload Resilience (`WsServer` / `PartyRoomEngine`)**: Hardened JSON and action payload parsing so malformed frames or unexpected field types return structured errors without crashing server threads or rooms.
8. **Concurrent Room Actions & Rapid Restarts (`PartyRoomEngine`)**: Synchronized per-room state transitions across all 7 party engines and verified zero exceptions or deadlocks under concurrent multi-client actions and rapid game restarts.
