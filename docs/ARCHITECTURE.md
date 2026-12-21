# Air Games — Architecture

Offline party games for Android. Built for planes, trains, and anywhere else without internet.
Two modes: **Single Player** and **Multiplayer** (phones on the same hotspot / Wi-Fi, no internet needed).

## Design goals
| Goal | Decision |
|---|---|
| Very low RAM / APK size | **No AndroidX, no Compose, no game engine, no bitmaps.** One `Activity`, one custom `View`, everything drawn with `Canvas` primitives. R8 minify + resource shrinking. Kotlin stdlib is the only dependency. |
| Battery | Rendering is **on demand** (`invalidate()` only on state change or during short animations). No 60 fps loop unless a game needs it. |
| Hundreds of games | Each game is **one self-contained Kotlin class** that extends `Game`. `GameRegistry` only holds small `GameInfo` metadata plus a lazy factory, so a game's class is loaded only when you open it. |
| Foldables (Galaxy Fold) | `configChanges` covers fold/unfold/rotate, so the Activity is **never recreated** and game state survives. Every screen re-lays itself out in `layout(w, h)`. |
| Offline multiplayer | Raw TCP + UDP over whatever LAN is present (a phone's hotspot or plane Wi-Fi). No accounts, no pairing, no internet. |

## Module layout
```
app/src/main/java/com/airgames/
  MainActivity.kt          single Activity, permission helper, back handling
  core/AppView.kt          the only View; screen stack + draw/touch dispatch
  core/Screen.kt           base class for every screen and game
  core/Ui.kt               colours, paints, Button/ButtonSet, text helpers
  screens/                 Home, GameList, Multiplayer, HostLobby, Join
  games/Game.kt            Game base class + GameInfo metadata
  games/GameRegistry.kt    list of all games (add one line per game)
  games/ludo/LudoGame.kt   first game
  net/                     Session (offline/host/client), Discovery, Hotspot, Net utils
```

## Multiplayer flow
```mermaid
sequenceDiagram
  participant H as Host phone
  participant C as Guest phone
  H->>H: Multiplayer → Host → pick game
  H->>H: (optional) Create Hotspot (LocalOnlyHotspot) or turn on Mobile Hotspot
  C->>H: joins hotspot Wi-Fi (just the password)
  C->>C: Multiplayer → Join (auto-scans)
  H-->>C: UDP beacon :47801 every 1s "AIRGAMES1|port|name|game|n"
  C->>H: (fallback) TCP probe to Wi-Fi gateway :47800 (host IS the gateway when it's the hotspot)
  C->>H: TCP :47800 "hello|<device name>"
  H-->>C: "welcome|id", "players|..."
  H->>C: "start|ludo"
  C->>H: "g|a|roll" (intents)
  H-->>C: "g|s|<full state>" (authoritative state)
```
* **Host-authoritative.** The host runs the real game logic. Guests only send intents (`roll`, `move 2`) and draw whatever state the host broadcasts. That stops desyncs and cheating, and each game's netcode is about 10 lines.
* **Zero-config join.** If exactly one host is found, the guest **auto-joins** after 1.5 s.
* If a guest drops out, the host hands their seat to a bot.
* Protocol: UTF-8, newline-delimited text lines; game payloads are prefixed `g|`.

### Hotspot notes
* Android doesn't let apps turn on the regular Mobile Hotspot. The host can either:
  1. Turn on **Mobile Hotspot** from Quick Settings (works with no SIM/data, e.g. in flight mode with Wi-Fi on), or
  2. Tap **Create Hotspot** in the lobby. This uses `WifiManager.startLocalOnlyHotspot`; Android picks the SSID and password and the app shows them on screen.
* Discovery broadcasts on every interface's broadcast address (covers `ap0`/`swlan0` on Samsung) and holds a `MulticastLock`.

## Adding a game (contract for agents)
1. Create `games/<id>/<Name>Game.kt` with `class XGame(app, session) : Game(app, session)`.
2. Add `companion object { val INFO = GameInfo(...) { a, s -> XGame(a, s) } }`.
3. Implement `layout`, `draw`, `onTouch`, `onNetMessage`. Draw with `Canvas` only, and don't allocate in `draw()`.
4. Multiplayer: if `session.isHost`, run the logic and `session.broadcast("s|...")`; otherwise send intents with `session.sendToHost(...)`.
5. Add `XGame.INFO` to `GameRegistry.games`.

## Build & deploy
* Local: `./gradlew assembleRelease`, which produces `app/build/outputs/apk/release/app-release.apk`.
* USB sideload to the Fold: enable Developer options → USB debugging, then `adb install -r app-release.apk`.
* GitHub: Actions builds the APK on every push. Tag `v*` to publish a Release with the APK attached, then download it on the phone and install.
