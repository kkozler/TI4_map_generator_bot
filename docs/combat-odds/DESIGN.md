# Combat Odds — Design

**Status:** In progress on `combat-odds-web` (bot) and `combat-odds-web` (ti4_web_new). Not yet discussed with maintainers.
**Author:** Keegan Kozler

A Monte Carlo combat simulator in the bot, served to the New UI's **Odds** tab. The tab sets up
any combat the game allows, the way ti4battle.com does: a system, a combat (space, ground, or
space then invasion), and for each of two seated factions its units, technologies, PDS and the
cards and abilities it plays. Pressing **Calculate** returns win / draw / loss odds and expected
survivors. An Odds button in the system dossier opens the tab prefilled from the board, whether
or not anyone is fighting there.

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
already lets a player pick attacking forces across zones, and already calls the bot with
the viewer's token. It holds the scenario in the browser, so the bot keeps no per-request state.

The external ti4calc links stay in the dossier: they serve spectators, who cannot call the
endpoint.

## Architecture

```
New UI  SystemDossier ──Odds──▶ useOddsStore (draft per game) ──▶ OddsTab
          │  POST /api/game/{gameName}/combat-odds/options   (react-query, on setup changes)
          │  POST /api/game/{gameName}/combat-odds           (react-query mutation, on Calculate)
          ▼
Bot     ti4.spring.api.combatodds   CombatOddsController → CombatOddsWebService
          │  read lock, no save; refuses Fog of War games
          │  CombatOddsScenario: game copy with each side's technologies and PDS applied
          ▼
        ti4.service.combat.odds     CombatOddsService, WhatIfToggles over a SwitchSource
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

### Component effects (`data/sim_effects`)

`data/sim_effects/*.json` says which component gives which simulator effect, for every effect a
dice modifier cannot express. `SimEffectCatalog` loads it in file order. Each entry has:

- `mode`: `AUTO` applies whenever the board grants it; `SWITCH` becomes a switch on the Odds tab;
- `combat` (`SPACE`, `GROUND`, `ANY`), `openersOnly`, and `role` for switches that need the side to
  attack or defend;
- `grantedBy`: any of a tech, ready tech, ability, unit, unlocked, locked or ready leader, action
  card or promissory note. An entry with no grant is a tactic, such as not risking Direct Hit;
- `conditions`: named checks from the closed `SimEffectCondition` enum, such as
  `WORMHOLE_IN_SYSTEM` or `ASSAULT_CANNON_FLEET`;
- `effect`: a `SimEffectType` and its parameters. The amount is fixed or comes from
  `SimEffectAmount` (copies held, half the trade goods, galvanized units on the planet), and a
  switch whose amount comes to 0 is not offered;
- `toggle` (switches only): the token, a fallback name and the description. The label is the
  granting component's name, and the switch's kind follows from the grant type.

Most effect types become a `SimEffect` for the simulator. Three change the battle's inputs instead:

- `UNLOCK_LEADER` and `ATTACH` (switches only) change the board. The web service applies them to a
  second copy of the scenario game, and only the what-if run uses that copy, so the baseline keeps
  the board as it is. Every rule that reads the board then sees the change: an unlocked
  commander's modifiers, rerolls and auto entries, or Elysium's space cannon.
- `CHANGE_UNITS` adds or removes units by async id (`{"gf": -1, "mf": 1}`), or places the units a
  `SimUnitSource` names, such as the ships stored on the Crimson hero. Additions stop at the unit
  limit; a swap happens whole or not at all. Auto unit changes run on both runs and are listed in
  the response's `modelled` labels.

An action card grant names one alias and matches every held card with that card's name, so
variant and homebrew decks match. Entries that share a token are alternatives; the first one
offered wins, as with the two Proxima Targeting techs. Adding a component whose effect type
exists is a data edit. A new effect type, condition or amount source is Java:
`SimEffectType`, `SimEffectCondition`, `SimEffectAmount` and the simulator hook behind it.

Auto entries may only use grants the board answers (tech, ability, unit, unlocked or locked
leader) and may not change the board.
`SimEffectCatalogTest` checks every entry is well formed, names components that exist, and builds.

### State mapping

The mapper calls the methods the real roll path calls, so the sim cannot silently diverge from
real dice:

- combatants: `CombatUnitSelectionHelper.collectCombatRoundUnits`;
- opener and ground shooters: `CombatRollService`'s own collectors for AFB, space cannon
  offence (third-party PDS included), bombardment and space cannon defence, called with a null
  event. Who may fire space cannon offence comes from `ButtonHelper.getPlayersWithPds2Cover`, plus
  any player who controls a planet in the system with its own space cannon, which that check
  does not count;
- dice and hit numbers: `CombatStatsService.getCombatRoundProfile` with modifiers from
  `CombatModHelper.getModifiers`, which merges permanent sources and declared temporary
  modifiers.

A hypothetical fleet (units the player has not moved yet) is placed on a
`GameSnapshots.copy` of the game, and the collectors read the copy. The live game is never
mutated; some collectors write to planets (Custodia Vigilia), which is a second reason to read
a copy.

The endpoint first builds a scenario copy (`CombatOddsScenario`) and changes it before the
engine runs:

- **Technologies**: a side's list replaces its researched ones. A unit upgrade swaps the owned
  unit the way research does (`Player.ownUnitUpgradeOf`), so "dreadnought" resolves to
  Dreadnought II. `addTech` is not called, because some techs post to Discord when gained.
- **PDS**: a side's count replaces its PDS in the system, all placed on the scope's planet, or the
  system's first planet for a space combat.

Leader unlock state, other structures and PDS in adjacent systems stay as on the board.

Consistency tests run the real roll path with spoofed dice and assert the sim built the same
shooters and profiles.

### Switches

Each side gets one list (`WhatIfToggles.availableToggles` over a `SwitchSource`), filtered to the
combat scope and to whether the side attacks: temporary combat modifiers from action cards,
techs, leaders and promissory notes, plus the `SWITCH` entries of `data/sim_effects` (Direct Hit,
Shields Holding, Graviton, Blitz, Disable, Bunker and the rest). The UI never computes availability
itself.

`SwitchSource.catalog` answers what the game's components allow, never what anyone holds:

- action cards: one per card name in the game's action card deck, so counted cards (Direct Hit,
  Shields Holding, Fire Team) are one copy;
- promissory notes: those owned by another seated player;
- agents: those any seated player has; other leaders: the side's own, whatever their unlock state;
- techs: those the side has in the scenario.

`SwitchSource.hand` reads a player's hand and ready cards; the engine's own tests use it.

The request carries each side's switched-on tokens; `resolve` turns them into `SimHypotheticals`
and reports tokens it could not apply (`dropped`).

When any switch is on, the bot also runs the same battle with no switches on the same random
numbers, and the UI shows the difference ("62% → 71%").

## Information hiding

1. No hand is read. Switches come from the game's catalogue, so the lists and the odds are the
   same whoever holds what, and a shift in odds cannot leak a card.
2. Everything else the scenario reads is public: researched techs, unlocked leaders, relics,
   abilities, trade goods, the board and modifiers already declared.
3. The response goes to the caller's browser and nowhere else; nothing is posted to Discord.
4. Fog of War games are refused (HTTP 422), and the tab is hidden in them, until fog visibility
   is applied to what a scenario may read of other players.
5. Only players seated in the game can call the endpoints (`@security.canAccessGame`). The
   requester need not fight in the combat.

## Endpoint

Two endpoints, both `@SetupRequestContext(save = false)`: they take the game's read lock, never
save, and work while this bot instance holds no active lease. Both take the same request.

- `POST /api/game/{gameName}/combat-odds/options` builds the scenario and returns each side's
  technology catalogue and switches, without simulating. The tab asks for it whenever the system,
  planet, combat, a faction or a side's technologies change.
- `POST /api/game/{gameName}/combat-odds` simulates. The tab calls it only when Calculate is
  pressed.

Request:

```json
{
  "position": "305",
  "planet": null,
  "scope": "SPACE",
  "attacker": { "faction": "sol", "units": { "dn": 2, "ca": 1 }, "damaged": { "dn": 1 },
                "techs": ["dn2", "amd"], "pds": null, "switches": ["a.mb1"] },
  "defender": { "faction": "jolnar", "units": { "cv": 1, "ff": 3 }, "damaged": {},
                "techs": null, "pds": 2, "switches": ["e.dh"] }
}
```

- `scope`: `SPACE` (openers and space combat), `GROUND` (bombardment, space cannon defence and
  ground combat on `planet`) or `CAMPAIGN` (space combat, then the surviving forces invade
  `planet`).
- `units` and `damaged` are keyed by the unit's async id (`dn`, `ff`, `gf`, `mf`, …), the key
  the New UI's `UnitRow` carries. The tab fills them from the board and the attacker picks; the
  player can edit them. The bot keeps ships for `SPACE`, ground forces for `GROUND`, and splits
  each side into both for `CAMPAIGN`.
- `techs`: the side's technologies in the scenario; null keeps its researched ones. An id
  outside the side's catalogue is HTTP 400.
- `pds`: the side's PDS in the system; null keeps the board's.
- `switches`: exactly the side's switches that are on; an empty list means all off.

Options response:

```json
{
  "sides": {
    "attacker": {
      "units": [{ "asyncId": "dn", "name": "Dreadnought II", "sustains": true }],
      "techs": [{ "id": "dn2", "name": "Dreadnought II", "researched": false, "unitUpgrade": true }],
      "switches": [{ "token": "a.mb1", "label": "Morale Boost", "kind": "ACTION_CARD", "description": "..." }]
    },
    "defender": { "units": [], "techs": [], "switches": [] }
  }
}
```

A side's technology catalogue is the generic techs in the game's technology deck, the side's own
faction techs, and anything the side has researched. `researched` reflects the board.
`units` lists the unit types the side owns once the scenario's techs apply, so the tab names a
dreadnought "Dreadnought II" when that upgrade is chosen and offers a damaged count only for units
that sustain damage.
A switch's `kind` is one of `ACTION_CARD`, `PROMISSORY_NOTE`, `LEADER`, `TECHNOLOGY`,
`FACTION_ABILITY`, `TACTIC` (a choice of play with no card, such as not risking Direct Hit) or
`OTHER`; the tab groups switches by it. The description says only what the switch does.

Simulation response:

```json
{
  "result":   { "attackerWins": 0.62, "defenderWins": 0.33, "draws": 0.05,
                "expectedAttackerSurvivors": 1.8, "expectedDefenderSurvivors": 0.9,
                "planetTaken": null, "iterations": 30000 },
  "baseline": { "...": "same shape, null when no switch is on" },
  "dropped":  { "attacker": [], "defender": ["e.dh"] },
  "modelled": { "attacker": ["Mentak Ambush"], "defender": ["Duranium Armor"] }
}
```

Probabilities (`attackerWins`, `defenderWins`, `draws`, `planetTaken`) are fractions from 0 to
1; survivors are expected unit counts. `planetTaken` is null for `SPACE`.

`dropped` lists, per side, requested tokens the bot could not apply. `modelled` names, per side,
the effects the sim detected and applies without a switch (abilities, techs, flagship and volley
effects). The tab adds a fixed note on what it leaves out: some abilities the bot resolves
through its own buttons, and retreats.

## Performance

Building inputs costs two game copies (the scenario, then the engine's board) and a few collector
calls. The Monte Carlo loop runs about 30–60 ms for 30k space iterations. Each simulation is
single-threaded with a fixed iteration cap and runs only when the player presses Calculate.
Options requests skip the simulation and are cached by the tab.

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
8. Service tests (`CombatOddsWebServiceTest`): catalogue switches without a hand, baseline on a
   switch, dropped tokens, a researched unit upgrade changing the odds but not the game, scenario
   PDS shooting a landing force but staying off the board, Bunker for the defender, Fog of War
   and bad-request refusals.

Seeded RNG and tolerances from binomial standard error keep the statistical tests stable
without retries.

## Decision log

| Decision | Reason |
|---|---|
| Engine in the bot, built on `UnitModel` and `combat_modifiers.json` | Covers all content the bot supports; ti4calc cannot represent DS, franken or absol |
| Surface is the New UI only; no slash command, planner card or in-flow buttons | Per-card switches need a real form; Discord caps components and expires interaction state |
| Shooter collection calls `CombatRollService`'s collectors on a game copy | Copies of those collectors drifted from the real roll path within months |
| A standalone Odds tab, prefilled from the dossier | Any combat the game allows can be modelled, not only fights on the board |
| Switches from the game's catalogue, per side, never a hand | Both sides are set up the same way, no hidden card can leak through the odds, and the requester need not fight |
| Technologies and PDS applied to a scenario copy | The engine reads players and the board; changing a copy keeps one code path for real and imagined setups |
| Separate options endpoint; simulate only on Calculate | Switch lists depend on scope, sides and techs; an explicit button bounds the compute each player triggers |
| Shared random numbers for the no-switch baseline | The before/after difference reflects the switches, not sampling noise |
| Fog of War refused | What a scenario may read of other players is not settled in fog |
| Keep the ti4calc links in the dossier | Spectators cannot call the endpoints |
| Component-to-effect mapping in `data/sim_effects`; conditions, amounts and effect types in Java enums | A component with a known effect is a data edit; the condition and effect vocabulary stays closed and type-checked rather than strings resolved by a growing switch |
| Leader switches change a copy of the scenario or the side's unit inputs, not the simulator | Unlocking a commander or attaching the Titans hero lets every rule that reads the board apply unchanged; placed units are ordinary units. Only effects the board cannot express need a simulator hook |
| Space cannon offence counts a controlled planet's own cannon | The rules let Elysium with the Titans hero fire; the live bot's cover check does not see planet cannons other than Custodia Vigilia |

## Open questions

- Draws: the space result counts mutual destruction as a draw; a campaign with no space winner
  never invades.
- Retreat: no retreat modelling; a "retreat after round N" switch is a candidate.
- Spectators: allow non-FoW spectators, since the catalogue reads no hand?
- Fog of War: what a scenario may read of other players in fog.
- Counted cards: the catalogue offers one copy of Direct Hit, Shields Holding and Fire Team; a
  copy count would model "two Direct Hits".
- Leaders: unlock state comes from the board; a per-side leader picker would model "after I unlock
  my commander".
- Structures other than PDS, and PDS in adjacent systems, come from the board.
- Campaign switches apply to the invasion only, and the offered list is the ground list: a space
  card such as Morale Boost in the space leg of a campaign is not offered.
- Hypothetical attackers are treated as the active player, so effects keyed to the active
  player (Antimass Deflectors against them, Starfall Gunnery) apply.
- Compute budget in production: a per-user rate limit if Calculate presses show read-lock or CPU
  contention.
