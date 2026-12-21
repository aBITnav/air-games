# Air Games ✈️

Ultra-lightweight offline party & arcade game platform for Android — built for airplanes, trains, road trips, and anywhere without internet.

Two modes:
- **Single Player** — endless runners, monster shooters, viral drop-and-merge games (with a built-in Theme Maker!), puzzles, and classics.
- **Multiplayer** — zero-pairing offline Wi-Fi hotspot multiplayer. One phone hosts (via Mobile Hotspot or in-app `Create Hotspot`), friends join that Wi-Fi using its password, tap **Join**, and the game appears automatically.

## Engineering goals
- **Tiny footprint & low RAM** — no AndroidX, no Compose, no game engines, no bitmaps. Single `Activity`, single custom `View`, pure `Canvas` primitives, R8 minify + resource shrinking.
- **Battery friendly** — turn-based screens only redraw on input; real-time games stop their loop when paused or on Game Over.
- **Foldable ready** — tested for narrow cover screens and wide unfolded screens (Samsung Galaxy Fold) without recreating the `Activity` or losing game state.
- **Built for 100+ games** — each game is one self-contained Kotlin file under `app/src/main/java/com/airgames/games/<id>/` registered lazily in `GameRegistry.kt`.

## Games (v0.1)
| Game | Category | Modes |
|---|---|---|
| **Ludo** | Board | Single (vs bots) · Multiplayer 2–4 |
| **Snake & Ladder** | Board | Single (vs bots) · Multiplayer 2–4 |
| **Double Up!** | Viral | Single · Multiplayer 2–4 (Host Theme Maker: 10 themes!) |
| **Sky Dash** | Arcade | Single (3-lane endless runner) |
| **Monster Wave** | Action | Single (wave shooter + bosses) |
| **Tic-Tac-Toe** | Classic | Single · Multiplayer 2 |
| **Connect Four** | Board | Single · Multiplayer 2 |
| **Memory Match** | Puzzle | Single · Multiplayer 2–4 |
| **2048** | Puzzle | Single |
| **Brick Breaker** | Arcade | Single |
| **Flappy Plane** | Arcade | Single |
| **Snake** | Classic | Single |

## Build & sideload (Galaxy Fold)
```bash
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```
Or run `./scripts/install-fold.sh` to build, install, and launch directly over USB.

## GitHub Actions
Every push to `main` builds `AirGames.apk` as a workflow artifact. Push a tag like `v0.1.0` to publish a GitHub Release with `AirGames.apk` attached for direct download on Android.

## Architecture
See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [docs/GAMES_BACKLOG.md](docs/GAMES_BACKLOG.md).
