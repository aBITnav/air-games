# Air Games v4.2.0 — Automated Full-Catalog & Browser Self-Play Report

> **Milestone:** Milestone 3 (`v4.2.0`, `versionCode = 9`)
> **Test Runners:** `FullCatalogPlaytestTest` (`89/89` Flagship Games) & `AirMeshPartyPlaytestTest` (`8/8` AirMesh HTTP/WebSocket Party Suites)
> **Source Data:** `app/build/playtest-summary.md` & `app/src/test/java/com/airgames/playtest/`

---

## 1. Executive Summary

- **Flagship Self-Play Coverage:** **89 / 89 PASS** (`0` failures, `0` crashes, `0` NaN geometry/transform emissions)
- **Samsung Galaxy Fold Viewports Tested per Game:**
  1. `FoldCover` (`904 × 2316`)
  2. `FoldUnfolded` (`1812 × 2176`)
  3. `FoldLandscape` (`2176 × 1812`)
- **Difficulty Coverage per Game:** `EASY (0)` (`180` frames) + `INSANE (3)` (`60` frames) = `240` frames & `20–22` synthetic gestures per game
- **AirMesh Browser Party End-to-End Suites:** **8 / 8 PASS** (HTTP Portal `/api/games` + `/api/rooms` + all 7 cartridges: `impostor`, `sketch`, `telephone`, `spygrid`, `bombword`, `bluff`, `mafia` across full lobby, actions, scoring, win/end states, and restarts)

---

## 2. In-App Auto-Play Demo Mode (`AutoPlayController.kt`)

Every release build now ships a built-in autonomous showcase powered by `com.airgames.core.AutoPlayController`:
- **`AUTO-PLAY: ON/OFF`** toggle on `HomeScreen` (`Progression.autoPlayDemo`) lets the autonomous gesture planner drive any native 2D or 3D game live on-device (racing, twin-stick shooters, swipe runners, 3D slice/helix games, and board games) while strictly avoiding the top-left Back button zone (`x < 84dp && y < 84dp`).
- **`DEMO TOUR`** button on `HomeScreen` launches an automated rotating showcase across featured flagship titles for effortless hands-free demos on flights or Samsung Galaxy Fold devices.
- Uses the exact same deterministic `AutoPlayController.planGesture(gameId, category, w, h, step)` planner validated across all 89 flagships in JVM self-play tests.

---

## 3. Six Real Crash Bugs Uncovered & Fixed During Self-Play

Running the automated 89-flagship + 7-browser-party self-play harness exposed 6 real crash/concurrency bugs in existing and newly integrated code—all 6 were fixed and verified green across all 3 Fold viewports:

| # | Affected Component | Root Cause Uncovered by Self-Play | Fix Applied |
|---|---|---|---|
| 1 | **`LudoGame.kt`** | Token stack hit-testing passed `tokIdx` without `% 4` normalization and path rendering/bounds mis-indexed home column steps (`pos in 51..55`), causing `IndexOutOfBoundsException` on tap/draw. | Normalized `tokIdx % 4` when indexing player tokens and clamped/mapped `pos in 51..55` home column steps safely. |
| 2 | **`StarHalmaGame.kt`** | 121-node Chinese Checkers star layout helper miscalculated row/column coordinate indexing for outer star tips during responsive resize/draw. | Corrected the 121-node star geometry mapping and bounds clamping across narrow and unfolded viewports. |
| 3 | **`OrbitWormGame.kt`** | Post-loop AI death/orb food spawn mutated `foods` (`ArrayList`) via `foods.add(...)` while iterating or right around iterator cleanup, triggering `ConcurrentModificationException`. | Deferred post-loop food spawns cleanly outside the active `foods` iterator loop. |
| 4 | **`TubeSortGame.kt`** | Recursive `generateLevel()` retry when a random shuffle remained solved could recurse unboundedly and throw `StackOverflowError`. | Replaced recursive retry with a bounded iterative loop (`25` attempts × `shuffleSteps * 6` guard) using `Random.Default`. |
| 5 | **`DotsAndBoxesGame.kt`** | Vertical/box adjacency checks iterated column indices without guarding `c < 4` on the right edge, causing `IndexOutOfBoundsException` on right-column taps. | Added `c < 4` bounds guards on box adjacency checks (`boxHas3SidesAfterV`, `boxOwners`, `isBoxComplete`). |
| 6 | **`PartyRoomEngine.kt`** | `spygrid` room state inspection/rendering during the `waiting` phase assumed the 25-card board was already initialized before game start. | Guarded `spygrid` `waiting`-phase state serialization and action handling before board generation. |

