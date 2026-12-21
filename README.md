# Air Games 3D ✈️

Ultra-lightweight **true OpenGL ES 3D** & offline party/arcade game platform for Android — built for airplanes, trains, road trips, and anywhere without internet.

**v1.0.0** includes **62 playable offline games** (**6 hardware-accelerated OpenGL ES 2.0 3D games**, **23 offline hotspot multiplayer games**) in a tiny signed APK with **zero external engines or dependencies**.

## 3D Showcase (`com.airgames.engine3d`)
Built on a custom zero-dependency OpenGL ES 2.0 engine (`Gl3d.kt` + `Game3D.kt`) featuring Blinn-Phong diffuse + specular + Fresnel rim lighting, exponential atmospheric distance fog, procedural 3D meshes, and transparent HUD overlays at native 60/120 fps:
| Game | Description |
|---|---|
| **Sky Dash 3D** | 3-lane 3D endless city runner with moving subway trains, barriers, arches & spinning gold coins |
| **Double Up 3D** | Glossy 3D cube drop-and-merge (2→4→8→16...) with 10-theme Game Maker & particle bursts |
| **Turbo Drift 3D** | Neon highway traffic racer with custom 3D sports cars, banking camera & near-miss bonuses |
| **Helix Tower 3D** | Rotating 3D spiral tower with extruded ring wedges, hazards & smash-combo charge |
| **Stack Spire 3D** | Specular 3D slicing tower builder with real 3D tumbling debris & shifting sky colors |
| **Air Canyon 3D** | Signature 3D jet flight game — steer & bank through glowing canyon rings |

## All 62 Games (v1.0.0)
- **3D** (6): Sky Dash 3D, Double Up 3D, Turbo Drift 3D, Helix Tower 3D, Stack Spire 3D, Air Canyon 3D
- **Viral** (11): Double Up! *(MP + 10-theme Maker)*, Tower Stack, Spiral Bounce, Knife Hit, Color Switch, Neon Slice, Hop Lane, Beat Tiles, Orbit Worm, Gravity Flip, Tube Sort
- **Board** (8): Ludo *(MP 4P)*, Snake & Ladder *(MP 4P)*, Mini Chess *(MP 2P)*, Checkers *(MP 2P)*, Reversi *(MP 2P)*, Mancala *(MP 2P)*, Sea Battle *(MP 2P)*, Connect Four *(MP 2P)*
- **Party** (9): Quiz Clash *(MP 4P)*, Flag Dash *(MP 4P)*, Math Blitz *(MP 4P)*, Five Guess *(MP 4P)*, Word Scramble *(MP 4P)*, Hangman *(MP 4P)*, Quick Draw *(MP 4P)*, High or Low *(MP 4P)*, Rock Paper Scissors *(MP 2P)*
- **Action** (3): Monster Wave, Alien Wing, Star Blaster
- **Arcade** (9): Sky Dash, Mini Pinball, Air Pong *(MP 2P)*, Sky Dino, Cloud Jump, Brick Breaker, Flappy Plane, Whack-a-Bot, Target Tap
- **Classic** (6): Tic-Tac-Toe *(MP 2P)*, Dots & Boxes *(MP 4P)*, Matchsticks *(MP 2P)*, 21 Royale, Block Fit, Snake
- **Puzzle** (10): Memory Match *(MP 4P)*, Bubble Pop, 2048, Sudoku, Minesweeper, Code Breaker, Maze Runner, 15 Puzzle, Lights Out, Pattern Pulse

## Download & Install
Download `AirGames.apk` from the latest [GitHub Release](https://github.com/aBITnav/air-games/releases), open on Android, and install!

Or build locally:
```bash
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```
