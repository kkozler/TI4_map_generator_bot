# Combat Odds — Design

**Status:** In progress on `combat-odds-web` (bot) and `combat-odds-web` (ti4_web_new). Not yet discussed with maintainers.
**Author:** Keegan Kozler

A Monte Carlo combat simulator in the bot, served to the New UI. A player opens a system in the
New UI, picks the forces on each side, flips switches for the action cards, agents and techs
they might use (and the ones they expect their opponent to use), and sees win / draw / loss odds
and expected survivors.

## Why the engine lives in the bot

ti4calc (the engine behind ti4battle.com) hardcodes base + PoK + Thunder's Edge: a fixed
faction union, a fixed `UnitType` enum and hand-coded effects. The bot's content is data:
`UnitModel` JSON (absol, DS, franken and homebrew included) and `combat_modifiers.json`. A
simulator built on the bot's own combat pipeline covers whatever content the bot covers and
keeps covering it as JSON is added. ti4calc stays useful as a test oracle (see Testing).

## Why the New UI, not Discord

What-if questions need many independent switches ("with Morale Boost, without their agent,
with Direct Hit risked"). Discord components cap a message at 25 buttons and 5 rows, and a
slash command cannot offer per-card toggles at all. The New UI already shows every system,
already lets a player pick attacking forces across zones, and already reads the viewer's hand
through an authenticated endpoint. It holds the planner state in the browser, so the bot keeps
no per-request state.

The external ti4calc link stays beside the in-app panel: it serves spectators, who cannot call
the endpoint.

## Architecture

```
New UI  SystemDossier → CombatOddsPanel (sides, unit counts, scope, switches, results)
          │  POST /api/game/{gameName}/combat-odds   (Bearer token, react-query mutation)
          ▼
Bot     ti4.spring.api.combatodds   CombatOddsController → CombatOddsWebService
          │  read lock, no save; refuses Fog of War games
          ▼
        ti4.service.combat.odds     CombatOddsService, WhatIfToggles, OpponentAssumptions,
          │                         BattlePlannerService (side and planet candidates)
          ▼
        ti4.service.combat.sim      CombatSimStateMapper (Game → sim inputs)
                                    CombatSimulator (pure Monte Carlo, injected RNG)
```

### Sim core (`ti4.service.combat.sim`)

Pure functions over small structs (`SimUnit`, `SimUnitGroup`, `SimVolley`, `SimEffect`). No
`Game` or `Player` references inside the loop, so an iteration clones a few primitive arrays,
not game objects. The RNG is a `RandomGenerator` parameter: production seeds a `SplittableRandom`,
tests pass scripted sequences. The loop covers space cannon offence, AFB, combat rounds,
bombardment, space cannon defence, ground rounds and a space-then-invasion campaign, with
effect hooks (hit injection, hit cancellation, sustain policy, rerolls, repair, on-death and
on-sustain triggers) for effects that are not flat modifiers: Direct Hit, Shields Holding,
Duranium Armor, Non-Euclidean Shielding, Assault Cannon and the rest listed in
`ti4battle-parity.md`.

### State mapping

The mapper calls the methods the real roll path calls, so the sim cannot silently diverge from
real dice:

- combatants: `CombatUnitSelectionHelper.collectCombatRoundUnits`;
- opener and ground shooters: `CombatRollService`'s own collectors for AFB, space cannon
  offence (third-party PDS included), bombardment and space cannon defence, called with a null
  event;
- dice and hit numbers: `CombatStatsService.getCombatRoundProfile` with modifiers from
  `CombatModHelper.getModifiers`, which merges permanent sources and declared temporary
  modifiers.

A hypothetical fleet (units the player has not moved yet) is placed on a
`GameSnapshots.copy` of the game, and the collectors read the copy. The live game is never
mutated; some collectors write to planets (Custodia Vigilia), which is a second reason to read
a copy.

Consistency tests run the real roll path with spoofed dice and assert the sim built the same
shooters and profiles.

### Toggles

Two lists, both returned with every result so the UI never computes availability itself:

- **Mine** (`WhatIfToggles.availableToggles`): the requester's own unplayed options: action
  cards in hand, unexhausted techs, ready leaders and agents, relics, promissory notes, and
  bespoke effects (Direct Hit risk, Graviton, Blitz and the other invasion options), filtered
  to the combat scope.
- **Assume** (`OpponentAssumptions.availableAssumptions`): options the opponent could have,
  built from public information only.

The request carries the switched-on tokens; `resolve` turns them into `SimHypotheticals` and
reports tokens it could not apply (`dropped`), which the UI shows struck through.

When any switch is on, the bot also runs the same battle with no switches on the same random
numbers, and the UI shows the difference ("62% → 71%").

## Information hiding

1. The opponent is modelled from public information only: researched techs, unlocked leaders,
   relics, abilities and modifiers they have already declared. The opponent's hand is never
   read; otherwise a shift in odds would leak it. "They probably hold Direct Hit" is an
   **Assume** switch the requester sets.
2. Only the requester sees their **Mine** list and the results. The response goes to the
   caller's browser and nowhere else; nothing is posted to Discord.
3. Fog of War games are refused (HTTP 422) until fog visibility is applied to the opponent's
   public state.
4. Only players seated in the game can call the endpoint (`@security.canAccessGame`).

## Endpoint

`POST /api/game/{gameName}/combat-odds`, `@SetupRequestContext(save = false)`: it takes the
game's read lock, never saves, and works while this bot instance holds no active lease.

Request:

```json
{
  "position": "305",
  "planet": null,
  "scope": "SPACE",
  "attacker": { "faction": "sol",  "units": { "dn": 2, "ca": 1 }, "damaged": { "dn": 1 } },
  "defender": { "faction": "jolnar", "units": { "cv": 1, "ff": 3 }, "damaged": {} },
  "toggles": ["ac:moraleboost"],
  "assumptions": ["ac:directhit"]
}
```

- `scope`: `SPACE` (openers and space combat), `GROUND` (bombardment, space cannon defence and
  ground combat on `planet`) or `CAMPAIGN` (space combat, then the surviving forces invade
  `planet`).
- `units` and `damaged` are keyed by the unit's async id (`dn`, `ff`, `gf`, `mf`, …), the key
  the New UI's `UnitRow` already carries. The New UI fills them from the board and the
  attacker picks; the player can edit them.
  `units` holds combatants only: ships for `SPACE`, ground forces for `GROUND`, both for
  `CAMPAIGN`, where the bot splits each side by unit type into its space and ground parts.
  Structures, space cannon and bombardment come from the board, not the request.
- `toggles` and `assumptions` list exactly the switches that are on; an empty list means all
  off. Each returned switch's `on` echoes the request.
- The requester must be the attacker or the defender (HTTP 422 otherwise). Third-party "what if
  A attacks B" questions are a later extension.

Response:

```json
{
  "result":   { "attackerWins": 0.62, "defenderWins": 0.33, "draws": 0.05,
                "expectedAttackerSurvivors": 1.8, "expectedDefenderSurvivors": 0.9,
                "planetTaken": null, "iterations": 20000 },
  "baseline": { "...": "same shape, null when no switch is on" },
  "toggles":     [{ "token": "ac:moraleboost", "label": "Morale Boost", "description": "...", "on": true }],
  "assumptions": [{ "token": "ac:directhit",   "label": "Direct Hit",   "description": "...", "on": true }],
  "dropped": ["..."],
  "modelled": { "attacker": ["Mentak Ambush"], "defender": ["Duranium Armor"] }
}
```

Probabilities (`attackerWins`, `defenderWins`, `draws`, `planetTaken`) are fractions from 0 to
1; survivors are expected unit counts. `planetTaken` is null for `SPACE`.

`dropped` lists requested tokens the bot could not apply. `modelled` names, per side, the effects
the sim detected and applies without a switch (abilities, techs, flagship and volley effects), so
the player can see what the estimate already includes. The panel adds a fixed note on what it
leaves out: some abilities the bot resolves through its own buttons, and retreats.

## Performance

Building inputs costs one game copy and a few collector calls. The Monte Carlo loop runs about
30–60 ms for 30k space iterations. Each request is single-threaded with a fixed iteration cap;
the New UI debounces switch changes so a burst of clicks makes one request.

## Testing

1. Deterministic mapping tests: participation, dice and hit numbers against known content.
2. Scripted dice: exact end states for combat flow (sustain order, assignment, draws).
3. Exact solver: a small DP over binomial hit distributions for plain battles; Monte Carlo
   must agree within tolerance across a grid.
4. ti4calc fixtures: 51 battles generated headlessly from ti4calc (`scripts/ti4calc-fixtures`)
   and compared within statistical tolerance; accepted divergences live in
   `src/test/resources/combat-odds/ti4calc/DIVERGENCES.md`.
5. Property tests: adding a unit never lowers that side's odds, mirror fleets are even,
   probabilities sum to 1.
6. Consistency oracles: the real roll path with spoofed dice against the sim's inputs.
7. Real-game corpus: saved games run as a smoke suite with seeded golden values.
8. Controller tests: auth, Fog of War refusal, requester-not-a-side refusal, toggle round trip.

Seeded RNG and tolerances from binomial standard error keep the statistical tests stable
without retries.

## Decision log

| Decision | Reason |
|---|---|
| Engine in the bot, built on `UnitModel` and `combat_modifiers.json` | Covers all content the bot supports; ti4calc cannot represent DS, franken or absol |
| Surface is the New UI only; no slash command, planner card or in-flow buttons | Per-card switches need a real form; Discord caps components and expires interaction state |
| Shooter collection calls `CombatRollService`'s collectors on a game copy | Copies of those collectors drifted from the real roll path within months |
| One POST returns results and both switch lists | Switch availability depends on scope and sides; the UI never computes it |
| Shared random numbers for the no-switch baseline | The before/after difference reflects the switch, not sampling noise |
| Requester must be a side | **Mine** and **Assume** are defined relative to the requester; third-party questions come later |
| Fog of War refused | Public opponent state is not necessarily visible to the requester in fog |
| Keep the ti4calc link beside the panel | Spectators cannot call the endpoint |

## Open questions

- Draws: the space result counts mutual destruction as a draw; a campaign with no space winner
  never invades.
- Retreat: no retreat modelling; a "retreat after round N" switch is a candidate.
- Spectators and third parties: allow non-FoW spectators with public-only inputs?
- Fog of War: what the requester may see of an opponent in fog.
- Campaign switches apply to the invasion only, and the offered list is the ground list: a space
  card such as Morale Boost in the space leg of a campaign is not offered.
- Hypothetical attackers are treated as the active player, so effects keyed to the active
  player (Antimass Deflectors against them, Starfall Gunnery) apply.
- Compute budget in production: per-user rate limit if the read lock or CPU shows contention.
