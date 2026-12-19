# Combat Odds Calculator — Design

**Status:** Draft — not yet discussed with maintainers
**Author:** Keegan Kozler
**Last updated:** 2026-07-24

A bot-side Monte Carlo combat simulator that gives players win/draw/loss odds and expected
survivors for an upcoming or in-progress combat, using the same unit stats and modifier
pipeline the bot already uses to roll real dice.

---

## Motivation

Players routinely leave Discord to use external calculators (e.g. [ti4battle.com](https://ti4battle.com)),
and re-entering fleet compositions by hand is tedious and error-prone. Those tools also only
cover base + PoK (+ some Thunder's Edge) content. The bot already knows both fleets, every
researched tech, every unlocked leader, and every combat modifier currently declared — it can
answer "what are my odds?" with one button press, for **any** content the bot supports.

**The primary use case is pre-move**: "what combat would ensue if I moved *this* set of ships
into *that* system?" — answered during movement planning, before the move is committed. Two
secondary use cases fall out of the same engine: mid-combat odds ("do I keep fighting?") and
what-if toggles ("is Morale Boost worth playing here?").

## Why bot-side, not an integration with ti4calc

ti4calc (the open-source engine behind ti4battle.com) was evaluated as an integration target. The mismatch is structural:

| | ti4calc | AsyncTI4 bot |
|---|---|---|
| Factions | ~30, hardcoded in a TypeScript union | 200+ across 22 data files (DS alone is 34) |
| Unit stats | Fixed `UnitType` enum | Data-driven `UnitModel` JSON (20+ files; absol redefines 34 units) |
| Abilities | Hand-coded effect list per faction | Data-driven `combat_modifiers.json` + homebrew files |
| Franken | Not representable | First-class mode |

Any bridge would need a representability check that fails for a large share of real async games
(DS, franken, absol, Project Pi, ...), plus a permanently-maintained ID mapping between two
independently evolving rule engines. Silently approximating unsupported content would present
wrong odds as authoritative — worse than no feature.

Because homebrew in the bot is *data*, a simulator built on the bot's own combat pipeline
inherits nearly the entire content range for free, and keeps working when new content JSON is
added. ti4calc remains valuable as a **cross-engine test oracle** (see Testing).

## Architecture

Three layers, mirroring the milestones:

```
┌─────────────────────────────────────────────────────────────┐
│ Discord surface: button on combat start message             │
│   → private reply with odds (+ optional hypothetical        │
│     modifier toggles via select menus)                      │
├─────────────────────────────────────────────────────────────┤
│ State mapping: Game/Tile/UnitHolder → SimParticipant         │
│   reuses CombatUnitSelectionHelper (who fights),            │
│   CombatStatsService.getCombatRoundProfile (dice + hit#),   │
│   CombatModHelper (all active modifiers incl. temp mods)    │
├─────────────────────────────────────────────────────────────┤
│ Sim core: Monte Carlo engine (pure Java, RNG injected)      │
│   rounds of: roll → assign hits → sustain/repair → check end │
└─────────────────────────────────────────────────────────────┘
```

Proposed package: `ti4.service.combat.sim`.

### Sim core

- Pure functions over lightweight structs (`SimUnit`: dice count, hit value, sustain flag,
  is-fighter, capacity-irrelevant). No `Game`/`Player` references — makes it fast to clone per
  iteration and trivially testable.
- **Pre-damaged units must be seedable** (a damaged sustainer enters with its sustain already
  spent). The bot tracks this in `UnitHolder.unitsByState` / `Units.UnitState.dmg`; ti4battle
  exposes it as a per-unit input. Also a prerequisite for the Duranium Armor hook.
- The round loop needs **event extension points** (on-death, on-sustain, pre-round,
  post-assignment) so the milestone 7 hook families plug in without restructuring the engine —
  see the parity audit.
- **RNG is injected** (`IntSupplier` / `RandomGenerator` parameter). Production uses a seeded or
  thread-local RNG; tests use scripted sequences.
- Round loop (space combat v1): roll all dice per side → count hits → assign hits
  (heuristic: sustain on highest-value sustainers first, then kill cheapest units first) →
  remove dead → end when a side is empty (both empty in the same round = draw).
- Openers (AFB, space cannon offence/defence, bombardment) are pre-round phases added in a
  later milestone; `combat_modifiers.json` already scopes modifiers per phase via
  `forCombatAbility` (combatround / AFB / SpaceCannonOffence / SpaceCannonDefence / bombardment).
- Output: attacker/defender/draw probabilities + survivor distribution per side, from N
  iterations (default ~30k; runs in milliseconds — but execute off the JDA event thread via the
  existing executor infrastructure).

### State mapping

The mapping layer is deliberately thin: it calls the **same methods the real roll path calls**.

- Participants: `CombatUnitSelectionHelper.collectCombatRoundUnits(tile, unitHolder, player)`.
- Per-unit dice/hit numbers: `CombatStatsService.getCombatRoundProfile(...)` with modifiers from
  `CombatModHelper.getModifiers(...)`, which already merges:
  - permanent play-area sources (techs, unlocked leaders, relics, abilities, agendas) —
    including `CONDITIONAL` modifiers whose conditions are evaluated against the game state;
  - **declared temp mods** (`TemporaryCombatModifierModel` on `Player`, created by the existing
    `applytempcombatmod__` buttons when a player plays e.g. Morale Boost), correctly scoped by
    `persistenceType` (ONE_ROUND / ONE_COMBAT / ONE_TACTICAL_ACTION).
- A consistency test asserts sim profiles == the profiles `CombatRollService` would roll with,
  so the simulator can never silently diverge from real dice.

Precedent: `CombatReplaySideBetPayoutService` already composes these helpers to compute exact
round-one probabilities for combat-contest side bets.

### Mid-combat decisions: declaration, not prediction

The simulator does not guess whether a player will use an ability. It simulates:

1. **What is already declared** — temp mods attached via the existing buttons (free; no new UI).
2. **What-if toggles** — the requester's *own* unplayed options, offered as select menus:
   filter the player's hand / unexhausted techs / ready leaders against `combat_modifiers.json`
   `related` entries (which map modifiers to action cards, techs, leaders, abilities, relics,
   promissory notes). Selecting a toggle re-runs the sim with that modifier included; the reply
   can show a side-by-side ("62% → 71% with Morale Boost"), which directly answers "is this
   card worth playing here?"

Anything affecting combat that has **no** `combat_modifiers.json` entry (abilities implemented
purely as bespoke button flows) is *unmodeled*; the reply lists these by name so the player
knows what the estimate ignores.

**Coverage audit finding (2026-07-23, see `unmodeled-abilities-audit.md`):** the modifier data
layer covers less than expected — 18 of 124 combat-relevant official items, 9 of 128 DS items —
and the gap is *structural*: `combat_modifiers.json` expresses flat die mods and extra dice
only. Hit cancellation, sustain→destruction conversion, mid-combat repair, rerolls, and
pre-combat destruction cannot be data entries; they need **sim-effect hooks** in the engine.
The practical consequence is concentrated in a handful of ubiquitous official effects that the
sim must support natively to be credible: **Direct Hit** (and Dreadnought II's immunity to it),
**Shields Holding**, **Duranium Armor**, **Non-Euclidean Shielding**, and **Assault Cannon**.
These become declared/toggled effects backed by sim logic rather than modifier data (own
milestone below). The long tail (58 official + 63 DS NEEDS-SIM-LOGIC items) stays on the
disclaimer list, shrinking opportunistically.

**ti4battle parity audit (2026-07-23, see `ti4battle-parity.md`):** every user-facing input
ti4battle exposes (88 items + ~54 faction passives) was mapped against this plan's mechanisms.
Result: everything is representable, and the bot auto-derives several inputs ti4battle makes
users enter by hand (galvanize, nebula, damaged counts, Memoria/Cavalry, etc.) — but 47 items
plus 14 faction passives need sim logic beyond the five effects above. They collapse into
**hook families**, distributed across milestones rather than treated one-by-one: opener strips
and assignment rules (Graviton Laser System, Solar Flare, ...) → milestone 3; mapping-time
property strips (sustain denial, PLANETARY SHIELD/BOMBARDMENT removal) and damaged/galvanized
seeding → milestone 2; a generic reroll engine, pre-/per-round hit injection, on-death and
on-sustain triggers, repair, and parameterized hit-cancellation → milestone 7; ground riders
(X-89 ΩΩ, Valkyrie, ...) → milestone 8. Deliberately deferred with a disclaimer: mid-combat
unit injection (Mentak hero class) and low-frequency TE one-offs. Two structural inputs were
plan gaps and are now incorporated: pre-damaged unit seeding, and a per-side sustain-policy
("risk direct hit") toggle bundled with the Direct Hit hook.

Remaining fixed heuristics (same class of assumption ti4battle.com hardcodes behind its
"risk direct hit" toggle): hit-assignment order, always-sustain, no retreats in v1.

## Information hiding — hard rules

1. **The opponent is modeled from public information only**: researched techs, unlocked
   leaders, relics, faction abilities, and temp mods they have already publicly declared this
   combat. The opponent's hand is **never** read by the simulator — otherwise odds shifts leak
   hand contents ("my odds dropped 8%, they must be holding Direct Hit"). If the requester
   wants to assume "they probably have X", that's a manual toggle the requester sets.
2. **Replies are private to the requester** (ephemeral or cards-info-thread pattern), because
   the toggle menu and any what-if results reflect the requester's hidden hand.
3. **Fog of war**: needs explicit review before enabling — even nominally public info (opponent
   techs/leaders) may not be *visible* to the requester in FoW games. Simplest v1 stance:
   disable the button in FoW games.

## Entry points & UX

A critical timing constraint shapes the surfaces: **by the time the tactical action flow has
any movement staged, the attack is already public and paid for.** Activating a system spends a
command token and announces the target; movement assembly posts to `player.getCorrectChannel()`
(the public game channel in standard games). So an odds button inside the movement flow cannot
inform the decision that actually matters — "should I attack at all?" That decision is made
privately, often days before the player's turn in an async game. The primary surface must
therefore be fully hypothetical, with **zero footprint on real game state or public channels**.

### Primary: the private battle planner (pre-activation)

A command/button available to any player at any time, in their private context (cards-info
thread pattern):

1. Requester picks a **target tile** (select menu of visible tiles containing units).
2. **Defender is auto-seeded** from that tile's actual occupants plus their public modifiers —
   this is the drudgery that makes external calculators painful, and the bot does it for free.
3. **Attacker fleet is player-selected, starting empty** (decided by Keegan 2026-07-24,
   superseding this doc's earlier "seeded from a sensible default" sketch — auto-population
   from in/adjacent systems was rejected): the fleet is built with ±1 buttons per owned ship
   type on the planner card, with an explicit `[Simulate]` press. One strictly opt-in
   `[Add nearby ships]` button merges the requester's ships in/adjacent to the target as a
   convenience shortcut; nothing is ever seeded automatically. (Queued enhancement: make the
   shortcut movement-aware — see open questions.)
4. Sim runs; reply stays private. Re-adjust and re-run freely.

Because it is openly hypothetical, it works for every planning question symmetrically: the
prospective attacker ("can I take that system?"), the defender ("can I hold it if they
come?"), and third parties. Nobody learns anything because nobody sees the request.

**v1 enforces no movement legality** — it is an information tool, like ti4battle, and the
player knows what their command tokens and ship ranges allow. Reachability hints are a
possible later refinement, not a launch requirement. (This also keeps the planner useful for
"next round, after I build" questions where legality is undefined anyway.)

UI question resolved (Keegan, 2026-07-24): unit counts are edited with **±1 buttons** per
ship type, paginated via `Buttons.paginateButtons` past ten types; the
modal-with-parsed-text-field candidate was rejected. The reply surface is the requester's
**cards-info thread** — unlike ephemeral interaction replies, its components never expire,
which matters in async games where a planner card may sit idle for days.

Pre-move odds make the pre-combat phases essential, not optional: **space cannon offence**
(including third-party PDS adjacent to the target) and **AFB** fire before combat round 1 and
can swing odds substantially. (`PdsCoverageHelper` looked like reusable coverage logic but is a
display-only parallel implementation feeding the map overlay and website; the sim instead
mirrors the real roll path's collector, `CombatRollService.getUnitsInSpaceCannonOffense`, with
`ButtonHelper.tileHasPDS2Cover`'s participation gates — consistency-tested against the real
spoofed-dice roll payload plus a direct collector-equality oracle.)

### Secondary: in-flow buttons (post-activation)

Same engine, real state instead of hypothetical:

- **Movement flow**: a "Check odds" button alongside movement confirmation, reading
  `game.getTacticalActionDisplacement()`. The target is already public and the CC spent, but
  the *composition* decision is still live — which ships to commit, whether to bring fighters.
  Legality is free here since the player is assembling the real move.
- **Combat start**: `StartCombatService` adds the button to the combat start message
  (`@ButtonHandler("combatOdds_", save = false)`); already-declared temp mods included. Serves
  retreat decisions and both sides equally.

### Later: what-if toggles

The private reply includes select menus for the requester's unplayed options (see above);
each change re-simulates and edits the reply. Applies to all three surfaces.

## Performance & runtime constraints

The MC core is ~30–60ms for 30k iterations (a few hundred RNG calls per iteration over
primitive structs) — negligible next to map image rendering. The constraints are about running
inside a shared bot process, not raw compute:

1. **Never clone game objects per iteration.** Build `CombatRoundProfile`s once per request;
   the per-iteration state is small primitive arrays. (ti4calc deep-clones its battle instance
   every iteration — that, not the dice math, is why it needs web workers.)
2. **Extract synchronously, simulate asynchronously.** The button handler builds sim inputs on
   the event thread (same discipline as other handlers, and it removes all shared mutable state
   with concurrent game mutations), then the pure MC loop runs on the existing executor
   infrastructure. `deferReply(ephemeral)` immediately; edit the reply when done.
3. **Guardrails against amplification**: hard iteration cap (constant, default 30k), short
   per-user cooldown on what-if re-simulation, single-threaded per request (don't steal cores
   from image rendering).
4. **RNG**: `RandomGenerator`/`SplittableRandom` — uncontended and seedable for tests.

## Testing strategy

Hand-computing expected odds for many cases is not viable. Instead, decompose so nearly all
bugs live in deterministically-testable code, and use oracles + properties for the rest:

1. **Deterministic layer first.** The state→profile mapping (participation, dice counts, hit
   numbers after modifiers) is deterministic — plain JUnit asserts against known content from
   the data files. This is where homebrew-coverage bugs would live.
2. **Scripted dice.** With an injected scripted RNG, a full multi-round battle is exactly
   deterministic: assert precise end states to test combat *flow* (sustain before deaths,
   assignment order, draw handling) with zero statistics.
3. **Independent exact solver.** A small DP over binomial hit distributions computes exact
   win odds for the plain subset (dice + hit values + sustain, no abilities). Assert Monte
   Carlo agreement within tolerance across a grid of small battles. Different algorithm,
   different failure modes — validates the MC machinery itself.
4. **ti4calc as fixture oracle.** For battles representable in both engines, snapshot
   `getBattleReport` outputs (run once headlessly via tsx) into JSON fixtures; JUnit compares
   within combined statistical tolerance. No Node dependency in CI. Documented-and-accepted
   divergences (hit-assignment heuristics) are recorded next to the fixtures.
5. **Property/metamorphic tests** (cover the homebrew long tail where no oracle exists):
   adding a unit or +1 never lowers that side's odds; mirror ground fleets → equal win rates;
   the same +1 via tech vs action card vs temp mod → identical odds; probabilities sum to 1;
   survivor distributions consistent with win counts.
6. **Non-flaky statistics by construction.** Seeded RNG in tests (consistent with the existing
   `JdaService.testingMode` convention); tolerances derived from binomial standard error
   (n = 100k → stderr ≤ 0.16pp; 5σ band ⇒ false-failure ~1e-6). No retry loops.
7. **Real-game regression corpus.** Combat snapshots extracted from saved games — especially
   DS/franken/absol — run as a smoke suite (no crashes, sane outputs, seeded golden values).
   Longer-term: aggregate calibration check of predicted vs actual hit rates using the bot's
   recorded roll data (DiceLuck machinery) — a periodic validation study, not a CI gate.

## Milestones

Each milestone is a coherent, reviewable PR with tests green.

| # | Milestone | Done when |
|---|---|---|
| 1 | **Sim core** — space combat rounds, stats+modifiers only, RNG injected | Scripted-dice flow tests pass; MC agrees with exact solver on a battle grid; property tests pass |
| 2 | **State mapping** — `Game`/`Tile` → sim participants, plus the hypothetical-state builder (arbitrary attacker composition vs a real tile's defenders); seeds damaged/galvanized unit state; applies mapping-time property strips (sustain denial, shield/bombardment removal) | Consistency test vs `CombatRollService` profiles passes for a corpus incl. homebrew content; hypothetical states match real ones when compositions coincide |
| 3 | **Space combat openers** — space cannon offence (incl. third-party shooters, via a read-only mirror of `CombatRollService.getUnitsInSpaceCannonOffense` with `tileHasPDS2Cover`'s gates; `PdsCoverageHelper` is display-only and not involved) + AFB, incl. opener-modifying effects (Graviton Laser System, assignment rules; socially-enforced blocks like Solar Flare are documented divergences) | Opener phases match exact-solver extensions; pre-move odds are credible |
| 4 | **Private battle planner** — target-tile picker, auto-seeded defender, player-selected attacker (±1 buttons from an empty fleet), private replies in the cards-info thread | A player can get odds for a hypothetical assault in a real test game with no public footprint |
| 5 | **In-flow buttons** — movement-flow button (via `tacticalActionDisplacement`) + combat-start button | Both buttons return odds + disclaimer list in a real test game |
| 6 | **What-if toggles** — hand/play-area select menus | Toggling a card re-simulates and shows before/after |
| 7 | **Sim-effect hook families** — engine event hooks (pre-/per-round hit injection, parameterized hit cancellation, sustain→destruction + per-side sustain-policy toggle, reroll engine, repair, on-death/on-sustain triggers) covering Direct Hit (+ Dread II immunity), Shields Holding, Duranium Armor, Non-Euclidean Shielding, Assault Cannon, Fire Team, Magen Ω, and the rest of the parity audit's families 2–6 | Each hook family has scripted-dice tests; effects appear as toggles/declarations |
| 8 | **Ground combat** — bombardment, space cannon defence, landing odds, ground riders (X-89 ΩΩ, Valkyrie, Harrow, Blitz, ...) | Ground fixtures pass |
| 9 | **Oracle corpora** — ti4calc fixtures, real-game regression suite | Fixture comparisons in CI; divergences documented |

## Decision log

| Date | Decision | Why |
|---|---|---|
| 2026-07-23 | Bot-side simulator; no runtime ti4calc dependency | Content coverage is structural: bot homebrew is data, ti4calc rules are code |
| 2026-07-23 | Reuse `CombatStatsService`/`CombatModHelper`/`CombatUnitSelectionHelper` as the single source of combat math | Sim can't drift from real dice; homebrew inherited for free |
| 2026-07-23 | Mid-combat choices via declaration (existing temp-mod system) + requester-side what-if toggles | Avoids modeling player decisions; UI already exists for real rolls |
| 2026-07-23 | Opponent = public info only; private replies | Prevents hidden-hand information leaks through odds shifts |
| 2026-07-23 | Monte Carlo (not exact solver) as the product engine | Matches ti4calc's reasoning: exact methods get intractable under complex abilities; MC scales with content |
| 2026-07-23 | Testing via layers: deterministic mapping tests, scripted dice, exact-solver oracle, ti4calc fixtures, properties, CLT-derived tolerances | Correctness without hand-computed expectations; no flaky retries |
| 2026-07-23 | Primary use case is **pre-move** odds ("what if I moved these ships there?"); space cannon offence + AFB promoted to milestone 3 as a consequence | That's the question players actually take to external calculators |
| 2026-07-23 | Primary surface is a **private battle planner** (hypothetical, zero game-state/channel footprint), NOT a button in the tactical action flow | By movement time the attack is public and the CC spent — activation announces the target, and movement assembly posts to the public game channel. The decision the odds must inform happens privately, pre-activation. Movement-flow and combat-start buttons kept as secondary surfaces for composition/retreat decisions |
| 2026-07-23 | Planner enforces no movement legality in v1 | Information tool, not a rules engine; players know their own legal moves; keeps "what about next round?" questions answerable; avoids replicating movement/capacity validation |
| 2026-07-23 | Hooks reframed from 5 bespoke effects to **generic hook families** distributed across milestones 2/3/7/8, after auditing ti4battle's full checkbox surface; SimUnit gains damaged-state seeding; sustain-policy becomes a per-side toggle; engine round loop gets event extension points | ti4battle exposes ~88 user inputs — treating hit-cancel-class effects as an afterthought under-scoped parity; families amortize engine work across many effects (see `ti4battle-parity.md`) |
| 2026-07-24 | **M3 modeling rule**: model exactly what the bot's roll path mechanically enforces, plus *declared* stored-value state (Graviton, Experimental Battlestation); socially-enforced effects (Solar Flare-class decline buttons) and in-roll bespoke effects (Zephyrion nat-10, SWA II infantry kill, raid_formation) are documented divergences, not sim logic | One governing rule ends per-effect relitigating of scope; declared-state-only preserves the information-hiding rules and the sim's zero-footprint guarantee |
| 2026-07-24 | **Volley substrate**: openers are `SimVolley`s with per-shooter dice and optional binding to a combat unit (`boundUnitIndex`; a dead bound shooter rolls nothing), resolved simultaneously per phase from the phase's entry state, with per-volley assignment policies (AFB fighters-only; SCO ships, fighters-last under Graviton — merged per target) | Bound shooters make SCO→AFB ordering exact where it matters (small fleets); simultaneity avoids guessing resolution order among same-window shooters and is provably order-independent under the mapper's per-(phase,target) policy guarantee; the substrate is the extension point M7 opener effects plug into |
| 2026-07-24 | **Fleet editing is ±1 buttons** (user decision, Keegan): a +1/−1 button pair per owned ship type on the planner card, paginated past ten types, with an explicit Simulate press; the modal-with-parsed-text option was rejected | Resolves the doc's open UI question: no free-text parse errors, every press is self-describing, and the grid reuses `Buttons.paginateButtons` instead of new UI machinery |
| 2026-07-24 | **Attacker fleet is player-selected, starting empty** (user decision, Keegan): no automatic seeding from in/adjacent systems; `[Add nearby ships]` exists only as a strictly opt-in shortcut | Supersedes this doc's "seeded from a sensible default" sketch — an auto-seeded fleet answers a question the player didn't ask and obscures what composition the sim actually ran |
| 2026-07-24 | **Message-as-state**: the attacker composition lives in a canonical anchor line inside the planner card itself (`FleetLineCodec`, `**Attacker fleet:** 2 dn, 3 ff`); target position + defender faction ride in component custom_ids (parsed positionally from both ends — faction aliases like `pi_arborec` contain underscores); cooldown timestamps in a loss-tolerant static map; nothing in `Game`/`Player`, ever | Fleets and homebrew asyncIds are unbounded while custom_ids cap at 100 chars; display == store is self-verifying; a bot restart or lease handoff loses nothing; format drift degrades to a documented reset-and-continue fallback |
| 2026-07-24 | **Routing-layer fix**: `ListenerContext.save()` now honors `save = false` for modal and selection handlers (previously only `ButtonContext` guarded it) | Modal/select handlers unconditionally saved — stamping `latestCommand`, rewriting the save file, and rotating an undo snapshot under a READ lock — which would have silently broken the planner's zero-footprint guarantee via its tile-picker select menu; no existing modal/select used `save=false`, so nothing regresses |
| 2026-07-24 | **Inline sim execution** on the handler thread — no async executor hand-off, diverging from this doc's older "extract synchronously, simulate asynchronously" wording | The full compute is ~13 ms at 30k iterations and handlers already run on virtual threads; a deferred hand-off would add machinery without protecting anything. The guardrails (30k hard cap, 5 s per-user Simulate cooldown, 100-unit side ceiling) bound the work instead |
| 2026-07-24 | **In-flow replies go to the presser's cards-info thread** (user decision, Keegan), one new message per press plus an ephemeral pointer; the shared movement/combat message is never repainted | Consistency with the planner surface, and the buttons sit on shared messages with no per-presser card to edit; per-press messages are bounded by the shared 5 s cooldown and double as a composition-comparison log |
| 2026-07-24 | **Openers split per surface**: combat-start odds are combat-rounds-only (`computeCombatRoundsOnly` via `mapSpaceCombat`, with an explicit exclusion note on the card); movement odds run the full openered compute | The combat-start button's primary use is mid-combat retreat decisions — SCO/AFB casualties are already on the board `fromTile` re-reads, so simulating openers again double-counts; pre-move, they haven't fired yet and are the point |
| 2026-07-24 | **Orientation is the real combat's, never the presser's**: attacker slot = a read-only mirror of `StartCombatService.spaceCombatCheck`'s pick (movement: the mover, who is the active player by construction); any game player may press; `combatOdds_` ids carry only the tile position, combatants re-derived live per press | The mapper treats the attacker slot as the active player (Starfall-class synthetics, opener orientation), so slot order is correctness, not labeling — the card disambiguates with faction names and a "(you)" marker instead; two faction aliases in one id are positionally unparseable (`pi_*`), and live re-derivation makes stale button copies (SystemInfo, Refresh Picture) self-healing |
| 2026-07-24 | **Movement attacker = staged displacement (ships only, damage preserved, `"unk"` entries counted) merged with the mover's ships already in the active system; defender = first `defenderCandidates` entry, no picker**. The button rides the `FFCC_` faction-checker prefix, whose raw id matches no registry key — so it runs under the WRITE lock while `save = false` still skips persistence (test-enforced) | Staged units live only in the displacement map until landing, so the merge is double-count-free and `applyDisplacementToActiveSystem` proves `"unk"` units really fight; the first candidate is exactly who the real combat would be against; the WRITE lock makes the displacement read race-free against the web path's map replacement at zero footprint cost |
| 2026-07-25 | **ONE_ROUND modifiers scoped to the first simulated round** (user decision, Keegan): `SimUnit`/`SimUnitGroup` carry `firstRoundHitsOn` beside the steady `hitsOn`; the mapper partitions declared/injected temp mods by persistence and composes both thresholds; volley groups take the first-round threshold (a volley's one roll IS its first round). The consistency oracle now pins the real payload's `effectiveThreshold` against `firstRoundHitsOn`; `ExactCombatSolver` gained a layered un-renormalized round-1 transition, and `ExactOpenerSolver` composes with it transparently | The sim previously applied declared Morale Boost/Fighter Prototype to every round — a shipped M4/M5 divergence that would also have overstated the M6 what-if answer. All 8 declarable data entries are flat DIE_MODs, so only thresholds fork — no dice-count machinery. Stalemate detection stays steady-keyed; a synthetic round-1-only fleet rolls once then draws |
| 2026-07-25 | **What-if carrier = a `SimHypotheticals` component on `SimSideInput`** (`mods` + `gravitonDeclared`), injected in `collectMods` mirroring the two `readDeclaredTempMods` passes (applyToOpponent flip, `forCombatAbility == rollType` filter, ONE_ROUND partition) and threaded through the shooting side's volley specs; a declared mod and the same mod injected hypothetically produce identical group lists (test-pinned) | Per-side carriage makes `OddsRequest`/`compute*` signatures byte-stable, encodes whose options they are (the combat-start presser may be either combatant), and lets M8's opponent-targeted entries (Bunker) plug in with zero rework; hypotheticals wrap Mapper's cached models and never touch `Player` or stored values |
| 2026-07-25 | **Toggle universe keyed per source (relatedType + relatedID), not per modifier alias**: same-named AC copies collapse to one option; the declared-set exclusion blocks only a same-named already-declared action card; offering is composition-independent (a fighter mod with no fighters shows an exactly-equal arrow) | `NamedCombatModifierModel` equality is field-based, so Supercharge + a Morale Boost AC (both `plus1_1round_all`, different names) survive dedup and stack to +2 exactly as two real declarations — alias-keying or alias-level exclusion would wrongly merge or suppress them; a second same-named AC in one window is the only illegal residue. Composition-independence keeps the menu from flapping as the planner fleet is edited |
| 2026-07-25 | **Before/after = two fresh legs from the same live snapshot under common random numbers** (`computeWhatIf` — both legs share one `SplittableRandom` seed); one cooldown acquire covers the pair; numbers are never parsed back from the card | A parsed "before" could pair a stale baseline with a fresh what-if; CRN makes a no-op toggle render exactly-equal numbers (the honest "not worth it here") and sharply cuts delta variance at zero cost |
| 2026-07-25 | **Planner selection is a pending input, symmetric with the fleet**: toggle state lives only in the select menu's default values (read back per press, threaded through every repaint); the computed-for line gains an optional ` ~ what-if: <sorted tokens>` suffix and freshness compares the (fleet, selection ∩ live universe) pair; empty-fleet and cooldown-refused presses persist the selection without burning the cooldown; Simulate is toggle-aware | Message-as-state extends to components — no new persistence; suffix-less computed-for keeps every pre-M6 card parsing and comparing unchanged; refusals that fight the user's click (snap-back) were rejected in favor of the honest stale marker |
| 2026-07-25 | **In-flow what-if selects ride `FFCC_<presser>_` (owner-gated, raw id → WRITE lock, `save=false`) and edit the pressed card in place**; terminal conditions (combat over, tile gone, active system changed, empty movement fleet) append a historical-collapse line and strip components; a movement restage is a live-preview re-render, not an error; spectators' combat-start cards stay componentless | The menu is derived from the presser's hidden holdings, so ownership should be mechanical rather than situational; the movement select re-reads live displacement and needs the M5 WRITE-lock property anyway; collapsed cards keep their M5 role as a comparison log without inviting repeat no-op presses |
| 2026-07-25 | **Graviton Laser System is the one bespoke toggle** (user decision, Keegan: own mods + Graviton; opponent-assumption toggles deferred to M7): offered iff `hasTechReady("gls")`, stored `<faction>graviton` empty, no `tf-justicerrail`, and the surface simulates openers (planner + movement; never combat-start) — injection is `gravitonHolders` membership only | The mapper javadoc promised the toggle with M6 and the injection point is a one-line-per-side membership add; combat-rounds-only surfaces simulate no Space Cannon, so the toggle would be meaningless there; most opponent-held threats (Direct Hit et al.) are not modifier-expressible until M7's hooks, so opponent assumptions wait |

| 2026-07-26 | **M7 scope: space-complete sweep** (user decision, Keegan): every space-relevant effect in parity families 2–6 wired end-to-end (~18 effects — Direct Hit + immunity, Shields Holding, Duranium, Non-Euclidean, Assault Cannon, Emergency Repairs, Reflective Shielding, Courageous, War Funding, Munitions Reserves, Impulse Core, Devotion, Titans agent, Dimensional Splicer, Mentak Ambush, Jol-Nar commander rerolls, Yin flagship wipe, per-side sustain policy); ground-only effects (Fire Team, Magen Ω, Sardakk mech, Valkyrie) get engine-family scripted tests now, surfaces at M8; **opponent-assumption toggles are in** (requester-set, fixed catalog, never derived from the opponent's hand — or hand size); assumptions get a **dedicated second select row** | The alternative tiers (headline-five, headline+riders) were offered and declined; the deferral condition on opponent assumptions ("revisit when the opponent-held threats become simulatable") is exactly met by M7's hooks; the second row was preferred over a merged menu, with the planner freeing a row by shrinking the fleet grid |
| 2026-07-26 | **Engine architecture: no event bus** — a sealed `SimEffect` vocabulary compiled per battle into flat `EffectState`, fixed named micro-phases in a hooked copy of the round loop, and a **dual byte-identity guarantee**: `simulate` dispatches to the textually untouched legacy loop when no hook content exists, AND an equivalence test pins hooked-with-NONE ≡ legacy per seed across the M1 grid so the dispatch can never mask hooked-path drift. All deaths funnel through one `killUnit` (tag checks + trigger queue; no RNG inside — Courageous dice are queued and rolled by the loop). A COMBAT_ALL-policy volley also forces the hooked loop — the legacy assignment switch has no arm for it and would silently drop hits (found in stage 2) | Polymorphic hooks in the hot loop tax every no-effect iteration; the M6 skip-when-empty precedent generalizes; the M1 "event extension points" intent was never implemented, so M7 retrofitted call sites instead |
| 2026-07-26 | **Sustain policy is conditional, not flat**: `AVOID_DIRECT_HIT` skips DH-*vulnerable* sustains only while the opponent has Direct Hit charges remaining; immune units always sustain first (mirrors the real auto-assign's dn2-first block). Direct Hit destroys just-sustained, non-immune ships highest-cost-first through the death funnel; immunity comes from `UnitModel.canBeDirectHit` **after a bounded 20-ship data audit** (15 printed-immunity ships → explicit `false`, incl. the "Spark" Twilight's-Fall rename; 5 vulnerable ships → explicit `true`; the getter had zero live consumers, so the data commit was behavior-safe). Mechs/structures (~172 also missing the flag, incl. beans' ship-mode `iron_mech`/`iron_mech2`) deferred to M8; `pi_yin_flagship` shares the wipe text but is untagged (the real `hasUnit("yin_flagship")` gate wouldn't fire for it either) | A flat never-sustain is a pure handicap when no DH is modeled (ti4calc conditions its riskDirectHit the same way); absence-defaults were wrong in both directions (sdn2/exo2 immune by accident, Saturn Engine II wrongly immune), so only explicit data is trusted |
| 2026-07-26 | **Reroll contract**: volley miss-rerolls consume inline per shooter (mirroring the real Jol-Nar branch, gate incl. the `tf-tacticalbrilliance` twin, applied per rolling player — third-party SCO shooters included); round micro-order is primary A → primary D → War Funding forced re-passes → self-miss passes → reprisal → assignment; War Funding's forced **full-pool** opponent re-pass fires iff `10·realizedHits > Σ dice·(11−hitsOn)` (strict, integer-exact, at the round's active thresholds), its own misses ride the round-1 self pass; SelfReroll budgets are front-loaded (Munitions = ⌊TG/2⌋ rounds, TG snapshot at resolve). A die never rerolls twice per round — a side's miss pass reads its most recent full-pool roll | Deterministic, scripted-dice-testable semantics for the one family with no groundwork; the real card text ("reroll **all** of your opponent's dice") forbids a hits-only re-pass; Lazax's own math drew an AFB-only reroll line that M7 closes |
| 2026-07-26 | **AUTO effects are world-model, both legs**: `SimEffectDetector` emits per-side effects from public state (da, nes, asc with the ≥3-non-fighter-∨-Nekro-FS gate counted from the **sim composition**, ds+wormhole, ambush volleys at unmodified printed combat values with bound shooters, Jol-Nar reroll flags, wipe/immunity/fodder/mech tags); the **start-of-combat family maps only in the openered mapping** — the combat-start surface excludes it exactly as it excludes SCO/AFB (test-pinned), with the card note naming Assault Cannon/Ambush/Splicer. Cards disclose active AUTO content via a `-# Modeled automatically:` line | Public passive abilities need no toggle and change baselines honestly (that is the point of modeling them); firing them on the mid-combat surface would double-count effects already resolved on the board — the M5 openers rule generalized |
| 2026-07-26 | **Toggle layer generalized to a provider registry**: `ToggleOption` carries a sealed contribution (`Mod`\|`Effect`\|`Graviton`\|`Policy` — Policy added for the sustain toggles rather than a token carve-out), Graviton became provider #1 (its three special cases deleted; token `g` unchanged), and modifier options are capped at 25 − offered-bespoke so Direct Hit can never be the dropped option (bespoke options sort by token, keeping `g` last — the M6 pin). Own Direct Hit/Shields Holding are **single count-carrying options** ("Direct Hit ×2", count re-derived live; AC copies counted by display name, covering homebrew twins); the **assumption catalog** is fixed (`o.mb` w/ declared-MB exclusion, `o.dh.1/2`, `o.sh.1/2`, `o.er`, `o.norisk` always; `o.ta`/`o.mr`/`o.dev` public-gated; ×1/×2 fold max-wins) and **hand-independence is test-enforced** (catalog and mapped spec identical for an empty vs full opponent hand). Deliberately excluded: counts >2, `o.rs`/`o.cte` (marginal self-triggered), `o.wf` (PN speculation) | Bespoke booleans per effect don't scale past one; count-per-copy options would bloat the 25-cap for no precision (the greedy in-sim spend makes it illusory); on the assumption side the count IS the assumption, so it stays a visible option level |
| 2026-07-26 | **Baseline = the declared world, always**: the left number is declared temp mods + AUTO effects + always-sustain; the right number is own toggles + assumptions + policy flips in **one** what-if leg under the M6 CRN pairing (one cooldown per pair). Surfaces: planner grid page size 14→10 unconditionally (2 grid rows + nav + own select + assumption select = 5/5; six-ship-type factions like Sol now paginate), assumption selects `simPlannerAssume_`/`FFCC_…_assumeOddsCombat_`/`FFCC_…_assumeOddsMove_` (M6 lock postures), computed-for gains an independent ` ~ assume:` suffix (pre-M7 cards parse unchanged), the odds block gains `-# Assumed for <faction>: … — your assumptions, not information from their hand.`; spectator combat-start cards omit all M7 chrome (the (you)/(them) orientation has no referent); terminal collapse strips both menus | Layered legs blow compute/cooldown/message budgets; assumptions-move-the-baseline hides an assumption's own effect; a state-dependent grid size would change recovered page numbers' meaning across repaints |
| 2026-08-01 | **M8 scope (user decisions, Keegan 2026-07-26)**: all three ground surfaces ship — a ground-combat-start button in the combat thread, a landing-odds preview at the landing-button moment, and a planner ground mode; **ground-complete effect sweep** (~18 effects); ground cards get **full what-if + assumption menu parity** from day one; the planner mode is **integrated** (the existing flow gains target-planet selection, the fleet grid gains infantry/mech rows, staged bombard-capable ships bombard, staged ground forces land, defender planet forces + PDS auto-seeded — one flow, one card with space odds and landing odds) | Mirrors the M7 space-complete precedent; the in-flow-only and combat-start-only tiers were offered and declined; a separate ground planner flow would force users to re-stage forces the space flow already holds |
| 2026-08-01 | **Engine ground mode is explicit, and structures turned out to map as nothing at all**: `SimCombatKind {SPACE, GROUND}` on a new `simulate` overload (existing overloads delegate SPACE; GROUND always dispatches hooked — a named predicate term); `SimPhase.BOMBARDMENT`/`SPACE_CANNON_DEFENSE` are hooked-only phases (`HOOKED_OPENER_PHASES`; the legacy 2-entry array and `simulateLegacy` stayed textually frozen); `GROUND_ALL` assignment = sustain-everything-first then the bot's kill tiers (infantry-class → committed fighters → fodder → mechs, cost-ascending within tier), used by bombardment/SCD/Harrow volleys AND the ground round loop. The planned PDS-as-zero-dice-fodder mapping was **overruled by source verification**: the bot's `shouldProcessUnit` gate (ButtonHelperModifyUnits:522-540) lets hits kill PDS only for Hel-Titan owners — and Hel Titans are `isGroundForce` dice-rolling participants anyway — so plain structures are entirely absent from ground specs and the `STRUCTURE_FODDER` tag/tier remains inert engine vocabulary | An implicit tag-sniffed "groundness" would make dispatch depend on mapper behavior, breaking the M7 exhaustive-predicate doctrine; the fodder premise came from an explorer's over-generalized kill-order reading, and "mirror the real bot exactly" beat the plan's own worked example (which also matches the printed rule: ground hits land on ground forces only) |
| 2026-08-01 | **Printed rule where the bot is manual — four M8 applications**: Planetary Shield blocks bombardment (the live bot enforces NO shield rule anywhere — `BombardmentService.getBombardablePlanets` checks only ownership + the Conventions-of-War cultural exclusion; bypasses modeled: war-sun `disablesPlanetaryShield`, the L1Z1X commander 2RAM as a public passive, the Disable toggle); Harrow is a recurring `END_OF_GROUND_ROUND` bombardment volley ("may" = always-used, resolved after Devotion and before repairs so its sustains block Duranium that round — the bot never automates Harrow at all); SCD hits assign with full mech sustain (the bot has NO SCD auto-assign path — the `spacecannonoffence` mech strip is SCO-only — so the LRR governs); X-89 ΩΩ is `HitMultiplier(2, GROUND_COMBAT_ROUNDS\|BOMBARDMENT)`, a **post-multiply of realized totals** exactly mirroring the bot's `totalHits *= 2` (even-only distribution, variance 4np(1−p) — oracle-pinned against per-die doubling; reprisal hits stay unmultiplied and trigger on the pre-multiplier raw) | The M7 Magen-Ω/Fire-Team precedent: the sim models effects players enforce socially, and discloses divergences loudly (the shield note tells the user the bot itself would let the roll happen); bombardment reuses the bot's ground auto-assign wholesale, so mech sustain/NES ceil/Duranium/Sardakk retaliation all apply to bombardment hits (`triggersOnGroundVolleys` flag, compat-defaulted false so Reflective Shielding is byte-stable) |
| 2026-08-01 | **The planner's landing number is CHAINED (campaign runner), and staged fleets bombard by provenance**: the hooked per-iteration body was extracted (`runIteration`) and `simulateCampaign` runs, per iteration, the space battle then — only on a space win (or no space battle) — the invasion, with bombardment-class shooters **cross-bound to the space attacker's surviving ships** (a contained `VolleyState` overload; space loss/draw ⇒ planet not taken, zero invasion dice; decomposition oracles pin guaranteed-space-win ≡ standalone invasion byte-equal per seed). `SimSideInput` carries a `staged` provenance flag: staged inputs derive bombardment/Blitz shooters (and the war-sun shield bypass) from the **staged composition**; board-read inputs keep the tile scan (in-flow surfaces byte-identical). Kalora-commander adjacent pulls, hive echo, and the Articles mech strip deliberately don't apply to staged fleets | Decoupled landing odds are systematically optimistic exactly when the decision is closest (contested space kills the bombarders); the tile scan under a hypothetical fleet contributed zero bombardment — directly contradicting the settled "staged bombard-capable ships bombard" — and provenance is undecidable from data, hence the explicit flag |
| 2026-08-01 | **Ground toggle/assumption catalogs ride a `CombatScope` parameter** (`kind`, `openersIncluded`, `requesterAttacks`, `planet`; space callers byte-pinned): ground admits modifier scopes {"", `_groundforce_`, `gf`, `mf`} + bespoke `e.ft`/`e.ta`/`e.er`/`e.blitz`/`e.disable`/`e.proxima`/`e.mjets`; Blitz/Disable are a new sealed `Contribution.InvasionFlag` surfaced as `Resolution.invasionOptions()` → `mapInvasion` (no AUTO path — their stored values are transient); Proxima follows the **printed rule** (defender's galvanized count, live-derived; `tf-proxima` = flat 1) with the bot's attacker-galvanized quirk documented; assumptions = `o.mb`/`o.ft`/`o.er`/`o.ta`/`o.bunker` (Bunker verified to reach bombardment composition through the M7 per-side hypothetical-mod carriage — the M7 prediction held). **No sustain-policy options on ground** (no Direct Hit exists there): `e.norisk`/`o.norisk`/DH/SH-family absent, test-pinned; hand-independence test-enforced for the ground catalog | One parameterized gate keeps a single source of truth for cap arithmetic and dedup; a toggle that cannot move numbers fails the M6 honest-menu bar — which is also why `o.bunker` was verified end-to-end (mapped threshold +4) before being offered |
| 2026-08-01 | **Ground surfaces**: planet selection folds into the existing target picker (per-planet invasion entries `inv_<pos>_<planet>`, zero new rows — the budget is exactly 5/5; old values parse unchanged); invasion cards get a parallel `simPlannerInv*` id family with the planet as the second segment (all 558 planet ids underscore-free ≤19 chars, worst id 73/100; the planet does NOT enter the anchor line — freshness stays the M7 triple); the invasion card is ONE `**Odds:** `-anchored block (space lines "(space battle)"-qualified after the marker, joint landing split in "otherwise …" framing, conditional ground survivors) so `extractOddsSection` carries it with zero parser changes; the landing preview simulates the **live committed state** with double-counting handled by disclosure, not detection; the ground-combat-start button is enumerated per contested planet inside `getGeneralCombatButtons`' ground branch (predicate-driven — the method also runs from SystemInfo/map re-renders/automateGroundCombat), rounds-only compute, exclusion note naming Bombardment/SCD/Magen Ω. **Renderer elision shipped first**: all disclosure lines elide past 3 labels ("…, +k more"), closing the shipped M7 overflow seam (planner theoretical worst 2,884→1,969) and every M8 card family is bound-tested ≤2,000 (invasion card worst 1,967; landing card 1,973 after budget-forced exclusivity: Conventions-note > shield-note, landing-scope note XOR blocked note, menu note only while no tokens applied) | The row budget and the 2,000-char cap are the binding constraints everywhere: decision-15's picker fold-in was the only row-free planet selection, ids-not-anchor keeps immutable target identity out of the mutable freshness compare (M4 doctrine), and the bound tests turned M7's "measured but unpinned" overflow seam into a hard invariant |
| 2026-08-02 | **M9 fixture-oracle scope boundary (user decisions 2026-08-01 + plan synthesis)**: ENGINE-tier fixtures test the sim engine + the bot's printed unit data — `Ti4calcFixtureTranslator` builds `SimUnit`s straight from the fixture spec with stats from `Mapper.getUnit`, no `Game`/mapper involved; the mapper's primary oracle remains the real roll path (the M2–M8 spoofed-dice consistency corpora), NOT ti4calc. A 10-fixture PIPELINE tier (`CombatTestHarness.pristinePlayer` — printed-baseline player, no faction/starting techs, commanders/heroes locked — → `CombatSimStateMapper` → engine, with a deterministic `expectedSpec` mapping golden asserted before any statistics) is the one independent oracle on tech-id→effect **data wiring** (`da`→DuraniumArmor, `nes`→NonEuclidean, Sardakk's +1 in `combat_modifiers.json`, `ac2`→sustaining carrier); 7 of the 10 also run at the engine tier, 3 are pipeline-only (`engineComparable: false` + enforced written reason). Faction *modifier* abilities are excluded from the engine tier by design — reproducing them without the mapper is a second implementation that rots. Thunder's Edge is OFFICIAL (`Source.java` groups `thunders_edge` with base/pok/codices — Keegan's correction of the plan's framing), so all 31 ti4calc factions are in scope; ti4calc's homebrew `Neutral` is excluded. Corpus decisions: harness now + saves later (auto-enrolling directory scan), no anonymization tooling | ti4calc restates rules as code, so the engine tier isolates rule semantics; without the pipeline tier every tech-to-effect claim would be restated in the translator's own tables and the suite would agree with itself even if the data JSONs said something else |
| 2026-08-02 | **Fixture statistics are deterministic-after-commit**: ti4calc's engine is unseedable (`Math.random()` direct), so each fixture snapshots one 1,000,000-trial run (raw `BattleReport` counts, per-fixture `ti4calcCommit` pin + same-commit meta-test; regeneration = a deliberate whole-matrix commit); the bot side runs seeded (`SEED_BASE ^ id.hashCode()`) at 100k via direct `CombatSimulator.simulate` (the 30k `CombatOddsService` clamp bypassed; a seeded byte-equal `Ti4calcServiceMirrorTest` guards the mirror). Compared per fixture: win/draw/loss + winner-side survivor-count bins k≥1 (ti4calc records survivors win-conditionally; strings collapse to counts — strip damage markers + `p`, ground counts only `i`/`M`; the `attackerSurvivorCounts[0] == defenderWins + draws` precondition doubles as a round-cap detector), under ONE shared two-sample 5σ Bernstein tolerance (`MonteCarloTolerance`; ~0.84pp at p=.5). Whole-matrix born-failing risk (~5e-3) is paid once at authoring — the committed suite has zero statistical flake; the born-failing procedure (reseed once → investigate → translator fix or `divergence` block, NEVER widen tolerance) is documented in DIVERGENCES §D. Corpus goldens are exact `(attackerWins, defenderWins, draws)` at 2k seeded iterations; refresh is print-only (`-Dcombat.corpus.printGoldens=true` — the test never writes files) | An unseedable oracle plus a seeded subject makes false-failures an authoring-time cost, not a CI tax; one shared tolerance function leaves nowhere to widen a single stubborn case; print-only refresh keeps golden churn a reviewed diff |
| 2026-08-02 | **M9 findings — the oracle earned its keep**: (1) ONE real cross-engine divergence in 51 fixtures: ti4calc's kill selection breaks ties by damage recency, sacrificing the just-damaged unit to keep the older one repairable — visible only under plain Duranium (`space-10`, 69.1% vs ~66.0%, §D `#duranium-armor-kill-order-recency`); adopting the tiebreak is queued as an engine-improvement candidate (production reach + corpus-golden regen, so not an oracle-test side effect). (2) ti4calc's galvanize kill tiebreak (non-galvanized dies first, preserving bonus dice) was absorbed at the translator level by emitting galvanized units last; the opposing sustain tiebreak can't also be satisfied positionally, so galvanized sustainers are guard-refused. (3) The Saar flagship's printed AFB (6×4) and Bastion's 9×1 flagship (its own ti4calc description string says 9x2 — the code and the bot's data agree on ×1) were verified during the faction-passive enumeration; every faction-tier stat line matched bot data exactly. (4) `pipe-10` independently re-derived the M2-era `getUnitModelByTechUpgrade` arbitrary-pick bug (researching `ac2` grants `bsp_sol_carrier2`) and golden-pinned the current behavior | A one-divergence outcome across 51 ability-bearing battles is strong cross-engine evidence for the M1–M8 engine; each finding was source-verified before being classified, per the M8 "overruled by source verification" doctrine |

## Open questions

- [ ] Maintainer buy-in: post this doc to the TI4-Async Discord before milestone 1. Prior art?
      Wanted at all? Behind a game setting?
- [ ] Draw semantics: exact rules for mutual annihilation per combat type/mode.
- [ ] Retreats: v1 fights to the death — is an "assume retreat after round N" toggle worth it later?
- [x] ~~Reply mechanism: ephemeral interaction reply vs cards-info thread~~ — resolved with M4:
      the **cards-info thread**. Ephemeral interaction tokens expire after ~15 idle minutes,
      which breaks re-simulation edits in async games; cards-info thread components route
      through the normal annotation handlers with no expiry.
- [ ] FoW games: disable in v1 (recommended) or scope visible info correctly from the start?
- [ ] Iteration count & compute budget on the production host (default 30k; make it a constant).
- [x] ~~Planner unit-count editing UI: existing unit-picking button flows vs modal with parsed
      text field~~ — resolved by Keegan 2026-07-24: **±1 buttons** per ship type (paginated
      grid); the modal-text option was rejected.
- [ ] Planner scope: attacker-composition-only edits in v1, or also allow editing the defender
      (e.g. "what if they build 2 more fighters before my turn")?
- [ ] `[Add nearby ships]` movement-aware enhancement (requested by Keegan 2026-07-24, not
      scheduled): pull in all requester ships with enough **movement to reach** the target —
      move value vs traversal distance over the real adjacency graph (wormholes/hyperlanes via
      `FoWHelper.traverseAdjacencies`) — instead of only in/adjacent ships. Should account for
      owned move-value upgrades (players' priority models already carry them) and probably
      Gravity Drive's +1; full legality (anomaly effects, command-token blocks, capacity,
      transit rules) stays out of scope per the v1 no-legality stance.
- [x] ~~Enumerate the "unmodeled abilities" disclaimer list~~ — done, see
      `unmodeled-abilities-audit.md`. Follow-ups it surfaced: wire the DS `classified_weapons`
      action card to the existing `classified_weapons_mod` (functional twin of acd2's
      `classified_weapons1` — cheap data fix), and consider the other MODIFIER-EXPRESSIBLE
      quick wins (Strike Wing Ambuscade, DS Shared Misery, Omniscience Field).
- [ ] Upstream bug candidate found during M2 (not sim-specific, report to maintainers):
      `Mapper.getUnitModelByTechUpgrade` resolves tech→unit via `findFirst()` over hash-map
      iteration order with no faction/source filter, so researching e.g. `ac2` as Sol can grant
      the Black Spectrum reskin `bsp_sol_carrier2` (`homebrewReplacesID: sol_carrier2`) instead
      of `sol_carrier2` in a vanilla game. Stats-identical today, but order-dependent and fragile
      as content grows. M9's `pipe-10` independently rediscovered this and golden-pins the
      current `bsp_sol_carrier2` grant — a future fix will fail that expectedSpec golden by name.
- [ ] **Engine-improvement candidate from M9** (2026-08-02): adopt ti4calc's damaged-recency
      kill tiebreak — among equal-cost kill candidates, sacrifice the most recently damaged unit
      so repair effects keep a target (ti4calc does this deliberately; it is strictly better
      play and moved plain-Duranium odds by ~3pp in `space-10`). Engine change with production
      reach: regenerates the corpus goldens and flips the `space-10` divergence fixture back to
      a full comparison. See DIVERGENCES §D `#duranium-armor-kill-order-recency`.
- [ ] **Real-space corpus gap** (M9, 2026-08-02): no checked-in save contains a live space
      combat (two players' ships in one tile), so `RealGameCorpusTest`'s `space:` tier is
      enumerated but unexercised — all space coverage currently comes from the hypothetical
      `planner:` tier. Fix is a data drop (ideally a DS/franken/absol game saved mid-combat),
      two-step flow documented in `src/test/resources/combat-odds/corpus/README.md`.
- [ ] **Third-party influence audit** (requested by Keegan 2026-07-24): enumerate the agents,
      promissory notes, and action cards playable into *someone else's* combat and classify each
      as (a) auto-derived from public state already, (b) works today as a declared temp mod, or
      (c) bespoke — needs a disclaimer entry. An audit session in the style of
      `unmodeled-abilities-audit.md`, feeding M7 scoping and the disclaimer list — not a new
      milestone.
- [ ] Upstream follow-up (report to maintainers): propose extracting a pure unit-selection core
      from `CombatRollService.getUnitsInSpaceCannonOffense` (no `Planet` mutation, no event
      dependency, no active-player keying) so the sim's read-only mirror
      (`SimOpenerSelectionHelper`) and the roll path share one implementation instead of the
      collector-equality oracle guarding a parallel one.
- [ ] Adjacent-PDS gauntlet over an *empty* tile: the movement odds button is gated on a
      defender candidate existing **in** the active system, so moving into an empty tile covered
      only by adjacent PDS2 offers no button even though a "survive the Space Cannon fire" sim
      would be meaningful. The same gap exists in the planner's tile candidacy. Needs a cheap
      "any SCO shooter covers this tile" predicate — or a designated-defender convention for an
      empty tile — before either surface can offer it.
- [ ] M7/M8-adjacent divergences documented in `InFlowOddsService`: staged **allied riders**
      (other colors' units in the displacement map) are skipped with a card notice — the sim
      models exactly two sides; and staged non-ships are dropped, so a staged Nekro flagship's
      ground-force pull-in is not counted. Revisit if M7 gains multi-party support.
- [x] ~~Opponent-assumption what-if toggles ("assume the defender plays Morale Boost")~~ —
      shipped with M7 (2026-07-26): a dedicated assumption select on all three surfaces, fixed
      catalog, `-# Assumed for <faction>:` labeling, hand-independence test-enforced.
- [x] ~~Adversarial-homebrew / overflow hardening for the what-if surfaces~~ — resolved by M8
      stage 1 (2026-08-01): every disclosure line elides past 3 labels ("…, +k more",
      `MAX_DISCLOSURE_LABELS`), and theoretical-worst-case bound tests now pin ALL card families
      under the 2,000 cap through the real render path (space planner 2,884→1,969, combat-start
      2,630→1,757, invasion card 1,967, landing card 2,379→1,973). The M6 cap-drop concern
      (Graviton dropped first past 25 options) was already FIXED in M7.
- [ ] M7 cosmetic/cleanup queue: `terminalCollapseLine` still says "the what-if menu has been
      removed" though collapse now strips both menus (M6 views test pins the literal string);
      the side-attributed volley-fact helpers (`shootsStartOfCombatVolley`/`rerollsVolleyMisses`)
      are duplicated between the planner and in-flow handlers by design — consolidation
      candidate; spectator combat-start cards omit the assumed/auto-modeled chrome entirely
      (the (you)/(them) orientation has no referent for a spectator) — a scoped divergence from
      the "every card discloses AUTO effects" ideal.
- [x] ~~`canBeDirectHit` data completion for non-ships (M8)~~ — resolved by the bounded M8
      data commit (2026-08-01): `iron_mech`/`iron_mech2` get explicit `true` (they sustain in
      space as ships with no printed immunity). `pi_yin_flagship` stays deliberately untagged,
      mirroring the real path's `hasUnit("yin_flagship")` gate (upstream-report candidate). The
      remaining ~170 mech/structure flags are dead data for the sim — ground combat has no
      Direct Hit — so no wider audit was performed.
- [ ] M8 known modeling gaps / cleanup queue (all disclosed on cards or in mapper javadoc):
      Conventions-of-War-abandoned ×3 and Raze ×2 bombardment multipliers are NOT auto-emitted
      even though the abandoned-mode gate is public — `HitMultiplier` renders as "X-89 Bacterial
      Weapon ΩΩ" unconditionally, so emitting them would mislabel cards (display decision
      needed first); disclaimed effects: X-89 base/Ω infantry wipes (unautomated in the bot),
      Stealth Corps (targeted outright destroy — decision-level), Yin Indoctrination, Kalora
      flagship's full-pool bombardment reroll (a `rerollMisses` model would overstate),
      defender-side Harrow (needs coexisting defender ships — near-impossible post-space-combat),
      Meteor Slings, dszelir/Xytheris post-total additives; the Sol-agent `_best_` extra-die
      placement is unspecified in the real roller (map-iteration order — the consistency pin
      was relaxed to placement-independent assertions); `InFlowOddsService.groundCombatCombatants`
      is a TRACKING MIRROR of `StartCombatService.startGroundCombat`'s pair derivation
      (:580-605) — changes there must update the mirror and its test; `LANDING_LEG_NOTE` is
      planner-only by budget (the landing preview's double-count note carries its scope
      information); the M7 `terminalCollapseLine` wording nit and volley-fact helper
      consolidation remain queued.
- [ ] Deliberately excluded assumption-catalog entries, revisit on demand: opponent counts >2
      (ti4battle's ×4 is vestigial), `o.rs`/`o.cte` (marginal self-triggered ACs), `o.wf`
      (Letnev-PN speculation).

## Progress

| Session | Work | State |
|---|---|---|
| 2026-07-23 | Investigated bot + ti4calc, settled architecture and testing strategy, wrote this doc | No code yet. Next: maintainer buy-in, then milestone 1 (plan mode) |
| 2026-07-23 | Committed doc on `combat-odds-design`; drafted Discord pitch (scratchpad); ran coverage audit → sim-effect hooks milestone added; milestone 1 implementation launched in parallel | Pitch awaiting Keegan's post to TI4-Async Discord; audit committed; M1 in flight on `combat-odds-m1-sim-core` |
| 2026-07-23 | **Milestone 1 (sim core) implemented** on branch `combat-odds-m1-sim-core`: `ti4.service.combat.sim` (`SimUnit`, `CombatSimulator`, `CombatSimResult`) — pure MC engine, RNG injected via `RandomGenerator`, sustain-highest-cost-first / kill-cheapest-first assignment, simultaneous fire, mutual elimination = draw, stalemate guard; per-iteration state is primitive-array copies. Tests: scripted-dice flow suite (`ScriptedRandomGenerator`), test-only exact DP solver (`ExactCombatSolver`, keyed on cumulative-damage state; self-tested vs closed-form 1v1) with MC agreement across a 45-battle grid at Bernstein 5σ tolerances, property tests (monotonicity, mirror fairness, probability conservation, survivor/win consistency), perf check (30k iters of 20v20 ≈ 10 ms; 2 s CI bound). 21 tests green | Milestone 1 done. Next: milestone 2 (state mapping `Game`/`Tile` → `SimUnit`, consistency test vs `CombatRollService` profiles) |
| 2026-07-23 | ti4battle parity audit (`ti4battle-parity.md`): all 88 UI inputs + ~54 faction passives mapped to plan mechanisms; 2 structural gaps (damaged seeding, sustain-policy toggle) + 47 hook-missing items folded in as hook families across milestones 2/3/7/8 | Design updated; M1 engine needs damaged-state seeding + event extension points before/at M2 |
| 2026-07-24 | **Milestone 2 (state mapping) implemented** on `combat-odds-m2-state-mapping`: `CombatSimStateMapper` + `SimSideInput` + `SimUnitGroup` in `ti4.service.combat.sim`. Composition mirrors `rollForUnitsWithResult` exactly (profile w/ `includeDisplayOnlyScaling=false`, 9-arg `getModifiers` with the space holder, `getCombinedModifierForUnit`, `_best_`-scope consumption); temp mods via a **read-only replica** of `CombatTempModHelper` (the real helper prunes/consumes player state — unusable in a sim); mapping-time sustain strips mirror `ButtonHelperModifyUnits.getNumberOfSustainableUnits` (Mentak FS, Quietus, smothered, Entropic Scar, Schematics war-sun). `SimUnit` gained `startsDamaged` (damaged sustainers enter at 1 HP, die first among cost-equals; extra dice attach to the group's longest-lived unit). Hypothetical builder shares the compose stage with real selection, so hypothetical==real when compositions coincide is by construction (and tested). **Consistency oracle**: the real path's structured `CombatRollPayload.UnitRoll` (quantity/dicePerUnit/extraDice/effectiveThreshold), driven with spoofed all-miss dice; corpus covers official ability (Sardakk), DS conditional homebrew (Ghemina Rule of Two), Winnu FS opponent-scaled extra rolls, Winnu commander tile condition, declared Morale Boost (incl. non-mutation asserts), damaged seeding. Extracted shared `CombatTestHarness` (parity test refactored onto it). Known M2 divergences documented in the mapper javadoc: in-roll bespoke effects (Supercharge split, Thalnos, Jol-Nar FS bonus hits, Power Word: Wish) and `_best_` consumption order. 55 combat/sim tests, full suite 567 green | Milestone 2 done. Next: milestone 3 (space cannon offence incl. third-party via `PdsCoverageHelper`, AFB openers) |
| 2026-07-24 | **Milestone 3 (space combat openers) implemented** on `combat-odds-m3-openers`: opener volley substrate in the engine — `SimPhase`/`SimAssignmentPolicy`/`SimVolley`/`SimVolleyUnit` with per-shooter dice and **bound shooters** (`boundUnitIndex`; a destroyer killed by SPACE CANNON rolls no AFB), 5-arg `simulate` overload, phases resolved simultaneously from entry state, `SimUnit`/`SimUnitGroup` target-class flags (`fighter`/`ship`, bit-inert in plain combat). Test-only `ExactOpenerSolver` (Bernoulli-convolution branch enumeration over both phases, independent policy reimplementation) + `startsDamaged` fix in `ExactCombatSolver`, MC agreement across an 18-config grid at Bernstein 5σ. Mapper pipeline parameterized by `CombatRollType` (openers read `getCombatDie*ForAbility` exactly as the real roller; combatround output byte-identical); `SimOpenerSelectionHelper` — read-only, purity-audited mirror of `getUnitsInSpaceCannonOffense`/`getUnitsInAFB` + `tileHasPDS2Cover` gates (in-tile/adjacency/planet cannons/synthetics/third parties; IIHQ computed without `Planet` mutation, deterministic non-deep cap pick); `SimVolleySpec`/`SimVolleyGroup` + `mapSpaceCombatWithOpeners` with binding resolution and declared-state handling (Graviton merged per target incl. `tf-justicerrail`, EBS dock cap — stored values never consumed). Oracles: rollType-parameterized spoofed-dice consistency corpus (AFB both directions, in-tile/deep-space PDS, bound Xxcha flagship, Antimass, Plasma Scoring `_best_`, Metali synthetic, third-party SCO, Starfall-as-active, declared SCO temp mod non-mutation) plus a direct **collector-equality oracle** (mirror-first vs flattened real collector) — no mirror drift found (two test-premise fixes: `opponent_tech` mods are active-player-gated; Kolume commander +1). Property additions (defender-SCO/third-party-PDS monotonicity, AFB-vs-fighterless exact no-op, mirrored volleys symmetric, invariants with volleys, flag inertness) and an opener perf case (30k × 20v20 + 12 opener dice ≈ 13 ms). `PdsCoverageHelper` doc bug fixed (display-only; not the mirror target). 120 combat/sim tests, full suite 628 green (18 skipped) | Milestone 3 done. Next: milestone 4 (private battle planner) |
| 2026-07-24 | **Milestone 4 (private battle planner) implemented** on `combat-odds-m4-planner`. **Routing fix first**: `ListenerContext.save()` now honors `save = false` for modal/selection handlers — previously they unconditionally saved (stamping `latestCommand`, rewriting the save file, rotating an undo snapshot under a READ lock), which would have broken zero-footprint via the tile-picker select; no existing handler used the flag, so zero regression. **Shared odds layer** `ti4.service.combat.odds` (JDA-free, for M5/M6 reuse): `OddsRequest` → `CombatOddsService.compute` choke point (`DEFAULT_ITERATIONS` = hard cap = 30k, `MAX_UNITS_PER_SIDE` = 100), `FleetLineCodec` (canonical anchor line, round-trip property-tested, parse throws → reset fallback), `CombatOddsCooldown` (5 s/user, clock-injected tests, loss-tolerant static), `OddsResultRenderer` (numbers-only block, empty-defender "survive the Space Cannon fire" framing, `Locale.US`). **Planner**: `planner/BattlePlannerService` (candidate tiles, defender candidates w/ planet-owner fallback, nearby ships, editable ship types, clamped deltas) + `BattlePlannerViews` (tile picker w/ 25-option cursor pagination, defender picker, planner card; ± grid via `Buttons.paginateButtons`; ids parsed positionally from both ends because faction aliases carry underscores — verified against `pi_*`/worst-case lengths), `/combat odds` (`GameStateSubcommand(saveGame=false)`, ephemeral ack → cards-info thread), `simPlanner*` handlers (all `save=false`, per-press tile/defender re-derivation, vanished-target collapse, FoW re-guard). **Message-as-state**: fleet in the card's anchor line; odds carry a `-# Odds computed for:` line, stale iff it differs from the current anchor (self-correcting compare, no sticky marker). **Two user decisions recorded**: fleet editing is ±1 buttons (modal-text rejected); attacker fleet is player-selected starting empty (`[Add nearby ships]` strictly opt-in — no auto-seeding). **Inline sim execution** (documented divergence from the older "simulate asynchronously" wording — ~13 ms on virtual threads; guardrails bound the work). E2E: one seeded full planner round at the service/view layer, bracketed by a zero-footprint byte-compare of the game serialized through the real `GameSaveService` writer. Full suite 706 green (18 skipped; +78 over M3) | Milestone 4 code-done. The done-when bar (odds in a real test game, no public footprint) still needs a live-bot smoke test. Next: milestone 5 (in-flow buttons) |
| 2026-07-24 | **Milestone 5 (in-flow buttons) implemented** on `combat-odds-m5-inflow`. New JDA-free package `ti4.service.combat.odds.inflow`: `InFlowOddsService` — `movementAttacker` (staged displacement merged onto `SimSideInput.fromTile`; every origin entry incl. the `"unk"` sentinel; ships only; damage from `UnitState.isDamaged()` slots, sustain-capable models only, capped post-merge; defensive against website payload shapes — short/null state lists, null inner maps; map re-fetched per call because the web path replaces the instance) and `combatStartCombatants` (read-only `spaceCombatCheck` mirror); `InFlowOddsViews` — per-surface disclaimers, openers-excluded + allied-skipped notes, `combatStartCard`/`movementCard` reusing `renderDefenderLine`/`renderOddsBlock`, identity-based "(you)" marker. `CombatOddsService.computeCombatRoundsOnly` (maps via `mapSpaceCombat`, same clamp). Buttons: `combatOdds_<pos>` beside the retreat buttons in `getGeneralCombatButtons` (space-only, non-FoW, below the `justPicture` return) and `FFCC_<faction>_checkMoveOdds_<pos>` on the movement screen (gated on non-FoW, non-void, live defender candidate; rides pagination as a control button). `InFlowOddsButtonHandler`: both `save = false`, guard chains refuse before the cooldown, replies posted to the presser's cards-info thread + ephemeral pointer; registration tests pin `save=false` routing and document the FFCC-raw-id→WRITE-lock property. E2E: real `TacticalActionDisplacementService` staging (damaged dreadnought + staged infantry), seeded byte-identical card replays for both surfaces, displacement map deep-equal across compute, zero-footprint save bracket. Suite 740 green (18 skipped; +34 over M4) | Milestone 5 code-done. The done-when bar ("both buttons return odds + disclaimer list in a real test game") still needs a live-bot smoke test — as does M4's. Next: live smoke tests for M4+M5, then milestone 6 (what-if toggles) |
| 2026-07-25 | **Milestone 6 (what-if toggles) implemented** on `combat-odds-m6-whatif`, five staged commits. (1) **Round-1 engine fix** (standalone shipped-bug fix): `firstRoundHitsOn` on `SimUnit`/`SimUnitGroup`, dual-threshold round loop with steady-keyed stalemate detection, `SideMods` persistence partition with a skip-when-empty second modifier pass, volley groups on the first-round threshold; consistency oracle re-pinned to `firstRoundHitsOn` (declared Morale Boost: firstRound 6 / steady 7), `ExactCombatSolver` layered round-1 transition with degenerate-equality self-check, opener+round-1 composition config, exact-solver sandwich property. (2) **Hypothetical seam**: `SimHypotheticals` on `SimSideInput` (compat ctor — zero signature ripple), injection beside the declared reads with both filters mirrored, graviton-holder membership, `computeWhatIf`/`computeWhatIfCombatRoundsOnly` common-random-numbers pairs, declared≡hypothetical pin test. (3) **`WhatIfToggles`** (odds.whatif): per-source universe over the declarable gate (persistence ∈ temp trio, combatround, non-ground, DIE_MOD, self-targeted), holdings-gated, AC-name collapse, declared-AC-name-only exclusion (Supercharge stays offered beside a declared Morale Boost — they stack to +2), composition-independent offering, `a.`/`t.`/`l.`/`p.`/`g` token codec, live re-resolution dropping stale/forged tokens with notices; arrow-format `renderWhatIfOddsBlock`. (4) **Planner surface**: shared `WhatIfToggleViews.selectRow`, grid page size 14 via a `paginateButtons` pageSize overload (select row always fits in 5 rows, ± pairs never split), computed-for ` ~ what-if:` suffix + widened `extractOddsSection` (pre-M6 cards parse unchanged), selection-as-pending-input handler model, toggle-aware Simulate. (5) **In-flow surfaces**: cards post with `FFCC_`-prefixed what-if selects (owner-gated, raw-id→WRITE lock, `save=false`), per-press full live re-derivation, edit-in-place, terminal collapse (reasoned historical line + stripped components), restage = live re-render, spectator/empty-universe componentless (M5 byte-replays preserved), presser-side hypothetical attach on both orientations. Suite 802 green (18 skipped; +62 over M5); `mvn verify` clean | Milestone 6 code-done. The done-when bar ("toggling a card re-simulates and shows before/after" in a real test game) still needs a live-bot smoke test — as do M4's and M5's. Next: live smoke tests for M4+M5+M6, then milestone 7 (sim-effect hook families) |
| 2026-07-26 | **Milestone 7 (sim-effect hook families) implemented** on `combat-odds-m7-hooks`, thirteen staged commits across eight delegated stages (stages 6∥7 ran as parallel worktree agents, cherry-picked back). (1–2) **Engine substrate + assignment families**: sealed `SimEffect` (15 variants), `SimSideEffects`/`SustainPolicy`/`SimUnitTags`, `tags` on `SimUnit`/`SimUnitGroup`, legacy/hooked dispatch with the dual byte-identity guarantee (untouched legacy loop + hooked-with-NONE equivalence test), single `killUnit` death funnel w/ Yin wipe, NES ceil semantics, Shields Holding/HitCancel before sustain, Direct Hit (charges, immune-first sustain ordering, immunity tags) + conditional AVOID policy, closed-form Markov duel oracles. (3–4) **Round-flow families**: `SimPhase.START_OF_COMBAT` + `COMBAT_ALL` (an extra dispatch term — a COMBAT_ALL volley would silently drop hits on the legacy switch), Assault Cannon (deletion-equivalence oracle), Impulse Core, Splicer, Ambush volleys, Duranium/Emergency + `REPAIR_ROUND_CAP` (Duranium+NES immortal configs terminate as draws), Courageous (queued from the funnel — no RNG in `killUnit`), Reflective/SustainRetaliation, HitReprisal, Devotion, ground-family machinery tests (Fire Team, Magen Ω, Sardakk mech, Valkyrie), Lazax convolution-mix composition oracle. (5) **Reroll engine**: inline per-shooter volley miss-rerolls, `SelfReroll` front-loaded budgets, War Funding full-pool forced re-pass under the strict integer rule, per-die once-per-round eligibility, convolution oracles (p′ = 1−(1−p)²), all-effects 20v20 perf 58 ms @30k. (6–8) **Mapper + detection**: `SimHypotheticals` → (mods, effects, policy, graviton), `SimEffectDetector` (composition-gated ASC incl. Nekro-FS branch, ds+wormhole, ambush at printed values, Jol-Nar/`tf-tacticalbrilliance` reroll flags incl. third-party shooters), unconditional tag wiring, combat-start start-of-combat exclusion (test-pinned), 20-ship `canBeDirectHit` data audit (zero live consumers → behavior-safe), the single deliberate E2E fixture update (Mentak Ambush now auto-fires; both E2Es pin by in-test replay so only additive assertions landed). (9–10) **Toggle layer**: provider registry (Graviton = provider #1, three special cases deleted; sealed `Mod`\|`Effect`\|`Graviton`\|`Policy` contribution), cap reservation for bespoke options, count-carrying own DH/SH options, `e.*` codec, `OpponentAssumptions` fixed catalog w/ `o.*` codec + max-wins + hand-independence tests, assumed/auto-modeled renderer lines. (11–12) **Surfaces**: planner grid 14→10 + assumption row + ` ~ assume:` computed-for suffix + freshness triple; in-flow FFCC assume selects, shared handler chains, terminal collapse strips both menus, spectator cards unchanged. Suite 960 green (18 skipped; +158 over M6); `mvn verify` clean (SpotBugs 0); `combat-odds-design` fast-forwarded to the tip | Milestone 7 code-done. Done-when bars for M4–M7 all still need live-bot smoke tests (scripts in the plan file's Verification section). Next: live smoke tests, then milestone 8 (ground combat) in plan mode |
| 2026-08-01 | **Milestone 8 (ground combat) implemented** on `combat-odds-m8-ground`, thirteen staged commits across eleven delegated stages (7∥8 and 9∥10 ran as parallel worktree agents, cherry-picked back). (1) **Renderer groundwork**: disclosure-line elision (closing the M7 overflow seam — all card families now bound-tested <2,000), ground odds blocks (`GroundOddsFigures`, take/hold/mutual-annihilation framing per the LRR control rule, SCD-gauntlet reframe), the ground disclosure constants, `StartOfCombatHits.Origin` labeling (Splicer/Magen Ω/Ruthless). (2) **Engine ground mode**: `SimCombatKind` (GROUND always hooked, a named dispatch term; legacy loop textually frozen), `BOMBARDMENT`/`SPACE_CANNON_DEFENSE` hooked-only phases, `GROUND_ALL` sustain-first + bot kill tiers, `STRUCTURE_FODDER` (left inert — the bot's `shouldProcessUnit` gate proved plain PDS un-killable, overruling the plan's fodder premise), non-fodder termination, bound-Xxcha cross-phase silence. (3) **Ground effect families**: `HitMultiplier` (post-multiply, even-only distribution oracle), `VolleyHitCancel` (exact-phase, per-battle budget), Harrow as an `END_OF_GROUND_ROUND` recurring volley (before repairs — its sustains block Duranium that round), `SustainRetaliation.triggersOnGroundVolleys` (bombardment/SCD sustains fire the Sardakk bonus; Reflective byte-stable). (4) **Mapper ground inputs**: holder-parameterized pipeline (space byte-identical by delegation), `fromPlanet`/`hypotheticalGround`, holder-local damage seeding, ground sustain strips (Mentak mech + Articles gate, Mentak FS non-reach onto planets pinned), harness planet helpers. (5) **Invasion volleys + shield + detector split**: bombardment/SCD read-only mirrors (Kalora-commander pull, hive echo, Articles strips; Netrunners EMP SCD block bonus-found and mirrored), the shield predicate (war-sun/2RAM-commander/Disable bypasses; Conventions law), `InvasionOptions` (Blitz/Disable — stored values transient, toggle-only), Harrow/L4/X-89/Valkyrie/Sardakk/Magen-Ω/Ruthless ground AUTO detection with both-direction leak tests. (6) **Oracles**: `SpoofedRealRollDriver` holder generalization, bombardment/SCD/ground consistency corpora (X-89 matched-dice, Xxcha SCD, planet-cannon synthetics), the `ExactOpenerSolver` GROUND_ALL arm + MC↔exact invasion grids, Harrow renewal-chain closed forms, 28 ms all-effects invasion perf @30k (+ a follow-up relaxing the Sol-agent `_best_` pin to placement-independent assertions — identity-hash flake). (7) **Campaign runner (chained shipped, not the fallback)**: `runIteration` extraction, `simulateCampaign` with survivor-cross-bound bombardment, joint classification, decomposition + composition oracles, `computeGround*/computeInvasion/computeCampaign` CRN what-if twins. (8) **Toggle layer**: `CombatScope`, ground catalogs (`e.ft/ta/er/blitz/disable/proxima/mjets` + ground-scoped mods; `o.mb/ft/er/ta/bunker` — Bunker verified to reach bombardment composition), `Contribution.InvasionFlag`, no sustain-policy options on ground, hand-independence pinned. (9a) **Staged-provenance bombardment** (`SimSideInput.staged` — staged fleets bombard from their composition; board reads keep the tile scan). (9) **Planner invasion surface**: entry picker with per-planet invasion entries, `simPlannerInv*` id family (planet second segment, worst 73/100), one-block card ("(space battle)" lines + "otherwise …" landing split), freshness triple preserved, worst case 1,967. (10) **In-flow surfaces**: per-planet `groundCombatOdds_` buttons in `getGeneralCombatButtons`' predicate-driven ground branch (no re-pin needed), the `FFCC_…_landOdds_` landing preview (live committed state, double-count disclosure, prompt card at zero GF), four FFCC menu id families, terminal collapse + spectator rules inherited, worst case 1,973. Plus the bounded `canBeDirectHit` data commit (`iron_mech`/`iron_mech2`). Suite 1,193 green per Maven's aggregate / 1,189 in surefire XML (18 skipped; +229 over M7's XML count; the constant 4-test gap is pre-existing report-less classes — M7 saw the same delta as 964 vs 960 — and both counting methods agreed on every stage delta); `mvn verify` clean (SpotBugs 0); `combat-odds-design` fast-forwarded to the tip | Milestone 8 code-done. Done-when bars for M4–M8 all still need live-bot smoke tests (scripts in the plan file's Verification section). Next: live smoke tests, then milestone 9 (oracle corpora: ti4calc fixtures, real-game regression suite) in plan mode |
| 2026-08-02 | **Milestone 9 (oracle corpora) implemented** on `combat-odds-m9-oracles`, seven staged commits across six delegated stages (corpus ran as a parallel worktree agent, cherry-picked back). (1) **Fixture generator** (`scripts/ti4calc-fixtures/{matrix,generate}.ts`, run headlessly via `npx tsx` against a pinned ti4calc checkout `aea6f5a4`, never in CI): self-describing one-file-per-fixture JSON schema (spec = verbatim ti4calc `Participant`, result = raw `BattleReport`, per-file commit pin + iterations), effect-name pre-flight against `getAllBattleEffects()` (unknown names crash ti4calc's `find(...)!`), scoped dirty-check, canonical key sorting so regen diffs confine to `result`+`generatedAt`; 51 fixtures at 1M trials each (~17 min full regen). (2) **Engine tier**: `Ti4calcFixture` (Jackson 3) + `Ti4calcFixtureTranslator` (Tables A unit-ids/B effect-names/C faction-flagships + comparability guards that throw on excluded shapes) + `Ti4calcFixtureAgreementTest` — 48 engine-comparable fixtures across space (19+2 galv), ground (10, incl. bombardment/planetary-shield/SCD/Disable/Bunker/X-89/Magen), faction flagships (6, all TE stat lines verified matching), galvanize (3), stretch ACs (Fire Team/Courageous/Reflective, semantics source-verified with guards); survivor histograms compared via win-conditional composition-string collapse with preconditions. (3) **Pipeline tier** (10 fixtures): `CombatTestHarness.pristinePlayer`/`researchTech`, `botSetup` + line-array `expectedSpec` mapping goldens, `Ti4calcPipelineFixtureTest` through `mapSpaceCombatWithOpeners`/`mapInvasion`, `Ti4calcServiceMirrorTest` (seeded 30k service ≡ direct, field-equal); mutation-verified (suppressing techs fails 8/10 on stats alone). (4) **Shared statistics**: `MonteCarloTolerance` two-sample Bernstein 5σ; `Ti4calcAgreementComparator` owns tolerance/preconditions/divergence-skip for both tiers. (5) **DIVERGENCES.md** next to the fixtures: 7 structural, 6 ti4calc bugs/omissions, 10 not-yet-fixtured, **1 real divergence found** (`space-10-duranium` recency tiebreak); plus the galvanize kill-tiebreak absorbed by translator emission order. (6) **Real-game corpus**: `RealGameCorpusTest` auto-enrolls every save under `DB_PATH/maps` (load canaries as format-rot alarms), sweeps 5 deterministic tiers (space/ground/invasion/planner/landing — hypothetical planner tier guarantees coverage when saves hold no live combat), pins exact seeded triples in per-game golden JSONs, print-only refresh; 45 scenarios across the 3 checked-in saves, ~1.2 s. Suite 1,193 → 1,270 green (Maven console aggregate); `mvn verify` clean (SpotBugs 0) at every stage commit | Milestone 9 code-done — the M1–M8 engine survived an independent second implementation with one real divergence in 51 ability-bearing battles. Done-when bars for M4–M8 still need live-bot smoke tests; M9 has no Discord surface (no smoke needed). Next: live smoke tests, Discord pitch post, DS/franken/absol save drop for real-space corpus coverage; the Duranium recency tiebreak is queued as an engine-improvement candidate |
