/**
 * Generates the ti4calc oracle fixture corpus consumed by the bot's combat-odds parity tests.
 *
 * Usage (cwd MUST be the ti4calc checkout so its tsconfig `paths` alias `@/*` resolves):
 *
 *   cd /path/to/ti4calc
 *   npx tsx --tsconfig ./tsconfig.json \
 *     /path/to/bot/scripts/ti4calc-fixtures/generate.ts \
 *     --ti4calc . \
 *     --out /path/to/bot/src/test/resources/combat-odds/ti4calc \
 *     --iterations 1000000 \
 *     [--only 'space-1*']
 *
 * See README.md next to this file for the full procedure.
 */

import { execFileSync } from 'node:child_process'
import { mkdirSync, writeFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { pathToFileURL } from 'node:url'

import { FIXTURES, type FixtureSpec, type ParticipantSpec } from './matrix'

/** Repo-relative identifier recorded in every fixture's `generator.tool`. */
const TOOL_ID = 'scripts/ti4calc-fixtures/generate.ts'

/**
 * Paths inside the ti4calc checkout whose contents can change simulation output.
 * The dirty check is scoped to these; edits anywhere else (CLAUDE.md, package-lock.json,
 * the Next.js UI under pages/ or component/, ...) are recorded as an informational note
 * instead of blocking generation. See README.md#dirty-check-scoping.
 */
const SIMULATION_RELEVANT_PATHS = ['core', 'util', 'package.json', 'tsconfig.json']

interface Args {
  ti4calc: string
  out: string
  iterations: number
  only?: string
}

function parseArgs(argv: string[]): Args {
  const raw: Record<string, string> = {}
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i]
    if (!arg.startsWith('--')) {
      throw new Error(`Unexpected positional argument: ${arg}`)
    }
    const key = arg.slice(2)
    const value = argv[i + 1]
    if (value === undefined || value.startsWith('--')) {
      throw new Error(`Missing value for --${key}`)
    }
    raw[key] = value
    i += 1
  }

  for (const required of ['ti4calc', 'out']) {
    if (raw[required] === undefined) {
      throw new Error(`Missing required argument --${required}`)
    }
  }

  const iterations = raw.iterations === undefined ? 1_000_000 : Number(raw.iterations)
  if (!Number.isInteger(iterations) || iterations <= 0) {
    throw new Error(`--iterations must be a positive integer, got: ${raw.iterations}`)
  }

  return {
    ti4calc: resolve(raw.ti4calc),
    out: resolve(raw.out),
    iterations,
    only: raw.only,
  }
}

function git(root: string, args: string[]): string {
  return execFileSync('git', ['-C', root, ...args], { encoding: 'utf8' }).trim()
}

/**
 * Refuses to generate when any simulation-relevant path is dirty: a fixture that pins a
 * commit hash but was actually produced from modified sources is worse than no fixture.
 * Returns the (possibly empty) list of dirty paths OUTSIDE that scope, for the record.
 */
function checkTi4calcCleanliness(root: string): { commit: string; dirtyOutsideScope: string[] } {
  const commit = git(root, ['rev-parse', 'HEAD'])

  const scoped = git(root, ['status', '--porcelain', '--', ...SIMULATION_RELEVANT_PATHS])
  if (scoped.length > 0) {
    throw new Error(
      'Refusing to generate: the ti4calc checkout has uncommitted changes in ' +
        `simulation-relevant paths (${SIMULATION_RELEVANT_PATHS.join(', ')}):\n${scoped}\n` +
        'Fixtures pin a commit hash, so they must be produced from a pristine tree. ' +
        'Stash or revert those changes and re-run.',
    )
  }

  const all = git(root, ['status', '--porcelain'])
  const dirtyOutsideScope = all
    .split('\n')
    .map((line) => line.trim())
    .filter((line) => line.length > 0)
    .map((line) => line.replace(/^\S+\s+/, ''))
    .sort()

  return { commit, dirtyOutsideScope }
}

