# Air Games ✈️

Ultra-lightweight offline party & arcade game platform for Android — built for airplanes, trains, road trips, and anywhere without internet.

Two modes:
- **Single Player** — 32 playable games including endless runners, viral Reels drop-and-merge (with a built-in 10-theme Game Maker!), wave shooters, puzzles, and classics.
- **Multiplayer** — **16 offline hotspot games** with zero pairing. One phone hosts (via Mobile Hotspot or in-app `Create Hotspot`), friends connect using just the Wi-Fi password, tap **Join**, and the game appears automatically.

## Engineering highlights
- **Tiny footprint & low RAM** — no AndroidX, no Compose, no game engines, no bitmaps. Single `Activity`, single custom `View`, pure `Canvas` primitives, R8 minify + resource shrinking.
- **Battery friendly** — turn-based screens only redraw on input; real-time games stop their loop when paused or on Game Over.
- **Foldable ready** — tested for narrow cover screens and wide unfolded screens (Samsung Galaxy Fold) without recreating the `Activity` or losing game state.
- **Built for 100+ games** — each game is one self-contained Kotlin file under `app/src/main/java/com/airgames/games/<id>/` registered lazily in `GameRegistry.kt`.

## Games (v0.2.0 — 32 games)
| Category | Games |
|---|---|
| **Viral** | Double Up! *(MP + 10-theme Game Maker)*, Tower Stack, Spiral Bounce, Knife Hit, Color Switch |
| **Board** | Ludo *(MP 4P)*, Snake & Ladder *(MP 4P)*, Checkers *(MP 2P)*, Reversi *(MP 2P)*, Sea Battle *(MP 2P)*, Connect Four *(MP 2P)* |
| **Party** | Quiz Clash *(MP 4P)*, Quick Draw *(MP 4P)*, Rock Paper Scissors *(MP 2P)*, Hangman *(MP 4P)*, Word Scramble *(MP 4P)* |
| **Action** | Monster Wave, Star Blaster |
| **Arcade** | Sky Dash *(3-lane runner)*, Air Pong *(MP 2P)*, Brick Breaker, Flappy Plane, Whack-a-Bot |
| **Classic** | Tic-Tac-Toe *(MP 2P)*, Dots & Boxes *(MP 4P)*, Block Fit, Snake |
| **Puzzle** | Memory Match *(MP 4P)*, 2048, Sudoku, Minesweeper, Pattern Pulse |

## Download & install on Android
Download `AirGames.apk` from the latest [GitHub Release](https://github.com/aBITnav/air-games/releases), open it on your Android phone, and install.

Or build & sideload over USB (Galaxy Fold):
```bash
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```
Or run `./scripts/install-fold.sh` to build, install, and launch directly.

## Architecture
See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [docs/GAMES_BACKLOG.md](docs/GAMES_BACKLOG.md).
