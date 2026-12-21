# AirMesh & Air Games — Master Architecture, Game Feel & Swarm Plan (v4.0 → v5.0)

> Mirror of the approved master design blueprint for AirMesh (zero-install offline Wi-Fi hotspot + P2P LAN swarm platform) and Air Games v4+ (research-backed JuiceKit game feel, per-game stats/streaks/highscores, COVID-era viral browser+native multiplayer games, and flagship 3D shooters, racers & board games).

## Milestone Status
- **Milestone 1 (`v4.0.0`, `versionCode = 7`) — SHIPPED & VERIFIED** ([Audit Report](AUDIT_V4_0.md)): AirMesh Core (`:8080` HTTP / `:8081` RFC 6455 WS / `:8082` Peer Chunk Mirror / mDNS / QR), plain-HTTP Web Portal + WebRTC/HTTP P2P swarm, `JuiceKit` + `SurfaceTextures`, `SoundEngine` v2, `GameStats` + Flight Missions, `Engine3D` v3, Living Launcher v4, and 35/35 passing JVM unit & integration tests (signed 418,934-byte APK).
- **Milestone 2 (`v4.1.0`, `versionCode = 8`) — SHIPPED & VERIFIED** ([Audit Report](AUDIT_V4_1.md)): COVID Viral Party Pack — all 7 browser + native hybrid multiplayer games (`Impostor Air`, `Sketch Rush`, `Broken Phone`, `Spy Grid`, `Bomb Word`, `Bluff Clash`, `Nightfall Mafia`) running on AirMesh (`PartyRoomEngine` + `PartyWebGame` `WebView` bridge + Content-Addressed Cartridges), bringing total flagships to **83**, verified with 51/51 passing JVM unit & integration tests (signed 588,565-byte APK).
- **Milestone 3 (`v4.2.0`, `versionCode = 9`) — Planned**: Shooters & Racers Mega-Drop + 2D Classics Retrofit.
- **Milestone 4 (`v4.3.0`, `versionCode = 10`) — Planned**: True 3D Board Classics + Hex Fall 3D.

## Key Architectural Pillars
1. **AirMesh Technology (`com.airgames.airmesh`):**
   - Android 14 Foreground Service (`AirMeshService`, `connectedDevice|dataSync`) that owns `Hotspot` (`LocalOnlyHotspot` reservation) alongside embedded Kotlin HTTP (`:8080`), RFC 6455 WebSocket (`:8081`), `PeerChunkServer` read-only HTTP chunk mirror (`:8082`), and best-effort NSD/mDNS (`airgames.local`), so navigating screens or locking the host phone keeps the hotspot and rooms alive.
   - Zero-install guest play in Chrome/Safari (Android & iOS) via Wi-Fi QR (`WIFI:T:WPA;...` with Versions 1–10 ECC-M + escaping) and Portal URL QR (`http://<ip>:8080`).
   - Host can stay in Relay-Only / Server mode without playing; guests can create/join rooms independently.
   - Self-APK offline download (`/download/AirGames.apk`) with `HEAD` and `Range`/`206` support directly from the host's installed APK.
   - **Plain-HTTP-Safe P2P Swarming (`assets/airmesh/`):** Works over `http://192.168.x.x:8080` without HTTPS/SecureContext by using **IndexedDB** (`airmesh_chunk_cache`) + **pure-JS SHA-256 & CRC32** verification (`p2p-swarm.js`, no `ServiceWorker` or `crypto.subtle` required), paired with offline `RTCPeerConnection({ iceServers: [] })` `RTCDataChannel` transfers and an automatic **2.5s ICE timeout fallback** to parallel HTTP pulls across Host (`:8080`) + Native Peer HTTP mirrors (`:8082`).
2. **Research-Backed Game Feel (`com.airgames.juice`) & Telemetry (`GameStats.kt`):**
   - Spring physics (`SpringValue`), Hitstop freeze-frames (`HitStop` with `onGlFrame(0f)` black-frame safety), quadratic directional screenshake (`CameraRig`), input buffering & coyote time, floating damage/combo text (`FloatingTextPool`), per-`Game3D` procedural OpenGL ES 2D textures (`SurfaceTextures`: asphalt, wood, marble, metal, grass, neon grid), and polyphonic drum+synth `SoundEngine` v2.
   - Per-game `playCount`, `highScore` (per Easy/Normal/Hard/Insane), `currentStreak`, `bestStreak`, `totalPlaySeconds`, `medals`, "Continue Playing" shelf, rotating Flight Missions, and **automatic active-run bridging** (`GameStats.recordPlayStart` / `recordActiveResultIfPending` integrated with `Progression.awardGame(...)` without double-counting).
3. **Flagship Game Waves:**
   - **COVID Viral Party (Browser + Native — 7 shipped in `v4.1.0` + Hex Fall 3D in `v4.3.0`):** Impostor Air (*Among Us*) ✅, Sketch Rush (*Skribbl.io*) ✅, Broken Phone (*Gartic Phone*) ✅, Spy Grid (*Codenames*) ✅, Bomb Word (*BombParty*) ✅, Bluff Clash (*Jackbox*) ✅, Nightfall Mafia (*Werewolf*) ✅, Hex Fall 3D (*Fall Guys*).
   - **Shooters:** Horde Zero 3D (*Vampire Survivors*), Vault Archer 3D (*Archero*), Brawl Pods 3D (*Brawl Stars*), Ace Canyon 3D (*Star Fox*).
   - **Racers:** Apex Kart 3D (*Mario Kart*), Hill Torque (*Hill Climb Racing*), Drift Edge 3D (*Drift Boss*), Nitro Highway 3D (*Traffic Rider/Asphalt*).
   - **3D Board:** Chess 3D, Ludo 3D v2, Carrom 3D, Snakes & Ladders 3D.
4. **Swarm Execution:** Disjoint parallel multi-agent execution with per-milestone automated verification and audit-and-fix gates shipping incremental signed GitHub Releases (`v4.0.0` → `v4.3.0`).
