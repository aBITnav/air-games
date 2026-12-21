# Air Games ✈️

Ultra-lightweight offline party & arcade game platform for Android — built for airplanes, trains, road trips, and anywhere without internet.

Two modes:
- **Single Player** — **56 playable games** including viral Reels games, endless runners, wave shooters, drop-and-merge (with a built-in 10-theme Game Maker!), puzzles, and classics.
- **Multiplayer** — **23 offline hotspot games** with zero pairing. One phone hosts (via Mobile Hotspot or in-app `Create Hotspot`), friends connect using just the Wi-Fi password, tap **Join**, and the game appears automatically.

## Engineering highlights
- **Tiny footprint & low RAM** — no AndroidX, no Compose, no game engines, no bitmaps. Single `Activity`, single custom `View`, pure `Canvas` primitives, R8 minify + resource shrinking.
- **Battery friendly** — turn-based screens only redraw on input; real-time games stop their loop when paused or on Game Over.
- **Foldable ready** — tested for narrow cover screens and wide unfolded screens (Samsung Galaxy Fold) without recreating the `Activity` or losing game state.
- **Built for 100+ games** — each game is one self-contained Kotlin file under `app/src/main/java/com/airgames/games/<id>/` registered lazily in `GameRegistry.kt`.

## Games (v0.3.0 — 56 games)
| Category | Games |
|---|---|
| **Viral** (11) | Double Up! *(MP + 10-theme Game Maker)*, Tower Stack, Spiral Bounce, Knife Hit, Color Switch, Neon Slice, Hop Lane, Beat Tiles, Orbit Worm, Gravity Flip, Tube Sort |
| **Board** (8) | Ludo *(MP 4P)*, Snake & Ladder *(MP 4P)*, Mini Chess *(MP 2P)*, Checkers *(MP 2P)*, Reversi *(MP 2P)*, Mancala *(MP 2P)*, Sea Battle *(MP 2P)*, Connect Four *(MP 2P)* |
| **Party** (9) | Quiz Clash *(MP 4P)*, Flag Dash *(MP 4P)*, Math Blitz *(MP 4P)*, Five Guess *(MP 4P)*, Word Scramble *(MP 4P)*, Hangman *(MP 4P)*, Quick Draw *(MP 4P)*, High or Low *(MP 4P)*, Rock Paper Scissors *(MP 2P)* |
| **Action** (3) | Monster Wave, Alien Wing, Star Blaster |
| **Arcade** (9) | Sky Dash *(3-lane runner)*, Mini Pinball, Air Pong *(MP 2P)*, Sky Dino, Cloud Jump, Brick Breaker, Flappy Plane, Whack-a-Bot, Target Tap |
| **Classic** (6) | Tic-Tac-Toe *(MP 2P)*, Dots & Boxes *(MP 4P)*, Matchsticks *(MP 2P)*, 21 Royale, Block Fit, Snake |
| **Puzzle** (10) | Memory Match *(MP 4P)*, Bubble Pop, 2048, Sudoku, Minesweeper, Code Breaker, Maze Runner, 15 Puzzle, Lights Out, Pattern Pulse |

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