/** Matches a fixture id against a `--only` glob where `*` means "any run of characters". */
function matchesGlob(id: string, glob: string): boolean {
  const pattern = glob
    .split('*')
    .map((part) => part.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
    .join('.*')
  return new RegExp(`^${pattern}$`).test(id)
}

/**
 * Recursively sorts every object key. Two reasons this matters:
 *  1. It makes regeneration diffs limited to values that genuinely changed.
 *  2. ti4calc's survivor maps are plain JS objects whose key order is INSERTION order, i.e.
 *     the order outcomes happened to first occur. Without sorting, every run would reshuffle
 *     them and the diff would be unreadable.
 */
function canonicalize(value: unknown): unknown {
  if (Array.isArray(value)) {
    return value.map(canonicalize)
  }
  if (value !== null && typeof value === 'object') {
    const source = value as Record<string, unknown>
    const sorted: Record<string, unknown> = {}
    for (const key of Object.keys(source).sort()) {
      sorted[key] = canonicalize(source[key])
    }
    return sorted
  }
  return value
}

/** Drops zero-valued unit counts so the file records only what is actually present. */
function nonzero(counts: Record<string, number>): Record<string, number> {
  const out: Record<string, number> = {}
  for (const [key, value] of Object.entries(counts)) {
    if (value !== 0) {
      out[key] = value
    }
  }
  return out
}

interface Ti4calcModules {
  getBattleReport: (attacker: unknown, defender: unknown, place: string, times: number) => BattleReport
  createParticipant: (side: string, faction?: string) => Record<string, unknown>
  getUnitMap: (units?: Record<string, number>) => Record<string, number>
  getAllBattleEffects: () => { name: string }[]
}

interface BattleReport {
  attacker: number
  draw: number
  defender: number
  numberOfRolls: number
  attackerSurvivers: Record<string, number>
  defenderSurvivers: Record<string, number>
}

async function loadTi4calc(root: string): Promise<Ti4calcModules> {
  const load = (relative: string) => import(pathToFileURL(join(root, relative)).href)
  const [index, battleSetup, battleEffects] = await Promise.all([
    load('core/index.ts'),
    load('core/battleSetup.ts'),
    load('core/battleeffect/battleEffects.ts'),
  ])
  return {
    getBattleReport: index.getBattleReport,
    createParticipant: battleSetup.createParticipant,
    getUnitMap: battleSetup.getUnitMap,
    getAllBattleEffects: battleEffects.getAllBattleEffects,
  }
}

/**
 * MANDATORY pre-flight. ti4calc resolves effect names with `find(...)!` and then dereferences
 * the result (core/battleSetup.ts:94-99), so an unknown name crashes with an opaque
 * "cannot read property 'faction' of undefined" *after* an expensive run has already started.
 * Validating names and unit keys up front turns that into a clear message in under a second.
 */
function preflight(fixtures: FixtureSpec[], ti4calc: Ti4calcModules): void {
  const knownEffects = new Set(ti4calc.getAllBattleEffects().map((effect) => effect.name))
  const knownUnits = new Set(Object.keys(ti4calc.getUnitMap()))
  const problems: string[] = []

  const seenIds = new Set<string>()
  for (const fixture of fixtures) {
    if (seenIds.has(fixture.id)) {
      problems.push(`${fixture.id}: duplicate fixture id`)
    }
    seenIds.add(fixture.id)

    // A fixture the engine tier cannot translate and the pipeline tier does not reproduce is a
    // fixture compared against nothing. The Java meta-test asserts the same thing over the written
    // corpus; asserting it here too keeps a mistake from costing a 1M-trial run first.
    if (fixture.engineIncomparable !== undefined && fixture.botSetup === undefined) {
      problems.push(
        `${fixture.id}: sets engineIncomparable but carries no botSetup, so it would be compared at neither tier`,
      )
    }

    for (const [sideName, participant] of [
      ['attacker', fixture.attacker],
      ['defender', fixture.defender],
    ] as [string, ParticipantSpec][]) {
      for (const effectName of Object.keys(participant.battleEffects)) {
        if (!knownEffects.has(effectName)) {
          problems.push(
            `${fixture.id} (${sideName}): unknown battleEffect "${effectName}" -- ` +
              'not present in getAllBattleEffects()',
          )
        }
      }
      const unitKeyed: [string, Record<string, unknown>][] = [
        ['units', participant.units],
        ['unitUpgrades', participant.unitUpgrades],
        ['damagedUnits', participant.damagedUnits],
        ['galvanizedUnits', participant.galvanizedUnits],
      ]
      for (const [field, record] of unitKeyed) {
        for (const unitType of Object.keys(record)) {
          if (!knownUnits.has(unitType)) {
            problems.push(`${fixture.id} (${sideName}.${field}): unknown unit type "${unitType}"`)
          }
        }
      }
      if (Object.keys(nonzero(participant.units)).length === 0) {
        problems.push(`${fixture.id} (${sideName}): has no units`)
      }
    }
  }

  if (problems.length > 0) {
    throw new Error(`Pre-flight validation failed:\n  ${problems.join('\n  ')}`)
  }
}

function buildParticipant(
  spec: ParticipantSpec,
  sideName: 'attacker' | 'defender',
  ti4calc: Ti4calcModules,
): Record<string, unknown> {
  const participant = ti4calc.createParticipant(sideName, spec.faction)
  // ti4calc iterates `units` with objectEntries and expects all 12 keys; a partial object
  // silently yields participants missing unit slots. Always expand through getUnitMap.
  participant.units = ti4calc.getUnitMap(spec.units)
  participant.unitUpgrades = { ...spec.unitUpgrades }
  participant.damagedUnits = { ...spec.damagedUnits }
  participant.galvanizedUnits = { ...spec.galvanizedUnits }
  participant.battleEffects = { ...spec.battleEffects }
  participant.riskDirectHit = spec.riskDirectHit
  return participant
}

function serializeParticipant(spec: ParticipantSpec): Record<string, unknown> {
  return {
    faction: spec.faction,
    units: nonzero(spec.units),
    unitUpgrades: { ...spec.unitUpgrades },
    damagedUnits: nonzero(spec.damagedUnits),
    galvanizedUnits: nonzero(spec.galvanizedUnits),
    battleEffects: nonzero(spec.battleEffects),
    riskDirectHit: spec.riskDirectHit,
  }
}

/** Self-check on the oracle's own output before it is written to disk. */
function validateReport(fixture: FixtureSpec, report: BattleReport, iterations: number): void {
  const problems: string[] = []
  if (report.numberOfRolls !== iterations) {
    problems.push(`numberOfRolls ${report.numberOfRolls} !== requested ${iterations}`)
  }
  const outcomes = report.attacker + report.draw + report.defender
  if (outcomes !== report.numberOfRolls) {
    problems.push(`attacker+draw+defender (${outcomes}) !== numberOfRolls (${report.numberOfRolls})`)
  }
  const sum = (record: Record<string, number>) =>
    Object.values(record).reduce((a, b) => a + b, 0)
  if (sum(report.attackerSurvivers) !== report.attacker) {
    problems.push(
      `attackerSurvivers sums to ${sum(report.attackerSurvivers)} but attacker wins are ${report.attacker}`,
    )
  }
  if (sum(report.defenderSurvivers) !== report.defender) {
    problems.push(
      `defenderSurvivers sums to ${sum(report.defenderSurvivers)} but defender wins are ${report.defender}`,
    )
  }
  if (problems.length > 0) {
    throw new Error(`${fixture.id}: oracle output failed validation:\n  ${problems.join('\n  ')}`)
  }
}

async function main(): Promise<void> {
  const args = parseArgs(process.argv.slice(2))

  const { commit, dirtyOutsideScope } = checkTi4calcCleanliness(args.ti4calc)
  console.log(`ti4calc checkout: ${args.ti4calc}`)
  console.log(`ti4calc commit:   ${commit}`)
  if (dirtyOutsideScope.length > 0) {
    console.log(
      `ti4calc dirty (outside simulation scope, recorded but not blocking): ${dirtyOutsideScope.join(', ')}`,
    )
  }

  const ti4calc = await loadTi4calc(args.ti4calc)

  const selected = args.only
    ? FIXTURES.filter((fixture) => matchesGlob(fixture.id, args.only!))
    : FIXTURES
  if (selected.length === 0) {
    throw new Error(`--only '${args.only}' matched no fixtures`)
  }

  // Pre-flight the WHOLE matrix, not just the selection: a typo in an unselected fixture is
  // still a typo, and finding it now is free.
  preflight(FIXTURES, ti4calc)
  console.log(`pre-flight OK (${FIXTURES.length} fixtures validated)`)

  mkdirSync(args.out, { recursive: true })

  console.log(`generating ${selected.length} fixture(s) at ${args.iterations} iterations each\n`)
  const startedAll = Date.now()

  for (const fixture of selected) {
    const started = Date.now()
    const attacker = buildParticipant(fixture.attacker, 'attacker', ti4calc)
    const defender = buildParticipant(fixture.defender, 'defender', ti4calc)

    const report = ti4calc.getBattleReport(attacker, defender, fixture.place, args.iterations)
    validateReport(fixture, report, args.iterations)

    const elapsed = Date.now() - started

    const document = canonicalize({
      id: fixture.id,
      description: fixture.description,
      place: fixture.place,
      spec: {
        attacker: serializeParticipant(fixture.attacker),
        defender: serializeParticipant(fixture.defender),
      },
      result: {
        attacker: report.attacker,
        draw: report.draw,
        defender: report.defender,
        numberOfRolls: report.numberOfRolls,
        attackerSurvivers: report.attackerSurvivers,
        defenderSurvivers: report.defenderSurvivers,
      },
      generator: {
        tool: TOOL_ID,
        ti4calcCommit: commit,
        ti4calcDirty: dirtyOutsideScope,
        generatedAt: new Date().toISOString(),
        iterations: args.iterations,
      },
      // Tier fields. `engineComparable` says whether Ti4calcFixtureTranslator can build this
      // fixture at all; `botSetup` carries the PIPELINE-tier reproduction. Both are additive and
      // default when absent (`true` / `null`), which is what lets the 41 pre-stage-5 files stay
      // byte-frozen — regenerating them would move their `result`, and the corpus is one
      // measurement of one oracle commit.
      engineComparable: fixture.engineIncomparable === undefined,
      engineIncomparableReason: fixture.engineIncomparable ?? null,
      botSetup: fixture.botSetup ?? null,
      divergence: fixture.divergence ?? null,
    })

    const file = join(args.out, `${fixture.id}.json`)
    writeFileSync(file, `${JSON.stringify(document, null, 2)}\n`, 'utf8')

    const pct = (n: number) => `${((n / report.numberOfRolls) * 100).toFixed(2)}%`
    console.log(
      `${fixture.id.padEnd(26)} ${(elapsed / 1000).toFixed(1)}s  ` +
        `atk ${pct(report.attacker)} / draw ${pct(report.draw)} / def ${pct(report.defender)}`,
    )
  }

  console.log(`\ndone in ${((Date.now() - startedAll) / 1000).toFixed(1)}s -> ${args.out}`)
}

main().catch((error: unknown) => {
  console.error(error instanceof Error ? error.message : error)
  process.exit(1)
})