---

## 4. AirMesh HTTP / WebSocket Party End-to-End Verification (`8 / 8 PASS`)

`AirMeshPartyPlaytestTest` verified live HTTP `:8080` + RFC 6455 WebSocket `:8081` end-to-end loops for the portal and all 7 party cartridges:
1. **HTTP Portal Cartridge & Room Creation:** `/api/games`, all 7 cartridge entries, `/api/rooms`, and room creation.
2. **`impostor` (Impostor Air):** Bot auto-fill, task completion, body report/meeting, vote ejection, and clean restart.
3. **`sketch` (Sketch Rush):** Word secrecy, live stroke relay, speed-guess scoring, round advancement, and restart.
4. **`telephone` (Broken Phone):** Prompt → draw → guess chain transitions, comic-strip reveal, and restart.
5. **`spygrid` (Spy Grid):** Role selection, clue/guess turns, win detection, and restart.
6. **`bombword` (Bomb Word):** Syllable matching, life loss, winner detection, and restart.
7. **`bluff` (Bluff Clash):** Prompt submission, head-to-head voting across all 3 rounds, scoring, and restart.
8. **`mafia` (Nightfall Mafia):** Night/dawn/day phases, chat, voting elimination, and restart.

---

## 5. Full 89-Flagship Self-Play Telemetry

All 89 flagship games passed `240` frames (`180` EASY + `60` INSANE) across `FoldCover` (`904×2316`), `FoldUnfolded` (`1812×2176`), and `FoldLandscape` (`2176×1812`) with `0` NaNs and `0` crashes:

