# ti4calc fixture generator

Generates the oracle corpus under `src/test/resources/combat-odds/ti4calc/` by running the
[ti4calc](https://github.com/pgsandstrom/ti4calc) Monte Carlo engine headlessly and freezing
its raw counts into JSON. The bot's combat-odds parity tests compare our simulator against those
frozen numbers.

The JSON schema and its invariants are documented separately, next to the fixtures themselves:
**`src/test/resources/combat-odds/ti4calc/README.md`**. Known behavioural differences between the
two engines are catalogued in **`src/test/resources/combat-odds/ti4calc/DIVERGENCES.md`**.

- `matrix.ts` — the authoring source. Every fixture's inputs, and nothing else. No expected results.
- `generate.ts` — the CLI generator. Reads `matrix.ts`, drives ti4calc, writes the JSON.

## Prerequisites

1. A ti4calc checkout **at the pinned commit**:

   ```
   aea6f5a4169a423094502ae1fac924eff6bfc329
   ```

   Every generated fixture records this hash in `generator.ti4calcCommit`. Regenerating against a
   different commit is allowed, but it is a deliberate act — see
   [Regenerating against a new ti4calc commit](#regenerating-against-a-new-ti4calc-commit).

2. `npm install` run inside that checkout (the generator uses its `tsx` and `lodash`).
   ti4calc requires Node >= 20.

3. **Never modify the ti4calc checkout.** It is a read-only oracle. If you need to experiment,
   copy it elsewhere.

## Running it

The working directory **must** be the ti4calc checkout. ti4calc's sources import each other
through the `@/*` path alias declared in its `tsconfig.json`, and that alias only resolves when
`tsx` is pointed at that tsconfig from that directory. The generator script itself lives in this
repo and is passed in by absolute path; it reaches into ti4calc via `--ti4calc`.

```bash
TI4CALC=/path/to/ti4calc
BOT=/path/to/TI4_map_generator_bot

cd "$TI4CALC"
npx tsx --tsconfig ./tsconfig.json \
  "$BOT/scripts/ti4calc-fixtures/generate.ts" \
  --ti4calc . \
  --out "$BOT/src/test/resources/combat-odds/ti4calc" \
  --iterations 1000000
```

### Flags

| Flag | Default | Meaning |
|---|---|---|
| `--ti4calc` | *required* | Path to the ti4calc checkout. Relative paths resolve against the cwd. |
| `--out` | *required* | Output directory for the fixture JSON. Created if missing. |
| `--iterations` | `1000000` | Monte Carlo trials per fixture. Recorded per-file as `generator.iterations`. |
| `--only` | *(all)* | Glob over fixture ids. `*` matches any run of characters; **no other glob syntax is supported** (no `?`, no `[...]`). |

Regenerate a subset:

```bash
npx tsx --tsconfig ./tsconfig.json "$BOT/scripts/ti4calc-fixtures/generate.ts" \
  --ti4calc . --out "$BOT/src/test/resources/combat-odds/ti4calc" \
  --iterations 1000000 --only 'space-1*'
```

## Timing

ti4calc deep-clones the whole battle instance once per trial, so runtime scales with fleet size
and expected round count rather than with anything clever.

Measured on an Apple silicon laptop at `--iterations 1000000`:

| Fixture shape | Wall clock |
|---|---|
| Simplest (`space-01`, 3 cruisers a side) | ~17 s |
| Space-cannon opener (`space-16`) | ~21 s |
| Longest-running (`space-03` / `space-13`, dreadnought slugfests) | ~25 s |
| Ground tier (`ground-01` … `ground-10`) | 17–23 s each |
| **Ground tier alone** | **~3.5 min** (measured: 199 s) |
| Faction tier (`faction-01` … `faction-06`) | 16–20 s each; **~1.8 min** together (measured: 107 s) |
| Stretch tier (`stretch-*`) | 17–22 s each |
| Pipeline tier (`pipe-01` … `pipe-10`) | 19–26 s each; **~3.5 min** together (measured: 209 s) |
| **Full 51-fixture corpus** | **~17 min** |

Scaling is linear in `--iterations`: a 10 000-trial smoke run of the whole corpus takes a few
seconds and is the right first move after editing `matrix.ts`.

If you are running this from an agent or CI harness with a command timeout, run it in the
background or in `--only` chunks.

## Dirty-check scoping

`generate.ts` **refuses to run** if the ti4calc checkout has uncommitted changes under any
simulation-relevant path:

```
core/  util/  package.json  tsconfig.json
```

A fixture records a commit hash as provenance. If the tree that produced it did not match that
hash, the provenance is a lie and the corpus is worse than useless. There is deliberately no
`--allow-dirty` escape hatch.

Changes **outside** that scope (`CLAUDE.md`, `package-lock.json`, the Next.js UI under `pages/`,
`component/`, `styles/`, …) cannot affect simulation output. They do not block generation; they
are recorded in each fixture as `generator.ti4calcDirty` (a sorted array of paths, empty when the
tree is fully clean) so the provenance stays honest either way.

## Troubleshooting

**`Top-level await is currently not supported with the "cjs" output format`**
Neither this repo nor ti4calc sets `"type": "module"`, so `tsx` transforms these scripts as
CommonJS. `generate.ts` therefore wraps everything in an `async main()`. If you add code here,
do not introduce top-level `await`.

**`Cannot find module '@/core/...'`**
You ran from the wrong directory. The cwd must be the ti4calc checkout and `--tsconfig
./tsconfig.json` must be passed. If alias resolution still fails in your environment, copy
`matrix.ts` and `generate.ts` into a scratch directory *inside* the ti4calc tree and run them from
there — the fixtures are the artifact, the script's location is not load-bearing. Do not commit
that copy, and delete it afterwards.

**`Pre-flight validation failed: unknown battleEffect "…"`**
The name in `matrix.ts` is not in ti4calc's `getAllBattleEffects()`. Names are exact, case- and
punctuation-sensitive strings (`'Duranium Armor'`, `'Graviton Laser System'`). This check exists
because ti4calc resolves effects with `find(...)!` and dereferences the result
(`core/battleSetup.ts:94`), so an unknown name otherwise crashes with an opaque
`cannot read property 'faction' of undefined` — *after* a long run has already started. Note that
some cards exist in ti4calc's source but are commented out of the effect lists and so are
legitimately unknown; see `DIVERGENCES.md`.

**`Refusing to generate: … uncommitted changes in simulation-relevant paths`**
See [Dirty-check scoping](#dirty-check-scoping). Stash or revert, then re-run.

**A fixture's numbers moved but nothing was changed**
Expected. ti4calc seeds from `Math.random()` and is not seedable, so results differ run to run
within Monte Carlo noise. At 1 000 000 trials the standard error on a win rate is under 0.05
percentage points. Only a shift far beyond that indicates a real change.

## Regeneration acceptance criteria

After regenerating, all of the following must hold before committing:

1. **All 51 files present**, and `git status` shows no unexpected additions or deletions.
2. **Every file parses as JSON.**
3. **`attacker + draw + defender === numberOfRolls`** in every file.
4. **`sum(attackerSurvivers) === attacker`** and **`sum(defenderSurvivers) === defender`** in every
   file. (ti4calc records survivors only for the winning side, so these are exact equalities, not
   bounds.) `generate.ts` asserts 3 and 4 itself and aborts rather than writing a bad file.
5. **`generator.ti4calcCommit` is identical across all 51 files.** A corpus generated half against
   one commit and half against another is not a corpus. Regenerate everything, not a subset,
   whenever the pinned commit changes.
6. **The diff touches only `result` and `generator.generatedAt`.** Keys are canonically sorted and
   the indent is fixed at 2 spaces, so any other movement means an input actually changed — which
   is fine if you meant it, and a bug if you did not.
7. **Win rates moved by less than ~0.2 percentage points** versus the previous corpus, unless the
   change was intended. Larger moves at 1M trials are not noise.

A quick check of 1–5:

```bash
cd "$BOT/src/test/resources/combat-odds/ti4calc"
python3 - <<'PY'
import glob, json
files = sorted(glob.glob('*.json'))
print(f'{len(files)} files')
commits = set()
for f in files:
    d = json.load(open(f))
    r = d['result']
    assert r['attacker'] + r['draw'] + r['defender'] == r['numberOfRolls'], f
    assert sum(r['attackerSurvivers'].values()) == r['attacker'], f
    assert sum(r['defenderSurvivers'].values()) == r['defender'], f
    commits.add(d['generator']['ti4calcCommit'])
assert len(commits) == 1, commits
print('ok, pinned to', commits.pop())
PY
```

## Regenerating against a new ti4calc commit

1. Update the ti4calc checkout and confirm it is clean.
2. Regenerate the **entire** corpus (no `--only`).
3. Update the pinned hash in this file and in
   `src/test/resources/combat-odds/ti4calc/README.md`.
4. Re-read `DIVERGENCES.md` end to end. Its entries cite ti4calc by `file:line`, and those line
   numbers rot. Fix the citations, and re-check whether any entry has been fixed upstream — an
   entry that no longer describes reality is worse than a missing one.
5. Expect parity tests to move. Investigate every fixture that shifted beyond noise before
   accepting the new numbers.

## Adding a fixture

Add an entry to `FIXTURES` in `matrix.ts`, then generate it with `--only <its-id>`.

Read the design constraints in the block comment above `FIXTURES` first. They exist because
certain shapes make the two engines disagree for reasons that are already understood and
catalogued — a fixture built on one of those shapes tests nothing except our ability to
rediscover a known divergence. In short:

- at most one sustaining unit **type** per side when Direct Hit / Duranium Armor / Emergency
  Repairs is in play;
- no mechs in space;
- Morale Boost and Shields Holding counts of at most 1;
- no **galvanized sustainer** anywhere — ti4calc's kill and sustain tiebreaks protect a
  galvanized unit in opposite directions and the bot has one positional knob for both;
- **ground**: no fighters and no flagships on either side (ti4calc can represent neither as a
  ground participant), and no sustainer on the side facing Magen Defense Grid;
- **faction fixtures**: `unitUpgrades` empty, and every `type: 'faction'` effect of the chosen
  faction checked against the composition first — ti4calc applies them all unconditionally;
- **stretch cards**: no sustainer facing Reflective Shielding or Courageous to the End, and a
  single unit type on a Courageous holder.

The Java translator restates every one of these as a hard guard, so a fixture that breaks one
fails with an explanation rather than with a statistical deviation.

If a fixture must intentionally straddle a known divergence, set its `divergence` field (see the
schema doc) rather than deleting the constraint.

## Adding a pipeline fixture

A `pipe-*` fixture carries a `botSetup` and is additionally compared through the bot's full chain
(`CombatTestHarness` → `CombatSimStateMapper` → `CombatSimulator`) by
`Ti4calcPipelineFixtureTest`. Same `FIXTURES` array, three extra fields — `botSetup`, and
`engineIncomparable` when the translator cannot represent the shape. Both are documented in the
schema doc.

The extra step is the **golden**. `botSetup.expectedSpec` is a canonical rendering of the mapped
`SimBattleSpec` and is authored by print-then-paste, never by hand:

1. Add the fixture with `expectedSpec` omitted, and generate it at a small `--iterations` (10 000
   is plenty — the numbers are about to be thrown away).
2. Run `mvn test -Dtest=Ti4calcPipelineFixtureTest`. It fails on the golden and prints the actual
   rendering.
3. Paste that rendering into `matrix.ts` as `expectedSpec`.
4. Regenerate the fixture at the corpus's `--iterations 1000000`, which writes the golden and the
   final numbers together.

Do not hand-edit the JSON at any point; the file is generated output, and a golden that was typed
rather than observed records what someone believed the mapper does.

Two constraints on top of the tier constraints above:

- Both bot players are `CombatTestHarness.pristinePlayer`, so `techs` must list **everything** the
  fixture needs on. Do not reach for the kitted `player(...)`: it researches every faction tech and
  applies the faction's starting techs, and the effect detectors read researched techs directly.
- Set `activePlayer` deliberately whenever an `opponent_tech` modifier is involved
  (Antimass Deflectors and its homebrew twins) — that block in `CombatModHelper` is
  active-player-gated.
