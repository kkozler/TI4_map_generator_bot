/**
 * Authoring source for the ti4calc oracle fixture corpus.
 *
 * This file contains ONLY inputs. Results live in the generated JSON files under
 * `src/test/resources/combat-odds/ti4calc/`. Never paste expected numbers in here --
 * the whole point of the corpus is that the numbers come from the oracle, not from us.
 *
 * See `README.md` next to this file for how to run the generator, and
 * `src/test/resources/combat-odds/ti4calc/README.md` for the fixture JSON schema.
 */

export type Place = 'space' | 'ground'

/**
 * Mirrors ti4calc's `Participant` (core/battle-types.ts) minus `side`, which the
 * generator supplies. `units` holds ONLY nonzero entries; the generator expands it
 * through ti4calc's `getUnitMap()` so the full 12-key map reaches the engine.
 */
export interface ParticipantSpec {
  faction: string
  units: Record<string, number>
  unitUpgrades: Record<string, boolean>
  damagedUnits: Record<string, number>
  galvanizedUnits: Record<string, number>
  battleEffects: Record<string, number>
  riskDirectHit: boolean
}

/**
 * A catalogued divergence a fixture knowingly straddles. Set this only when the shape is worth
 * keeping despite a known, bounded disagreement between the engines -- the Java comparator reads
 * it and skips that fixture's statistical assertions, keeping only its structural ones.
 *
 * `ref` must point at a real heading anchor in
 * `src/test/resources/combat-odds/ti4calc/DIVERGENCES.md`; a meta-test asserts both directions of
 * that link, so an anchor typo or a deleted section fails the build.
 */
export interface DivergenceSpec {
  summary: string
  ref: string
}

/**
 * One side of a PIPELINE-tier fixture, expressed in bot vocabulary: the same battle the ti4calc
 * `ParticipantSpec` above describes, but built out of a real `Game`/`Player`/`Tile` state so it can
 * be pushed through `CombatSimStateMapper`. `Ti4calcPipelineFixtureTest` consumes it.
 *
 * The bot player is always `CombatTestHarness.pristinePlayer(faction)` — the printed baseline, no
 * technology researched — and `techs` is the ONLY thing that turns anything on. That is the point
 * of the tier: `da` -> `DuraniumArmor`, `nes` -> `NonEuclidean`, `unrelenting` -> `+1` from
 * `combat_modifiers.json` are data wirings the ENGINE tier's translator bypasses entirely (it
 * builds `SimUnit`s straight from the fixture), and this is where they get an oracle.
 *
 * Units are placed by BOT ASYNC ID (`ca` cruiser, `dn` dreadnought, `ff` fighter, `cv` carrier,
 * `gf` infantry, `pd` PDS) into one of the battle tile's two holder classes. No pipeline fixture
 * enters damaged — pre-damaged entry is an engine-tier shape (`space-04-damaged-entry`) and the
 * mapper's damage seeding has its own consistency suite — so there is deliberately no `damaged`
 * field here.
 */
export interface BotSideSpec {
  /** Bot faction alias, e.g. `'yssaril'`, `'sardakk'`, `'letnev'`, `'sol'`. */
  faction: string
  /** Technology ids researched on the pristine player, in application order. */
  techs: string[]
  /** Units placed in the battle tile's space area. */
  space: Record<string, number>
  /** Units placed on `BotSetupSpec.planet`. */
  planet: Record<string, number>
  /**
   * Declared Direct Hit charges, injected as a hypothetical `SimEffect.DirectHit(n)` — the same
   * route the milestone-7 what-if toggle layer uses. There is no board state for a played action
   * card, so a declaration is the only headless way to reach the effect.
   */
  directHitCharges: number
  /**
   * Hypothetically declared Graviton Laser System (`SimHypotheticals.gravitonDeclared`). The real
   * declaration writes a `<faction>graviton` stored value; the sim must leave no footprint, so the
   * hypothetical flag is the supported route. Pair it with `gls` in `techs` — the milestone-6
   * enumeration gates the option on `hasTechReady("gls")`.
   */
  gravitonDeclared: boolean
}

/**
 * The bot-side reproduction of a fixture (PIPELINE tier). When present, the fixture additionally
 * runs through `CombatTestHarness` -> `CombatSimStateMapper` -> `CombatSimulator` and is compared
 * against the same ti4calc numbers with the same tolerance the ENGINE tier uses.
 */
export interface BotSetupSpec {
  /** Which mapper entry point the fixture runs through. */
  surface: 'SPACE_WITH_OPENERS' | 'INVASION'
  /** Bot system id the battle happens in. */
  tile: string
  /** The tile's planet: the invaded planet for `INVASION`, the PDS's home for a space fixture. */
  planet: string
  /**
   * Which side is the game's active player. NOT cosmetic: `CombatModHelper`'s `opponent_tech`
   * block (Antimass Deflectors and friends) only applies when the rolling player or its opponent
   * is the active player, which is always true when the step really fires.
   */
  activePlayer: 'attacker' | 'defender'
  /** Declared invasion options; `INVASION` only, and `false`/`false` throughout this tier. */
  invasionOptions: { disableDeclared: boolean; blitzDeclared: boolean }
  attacker: BotSideSpec
  defender: BotSideSpec
  /**
   * Canonical deterministic rendering of the mapped `SimBattleSpec`, one element per line — the
   * mapping golden. Authored by print-then-paste from a first run (the test prints the actual
   * rendering on mismatch) and never by hand, so it records what the mapper DOES; a difference is
   * always deterministic and always diagnosable, which is why the born-failing procedure looks here
   * before believing a statistical deviation.
   */
  expectedSpec: string[] | null
}

export interface FixtureSpec {
  id: string
  description: string
  place: Place
  attacker: ParticipantSpec
  defender: ParticipantSpec
  /** Omit unless the fixture straddles a catalogued divergence; the generator writes `null`. */
  divergence?: DivergenceSpec
  /**
   * Set to the REASON when `Ti4calcFixtureTranslator` cannot represent this fixture, which makes
   * the generator write `engineComparable: false` and `engineIncomparableReason: <this>`; omit
   * (the normal case) and it writes `true`/`null`. The engine tier translates a fixture into
   * `SimUnit`s directly, with a deliberately narrow table — no faction modifiers, one bot model id
   * per ti4calc unit type — so a fixture whose ti4calc side leans on either is unrepresentable
   * there BY DESIGN, not by omission. Marking it skips only the ENGINE-tier run: the PIPELINE tier
   * still compares the same statistics against the same oracle numbers, so no coverage is lost.
   *
   * Only a fixture carrying a `botSetup` may set this — a fixture comparable at neither tier tests
   * nothing, and a meta-test enforces it.
   */
  engineIncomparable?: string
  /** Present only on PIPELINE-tier fixtures; the generator writes `null` for every other one. */
  botSetup?: BotSetupSpec
}

/**
 * Every fixture uses Yssaril on both sides unless it explicitly names another faction.
 *
 * Verified vanilla for our purposes: Yssaril's only entry in ti4calc's faction table is a
 * flagship stat transform (core/factions/yssaril.ts:4-24, `type: 'faction'`, `place: 'space'`),
 * so it contributes nothing to any fixture that does not declare a flagship. Picking a faction
 * with zero auto-applied non-flagship effects keeps `spec` a faithful description of what
 * actually rolled.
 *
 * The ground fixtures get it twice over: `getParticipantBattleEffects` keeps only effects whose
 * `place` is `'both'` or the battle's own (core/battleSetup.ts:118-120), and that entry is
 * `place: 'space'`, so it is filtered out of a ground battle before it can transform anything.
 *
 * The `faction-*` tier below is the deliberate exception -- see the block comment above it.
 */
const DEFAULT_FACTION = 'Yssaril'

