// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package com.airgames.games.packs

import com.airgames.games.GameInfo

/**
 * Generates 1,000 unique, playable game variants per category (8 × 1,000 = 8,000 entries!)
 * using zero-bloat parameterized engines. Entries are computed lazily on demand so RAM stays tiny.
 */
object PackCatalog {
    const val PER_CATEGORY = 1000
    val CATEGORIES = listOf("3D", "Viral", "Board", "Party", "Action", "Arcade", "Classic", "Puzzle")

    private val PREFIX = mapOf(
        "3D" to arrayOf("Hyper", "Orbit", "Apex", "Solar", "Cyber", "Nitro", "Prism", "Nebula", "Aero", "Quantum"),
        "Viral" to arrayOf("Mega", "Ultra", "Pop", "Neon", "Turbo", "Snap", "Flip", "Glow", "Rush", "Vibe"),
        "Board" to arrayOf("Royal", "Grand", "Crown", "Noble", "Classic", "Summit", "Emerald", "Golden", "Imperial", "Atlas"),
        "Party" to arrayOf("Blitz", "Jolt", "Spark", "Zing", "Burst", "Boom", "Frenzy", "Hype", "Wild", "Flash"),
        "Action" to arrayOf("Nova", "Blade", "Storm", "Pulse", "Strike", "Titan", "Rogue", "Laser", "Fury", "Shadow"),
        "Arcade" to arrayOf("Pixel", "Retro", "Jet", "Star", "Comet", "Dash", "Boost", "Orbit", "Drift", "Arcade"),
        "Classic" to arrayOf("Prime", "Pure", "Silver", "Bronze", "Timeless", "Amber", "Slate", "Velvet", "Mint", "Ivory"),
        "Puzzle" to arrayOf("Logic", "Cube", "Zen", "Mind", "Nexus", "Cipher", "Grid", "Shift", "Spark", "Flux")
    )

    private val NOUN = mapOf(
        "3D" to arrayOf("Canyon", "Tunnel", "Drift", "Voyage", "Spire", "Ring", "Skyway", "Stratos", "Flight", "Core"),
        "Viral" to arrayOf("Drop", "Bounce", "Slide", "Tap", "Stack", "Swirl", "Chain", "Loop", "Beat", "Twist"),
        "Board" to arrayOf("Quest", "Arena", "Domain", "Keep", "Realm", "Table", "Court", "Match", "Duel", "Trial"),
        "Party" to arrayOf("Bash", "Rally", "Sprint", "Jam", "Fever", "Chaos", "Round", "Battle", "Quiz", "Buzz"),
        "Action" to arrayOf("Wave", "Siege", "Squad", "Assault", "Raid", "Zone", "Orbit", "Guard", "Force", "Ops"),
        "Arcade" to arrayOf("Run", "Hop", "Chase", "Blast", "Flip", "Glide", "Dodge", "Spin", "Zoom", "Arcade"),
        "Classic" to arrayOf("Challenge", "Legacy", "Series", "Round", "Suite", "Mode", "Set", "Cup", "Tour", "Play"),
        "Puzzle" to arrayOf("Matrix", "Fold", "Decode", "Tile", "Link", "Maze", "Vault", "Lock", "Solve", "Node")
    )

    private val MODE = arrayOf("Blitz", "Rush", "Pro", "Zen", "Turbo", "Max", "Mini", "Ultra", "X", "Prime")

    private val BASE_COLOR = mapOf(
        "3D" to 0xFFFF7A00.toInt(),
        "Viral" to 0xFFFF006E.toInt(),
        "Board" to 0xFF2B9348.toInt(),
        "Party" to 0xFF5E60CE.toInt(),
        "Action" to 0xFFE63946.toInt(),
        "Arcade" to 0xFF00B4D8.toInt(),
        "Classic" to 0xFF3A86FF.toInt(),
        "Puzzle" to 0xFF9B5DE5.toInt()
    )

    /** Builds a single playable [GameInfo] for [category] and index `0 until 1000`. */
    fun build(category: String, index: Int): GameInfo {
        val prefixes = PREFIX[category] ?: PREFIX["Arcade"]!!
        val nouns = NOUN[category] ?: NOUN["Arcade"]!!
        val p = prefixes[index % 10]
        val n = nouns[(index / 10) % 10]
        val m = MODE[(index / 100) % 10]
        val num = index + 1
        val title = "$p $n $m"
        val difficulty = 1 + (index % 5)
        val speedMult = 0.85f + (index % 12) * 0.10f
        val gridSize = when (category) {
            "Action", "Arcade", "Viral" -> 3 + (index % 4)
            else -> 3 + (index % 4)
        }
        val target = when (category) {
            "3D" -> 8 + (index % 18) * 2
            "Puzzle", "Board", "Classic" -> 4 + (index % 10)
            else -> 12 + (index % 15) * 4
        }
        val col = shiftHue(BASE_COLOR[category] ?: 0xFF4F8CFF.toInt(), (index * 19) % 360f)
        val seed = (category.hashCode() * 31) xor (num * 2654435761L).toInt()
        val tagline = "#$num · Lv$difficulty · Goal $target"

        val spec = PackSpec(
            id = "pk_${category.lowercase()}_$num",
            name = title,
            tagline = tagline,
            category = category,
            color = col,
            seed = seed,
            speedMult = speedMult,
            gridSize = gridSize,
            target = target,
            difficulty = difficulty
        )

        return GameInfo(
            id = spec.id,
            name = title,
            tagline = tagline,
            color = col,
            singlePlayer = true,
            multiPlayer = false,
            maxPlayers = 1,
            category = category
        ) { app, session ->
            when (category) {
                "3D" -> Pack3DGame(app, session, spec)
                "Action", "Arcade" -> ActionPackGame(app, session, spec)
                "Party", "Viral" -> if (index % 2 == 0) ReflexPackGame(app, session, spec) else ActionPackGame(app, session, spec)
                else -> GridPackGame(app, session, spec)
            }
        }
    }
}
