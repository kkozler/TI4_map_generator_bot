# Combat-odds real-game regression corpus

Goldens for `ti4.service.combat.odds.corpus.RealGameCorpusTest` (milestone 9, stage 6 — see
`docs/combat-odds/DESIGN.md`).

The suite loads **every** saved game at the top level of `src/test/resources/maps/`, sweeps it for
combat scenarios, runs each one through `CombatOddsService` on a pinned seed, and asserts exact
equality against `<gameName>.golden.json` in this directory. Nothing here is generated at build
time: the test **never writes files**, so a golden only changes when a human pastes a new one.

## What a golden file looks like

```json
{
  "iterations" : 2000,
  "scenarios" : {
    "ground:303:rigeli" : [ 190, 1749, 61 ],
    "planner:101:ralnel" : [ 897, 1013, 90 ]
  }
}
```

- `iterations` — the iteration count the goldens were recorded at. Must equal the suite's
  `ITERATIONS`; a mismatch fails rather than silently comparing incomparable numbers.
- Each scenario maps to the `CombatSimResult` integer triple **`[attackerWins, defenderWins,
  draws]`**, in that order, and these always sum to `iterations`. Ground and invasion scenarios
  use the same triple: `CombatOddsService.GroundOddsOutcome.result()` unwraps to the same
  `CombatSimResult` the space computes return, so there is one golden shape for every tier. The
  derived doubles (`attackerWinProbability()`, survivor expectations) are deliberately **not**
  pinned — they are functions of these integers, and pinning floating point buys nothing.
- Key order is the sweep order, which is deterministic (see below). Diffs stay readable because a
  refreshed golden reorders nothing.

## Scenario ids

| id | tier | compute |
| --- | --- | --- |
| `space:<pos>` | live space combat (`InFlowOddsService.combatStartCombatants`) | `computeCombatRoundsOnly` |
| `ground:<pos>:<planet>` | live ground combat (`InFlowOddsService.contestedGroundPlanets`) | `computeGroundRoundsOnly` |
| `invasion:<pos>:<planet>` | same pair, openered leg | `computeInvasion`, `InvasionOptions.NONE` |
| `planner:<pos>:<faction>` | hypothetical pre-move attack by `<faction>` on a tile held by exactly one player | `compute` (opener-aware) |
| `landing:<pos>:<planet>` | hypothetical landing party vs. the planet's `landingDefender` | `computeInvasion` |

The `space`/`ground`/`invasion` tiers depend entirely on what the save happens to contain — a
mid-game save with no live combat legitimately yields none of them (all three current saves yield
zero `space:` scenarios; only `pbd15036` yields `ground:`/`invasion:` ones). The `planner` and
`landing` tiers are what guarantee every save covers the pipeline anyway: `planner` fires on up to
`MAX_PLANNER_TILES` (12) singly-held systems, `landing` on the first opposed planet.

## Why the numbers are reproducible

The sim is seeded per scenario with `SEED_BASE ^ scenarioId.hashCode()` — the scenario id is the
only per-scenario ingredient, because `TestGameHarness` copies each save under a **random** name
and anything derived from the loaded game's name would reseed on every run. Everything downstream
is value-ordered: `UnitModel` is a Lombok `@Data` type (stable `hashCode`), and
`CombatSimStateMapper` sorts unit groups by `(cost, id)`. Tiles are swept in position order,
planets in name order, players in faction order.

The suite deliberately never invokes `CombatRollService`. The real roller's `_best_` modifier
placement iterates identity-hashed state, so its output is **not** reproducible across JVM runs and
cannot be pinned; only the sim/odds side is asserted here.

## Adding a new saved game (two steps)

1. Drop the save at `src/test/resources/maps/<gameName>.txt`. It auto-enrolls — the parameterized
   test scans the games directory through `ti4.helpers.Storage`, so there is no list to update.
   Running the suite now fails with `No golden file for corpus game '<gameName>'` and prints the
   file to create.
2. Run the print flag and paste the printed block:

   ```bash
   mvn test -Dtest=RealGameCorpusTest -Dcombat.corpus.printGoldens=true
   ```

   This still runs the load canaries and the per-scenario invariants, prints each game's complete
   golden JSON between `===== ... =====` banners, and skips only the golden-equality assertions
   (JUnit reports the test as *skipped*). Copy everything between the banners into
   `src/test/resources/combat-odds/corpus/<gameName>.golden.json` verbatim, then re-run without the
   flag to confirm it is green.

## When the suite fails

The failure message lists every discrepancy at once and then prints the complete replacement file.

- **`changed odds for <id>`** — a scenario's triple moved. Something in the mapping, modifiers,
  effect detection, or the engine's roll consumption changed. If the change is intended, paste the
  printed file; if it is not, you have found the regression.
- **`new scenario not in the golden`** — the sweep found a combat the golden does not record.
- **`scenario vanished from the save's sweep`** — the golden records a combat the sweep no longer
  finds. This is a failure on purpose: a combat that silently stopped being enumerated is a
  regression in the `InFlowOddsService` mirrors, not a harmless diff.
- **`Saved game '<name>' no longer loads`** — the format-rot alarm. `GameLoadService.readGame`
  returns `null` on a parse failure and `GameManager.warmup()` swallows that, so without this
  canary a save-format change that stops reading old files would be invisible.

Never edit a golden by hand to make a build pass — regenerate it with the print flag so the whole
file stays internally consistent.