interface SideOptions {
  faction?: string
  unitUpgrades?: Record<string, boolean>
  damagedUnits?: Record<string, number>
  galvanizedUnits?: Record<string, number>
  battleEffects?: Record<string, number>
  riskDirectHit?: boolean
}

function side(units: Record<string, number>, opts: SideOptions = {}): ParticipantSpec {
  return {
    faction: opts.faction ?? DEFAULT_FACTION,
    units,
    unitUpgrades: opts.unitUpgrades ?? {},
    damagedUnits: opts.damagedUnits ?? {},
    galvanizedUnits: opts.galvanizedUnits ?? {},
    battleEffects: opts.battleEffects ?? {},
    // Every fixture in this tier rides the default. `riskDirectHit: false` means something
    // materially different in ti4calc than the bot's AVOID_DIRECT_HIT policy does -- see
    // DIVERGENCES.md#risk-direct-hit-semantics -- so the false branch is deliberately unfixtured.
    riskDirectHit: opts.riskDirectHit ?? true,
  }
}

interface BotSideOptions {
  techs?: string[]
  space?: Record<string, number>
  planet?: Record<string, number>
  directHitCharges?: number
  gravitonDeclared?: boolean
}

/** A PIPELINE-tier side; `faction` is a BOT alias, not a ti4calc `Faction` name. */
function botSide(faction: string, opts: BotSideOptions = {}): BotSideSpec {
  return {
    faction,
    techs: opts.techs ?? [],
    space: opts.space ?? {},
    planet: opts.planet ?? {},
    directHitCharges: opts.directHitCharges ?? 0,
    gravitonDeclared: opts.gravitonDeclared ?? false,
  }
}

/**
 * The battle system every pipeline fixture uses: Wellon (`systems/19.json`) — one planet, no
 * wormhole, no anomaly. The wormhole matters: `SimEffectDetector` emits a Dimensional Splicer
 * start-of-combat hit for a `ds` holder in a wormhole system, and an anomaly would add a nebula
 * defence bonus on both engines. A pristine player holds neither tech, but the tile is fixed here
 * so that a future fixture cannot acquire either by accident.
 */
const PIPELINE_TILE = '19'
const PIPELINE_PLANET = 'wellon'

interface PipelineOptions {
  surface?: 'SPACE_WITH_OPENERS' | 'INVASION'
  activePlayer?: 'attacker' | 'defender'
  expectedSpec?: string[]
}

function botSetup(attacker: BotSideSpec, defender: BotSideSpec, opts: PipelineOptions = {}): BotSetupSpec {
  return {
    surface: opts.surface ?? 'SPACE_WITH_OPENERS',
    tile: PIPELINE_TILE,
    planet: PIPELINE_PLANET,
    activePlayer: opts.activePlayer ?? 'attacker',
    invasionOptions: { disableDeclared: false, blitzDeclared: false },
    attacker,
    defender,
    expectedSpec: opts.expectedSpec ?? null,
  }
}

/**
 * Design constraints baked into this tier (do not deviate when adding fixtures here):
 *
 *  - At most ONE sustaining unit TYPE per side in any fixture that involves Direct Hit,
 *    Duranium Armor or Emergency Repairs. The two engines order sustain assignment
 *    differently (DIVERGENCES.md#sustain-order), and that only becomes observable when a
 *    side holds two or more distinct sustainer types.
 *  - NO mechs in space fixtures. The engines disagree on where a mech sits in the space
 *    kill order (DIVERGENCES.md#kill-order-mech-vs-carrier).
 *  - Morale Boost and Shields Holding counts never exceed 1. At 2+ the engines disagree on
 *    charge semantics (DIVERGENCES.md#morale-boost-and-shields-holding-stacking).
 *
 * Additional constraints for GROUND fixtures:
 *
 *  - NO fighters on a ground side. ti4calc cannot represent a committed fighter at all --
 *    ground membership requires `isGroundForce` and fighters do not have it, so ti4calc drops
 *    them from the rolls, the kill order AND the liveness check while the bot fights them
 *    (DIVERGENCES.md#kill-order-ground). Naalu shapes are unfixturable against this oracle.
 *  - Mech is the ONLY ground sustainer, so "one sustainer type per side" is automatic. Keep it
 *    that way: a second ground sustainer (a faction flagship is not one, but a future
 *    sustaining ground unit would be) re-opens DIVERGENCES.md#sustain-order.
 *  - Magen Defense Grid fixtures stay sustainer-free on the side that eats the hit. The two
 *    engines pick that unit by different rules, and only a side with no sustainer at all makes
 *    the two choices coincide.
 *  - Ships in a ground fixture are BOMBARDMENT platforms and nothing else: they never roll
 *    combat, are never targeted and never die. They do, however, still appear in ti4calc's
 *    survivor strings, which is a comparator concern rather than a matrix one.
 *
 * Additional constraints for the FACTION tier (`faction-*`), which is the only place a fixture
 * names a faction other than Yssaril:
 *
 *  - `getParticipantBattleEffects` pushes EVERY `type: 'faction'` effect of the selected faction
 *    unconditionally (core/battleSetup.ts:104-107). It filters on `place` (:118-120) and NOT on
 *    side, and unit-level effects go in through `fixUnitBattleEffects` (:56-57) with no place
 *    filter at all. So picking a faction opts into all of its `type: 'faction'` entries whether
 *    the fixture wants them or not. Before adding a faction here, read
 *    `core/factions/<name>.ts` and check every `type: 'faction'` entry against the exact
 *    composition: `faction-ability`, `faction-tech`, `agent`, `commander` and `promissary`
 *    entries are NOT auto-applied (they need a matching `battleEffects` name), but `faction`
 *    entries are. Two in this tier are live traps: Crimson Rebellion auto-buffs DESTROYERS to
 *    combat 8 and Ral Nel auto-attaches a structure SPACE CANNON ability to every DESTROYER, so
 *    neither fixture fields one.
 *  - `unitUpgrades` stays EMPTY on every faction fixture. `getUnitUpgrade` prefers a matching
 *    faction tech over the generic upgrade (core/battleeffect/unitUpgrades.ts:148-158), which
 *    would quietly swap the unit being tested for a different one.
 *  - Flagships are SPACE only. ti4calc's flagship is `isGroundForce: false`
 *    (core/unit.ts:192-204), so one placed in a ground battle is dropped from the rolls, the kill
 *    order and the liveness check -- the same shape as a committed fighter. The translator
 *    refuses it.
 */