| # | ID | Name | Category | Type | Frames | Gestures | Canvas Draws | GL Draws | NaNs | Status |
|---:|---|---|---|---|---:|---:|---:|---:|---:|---|
| 1 | `runner3d` | Sky Dash 3D | 3D | 3D | 240 | 20 | 171 | 40696 | 0 | PASS |
| 2 | `arena3d` | Monster Arena 3D | 3D | 3D | 240 | 20 | 210 | 1456 | 0 | PASS |
| 3 | `ludo3d` | Ludo 3D | 3D | 3D | 240 | 20 | 210 | 21228 | 0 | PASS |
| 4 | `doubleup3d` | Double Up 3D | 3D | 3D | 240 | 20 | 255 | 2428 | 0 | PASS |
| 5 | `racer3d` | Nitro Highway 3D | 3D | 3D | 240 | 20 | 720 | 34404 | 0 | PASS |
| 6 | `helix3d` | Helix Tower 3D | 3D | 3D | 240 | 20 | 174 | 19276 | 0 | PASS |
| 7 | `stack3d` | Stack Spire 3D | 3D | 3D | 240 | 20 | 201 | 632 | 0 | PASS |
| 8 | `flight3d` | Ace Canyon 3D | 3D | 3D | 240 | 20 | 570 | 12200 | 0 | PASS |
| 9 | `horde3d` | Horde Zero 3D | 3D | 3D | 240 | 20 | 396 | 10164 | 0 | PASS |
| 10 | `archer3d` | Vault Archer 3D | 3D | 3D | 240 | 20 | 660 | 6344 | 0 | PASS |
| 11 | `brawl3d` | Brawl Pods 3D | 3D | 3D | 240 | 20 | 750 | 8784 | 0 | PASS |
| 12 | `kart3d` | Apex Kart 3D | 3D | 3D | 240 | 20 | 1050 | 9516 | 0 | PASS |
| 13 | `driftedge3d` | Drift Edge 3D | 3D | 3D | 240 | 20 | 230 | 38004 | 0 | PASS |
| 14 | `hilltorque` | Hill Torque | Action | 2D | 240 | 22 | 1622 | 0 | 0 | PASS |
| 15 | `chess8` | Chess | Board | 2D | 240 | 22 | 5167 | 0 | 0 | PASS |
| 16 | `monopoly` | Air Property | Board | 2D | 240 | 22 | 2885 | 0 | 0 | PASS |
| 17 | `uno` | Color Cards | Board | 2D | 240 | 20 | 1646 | 0 | 0 | PASS |
| 18 | `carrom` | Carrom Board | Board | 2D | 240 | 20 | 1440 | 0 | 0 | PASS |
| 19 | `ludo` | Ludo | Board | 2D | 240 | 20 | 6510 | 0 | 0 | PASS |
| 20 | `snakes` | Snake & Ladder | Board | 2D | 240 | 20 | 6870 | 0 | 0 | PASS |
| 21 | `chinese` | Star Halma | Board | 2D | 240 | 20 | 7557 | 0 | 0 | PASS |
| 22 | `dominoes` | Dominoes | Board | 2D | 240 | 22 | 2676 | 0 | 0 | PASS |
| 23 | `yahtzee` | Dice Poker | Board | 2D | 240 | 22 | 2098 | 0 | 0 | PASS |
| 24 | `backgammon` | Backgammon | Board | 2D | 240 | 22 | 2910 | 0 | 0 | PASS |
| 25 | `gomoku` | Five in a Row | Board | 2D | 240 | 20 | 1503 | 0 | 0 | PASS |
| 26 | `sorrychase` | Sorry Chase | Board | 2D | 240 | 20 | 2010 | 0 | 0 | PASS |
| 27 | `mystery` | Air Mystery | Board | 2D | 240 | 20 | 810 | 0 | 0 | PASS |
| 28 | `riskmini` | World Conquest | Board | 2D | 240 | 20 | 2100 | 0 | 0 | PASS |
| 29 | `chess` | Mini Chess | Board | 2D | 240 | 20 | 2800 | 0 | 0 | PASS |
| 30 | `checkers` | Checkers | Board | 2D | 240 | 20 | 3648 | 0 | 0 | PASS |
| 31 | `reversi` | Reversi | Board | 2D | 240 | 20 | 2685 | 0 | 0 | PASS |
| 32 | `mancala` | Mancala | Board | 2D | 240 | 22 | 1500 | 0 | 0 | PASS |
| 33 | `battleship` | Sea Battle | Board | 2D | 240 | 22 | 4576 | 0 | 0 | PASS |
| 34 | `connect4` | Connect Four | Board | 2D | 240 | 20 | 1500 | 0 | 0 | PASS |
| 35 | `doubleup` | Double Up! | Viral | 2D | 240 | 20 | 1350 | 0 | 0 | PASS |
| 36 | `skydash` | Sky Dash | Arcade | 2D | 240 | 22 | 980 | 0 | 0 | PASS |
| 37 | `stack` | Tower Stack | Viral | 2D | 240 | 22 | 519 | 0 | 0 | PASS |
| 38 | `helix` | Spiral Bounce | Viral | 2D | 240 | 22 | 300 | 0 | 0 | PASS |
| 39 | `knifethrow` | Knife Hit | Viral | 2D | 240 | 20 | 1202 | 0 | 0 | PASS |
| 40 | `colorjump` | Color Switch | Viral | 2D | 240 | 20 | 2402 | 0 | 0 | PASS |
| 41 | `fruitninja` | Neon Slice | Viral | 2D | 240 | 22 | 299 | 0 | 0 | PASS |
| 42 | `crossy` | Hop Lane | Viral | 2D | 240 | 22 | 1148 | 0 | 0 | PASS |
| 43 | `piano` | Beat Tiles | Viral | 2D | 240 | 20 | 488 | 0 | 0 | PASS |
| 44 | `slither` | Orbit Worm | Viral | 2D | 240 | 20 | 11741 | 0 | 0 | PASS |
| 45 | `bounce` | Gravity Flip | Viral | 2D | 240 | 22 | 1194 | 0 | 0 | PASS |
| 46 | `colorsort` | Tube Sort | Viral | 2D | 240 | 22 | 1986 | 0 | 0 | PASS |
| 47 | `impostor` | Impostor Air | Viral | PartyWeb | 240 | 20 | 210 | 0 | 0 | PASS |
| 48 | `sketch` | Sketch Rush | Viral | PartyWeb | 240 | 20 | 210 | 0 | 0 | PASS |
| 49 | `telephone` | Broken Phone | Viral | PartyWeb | 240 | 20 | 210 | 0 | 0 | PASS |
| 50 | `spygrid` | Spy Grid | Viral | PartyWeb | 240 | 20 | 210 | 0 | 0 | PASS |
| 51 | `bombword` | Bomb Word | Viral | PartyWeb | 240 | 20 | 210 | 0 | 0 | PASS |
| 52 | `bluff` | Bluff Clash | Viral | PartyWeb | 240 | 20 | 210 | 0 | 0 | PASS |
| 53 | `mafia` | Nightfall Mafia | Viral | PartyWeb | 240 | 20 | 210 | 0 | 0 | PASS |
| 54 | `trivia` | Quiz Clash | Party | 2D | 240 | 20 | 631 | 0 | 0 | PASS |
| 55 | `flagquiz` | Flag Dash | Party | 2D | 240 | 20 | 570 | 0 | 0 | PASS |
| 56 | `mathduel` | Math Blitz | Party | 2D | 240 | 20 | 510 | 0 | 0 | PASS |
| 57 | `wordle` | Five Guess | Party | 2D | 240 | 22 | 2745 | 0 | 0 | PASS |
| 58 | `wordscramble` | Word Scramble | Party | 2D | 240 | 22 | 1181 | 0 | 0 | PASS |
| 59 | `hangman` | Hangman | Party | 2D | 240 | 22 | 2105 | 0 | 0 | PASS |
| 60 | `reaction` | Quick Draw | Party | 2D | 240 | 22 | 274 | 0 | 0 | PASS |
| 61 | `highlow` | High or Low | Party | 2D | 240 | 20 | 570 | 0 | 0 | PASS |
| 62 | `rps` | Rock Paper Scissors | Party | 2D | 240 | 20 | 1110 | 0 | 0 | PASS |
| 63 | `memory` | Memory Match | Puzzle | 2D | 240 | 22 | 1770 | 0 | 0 | PASS |
| 64 | `tictactoe` | Tic-Tac-Toe | Classic | 2D | 240 | 20 | 620 | 0 | 0 | PASS |
| 65 | `dots` | Dots & Boxes | Classic | 2D | 240 | 20 | 2296 | 0 | 0 | PASS |
| 66 | `monsters` | Monster Wave | Action | 2D | 240 | 20 | 3001 | 0 | 0 | PASS |
| 67 | `galaga` | Alien Wing | Action | 2D | 240 | 22 | 4398 | 0 | 0 | PASS |
| 68 | `asteroids` | Star Blaster | Action | 2D | 240 | 20 | 1710 | 0 | 0 | PASS |
| 69 | `pinball` | Mini Pinball | Arcade | 2D | 240 | 22 | 873 | 0 | 0 | PASS |
| 70 | `pong` | Air Pong | Arcade | 2D | 240 | 20 | 754 | 0 | 0 | PASS |
| 71 | `dino` | Sky Dino | Arcade | 2D | 240 | 22 | 1246 | 0 | 0 | PASS |
| 72 | `doodle` | Cloud Jump | Arcade | 2D | 240 | 22 | 758 | 0 | 0 | PASS |
| 73 | `bricks` | Brick Breaker | Arcade | 2D | 240 | 20 | 994 | 0 | 0 | PASS |
| 74 | `flappy` | Flappy Plane | Arcade | 2D | 240 | 20 | 670 | 0 | 0 | PASS |
| 75 | `whack` | Whack-a-Bot | Arcade | 2D | 240 | 22 | 712 | 0 | 0 | PASS |
| 76 | `aimtrainer` | Target Tap | Arcade | 2D | 240 | 22 | 364 | 0 | 0 | PASS |
| 77 | `snake` | Snake | Classic | 2D | 240 | 20 | 1635 | 0 | 0 | PASS |
| 78 | `blockdrop` | Block Fit | Classic | 2D | 240 | 20 | 1890 | 0 | 0 | PASS |
| 79 | `bubbleshoot` | Bubble Pop | Puzzle | 2D | 240 | 20 | 3516 | 0 | 0 | PASS |
| 80 | `g2048` | 2048 | Puzzle | 2D | 240 | 22 | 1264 | 0 | 0 | PASS |
| 81 | `sudoku` | Sudoku | Puzzle | 2D | 240 | 22 | 5640 | 0 | 0 | PASS |
| 82 | `minesweeper` | Minesweeper | Puzzle | 2D | 240 | 20 | 3506 | 0 | 0 | PASS |
| 83 | `mastermind` | Code Breaker | Puzzle | 2D | 240 | 20 | 3330 | 0 | 0 | PASS |
| 84 | `maze` | Maze Runner | Puzzle | 2D | 240 | 22 | 4009 | 0 | 0 | PASS |
| 85 | `slide15` | 15 Puzzle | Puzzle | 2D | 240 | 22 | 1200 | 0 | 0 | PASS |
| 86 | `lightsout` | Lights Out | Puzzle | 2D | 240 | 22 | 1276 | 0 | 0 | PASS |
| 87 | `simonsays` | Pattern Pulse | Puzzle | 2D | 240 | 22 | 574 | 0 | 0 | PASS |
| 88 | `nim` | Matchsticks | Classic | 2D | 240 | 20 | 2340 | 0 | 0 | PASS |
| 89 | `blackjack` | 21 Royale | Classic | 2D | 240 | 22 | 1170 | 0 | 0 | PASS |
