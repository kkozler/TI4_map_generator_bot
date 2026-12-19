**Proposal: built-in combat odds calculator**

I'd like to build combat odds into the bot and want a sanity check before writing code. Full design doc: <link to DESIGN.md on branch>

**Why:** We all tab out to ti4battle mid-game and re-type both fleets by hand — and it only covers base + PoK (+ some TE). The bot already knows both fleets, every tech, every unlocked leader, and every declared combat mod. It can answer "what are my odds?" in one click, for **any** content the bot supports — DS, franken, absol, all homebrew — because our content is data (`combat_modifiers.json`, unit JSON), not hardcoded rules.

**How:**
- **Private battle planner** as the primary surface: pick a target tile, the defender auto-seeds from real occupants + public modifiers, tweak your attacking fleet, get odds. Fully hypothetical and pre-activation, zero public footprint — nobody sees you shopping for a fight.
- Secondary buttons on the movement flow and combat start message (composition/retreat decisions).
- Monte Carlo engine (~30–60ms per request) built directly on `CombatStatsService` / `CombatModHelper` / `CombatUnitSelectionHelper` — the same pipeline real dice rolls use, so homebrew coverage is inherited for free and the sim can't drift from actual rolls. Anything it can't model gets listed in the reply, not silently ignored.
- Opponent is modeled from **public info only** — never their hand, so odds shifts can't leak hidden cards.
- Entirely read-only (`save=false` handlers); no game-state risk.

**Two questions before I invest:**
1. Any prior attempts, existing plans, or constraints I should know about?
2. Should this sit behind a game setting, or be on for everyone?