export const FIXTURES: FixtureSpec[] = [
  {
    id: 'space-01-plain-cruisers',
    description:
      'Symmetric baseline: 3 cruisers a side, no upgrades, no effects. Exercises the bare roll/assign loop and should come out near-symmetric with a nontrivial draw rate.',
    place: 'space',
    attacker: side({ cruiser: 3 }),
    defender: side({ cruiser: 3 }),
  },
  {
    id: 'space-02-mixed-plain',
    description:
      'Asymmetric plain fleets mixing a sustainer, fighters and a carrier. Exercises the default kill order across four unit types with no effects in play.',
    place: 'space',
    attacker: side({ dreadnought: 1, fighter: 2 }),
    defender: side({ cruiser: 3, carrier: 1 }),
  },
  {
    id: 'space-03-upgrades',
    description:
      'Unit upgrades on both sides: attacker Cruiser II and Fighter II, defender Dreadnought II. Exercises the unit-upgrade transform path (and, incidentally, Dreadnought II Direct Hit immunity with no Direct Hit in play).',
    place: 'space',
    attacker: side({ cruiser: 2, fighter: 3 }, { unitUpgrades: { cruiser: true, fighter: true } }),
    defender: side({ dreadnought: 2, carrier: 2 }, { unitUpgrades: { dreadnought: true } }),
  },
  {
    id: 'space-04-damaged-entry',
    description:
      'Attacker enters with 2 of 3 dreadnoughts already damaged. Exercises pre-damaged entry state and the interaction between damage and the kill order.',
    place: 'space',
    attacker: side({ dreadnought: 3 }, { damagedUnits: { dreadnought: 2 } }),
    defender: side({ cruiser: 2, fighter: 4 }),
  },
  {
    id: 'space-05-warsun-wall',
    description:
      'One war sun into a wall of 2 dreadnoughts and 4 fighters. Exercises multi-die combat rolls against a body-count defence; the war sun is expected to lose badly.',
    place: 'space',
    attacker: side({ warsun: 1 }),
    defender: side({ dreadnought: 2, fighter: 4 }),
  },
  {
    id: 'space-06-morale-boost',
    description:
      'Symmetric cruisers, attacker holds a single Morale Boost charge. Exercises the one-round +1-to-hit charge on top of the space-01 baseline.',
    place: 'space',
    attacker: side({ cruiser: 3 }, { battleEffects: { 'Morale Boost': 1 } }),
    defender: side({ cruiser: 3 }),
  },
  {
    id: 'space-07-fighter-prototype',
    description:
      'Fighter swarm with Fighter Prototype into two cruisers. Exercises a first-round-only temporary hit bonus scoped to a single unit type.',
    place: 'space',
    attacker: side({ fighter: 6 }, { battleEffects: { 'Fighter Prototype': 1 } }),
    defender: side({ cruiser: 2 }),
  },
  {
    id: 'space-08-direct-hit',
    description:
      'Cruisers with two Direct Hit charges into three dreadnoughts. Exercises the on-enemy-sustain destroy trigger and charge exhaustion; attacker should fare better than an identical fight without the charges.',
    place: 'space',
    attacker: side({ cruiser: 4 }, { battleEffects: { 'Direct Hit': 2 } }),
    defender: side({ dreadnought: 3 }),
  },
  {
    id: 'space-09-shields-holding',
    description:
      'Symmetric cruisers, defender holds a single Shields Holding charge. Exercises the pre-assignment hit-cancellation window.',
    place: 'space',
    attacker: side({ cruiser: 4 }),
    defender: side({ cruiser: 4 }, { battleEffects: { 'Shields Holding': 1 } }),
  },
  {
    id: 'space-10-duranium',
    description:
      'Symmetric dreadnoughts, attacker holds Duranium Armor. Exercises the once-per-round repair of a unit damaged in an earlier round.',
    place: 'space',
    attacker: side({ dreadnought: 3 }, { battleEffects: { 'Duranium Armor': 1 } }),
    defender: side({ dreadnought: 3 }),
    divergence: {
      summary:
        "Both sides are all-dreadnought, so both engines routinely hold two damaged dreadnoughts damaged in different rounds. ti4calc's kill selection then sacrifices the more recently damaged one specifically to leave the other repairable; the bot's cost-ordered kill has no such tiebreak. Measured blast radius: attacker win 69.07% (ti4calc, 1M) vs 65.9-66.2% (bot, 100k, four seeds), with the attacker's 1- and 2-survivor bins and the defender's 1-, 2- and 3-survivor bins likewise outside tolerance. Draw and 3-survivor rates agree.",
      ref: 'DIVERGENCES.md#duranium-armor-kill-order-recency',
    },
  },
  {
    id: 'space-11-duranium-vs-dh',
    description:
      'Duranium Armor dreadnoughts against cruisers holding two Direct Hit charges. Exercises repair racing against sustain punishment -- the interaction most likely to expose a repair/damage-timing bug.',
    place: 'space',
    attacker: side({ dreadnought: 3 }, { battleEffects: { 'Duranium Armor': 1 } }),
    defender: side({ cruiser: 4 }, { battleEffects: { 'Direct Hit': 2 } }),
  },
  {
    id: 'space-12-assault-cannon',
    description:
      'Attacker meets the 3-non-fighter-ship threshold for Assault Cannon. Exercises the at-start free kill of the opponent cheapest non-fighter ship.',
    place: 'space',
    attacker: side({ cruiser: 3, fighter: 2 }, { battleEffects: { 'Assault Cannon': 1 } }),
    defender: side({ dreadnought: 2, fighter: 2 }),
  },
  {
    id: 'space-13-emergency-repairs',
    description:
      'Symmetric dreadnoughts, attacker holds Emergency Repairs. Exercises the once-per-fight repair-all-sustainers window.',
    place: 'space',
    attacker: side({ dreadnought: 3 }, { battleEffects: { 'Emergency Repairs': 1 } }),
    defender: side({ dreadnought: 3 }),
  },
  {
    id: 'space-14-afb',
    description:
      'Three destroyers into a fighter screen behind a carrier. Exercises base anti-fighter barrage. WEAK WIN-RATE SIGNAL: base AFB is only 2 dice at 9, so it removes ~1.2 fighters before combat, and the defender wins ~94% either way -- swapping the destroyers for AFB-less cruisers (which have strictly better combat) moves the attacker win rate by under half a point. The AFB evidence in this fixture lives in the defender survivor histogram, not the win rate. See DIVERGENCES.md#graviton-and-afb-coverage-gaps.',
    place: 'space',
    attacker: side({ destroyer: 3 }),
    defender: side({ fighter: 6, carrier: 1 }),
  },
  {
    id: 'space-15-afb-destroyer2',
    description:
      'Two Destroyer II into fighters screening cruisers. Exercises the upgraded barrage profile (3 dice at 6 rather than 2 at 9) with fewer barrage platforms. The upgrade is decisive here -- the same fleet with base destroyers loses essentially 100% of the time -- but the attacker still only wins ~2%, so the signal sits near the floor and a comparator using absolute percentage-point tolerances will have little power on it. See DIVERGENCES.md#graviton-and-afb-coverage-gaps.',
    place: 'space',
    attacker: side({ destroyer: 2 }, { unitUpgrades: { destroyer: true } }),
    defender: side({ fighter: 6, cruiser: 2 }),
  },
  {
    id: 'space-16-space-cannon',
    description:
      'Cruisers into a fighter/carrier fleet backed by 2 PDS. Baseline for the space-cannon opener; also the baseline that space-17 through space-19 perturb one modifier at a time.',
    place: 'space',
    attacker: side({ cruiser: 3 }),
    defender: side({ fighter: 3, carrier: 1, pds: 2 }),
  },
  {
    id: 'space-17-graviton',
    description:
      "Defender's PDS fire under Graviton Laser System, forcing space-cannon hits onto non-fighter ships. The attacking fleet is deliberately mixed (2 cruisers screened by 4 fighters) so the redirection has somewhere to land: without Graviton the opener eats fighters, with it the cruisers take the hits instead. Measured swing 89.7% -> 80.0% attacker. Note this fixture does NOT share space-16's attacker, so it is not a one-variable delta against it -- an all-non-fighter attacking fleet gives Graviton nothing to redirect and makes the fixture a no-op. See DIVERGENCES.md#graviton-and-afb-coverage-gaps.",
    place: 'space',
    attacker: side({ cruiser: 2, fighter: 4 }),
    defender: side(
      { fighter: 3, carrier: 1, pds: 2 },
      { battleEffects: { 'Graviton Laser System': 1 } },
    ),
  },
  {
    id: 'space-18-antimass',
    description:
      'space-16 plus attacker Antimass Deflectors. Exercises the -1 penalty applied to the enemy space-cannon roll.',
    place: 'space',
    attacker: side({ cruiser: 3 }, { battleEffects: { 'Antimass Deflectors': 1 } }),
    defender: side({ fighter: 3, carrier: 1, pds: 2 }),
  },
  {
    id: 'space-19-plasma-scoring',
    description:
      'space-16 with defender PDS II plus Plasma Scoring. Exercises the upgraded space-cannon hit value stacked with the extra die.',
    place: 'space',
    attacker: side({ cruiser: 3 }),
    defender: side(
      { fighter: 3, carrier: 1, pds: 2 },
      { unitUpgrades: { pds: true }, battleEffects: { 'Plasma Scoring': 1 } },
    ),
  },
  {
    id: 'ground-01-plain',
    description:
      'Ground baseline: 4 infantry into 3, no upgrades, no effects, no ships. Exercises the bare ground roll/assign loop with nothing else in play — the fixture every other ground shape perturbs.',
    place: 'ground',
    attacker: side({ infantry: 4 }),
    defender: side({ infantry: 3 }),
  },
  {
    id: 'ground-02-mech',
    description:
      'The only ground fixture with a sustainer: attacker fields 3 infantry behind 1 mech. Exercises ground Sustain Damage (unconditional in ti4calc on the ground, core/battle.ts:541) and the infantry-before-mech kill order both engines share.',
    place: 'ground',
    attacker: side({ infantry: 3, mech: 1 }),
    defender: side({ infantry: 4 }),
  },
  {
    id: 'ground-03-upgraded-inf',
    description:
      'Infantry II on both sides (combat 7 rather than 8). Exercises the ground unit-upgrade transform path; symmetric in kind so the upgrade shows up as a shorter fight rather than as a win-rate swing.',
    place: 'ground',
    attacker: side({ infantry: 5 }, { unitUpgrades: { infantry: true } }),
    defender: side({ infantry: 4 }, { unitUpgrades: { infantry: true } }),
  },
  {
    id: 'ground-04-bombardment',
    description:
      'Two dreadnoughts bombard ahead of 4 infantry landing on 3. Baseline for the bombardment opener, and the baseline that ground-05, ground-06 and ground-09 perturb one modifier at a time. The dreadnoughts never fight and never die — they are bombardment platforms only — but ti4calc still lists them in the attacker survivor string.',
    place: 'ground',
    attacker: side({ dreadnought: 2, infantry: 4 }),
    defender: side({ infantry: 3 }),
  },
  {
    id: 'ground-05-x89',
    description:
      "ground-04's shape with X-89 Bacterial Weapon on the attacker and a fourth defending infantry. Exercises the doubling of BOTH bombardment and ground-combat hits (core/battleeffect/tech.ts:106-134, two separate hooks).",
    place: 'ground',
    attacker: side({ dreadnought: 2, infantry: 4 }, { battleEffects: { 'X-89 Bacterial Weapon': 1 } }),
    defender: side({ infantry: 4 }),
  },
  {
    id: 'ground-06-planetary-shield',
    description:
      "ground-04 plus a defending PDS. Exercises the Planetary Shield suppression: ti4calc skips bombardment entirely when ANY defending unit has planetaryShield (core/battle.ts:169-171), so the two dreadnoughts contribute nothing. The PDS still fires SPACE CANNON at the landing infantry — in a ground battle only the defender's does (core/battle.ts:195-208).",
    place: 'ground',
    attacker: side({ dreadnought: 2, infantry: 4 }),
    defender: side({ infantry: 3, pds: 1 }),
  },
  {
    id: 'ground-07-disable',
    description:
      "ground-06 with attacker Disable. Exercises the card's two simultaneous strips: the defending PDS loses Planetary Shield (so bombardment resolves after all) AND Space Cannon (so the defensive opener disappears) — core/battleeffect/actioncard.ts:135-153.",
    place: 'ground',
    attacker: side({ dreadnought: 2, infantry: 4 }, { battleEffects: { Disable: 1 } }),
    defender: side({ infantry: 3, pds: 1 }),
  },
  {
    id: 'ground-08-warsun-bypass',
    description:
      "ground-06 with the bombarding ships replaced by a war sun. Exercises the war sun's printed Planetary Shield strip, which in ti4calc is a per-unit battleEffect applied to every enemy unit at setup (core/unit.ts:280-292 via core/battleSetup.ts:56, 194). Unlike Disable it leaves the PDS's Space Cannon intact, so this fixture runs BOTH openers.",
    place: 'ground',
    attacker: side({ warsun: 1, infantry: 4 }),
    defender: side({ infantry: 3, pds: 1 }),
  },
  {
    id: 'ground-09-bunker',
    description:
      "ground-05's shape with defender Bunker instead of attacker X-89. Exercises the -4 to each bombardment roll, which ti4calc models as a permanent hitBonus of -1 x 4 on every bombarding enemy unit (core/battleeffect/actioncard.ts:45-58) and the roll threshold reads as hit - hitBonus (core/roll.ts:17) — so the dreadnoughts bombard at 9 rather than 5.",
    place: 'ground',
    attacker: side({ dreadnought: 2, infantry: 4 }),
    defender: side({ infantry: 4 }, { battleEffects: { Bunker: 1 } }),
  },
  {
    id: 'ground-10-magen',
    description:
      "ground-01's shape, evened to 4 a side, with defender Magen Defense Grid. Exercises the free hit produced against the opponent at the start of ground combat (core/battleeffect/tech.ts:41-55). Deliberately sustainer-free on BOTH sides: ti4calc routes the hit through hitsAssignedByEnemy, which destroys the opponent's most valuable NON-sustainer and only sustains when every unit sustains (core/battle.ts:447-468), whereas the bot's injected hits sustain first — with no mech anywhere the two rules cannot be told apart.",
    place: 'ground',
    attacker: side({ infantry: 4 }),
    defender: side({ infantry: 4 }, { battleEffects: { 'Magen Defense Grid': 1 } }),
  },
  {
    id: 'faction-01-deepwrought',
    description:
      "Flagship duel: Deepwrought's D.W.S. Luminous (combat 7 x2) against Vuil'Raith's The Terror Between (combat 5 x2), two fighters a side as escort. Both stat lines are auto-applied `type: 'faction'` transformUnit entries and are the ONLY faction entry either faction has (core/factions/deepwrought.ts:4-24, core/factions/vuilRaith.ts:4-27), so nothing else rides along. Vuil'Raith's flagship also carries Bombardment 5, which is inert in space: neither engine resolves a bombardment step there, and the translator emits the volley only for a ground fixture.",
    place: 'space',
    attacker: side({ flagship: 1, fighter: 2 }, { faction: 'Deepwrought' }),
    defender: side({ flagship: 1, fighter: 2 }, { faction: "Vuil'Raith" }),
  },
  {
    id: 'faction-02-obsidian',
    description:
      "The tier's widest stat line: Obsidian's Heaven's Hollow rolls THREE combat dice at 5 against Muaat's The Inferno at 5 x2, two cruisers a side as escort. Obsidian's file also holds an agent, a commander and a plot card, all of which apply +1s or free kills — none is auto-applied, because `getParticipantBattleEffects` pushes only `type: 'faction'` entries and those are typed `agent`, `commander` and `faction-ability` (core/factions/obsidian.ts:26-134). Muaat's flagship transform is its only entry.",
    place: 'space',
    attacker: side({ flagship: 1, cruiser: 2 }, { faction: 'Obsidian' }),
    defender: side({ flagship: 1, cruiser: 2 }, { faction: 'Muaat' }),
  },
  {
    id: 'faction-03-bastion',
    description:
      "The only faction fixture with an opener, and the only asymmetric one: Clan of Saar's Son of Ragh carries ANTI-FIGHTER BARRAGE 6 (x4) on top of combat 5 x2 (core/factions/clanOfSaar.ts:4-31), so the defender shreds most of the attacker's three-fighter screen before the first combat round. Facing it, Last Bastion's The Egeiro rolls a single die at 9 — ti4calc's `count: 1` (core/factions/lastBastion.ts:14-33; note that entry's own `description` string says '9x2' and disagrees with its code, and the bot's data agrees with the CODE). Deliberately lopsided in the defender's favour, so the win rate carries less signal than the survivor histograms do. Last Bastion's planet bonus, mech galvanize, agent, hero and Proxima Targeting VI are all `faction-ability`/`agent`/`faction-tech` and are not auto-applied.",
    place: 'space',
    attacker: side({ flagship: 1, fighter: 3 }, { faction: 'Last Bastion' }),
    defender: side({ flagship: 1, fighter: 3 }, { faction: 'Clan of Saar' }),
  },
  {
    id: 'faction-04-crimson',
    description:
      "Two sustainer types a side — flagship plus dreadnought — with identical 5 x2 flagships (Crimson Rebellion's Quietus, Firmament's Heaven's Eye). The engines pick different sustainers (DIVERGENCES.md#sustain-order: ti4calc spends the dreadnought's first, the bot the flagship's), which is count-neutral here because no effect in the fixture cares WHICH unit is damaged and both engines then kill dreadnoughts before the flagship. NO DESTROYERS on purpose: Crimson Rebellion's second `type: 'faction'` entry auto-buffs every destroyer to combat 8 (core/factions/crimsonRebellion.ts:41-53). Its flagship's ability-stripping aura and Firmament's self-repair are `faction-ability` entries and are not auto-applied — which matters, since either would move the numbers a long way.",
    place: 'space',
    attacker: side({ flagship: 1, dreadnought: 2 }, { faction: 'Crimson Rebellion' }),
    defender: side({ flagship: 1, dreadnought: 2 }, { faction: 'Firmament' }),
  },
  {
    id: 'faction-05-ralnel',
    description:
      "Ral Nel Consortium's Last Dispatch (combat 8 x2 — the tier's worst flagship hit value that still rolls two dice) against Yssaril's Y'sia Y'ssrila at 5 x2, two cruisers a side. NO DESTROYERS on purpose: Ral Nel's second `type: 'faction'` entry attaches a structure SPACE CANNON ability to every destroyer (core/factions/ralNelConsortium.ts:43-59), which would fire an opener out of counts this fixture never declares. Its structure counts, Alarum mech ability and Linkship upgrade are `faction-ability`/`faction-tech` entries and are not auto-applied.",
    place: 'space',
    attacker: side({ flagship: 1, cruiser: 2 }, { faction: 'Ral Nel Consortium' }),
    defender: side({ flagship: 1, cruiser: 2 }, { faction: 'Yssaril' }),
  },
  {
    id: 'faction-06-firmament-gr',
    description:
      "Negative control for the faction tier: 4 infantry a side, Firmament against Deepwrought, and the result must be indistinguishable from ground-01's shape. Every `type: 'faction'` entry either faction has is `place: 'space'`, and `getParticipantBattleEffects` filters on place before anything is applied (core/battleSetup.ts:118-120), so a Thunder's Edge faction contributes exactly nothing to a ground battle. If this fixture ever disagrees, a faction effect is leaking across the place filter.",
    place: 'ground',
    attacker: side({ infantry: 4 }, { faction: 'Firmament' }),
    defender: side({ infantry: 4 }, { faction: 'Deepwrought' }),
  },
  {
    id: 'galv-01-combat',
    description:
      'Three galvanized cruisers (one extra combat die each) against four plain cruisers. Exercises galvanize on the combat roll, plus its tie-break role in the kill and sustain orders.',
    place: 'space',
    attacker: side({ cruiser: 3 }, { galvanizedUnits: { cruiser: 3 } }),
    defender: side({ cruiser: 4 }),
  },
  {
    id: 'galv-02-opener',
    description:
      'space-16 with both defender PDS galvanized. Exercises galvanize on a non-combat (space-cannon) roll, where the extra die lands in the pre-combat opener rather than the combat loop.',
    place: 'space',
    attacker: side({ cruiser: 3 }),
    defender: side({ fighter: 3, carrier: 1, pds: 2 }, { galvanizedUnits: { pds: 2 } }),
  },
  {
    id: 'galv-03-ground',
    description:
      'Galvanize on the ground: 4 attacking infantry of which 2 are galvanized (one extra combat die each) into 4 plain defenders. galv-01 and galv-02 cover the space combat and space-cannon rolls; this covers the ground combat roll, where the extra dice are the only asymmetry in an otherwise even fight. ti4calc galvanizes the first N units of a type in array order (galvanizeUnits, core/battleSetup.ts:62-63), which the translator mirrors exactly.',
    place: 'ground',
    attacker: side({ infantry: 4 }, { galvanizedUnits: { infantry: 2 } }),
    defender: side({ infantry: 4 }),
  },
  {
    id: 'stretch-fire-team',
    description:
      "Fire Team on 4 attacking infantry into 4, no ships and no PDS so the whole fixture is one ground combat loop. ti4calc implements the card as +1 rerollBonusTmp on every infantry's and mech's COMBAT roll (core/battleeffect/actioncard.ts:228-241); getHits rerolls each MISSED die once and then zeroes the Tmp field (core/roll.ts:22-37), making it round-1-only and per-die-once — the bot's SelfReroll(1) exactly. Openerless on purpose: ti4calc's gate is `combat`, so bombardment and space cannon are untouched, and there is no point fixturing a step neither engine applies it to.",
    place: 'ground',
    attacker: side({ infantry: 4 }, { battleEffects: { 'Fire Team': 1 } }),
    defender: side({ infantry: 4 }),
  },
  {
    id: 'stretch-courageous',
    description:
      "Courageous to the End on 4 cruisers a side. ONE unit type on the holder and NO sustainer anywhere, which is what makes the card comparable: ti4calc rolls at the worst-combat unit of the death batch while the bot rolls at the first ship the assignment killed (identical when every candidate is a cruiser), and ti4calc's victim pick has a damage-state tiebreak the bot's positional cost order does not (unreachable when nothing can be damaged). Openerless, so ti4calc's trigger on opener deaths — which the bot deliberately excludes — cannot fire. Both engines roll exactly 2 dice at the dead ship's own combat value, force-destroy the opponent's cheapest ship per hit with no sustain and no cancellation, once per fight, and both still fire when the holder itself was wiped in the same round.",
    place: 'space',
    attacker: side({ cruiser: 4 }, { battleEffects: { 'Courageous to the End': 1 } }),
    defender: side({ cruiser: 4 }),
  },
  {
    id: 'stretch-reflective',
    description:
      "Reflective Shielding on 3 dreadnoughts against 7 cruisers: one sustainer type on the holder, none at all on the side that eats the two retaliation hits. The cruiser count is chosen to keep the fight near even (~58% attacker) so the card lands in the win rate rather than at the ceiling — 4 cruisers, the obvious shape, gives the dreadnoughts ~99.8% with or without it, which is the space-17 mistake catalogued in DIVERGENCES.md#graviton-and-afb-coverage-gaps. ti4calc adds them straight into the opponent's hitsToAssign from onSustain, once per fight (core/battleeffect/actioncard.ts:341-360), which resolves them inside the triggering timing window; the bot's SustainRetaliation(2, 1) drains them as a post-assignment pass. Same round either way — the round's dice were rolled before either — and a sustainer-free target means ti4calc's usedSustainThisTimingWindow bookkeeping has nothing to act on. Openerless, because ti4calc triggers on space-cannon sustains and the bot's round-0 sustains deliberately do not.",
    place: 'space',
    attacker: side({ dreadnought: 3 }, { battleEffects: { 'Reflective Shielding': 1 } }),
    defender: side({ cruiser: 7 }),
  },

  // -------------------------------------------------------------------------------------------
  // PIPELINE tier (`pipe-*`). Every fixture above is compared at the ENGINE level: the Java
  // translator reads the ti4calc spec and builds SimUnits directly, so the bot's Game/Player/Tile
  // layer never runs. This tier carries a `botSetup` and additionally runs the FULL chain —
  // CombatTestHarness game state -> CombatSimStateMapper -> CombatSimulator — against the same
  // oracle numbers.
  //
  // What that buys, and nothing else does: the tech-id -> effect DATA WIRING gets an independent
  // check. `da` -> DuraniumArmor, `nes` -> NonEuclidean, `asc` -> AssaultCannon, `x89c4` ->
  // HitMultiplier, `amd`/`ps`/`gls` -> volley thresholds and policies, `unrelenting` -> the +1 in
  // combat_modifiers.json, `ac2` -> the sustaining Sol carrier. The engine tier restates every one
  // of those in Java; if the DATA said something else, only this tier would notice.
  //
  // Rules for adding one:
  //  - both sides are `CombatTestHarness.pristinePlayer` — nothing researched, nothing unlocked —
  //    so the fixture's `techs` list is a complete statement of what is on;
  //  - all ten still respect the ENGINE tier's guards where the translator can represent them, so
  //    they double as engine fixtures; the two that cannot (`pipe-08`, `pipe-10`) say why in
  //    `engineIncomparable`;
  //  - `expectedSpec` is print-then-paste, never hand-authored.
  // -------------------------------------------------------------------------------------------
  {
    id: 'pipe-01-upgrades',
    description:
      "Pipeline twin of space-03: Cruiser II + Fighter II against Dreadnought II. The bot side researches cr2/ff2/dn2 on pristine players, so this pins the unit-upgrade tech -> UnitModel swap (`cruiser` -> `cruiser2` at combat 6, `fighter` -> `fighter2` at 8, `dreadnought` -> `dreadnought2` at 5) that the engine tier hard-codes in its Table A. Dreadnought II's printed Direct Hit immunity rides along as a mapped tag with no Direct Hit in play, exactly as in space-03.",
    place: 'space',
    attacker: side({ cruiser: 2, fighter: 3 }, { unitUpgrades: { cruiser: true, fighter: true } }),
    defender: side({ dreadnought: 2, carrier: 2 }, { unitUpgrades: { dreadnought: true } }),
    botSetup: botSetup(
      botSide('yssaril', { techs: ['cr2', 'ff2'], space: { ca: 2, ff: 3 } }),
      botSide('yssaril', { techs: ['dn2'], space: { dn: 2, cv: 2 } }),
      {
        expectedSpec: [
          'kind=SPACE',
          'bombardmentBlock shield=false conventions=false',
          'attacker.group fighter2 x3 dice=1 extra=0 hitsOn=8 first=8 sustain=false damaged=0 fighter=true ship=true cost=0.5 tags=-',
          'attacker.group cruiser2 x2 dice=1 extra=0 hitsOn=6 first=6 sustain=false damaged=0 fighter=false ship=true cost=2.0 tags=DEVOTION_FODDER',
          'defender.group carrier x2 dice=1 extra=0 hitsOn=9 first=9 sustain=false damaged=0 fighter=false ship=true cost=3.0 tags=-',
          'defender.group dreadnought2 x2 dice=1 extra=0 hitsOn=5 first=5 sustain=true damaged=0 fighter=false ship=true cost=4.0 tags=DIRECT_HIT_IMMUNE',
          'attacker.effects=[]',
          'attacker.sustainPolicy=RISK_DIRECT_HIT',
          'defender.effects=[]',
          'defender.sustainPolicy=RISK_DIRECT_HIT',
        ],
      },
    ),
  },
  {
    id: 'pipe-02-duranium',
    description:
      "Pipeline twin of space-11: Duranium Armor dreadnoughts against cruisers holding two Direct Hit charges. Pins `da` -> SimEffect.DuraniumArmor (auto-detected from the researched tech) against a DECLARED Direct Hit, which has no board state at all and therefore reaches the mapper only as a hypothetical effect — the milestone-7 toggle layer's own route. Deliberately the Direct-Hit-masked shape rather than the plain 3v3 dreadnought one: that shape is KNOWN-divergent (DIVERGENCES.md#duranium-armor-kill-order-recency) and would test nothing but our ability to rediscover it.",
    place: 'space',
    attacker: side({ dreadnought: 3 }, { battleEffects: { 'Duranium Armor': 1 } }),
    defender: side({ cruiser: 4 }, { battleEffects: { 'Direct Hit': 2 } }),
    botSetup: botSetup(
      botSide('yssaril', { techs: ['da'], space: { dn: 3 } }),
      botSide('yssaril', { space: { ca: 4 }, directHitCharges: 2 }),
      {
        expectedSpec: [
          'kind=SPACE',
          'bombardmentBlock shield=false conventions=false',
          'attacker.group dreadnought x3 dice=1 extra=0 hitsOn=5 first=5 sustain=true damaged=0 fighter=false ship=true cost=4.0 tags=-',
          'defender.group cruiser x4 dice=1 extra=0 hitsOn=7 first=7 sustain=false damaged=0 fighter=false ship=true cost=2.0 tags=DEVOTION_FODDER',
          'attacker.effects=[DuraniumArmor[]]',
          'attacker.sustainPolicy=RISK_DIRECT_HIT',
          'defender.effects=[DirectHit[count=2]]',
          'defender.sustainPolicy=RISK_DIRECT_HIT',
        ],
      },
    ),
  },
  {
    id: 'pipe-03-nes',
    description:
      "Non-Euclidean Shielding on three Letnev dreadnoughts against four cruisers. Pins `nes` -> SimEffect.NonEuclidean, the one auto-detected duration effect the space corpus never otherwise reaches, and pins the pristine-player contract itself: the KITTED harness player would carry Letnev's starting techs (amd + ps) and both of its faction techs, none of which this battle declares. The attacker wins ~99.3% here against ~93.9% with the card removed, so the win rate does sit high — but the two-sample tolerance at that probability is ~0.14 percentage points and the card is worth 5.4, so a lost NES fails this fixture by a factor of ~38. The survivor histograms carry the rest (one damaged dreadnought left: 2.5% with the card, 14.0% without).",
    place: 'space',
    attacker: side({ dreadnought: 3 }, { faction: 'Barony of Letnev', battleEffects: { 'Non-Euclidean Shielding': 1 } }),
    defender: side({ cruiser: 4 }),
    engineIncomparable:
      "Table B has no 'Non-Euclidean Shielding' entry. The engine tier's effect table is the set of cards the ENGINE was fixtured against, and NES is a faction tech no engine-tier fixture declares; adding it would be a translator change with its own comparability analysis, not a side effect of authoring a pipeline fixture. The bot reaches the effect from tech data (`nes` -> SimEffect.NonEuclidean in SimEffectDetector), which is exactly what this fixture exists to pin.",
    botSetup: botSetup(
      botSide('letnev', { techs: ['nes'], space: { dn: 3 } }),
      botSide('yssaril', { space: { ca: 4 } }),
      {
        expectedSpec: [
          'kind=SPACE',
          'bombardmentBlock shield=false conventions=false',
          'attacker.group dreadnought x3 dice=1 extra=0 hitsOn=5 first=5 sustain=true damaged=0 fighter=false ship=true cost=4.0 tags=-',
          'defender.group cruiser x4 dice=1 extra=0 hitsOn=7 first=7 sustain=false damaged=0 fighter=false ship=true cost=2.0 tags=DEVOTION_FODDER',
          'attacker.effects=[NonEuclidean[]]',
          'attacker.sustainPolicy=RISK_DIRECT_HIT',
          'defender.effects=[]',
          'defender.sustainPolicy=RISK_DIRECT_HIT',
        ],
      },
    ),
  },
  {
    id: 'pipe-04-assault-cannon',
    description:
      "Pipeline twin of space-12: three cruisers behind two fighters meet Assault Cannon's non-fighter-ship threshold. Pins `asc` -> SimEffect.AssaultCannon AND the composition gate that goes with it — the engine applies a declared AssaultCannon unconditionally, so the '3 or more non-fighter ships' test lives in SimEffectDetector on the bot side and in the translator on the engine side, and only this tier exercises the bot's.",
    place: 'space',
    attacker: side({ cruiser: 3, fighter: 2 }, { battleEffects: { 'Assault Cannon': 1 } }),
    defender: side({ dreadnought: 2, fighter: 2 }),
    botSetup: botSetup(
      botSide('yssaril', { techs: ['asc'], space: { ca: 3, ff: 2 } }),
      botSide('yssaril', { space: { dn: 2, ff: 2 } }),
      {
        expectedSpec: [
          'kind=SPACE',
          'bombardmentBlock shield=false conventions=false',
          'attacker.group fighter x2 dice=1 extra=0 hitsOn=9 first=9 sustain=false damaged=0 fighter=true ship=true cost=0.5 tags=-',
          'attacker.group cruiser x3 dice=1 extra=0 hitsOn=7 first=7 sustain=false damaged=0 fighter=false ship=true cost=2.0 tags=DEVOTION_FODDER',
          'defender.group fighter x2 dice=1 extra=0 hitsOn=9 first=9 sustain=false damaged=0 fighter=true ship=true cost=0.5 tags=-',
          'defender.group dreadnought x2 dice=1 extra=0 hitsOn=5 first=5 sustain=true damaged=0 fighter=false ship=true cost=4.0 tags=-',
          'attacker.effects=[AssaultCannon[]]',
          'attacker.sustainPolicy=RISK_DIRECT_HIT',
          'defender.effects=[]',
          'defender.sustainPolicy=RISK_DIRECT_HIT',
        ],
      },
    ),
  },
  {
    id: 'pipe-05-plasma-scoring',
    description:
      "Pipeline twin of space-19: cruisers into a fighter/carrier fleet backed by two PDS II with Plasma Scoring. Pins two data wirings at once — the `pds2` unit-upgrade tech (space cannon 6 -> 5) and Plasma Scoring's `_best_`-scoped extra die, which is an extra-rolls modifier in combat_modifiers.json rather than an effect — and it pins them through the OPENER pipeline, where the bot composes shooters with a different roll type than combat rounds. The PDS stand on the tile's planet, where the mapper's board scan finds them as unbound shooters.",
    place: 'space',
    attacker: side({ cruiser: 3 }),
    defender: side(
      { fighter: 3, carrier: 1, pds: 2 },
      { unitUpgrades: { pds: true }, battleEffects: { 'Plasma Scoring': 1 } },
    ),
    botSetup: botSetup(
      botSide('yssaril', { space: { ca: 3 } }),
      botSide('yssaril', { techs: ['ps', 'pds2'], space: { ff: 3, cv: 1 }, planet: { pd: 2 } }),
      {
        expectedSpec: [
          'kind=SPACE',
          'bombardmentBlock shield=false conventions=false',
          'attacker.group cruiser x3 dice=1 extra=0 hitsOn=7 first=7 sustain=false damaged=0 fighter=false ship=true cost=2.0 tags=DEVOTION_FODDER',
          'defender.group fighter x3 dice=1 extra=0 hitsOn=9 first=9 sustain=false damaged=0 fighter=true ship=true cost=0.5 tags=-',
          'defender.group carrier x1 dice=1 extra=0 hitsOn=9 first=9 sustain=false damaged=0 fighter=false ship=true cost=3.0 tags=-',
          'volley SPACE_CANNON_OFFENSE targetsAttacker=true policy=SPACE_CANNON_SHIPS reroll=false',
          '  volley.group pds2 x2 dice=1 extra=1 hitsOn=5 bound=false owner=yssaril',
          'attacker.effects=[]',
          'attacker.sustainPolicy=RISK_DIRECT_HIT',
          'defender.effects=[]',
          'defender.sustainPolicy=RISK_DIRECT_HIT',
        ],
      },
    ),
  },
  {
    id: 'pipe-06-antimass',
    description:
      "Pipeline twin of space-18: space-16's PDS opener with the ATTACKER holding Antimass Deflectors. Pins `amd` -> the -1 on the enemy space-cannon roll, which the bot models as an `opponent_tech` modifier — and that block in CombatModHelper is ACTIVE-PLAYER GATED (it applies only when the rolling player or its opponent is the active player), so this fixture is also the tier's pin on the harness setting an active player at all. The attacker is active here, as it always is when Space Cannon Offense really fires during its tactical action.",
    place: 'space',
    attacker: side({ cruiser: 3 }, { battleEffects: { 'Antimass Deflectors': 1 } }),
    defender: side({ fighter: 3, carrier: 1, pds: 2 }),
    botSetup: botSetup(
      botSide('yssaril', { techs: ['amd'], space: { ca: 3 } }),
      botSide('yssaril', { space: { ff: 3, cv: 1 }, planet: { pd: 2 } }),
      {
        activePlayer: 'attacker',
        expectedSpec: [
          'kind=SPACE',
          'bombardmentBlock shield=false conventions=false',
          'attacker.group cruiser x3 dice=1 extra=0 hitsOn=7 first=7 sustain=false damaged=0 fighter=false ship=true cost=2.0 tags=DEVOTION_FODDER',
          'defender.group fighter x3 dice=1 extra=0 hitsOn=9 first=9 sustain=false damaged=0 fighter=true ship=true cost=0.5 tags=-',
          'defender.group carrier x1 dice=1 extra=0 hitsOn=9 first=9 sustain=false damaged=0 fighter=false ship=true cost=3.0 tags=-',
          'volley SPACE_CANNON_OFFENSE targetsAttacker=true policy=SPACE_CANNON_SHIPS reroll=false',
          '  volley.group pds x2 dice=1 extra=0 hitsOn=7 bound=false owner=yssaril',
          'attacker.effects=[]',
          'attacker.sustainPolicy=RISK_DIRECT_HIT',
          'defender.effects=[]',
          'defender.sustainPolicy=RISK_DIRECT_HIT',
        ],
      },
    ),
  },
  {
    id: 'pipe-07-graviton',
    description:
      "Pipeline twin of space-17: the defender's PDS fire under Graviton Laser System into a mixed cruiser/fighter fleet. Pins the DECLARATION route rather than a tech-to-effect wiring: Graviton is mapper-level volley assignment policy, not a SimEffect, and the real declaration writes a `<faction>graviton` stored value the sim must never write — so the fixture researches `gls` (the milestone-6 enumeration gates the option on hasTechReady) and declares it through SimHypotheticals.gravitonDeclared, which is exactly what a what-if toggle does.",
    place: 'space',
    attacker: side({ cruiser: 2, fighter: 4 }),
    defender: side({ fighter: 3, carrier: 1, pds: 2 }, { battleEffects: { 'Graviton Laser System': 1 } }),
    botSetup: botSetup(
      botSide('yssaril', { space: { ca: 2, ff: 4 } }),
      botSide('yssaril', { techs: ['gls'], space: { ff: 3, cv: 1 }, planet: { pd: 2 }, gravitonDeclared: true }),
      {
        expectedSpec: [
          'kind=SPACE',
          'bombardmentBlock shield=false conventions=false',
          'attacker.group fighter x4 dice=1 extra=0 hitsOn=9 first=9 sustain=false damaged=0 fighter=true ship=true cost=0.5 tags=-',
          'attacker.group cruiser x2 dice=1 extra=0 hitsOn=7 first=7 sustain=false damaged=0 fighter=false ship=true cost=2.0 tags=DEVOTION_FODDER',
          'defender.group fighter x3 dice=1 extra=0 hitsOn=9 first=9 sustain=false damaged=0 fighter=true ship=true cost=0.5 tags=-',
          'defender.group carrier x1 dice=1 extra=0 hitsOn=9 first=9 sustain=false damaged=0 fighter=false ship=true cost=3.0 tags=-',
          'volley SPACE_CANNON_OFFENSE targetsAttacker=true policy=SPACE_CANNON_SHIPS_FIGHTERS_LAST reroll=false',
          '  volley.group pds x2 dice=1 extra=0 hitsOn=6 bound=false owner=yssaril',
          'attacker.effects=[]',
          'attacker.sustainPolicy=RISK_DIRECT_HIT',
          'defender.effects=[]',
          'defender.sustainPolicy=RISK_DIRECT_HIT',
        ],
      },
    ),
  },
  {
    id: 'pipe-08-sardakk',
    description:
      "Four Sardakk N'orr cruisers against four Yssaril cruisers, no techs, no cards. The purest data-value cross-check in the corpus: ti4calc applies Sardakk's +1 from a `type: 'faction'` transformUnit it pushes unconditionally (core/factions/sardakkNorr.ts, 'Sardakk Norr buff', place 'both'), and the bot applies the same +1 from the `unrelenting` ability entry in combat_modifiers.json (`plus1_always_all`, forCombatAbility combatround). Nothing else on either side: Sardakk's flagship, mech and dreadnought entries are all unit-scoped and the fixture fields none of those units. Cruisers roll at 6 against 7, which is worth 62.6% against the 47.5% the identical Yssaril-vs-Yssaril control gives — a 15-point signal on a shape with nothing else in it.",
    place: 'space',
    attacker: side({ cruiser: 4 }, { faction: "Sardakk N'orr" }),
    defender: side({ cruiser: 4 }),
    engineIncomparable:
      "Faction combat modifiers are out of the engine tier's scope by design. Its translator reaches a fixture's faction for exactly one thing — the flagship model id in Table C — because every OTHER faction entry ti4calc auto-applies was checked, fixture by fixture, to be inert for that composition (see the faction-tier constraints above). Sardakk's +1 is the deliberate counter-example: it is auto-applied, it is NOT inert, and the translator would silently build 7s where ti4calc rolls 6s. Comparing it needs the bot's own ability pipeline, which is this tier.",
    botSetup: botSetup(
      botSide('sardakk', { space: { ca: 4 } }),
      botSide('yssaril', { space: { ca: 4 } }),
      {
        expectedSpec: [
          'kind=SPACE',
          'bombardmentBlock shield=false conventions=false',
          'attacker.group cruiser x4 dice=1 extra=0 hitsOn=6 first=6 sustain=false damaged=0 fighter=false ship=true cost=2.0 tags=DEVOTION_FODDER',
          'defender.group cruiser x4 dice=1 extra=0 hitsOn=7 first=7 sustain=false damaged=0 fighter=false ship=true cost=2.0 tags=DEVOTION_FODDER',
          'attacker.effects=[]',
          'attacker.sustainPolicy=RISK_DIRECT_HIT',
          'defender.effects=[]',
          'defender.sustainPolicy=RISK_DIRECT_HIT',
        ],
      },
    ),
  },
  {
    id: 'pipe-09-x89-ground',
    description:
      "Pipeline twin of ground-05, and the tier's only INVASION: two dreadnoughts bombard ahead of four infantry landing on four, with X-89 Bacterial Weapon doubling both the bombardment and the ground-combat hits. Pins `x89c4` -> SimEffect.HitMultiplier(2, GROUND|BOMBARDMENT) and, with it, the whole mapInvasion surface — the bombardment volley is derived from ships standing in the tile's SPACE area while the combat groups come from the planet, a two-holder shape no space fixture exercises.",
    place: 'ground',
    attacker: side({ dreadnought: 2, infantry: 4 }, { battleEffects: { 'X-89 Bacterial Weapon': 1 } }),
    defender: side({ infantry: 4 }),
    botSetup: botSetup(
      botSide('yssaril', { techs: ['x89c4'], space: { dn: 2 }, planet: { gf: 4 } }),
      botSide('yssaril', { planet: { gf: 4 } }),
      {
        surface: 'INVASION',
        expectedSpec: [
          'kind=GROUND',
          'bombardmentBlock shield=false conventions=false',
          'attacker.group infantry x4 dice=1 extra=0 hitsOn=8 first=8 sustain=false damaged=0 fighter=false ship=false cost=0.5 tags=-',
          'defender.group infantry x4 dice=1 extra=0 hitsOn=8 first=8 sustain=false damaged=0 fighter=false ship=false cost=0.5 tags=-',
          'volley BOMBARDMENT targetsAttacker=false policy=GROUND_ALL reroll=false',
          '  volley.group dreadnought x2 dice=1 extra=0 hitsOn=5 bound=false owner=yssaril',
          'attacker.effects=[HitMultiplier[factor=2, scopeMask=3]]',
          'attacker.sustainPolicy=RISK_DIRECT_HIT',
          'defender.effects=[]',
          'defender.sustainPolicy=RISK_DIRECT_HIT',
        ],
      },
    ),
  },
  {
    id: 'pipe-10-sol-carrier2',
    description:
      "Two upgraded Sol carriers and two fighters against three cruisers. ti4calc's getUnitUpgrade prefers a matching faction tech over the generic upgrade (core/battleeffect/unitUpgrades.ts:148-158), so `unitUpgrades: {carrier: true}` on Sol resolves to Advanced Carrier II — a base carrier (9 x1) that gains SUSTAIN DAMAGE. The bot must reach the same unit from the `ac2` tech, and the fixture's ~35-point win-rate gap against the un-upgraded control (75.2% vs 40.6%) is all sustain. Sol's two auto-applied `type: 'faction'` entries are inert here: the flagship transform has no flagship to transform and the infantry transform is place 'ground'. NOTE the model id in the golden: the bot resolves `ac2` through `Mapper.getUnitModelByTechUpgrade`, a `findFirst()` over an unordered map, so the id is whichever of `sol_carrier2` and its Black Spectrum homebrew twin `bsp_sol_carrier2` the map yields first (today `sol_carrier2`). Both have identical combat stats (cost 3, combat 9 x1, SUSTAIN DAMAGE, direct-hittable), so the battle is the one this fixture describes either way. Reported upstream rather than worked around here: pinning it is the point of a golden.",
    place: 'space',
    attacker: side({ carrier: 2, fighter: 2 }, { faction: 'Sol', unitUpgrades: { carrier: true } }),
    defender: side({ cruiser: 3 }),
    engineIncomparable:
      "Table A maps a ti4calc unit type to ONE bot model id per upgrade state — `carrier` + upgrade is `carrier2`, the generic Carrier II, which does not sustain. ti4calc resolves the same declaration through the faction, to Sol's Advanced Carrier II, which does. That is the same faction-versus-unit-type split Table C already carves out for the flagship, and extending it to every upgradeable type is a translator design change, not a fixture. The matrix's faction tier avoids the collision by keeping `unitUpgrades` empty; this fixture walks into it on purpose, because a faction unit upgrade is precisely what the bot's tech->unit wiring has to get right.",
    botSetup: botSetup(
      botSide('sol', { techs: ['ac2'], space: { cv: 2, ff: 2 } }),
      botSide('yssaril', { space: { ca: 3 } }),
      {
        expectedSpec: [
          'kind=SPACE',
          'bombardmentBlock shield=false conventions=false',
          'attacker.group fighter x2 dice=1 extra=0 hitsOn=9 first=9 sustain=false damaged=0 fighter=true ship=true cost=0.5 tags=-',
          'attacker.group sol_carrier2 x2 dice=1 extra=0 hitsOn=9 first=9 sustain=true damaged=0 fighter=false ship=true cost=3.0 tags=-',
          'defender.group cruiser x3 dice=1 extra=0 hitsOn=7 first=7 sustain=false damaged=0 fighter=false ship=true cost=2.0 tags=DEVOTION_FODDER',
          'attacker.effects=[]',
          'attacker.sustainPolicy=RISK_DIRECT_HIT',
          'defender.effects=[]',
          'defender.sustainPolicy=RISK_DIRECT_HIT',
        ],
      },
    ),
  },
]
