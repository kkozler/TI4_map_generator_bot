# ti4calc oracle divergences

Catalogue of known, deliberate differences between the bot's combat simulator and the
[ti4calc](https://github.com/pgsandstrom/ti4calc) engine we use as an oracle.

The corpus in this directory exists to catch *unintended* differences. That only works if the
intended ones are written down: an entry here is a statement that some battle shape will produce
different numbers in the two engines **for a reason we already understand**, so a parity failure
on that shape is not news.

Two practical uses:

- **Before fixturing a new shape**, check it does not land on an entry in §A or §B. If it does,
  either avoid the shape or set the fixture's `divergence` field (§D).
- **When a parity test fails**, check here before debugging. The answer may already be written.

**Pinned ti4calc commit:** `aea6f5a4169a423094502ae1fac924eff6bfc329`. All ti4calc citations below
are `file:line` against that commit and were read, not inferred. They rot when the pin moves — see
the regeneration checklist in `../../../../../scripts/ti4calc-fixtures/README.md`.

Bot-side paths are relative to the repository root; the simulator lives in
`src/main/java/ti4/service/combat/sim/`.

---

## §A Structural divergences

Differences in how the two engines model combat. These are permanent: neither side is "wrong",
they are different modelling choices, and closing them is not a goal.

### Sustain order

**What differs.** Which unit absorbs a hit with SUSTAIN DAMAGE when a side holds more than one
kind of sustainer.

**ti4calc** picks by a hand-tuned `useSustainDamagePriority`, *highest number first*
(`core/unitGet.ts:64-82`, `getLowestWorthSustainUnit`, consumed at `core/battle.ts:536`):

| Order | Unit | `useSustainDamagePriority` |
|---|---|---|
| 1st | dreadnought | 100 (`core/unit.ts:171`) |
| 2nd | mech, and anything unset | 50 (`core/unit.ts:238`; default via `?? 50`) |
| 3rd | flagship | 20 (`core/unit.ts:203`) |
| 4th | war sun | 10 (`core/unit.ts:278`) |

**The bot** sorts sustainers by unit cost, *highest cost first*
(`CombatSimulator.java:1720-1728`, over `SimUnit.cost()` from `UnitModel#getCost()` at
`CombatSimStateMapper.java:1073`) — i.e. war sun (12) → flagship (8) → dreadnought (4) → mech (2).

The two orders are near-opposites at the ends. ti4calc spends the dreadnought's sustain first and
guards the war sun's to the last; the bot spends the war sun's first and leaves the mech's for
last. The war sun in particular flips from first choice to last.

It is tempting to summarise ti4calc's rule as "cheapest sustainer first". Do not — it is wrong at
the top. Cheapest-first would be mech (2) → dreadnought (4) → flagship (8) → war sun (12), but
ti4calc sustains the *dreadnought* before the cheaper mech. `useSustainDamagePriority` is a
hand-assigned table, not a cost derivation, and only the table above should be relied on.

**When it matters.** Only when a side holds **two or more distinct sustainer types**. With a single
sustainer type both engines pick the same unit. It is win/loss-neutral for plain fights — the
side absorbs the same number of hits either way — but *not* neutral once Direct Hit, Duranium
Armor or Emergency Repairs is in play, because those care about *which* unit is damaged.

**Consequence for fixtures.** Every fixture involving those three effects keeps to one sustainer
type per side. See the constraints block above `FIXTURES` in `scripts/ti4calc-fixtures/matrix.ts`.

`faction-04-crimson` is the corpus's one deliberate two-sustainer-type shape (flagship plus
dreadnought, both sides). It holds none of the three effects, so the divergence is count-neutral
there and the fixture agrees: with no effect caring which unit is damaged, a side absorbs three
sustains and then loses dreadnought, dreadnought, flagship in both engines — ti4calc because
`diePriority` 40 beats 20, the bot because cost 4 is below 8 — and damage state changes no unit's
dice along the way.

### Risk Direct Hit semantics

**What differs.** `Participant.riskDirectHit = false` and the bot's
`SustainPolicy.AVOID_DIRECT_HIT` sound equivalent and are not.

**ti4calc** is **unconditional**. `core/battle.ts:538-542`:

```ts
if (
  bestSustainUnit &&
  !sustainDisabled &&
  (battle.place === 'ground' || p.riskDirectHit || bestSustainUnit.immuneToDirectHit)
) {
```

With `riskDirectHit: false` in space, a non-immune unit declines to sustain **whether or not the
opponent holds a Direct Hit card at all**.

**The bot** is **charge-conditional** (`CombatSimulator.java:2291-2297`):

```java
if (!opposing.effects.hasDirectHitCharges()) {
    return sustainAlong(plainOrder, hits, cancelPerSustain, round, passId);
}
```

With zero opposing charges remaining, `AVOID_DIRECT_HIT` and `RISK_DIRECT_HIT` behave identically;
avoidance only engages while `directHitCharges > 0` (`CombatSimulator.java:1582-1588`, decremented
at `:2328-2337`).

**Consequence for fixtures.** The corpus fixes `riskDirectHit: true` on every side, which is the
one setting where the two agree. The `false` branch is deliberately unfixtured.

### Kill order: mech vs carrier

**What differs.** Which unit is chosen to die in space when a side holds both mechs and carriers.

**ti4calc** orders by `diePriority`, highest first (`core/unitGet.ts:124-148`, `getLowestWorthUnit`):
carrier is 60 (`core/unit.ts:109`), mech is 50 (`core/unit.ts:237`) — so **the carrier dies first**.

**The bot** orders by cost, cheapest first (`CombatSimulator.java:1710-1718`): mech costs 2
(`src/main/resources/data/units/baseUnits.json:325`), carrier costs 3 (`baseUnits.json:45`) — so
**the mech dies first**. There is no mech special-case in space; the `MECH` tag is explicitly inert
there (`SimUnitTags.java:22, 32-34`).

A straight inversion. It only surfaces for the handful of paths that put a mech in a space battle
(Nekro flagship, purple-tech mech paths — `CombatUnitSelectionHelper.java:37-42`).

**Consequence for fixtures.** No mechs in space fixtures.

### Kill order: ground

**What differs.** More than ordering — ti4calc has no notion of committed fighters at all.

**The bot** uses four cheapest-first tiers (`CombatSimulator.java:1837-1862`):

```java
if ((unit.tags() & SimUnitTags.MECH) != 0) { return 4; }
if ((unit.tags() & SimUnitTags.STRUCTURE_FODDER) != 0) { return 3; }
return unit.fighter() ? 2 : 1;
```

so infantry-class units die first, then committed fighters (Naalu), then structure fodder, then
mechs. Committed fighters are real fighter units on the planet holder (`SimSideInput.java:95-97`).

**ti4calc** cannot represent that participant at all: ground membership requires `isGroundForce`
(`core/unitGet.ts:301-309`) and fighters have `isGroundForce: false` (`core/unit.ts:186`), so a
fighter placed in a ground battle is filtered out of the rolls, the kill order *and* the
liveness check. Within what ti4calc does model, ground order is infantry (`diePriority` 80,
`core/unit.ts:220`) before mech (50, `core/unit.ts:237`) — same relative order as the bot.

**Consequence for fixtures.** Naalu committed-fighter ground shapes are unfixturable against this
oracle. The ground tier avoids them, and the translator refuses a ground fixture declaring a
fighter on either side rather than translating one. The comparator is strict in the same
direction: an `f` character in a *ground* survivor string is an error, not a droppable
non-participant — see *Survivor histogram shape* below.

The remaining ground order is exercised by `ground-02-mech`, the tier's only fixture with a
sustainer. Mech is the sole ground sustainer in either engine, so the sustain-order divergence
above cannot fire there.

### Galvanize tiebreaks

**What differs.** Everything, in the sense that only one engine has the concept. Galvanize (+1 die
on every roll type) is a ti4calc notion with no bot-side model at all: the translator represents a
galvanized unit as an ordinary unit with one extra die, which is the whole of the bot's
understanding of it.

That is enough for the dice, and not enough for the orders. ti4calc treats "is galvanized" as an
explicit tiebreak in three of its selection functions, and the two that matter here point in
**opposite** directions:

| Selection | Rule | Effect |
|---|---|---|
| Kill (`getLowestWorthUnit`, `core/unitGet.ts:136-138`) | `a.galvanized ? b : a` | the **non**-galvanized unit of a type dies first |
| Sustain (`getLowestWorthSustainUnit`, `:76-78`) | `a.galvanized ? a : b` | the **galvanized** unit spends its charge first |

Both protect the extra die — one by sacrificing something else, the other by keeping the
galvanized unit alive through a hit. The bot has neither rule. Its kill order is a stable
cost-**ascending** sort and its sustain order a stable cost-**descending** one
(`CombatSimulator.java:1709-1728`), so within a unit type both break ties by **input position** —
a single knob, and the two requirements want it turned opposite ways.

**Consequence for the translator.** `Ti4calcFixtureTranslator.buildUnits` emits a type's
galvanized units **last**, which satisfies the kill order exactly, and then refuses outright any
fixture that galvanizes a **sustainer**, where the sustain order would need the opposite layout.
The marking rule is unaffected: ti4calc marks the first N units of a type damaged and the first M
galvanized, and the emission order is a permutation that preserves each unit's
`(damaged, galvanized)` pair.

**How it was found.** `galv-03-ground` (4 attacking infantry, 2 galvanized, into 4) was born
failing by **10.4 percentage points** of attacker win rate — the translator was emitting
galvanized units first, so the bot threw its own bonus dice away first while ti4calc kept them.
`galv-01-combat` had not caught it because every unit on that side is galvanized, which makes the
tiebreak unreachable. A mixed galvanized/plain side is the shape that exposes it.

### Survivor histogram shape

**Three separate differences**, all of which a comparator has to handle. This is the most likely
source of a spurious parity failure.

1. **Win-conditional vs unconditional.** ti4calc records survivors **only for the winning side**,
   and records nothing at all on a draw (`core/index.ts:48-68`; the draw branch has no survivor
   write). The bot records **both sides on every trial**, after the win/loss branch
   (`CombatSimulator.java:533-534`, `:640-641`).

2. **Composition vs count.** ti4calc's histogram is keyed by a **string describing the exact
   surviving fleet** (`core/battleResult.ts:4-24`), e.g. `"D-D-"`. The bot's is an **int array
   indexed by surviving-unit count**. Reducing a ti4calc key to a count means counting the
   characters that are **not** `-` — the `-` is a damage marker suffixed to the preceding unit's
   character, not a unit. `"D-D-"` is two units. See `README.md` in this directory.

3. **Non-participant membership, which differs by place.** ti4calc **includes units that could not
   fight in the survivor string**; the bot **excludes them from its unit array entirely**.

   ti4calc gates combat membership on `doesUnitFitPlace` — `isShip` in space, `isGroundForce` on
   the ground (`core/unitGet.ts:301-309`) — but `getBattleResultUnitString` filters out only
   `other` (`core/battleResult.ts:6`), so it prints whatever the side still holds:

   | Place | In the string, not a participant | Observed keys |
   |---|---|---|
   | `space` | PDS | `"ppC"`, `"ppCf"`, `"ppCff"`, `"ppCfff"` (`space-16-space-cannon.json`) |
   | `ground` | bombarding ships, defending PDS | `"DDiiii"` (`ground-04`), `"Wiii"` (`ground-08`), `"piii"` (`ground-06`) |

   The bot composes its space side from `UnitModel::getIsShip` only
   (`CombatUnitSelectionHelper.java:79-81`, sole source via `SimSideInput.java:73`; the
   hypothetical path gates identically at `SimSideInput.java:129`) and its ground side from ground
   forces only. PDS enter solely as an *unbound* Space Cannon volley source
   (`SimOpenerSelectionHelper.java:163-215, 287-303`), and ground bombardment platforms as unbound
   Bombardment shooters, never as units — so none of them can die or survive.

   Both engines agree that a side reduced to only non-participants is **dead** — ti4calc via
   `isParticipantAlive`, which reapplies the place filter (`core/battle.ts:623-633`), the bot via
   `alive() == 0` (`CombatSimulator.java:526-530`).

**Consequence for the comparator.** It must compare only the winning side's distribution, convert
ti4calc strings to counts by ignoring `-`, and drop the non-participant characters **for the
fixture's place**: `p` in space, `FWDCcdp` on the ground. `Ti4calcFixture.comparableSurvivorCount`
does exactly that and **throws** on any other character, which is what makes the strictness
useful rather than decorative: `f` is droppable in neither place, so a fighter surfacing in a
ground survivor string fails loudly instead of being quietly skipped (see *Kill order: ground*).
Win/draw/loss rates are unaffected by any of this and are the safer primary signal.

### Round caps

**ti4calc** hard-stops at round 400 and scores the trial as a **draw**, printing
`console.warn('Infinite fight detected')` (`core/battle.ts:101-108`). Because draws record no
survivors, a capped trial is indistinguishable from a genuine mutual annihilation in the output —
the console warning is the only signal, so watch for it during generation. No fixture in this
corpus triggered it.

**The bot** caps at 200 (`CombatSimulator.java:290`, `REPAIR_ROUND_CAP`), enforced only on the
hooked loop (`:698-700`; the legacy loop is intentionally uncapped) and likewise scored as a draw
(`:638`).

A fight that resolves between rounds 200 and 400 is therefore a bot draw and a ti4calc decision.
Reaching either cap requires a repair loop that outpaces damage; no fixture here comes close.

---

## §B Not implemented, or broken, in ti4calc

Places where ti4calc is not a usable oracle because it does not model the thing, or models it
wrongly. Fixturing any of these tests ti4calc's bugs, not our correctness.

### Cards commented out of the effect lists

Present in ti4calc's source as name-and-description stubs with a `// TODO` and no behaviour, and
excluded from the lists `getAllBattleEffects()` assembles. They are therefore **unknown effect
names** at runtime — the generator's pre-flight rejects them.

| Card | Stub | Excluded at |
|---|---|---|
| Maneuvering Jets | `core/battleeffect/actioncard.ts:242-249` | `actioncard.ts:33` |
| Scramble Frequency | `core/battleeffect/actioncard.ts:362-369` | `actioncard.ts:38` |
| Waylay | `core/battleeffect/actioncard.ts:390-397` | `actioncard.ts:40` |
| Articles of War | `core/battleeffect/agenda.ts:47-54` | `agenda.ts:9` |

### `hitsAssignedByEnemy > 1`

Not implemented; ti4calc warns and mis-assigns rather than failing.
`core/battle.ts:448-452`:

```js
if (p.hitsToAssign.hitsAssignedByEnemy > 1) {
  // This currently cant happen, so lets not bother to implement it
  console.warn('hitsAssignedByEnemy is larger than one, we should assign them to best sustain unit! But that aint implemented!')
```

Both roll paths hard-code the field to 0 with the comment "I dont think any unit uses this"
(`core/battle.ts:233`, `:390`), so nothing in ti4calc can currently produce a value above 1.

### Retreat

Not modelled at all — `core/battle.ts:26` is a bare `// TODO add retreat?`. ti4calc always fights
to annihilation.

### L1z1x Dreadnought II lacks Direct Hit immunity

`getUnitUpgrade` prefers a faction tech over the generic upgrade when one matches the unit type
(`core/battleeffect/unitUpgrades.ts:148-158`). L1z1x's replacement sets combat and bombardment to 4
but **omits `immuneToDirectHit`** (`core/factions/l1z1x.ts:57-80`), so an upgraded L1z1x
dreadnought loses the immunity the generic Dreadnought II grants
(`core/battleeffect/unitUpgrades.ts:61-76`). The bot has it: `sdn2` → `"canBeDirectHit": false`
(`src/main/resources/data/units/pok.json:392`).

**Correction to the milestone brief:** the brief listed Sardakk's Exotrireme II alongside L1z1x as
missing this flag. It is **not** missing — `core/factions/sardakkNorr.ts:90-106` sets
`immuneToDirectHit: true`, matching the bot's `exo2` (`pok.json:1034`). Exotrireme II does not
diverge here and should not be re-added to this entry.

### Direct-hit-immunity defaults are inverted

Not a ti4calc bug so much as a trap when comparing the two.

- **ti4calc:** `immuneToDirectHit?: boolean` (`core/unit.ts:33`) — absent means falsy means
  **not immune**, tested directly at `core/battleeffect/actioncard.ts:125`.
- **The bot:** `UnitModel.getCanBeDirectHit()` returns `Optional.ofNullable(canBeDirectHit).orElse(false)`
  (`src/main/java/ti4/model/UnitModel.java:578-580`), and the tag is set when the value is *false*
  (`CombatSimStateMapper.java:1091-1093`) — so an **absent** field means **immune**.

Any sustaining unit whose JSON omits `canBeDirectHit` is Direct-Hit-immune in the bot and
vulnerable in ti4calc. The factionless mech (`baseUnits.json:319-329`) is one such unit, and it is
in the corpus (`ground-02-mech`) — harmlessly, because the tag is read only by `SimEffect.DirectHit`
and by `SustainPolicy.AVOID_DIRECT_HIT`, and no ground fixture has either. `Ti4calcFixtureDataPinTest`
pins the mech's derived immunity anyway, so the day a Direct Hit ground fixture is added the
mismatch fails there by name instead of as a win-rate deviation.

### Plasma Scoring is applied at the wrong timing

ti4calc grants the extra die during `beforeStart`, with its own TODO admitting this is wrong
(`core/battleeffect/tech.ts:27-29`):

```ts
beforeStart: (participant: ParticipantInstance) => {
  // TODO doing this on beforeStart might not be correct... maybe this unit is destroyed by some other effect before the relevant step.
  // It would be more correct to do it at the appropriate time. Like onBombard and onSpaceCannon
```

The bonus is pinned to whichever unit has the best hit value *before* the battle starts. If that
unit dies before it fires, the die is lost.

`space-19-plasma-scoring` is fixtured anyway: its PDS cannot be destroyed before the space-cannon
step, so the timing bug is unreachable in that shape. Do not extend Plasma Scoring fixtures to
shapes where the designated shooter can die first.

### Graviton Laser System is a permanent transform

ti4calc flags its own approximation (`core/battleeffect/tech.ts:151`):

```ts
// In theory graviton could cause problems. It gives permanent 'assignHitsToNonFighters' which is incorrect.
```

The real card is exhausted for one volley; ti4calc sets `assignHitsToNonFighters` permanently on
every space-cannon unit at setup (`tech.ts:158-166`), and carries a second TODO at `tech.ts:159`
about fighters not dying with a destroyed carrier.

`space-17-graviton` is fixtured because there is exactly one space-cannon volley in that shape, so
"permanent" and "one volley" coincide. Do not extend it to shapes with multiple volleys.

### `onHit` is dispatched with the wrong participant

`core/battle.ts:380-383` — inside a loop over **either** participant's units, the effect is
invoked with `battle.attacker` and `battle.defender` hard-coded rather than the `p` /
`otherParticipant` of the current side:

```ts
p.onHit.forEach((effect) => {
  if (canBattleEffectBeUsed(effect, battle.attacker)) {
    effect.onHit!(battle.attacker, battle, battle.defender, hitInfo)
```

So a defender-side `onHit` effect fires against the attacker's participant object. Harmless for
X-89 Bacterial Weapon (the only current consumer, `core/battleeffect/tech.ts:107-131`, which is
ground/bombardment-scoped), but any future `onHit` effect will be mis-dispatched.

`ground-05-x89` puts an attacker-held X-89 in the corpus and agrees, which confirms the
harmlessness rather than assuming it: the handler ignores both participants and mutates only
`hitInfo`, and `p.onHit` is the *rolling* side's list, so a card held by the attacker doubles the
attacker's rolls and nothing else. Do not read that agreement as coverage of a **defender**-held
`onHit`, which is where the bug would actually bite.

---

## §C Not yet fixtured

Things the corpus does not cover *yet* or *by scope decision*. Unlike §A and §B, most of these are
addressable — this is the backlog.

### Morale Boost and Shields Holding stacking

Both engines diverge at count ≥ 2, in opposite directions. Fixtures cap both at 1.

**Morale Boost.** ti4calc spends **one charge per combat round** — `onCombatRound` applies `+1` and
decrements (`core/battleeffect/actioncard.ts:258-272`), with the bonus consumed per roll by the
`hitBonusTmp` reset in `getHits` (`core/roll.ts:35-37`). Measured at 200 000 trials, 3 cruisers a
side: ×1 → 54.61% attacker, ×2 → 57.70%; the second charge buys a second round of +1.

The bot instead collapses duplicates and scopes the bonus to round 1 only: identical declared mods
are deduped (`CombatSimStateMapper.java:921`), `MOD_TEMP_ONE_ROUND` routes into a first-round-only
threshold (`CombatSimStateMapper.java:914-915, 1005-1007`; read at `CombatSimulator.java:1895`),
and the what-if menu refuses a second copy outright (`WhatIfToggles.java:493-494`, rationale at
`:44-47` — playing two in one window is illegal). **With ×2 the bot gives +1 in round 1 and nothing
after.**

**Shields Holding.** ti4calc allows **one play per round** (`timesPerRound: 1`) cancelling up to 2
hits, decrementing the count (`core/battleeffect/actioncard.ts:275-318`). Measured at 200 000
trials, 4 cruisers a side: ×1 → 82.02% defender, ×2 → 94.29%.

The bot turns each copy into an independent capacity-2 play and drains them **greedily within a
single assignment pass** (`CombatSimulator.java:1438-1441`, `:1575-1579`, called at `:2051`), so
×2 can cancel 4 hits in round 1 and leave nothing for round 2.

Both engines waste unused capacity when fewer hits arrive than a play can absorb.

### Graviton and AFB coverage gaps

Not a divergence between the engines — notes on what this corpus does and does not actually pin
down. All figures below are ti4calc at 200 000–300 000 trials.

**`space-17-graviton` needs a mixed attacking fleet, and now has one.** Graviton Laser System
forces space-cannon hits onto non-fighter ships, so it can only be observed when the target fleet
contains fighters *and* something better worth shielding. Against this fixture's defender:

| Attacker | No Graviton | Graviton | Swing |
|---|---|---|---|
| 3 cruiser | 24.33% | 24.38% | none |
| **2 cruiser + 4 fighter** *(as fixtured)* | 89.68% | 80.00% | **−9.7 pp** |
| 1 carrier + 6 fighter | 87.18% | 86.99% | none |

The first row was the fixture's original shape and exercised nothing — an all-non-fighter fleet
gives Graviton no fighters to redirect away from. The last row shows that "has fighters" is not
sufficient either: redirecting a hit from a fighter onto a carrier swaps one combat-9 unit for
another, so nothing moves. Graviton bites only when the non-fighters are materially better than
the fighters shielding them, which is why the fixture uses cruisers.

**Consequence:** `space-17` deliberately does **not** share `space-16`'s attacker, so the two are
not a one-variable pair. Do not "tidy" them into matching fleets — that reverts the fixture to a
no-op.

**`space-14-afb` barely moves on win rate.** Base AFB is 2 dice at 9, removing ~1.2 of the 6
fighters pre-combat, and base destroyers have combat 9 — the same as the fighters they are
fighting. Replacing the destroyers with AFB-less cruisers (combat 7, strictly better) yields
5.90% attacker versus the destroyers' 5.54%: the barrage roughly cancels the worse combat value.
The AFB signal is visible in the defender survivor histogram (`"Cff"` 23 785 with destroyers vs
19 292 with cruisers) but is close to invisible in the win rate.

**`space-15-afb-destroyer2` discriminates, but near the floor.** Destroyer II barrage (3 dice at 6)
is decisive — 2.10% attacker versus 0.00% for the same fleet with base destroyers — yet the
absolute win rate is ~2%, so an absolute percentage-point tolerance has little power. A more
balanced shape such as 4 Destroyer II vs 8 fighters + 1 carrier separates cleanly (79.98% vs 4.59%
for base destroyers) and would make a better primary AFB fixture.

The two AFB fixtures are kept as they are. Their weakness is coverage, not correctness, and closing
it means adding fixtures rather than editing these — their numbers are already frozen and
comparable.

### Relics

None fixtured. ti4calc ships four (`core/battleeffect/relic.ts:14-16`): Lightrail Ordnance,
Metali Void Shielding, Metali Void Armaments, Heart of Ixth.

### Cards deferred to the ground tier

**Bunker** (`core/battleeffect/actioncard.ts:45`), **Disable** (`:135`) and **Fire Team** (`:228`)
are now fixtured, as `ground-09-bunker`, `ground-07-disable` and `stretch-fire-team`. Still
outstanding: **Solar Flare** (`:372`), **Experimental Battlestation** (`:193`), **Blitz**
(`:321`).

### Magen Defense Grid target selection

Not a fixture-carried divergence — an avoided one, recorded because the shape that triggers it is
one letter away from the shape that is fixtured.

ti4calc routes Magen's free hit through `hitsAssignedByEnemy` (`core/battleeffect/tech.ts:53`),
which destroys the target's **most valuable non-sustainer** and only falls back to sustaining when
every unit on that side sustains (`core/battle.ts:447-468`). The bot's `StartOfCombatHits` is an
ordinary sustain-capable assignment: it **sustains first**
(`CombatSimulator.resolveStartOfCombat`, `:1002-1011` into `assignEffectHits`).

The two coincide exactly when the target side holds no sustainer, which is why
`ground-10-magen` is infantry-only on both sides. The translator enforces it rather than trusting
the matrix: a ground fixture whose Magen target holds a mech is refused.

### Stretch cards

**Fire Team** (`core/battleeffect/actioncard.ts:228`), **Courageous to the End** (`:61`) and
**Reflective Shielding** (`:343`) are now fixtured as `stretch-fire-team`, `stretch-courageous`
and `stretch-reflective`. Each translated exactly rather than approximately, and each is fixtured
only in the composition that makes the translation exact — the translator refuses the others:

| Card | Bot effect | Composition the fixture is confined to, and why |
|---|---|---|
| Fire Team | `SelfReroll(1)` | No constraint. ti4calc's `+1 rerollBonusTmp` on infantry/mech combat rolls is spent and zeroed inside `getHits` (`core/roll.ts:22-37`), so it is round-1-only and per-die-once, which is what `SelfReroll(1)` means. Infantry and mech are the only ground units either engine has, so ti4calc's unit-type gate selects the whole side. |
| Courageous to the End | `CourageousToTheEnd()` | One unit type on the holder (ti4calc rolls at the **worst-combat** unit of the death batch, `actioncard.ts:77-79`; the bot at the **first** ship the assignment killed, `CombatSimulator.java:2373-2376`) and no sustainer facing it (ti4calc's victim pick has a damage-state tiebreak, `core/unitGet.ts:132-134`, the bot's positional cost order does not). Openerless, since ti4calc triggers on opener deaths and the bot deliberately does not. |
| Reflective Shielding | `SustainRetaliation(2, 1, 0, false)` | No sustainer on the side eating the hits. ti4calc injects them into `hitsToAssign` mid-cascade, so they land inside the triggering timing window where `usedSustainThisTimingWindow` bars a re-sustain; the bot drains them as a separate pass. Openerless, since ti4calc triggers on space-cannon sustains and the bot's round-0 sustains do not. |

Still unfixtured: **Solar Flare** (`:372`), **Experimental Battlestation** (`:193`), **Blitz**
(`:321`), and the relics below.

### Faction modifier abilities

**Flagships are fixtured at the engine tier; a faction *modifier* and a faction *unit upgrade* are
now fixtured at the pipeline tier; agents, commanders, heroes and plot cards are still not.** The
`faction-*` tier pins ten faction flagship stat lines — the one faction-scoped thing that is pure
unit data on both sides, and so the one worth testing at the engine tier.

Everything else was originally excluded on the grounds that testing it through the engine tests the
wrong layer, which was right: the engine-tier translator reaches a fixture's faction for exactly one
thing, the flagship model id, so a faction combat modifier would simply be missing from its output.
The pipeline tier removes that objection for the two shapes where the faction's contribution is
*combat data* rather than a card someone chooses to play — `pipe-08-sardakk` (`unrelenting`'s `+1`,
ti4calc's auto-applied `type: 'faction'` transform against the bot's `plus1_always_all` entry in
`combat_modifiers.json`) and `pipe-10-sol-carrier2` (Sol's Advanced Carrier II, which ti4calc
reaches because `getUnitUpgrade` prefers a faction tech over the generic upgrade,
`core/battleeffect/unitUpgrades.ts:148-158`). Both declare `engineComparable: false`, because the
translator's tables cannot express either by design.

Agents, commanders, heroes, faction techs beyond `nes`, and plot cards stay excluded: each is a
*declaration*, and the bot's oracle for a declared modifier is the real roll path, which the
mapper-consistency suites already compare against.

The reason the tier needs care rather than just a faction name is that
`getParticipantBattleEffects` pushes **every** `type: 'faction'` effect of the selected faction
unconditionally (`core/battleSetup.ts:104-107`). It filters on `place` (`:118-120`) and **not** on
side, and unit-level effects reach the battle through `fixUnitBattleEffects` (`:56-57`) with no
place filter at all. Selecting a faction therefore opts into all of its `type: 'faction'` entries
whether the fixture wants them or not — while `faction-ability`, `faction-tech`, `agent`,
`commander` and `promissary` entries are inert unless named in `battleEffects`. Two live traps
sit in this tier's roster: Crimson Rebellion auto-buffs **destroyers** to combat 8
(`core/factions/crimsonRebellion.ts:41-53`) and Ral Nel auto-attaches a structure SPACE CANNON
ability to every **destroyer** (`core/factions/ralNelConsortium.ts:43-59`), which is why neither
fixture fields one. `faction-06-firmament-gr` is the negative control: both factions' entries are
`place: 'space'`, so a ground battle must be indistinguishable from a factionless one.

### Nekro

ti4calc special-cases Nekro to accept **any** faction's tech (`core/battleSetup.ts:98`,
`core/battleeffect/battleEffects.ts:200-202`). Not modelled here; would need its own fixture shape.

### Translator-tautological effects

**Publicize Weapon Schematics** (`core/battleeffect/agenda.ts:15`), **Prophecy of Ixth** (`:33`),
**Defending in nebula** (`core/battleeffect/battleEffects.ts:135-155`). Each reduces to a flat
`hit`/`reroll` modifier on units the bot already applies flat modifiers to, so a fixture would be
testing the translation layer against itself rather than testing combat resolution.

Worth noting while reading that file: `getParticipantBattleEffects` (`core/battleSetup.ts:84-121`)
filters on `place` but **not** on `effect.side`. `isBattleEffectRelevant`
(`core/battleeffect/battleEffects.ts:190-205`) does check `side`, but it is UI-facing and not on
the simulation path — so a `side: 'defender'` effect such as Defending in nebula will apply to the
attacker if the setup declares it there.

### Pipeline-tier coverage gaps

The ten `pipe-*` fixtures put the bot's `Game`/`Player` layer under the oracle for the first time,
which closes the "the engine tier only ever tests the translator's restatement of the data" hole for
ten specific wirings (listed in the corpus README's pipeline table). What it does **not** yet reach:

- **Pre-damaged entry.** No pipeline fixture enters damaged, so `SimSideInput`'s damage seeding —
  tile-wide for `fromTile`, holder-local for `fromPlanet` — is compared only against the bot's own
  consistency suites. `space-04-damaged-entry` covers the shape at the engine tier.
- **Third-party Space Cannon, adjacency and synthetics.** Every pipeline fixture is a two-player
  battle in one tile, so `SimOpenerSelectionHelper`'s adjacent-shooter, third-party and synthetic
  branches never fire. ti4calc has no concept of a third party, so this is a permanent scope limit,
  not a backlog item.
- **The other four mapper surfaces.** `mapSpaceCombat` (combat-start), `mapGroundCombat`,
  `mapCampaign` and the Harrow re-roll are unfixtured; only `mapSpaceCombatWithOpeners` and
  `mapInvasion` run here. A campaign has no ti4calc analogue at all — ti4calc resolves one battle —
  so the campaign runner's oracle stays its own decomposition suite.
- **Sustain policy.** Every fixture rides `RISK_DIRECT_HIT`, the only setting where the two engines'
  sustain semantics coincide (see [Risk Direct Hit semantics](#risk-direct-hit-semantics)).

### Bot-unmodelled relics

**Metali Void Shielding** (`core/battleeffect/relic.ts:55-75`) and **Heart of Ixth**
(`:99`) have no bot-side model, so there is nothing to compare against. Fixturing them would
require building the bot side first.

---

## §D Fixture-carried divergences

### Duranium Armor kill-order recency

**Fixture:** `space-10-duranium` (3 dreadnoughts a side, attacker holds Duranium Armor).

**What differs.** Which of two equally damaged, otherwise identical units is chosen to die, when a
repair effect makes them *not* interchangeable.

**ti4calc's kill selection is Duranium-aware.** `getLowestWorthUnit` (`core/unitGet.ts:124-148`)
breaks a tie between two damaged units by `takenDamageRound`, sacrificing the **more recently**
damaged one, and says so in its own comment:

```ts
// Among equally damaged units, sacrifice the one damaged most recently (higher
// takenDamageRound). The unit damaged in an earlier round is the one Duranium Armor
// can repair this round (it only repairs units whose damage is not from this round),
// so we keep it alive.
if ((a.takenDamageRound ?? 0) !== (b.takenDamageRound ?? 0)) {
  return (a.takenDamageRound ?? 0) > (b.takenDamageRound ?? 0) ? a : b
}
```

**The bot's kill order has no such tiebreak.** It sorts by cost ascending and breaks ties by input
order (`CombatSimulator.java:1709-1718`), and its Duranium repair is the mirror image of ti4calc's
eligibility rule — one damaged unit per round whose `lastSustainRound` predates the current round
(`CombatSimulator.java:2264-2273`). So the bot can, and does, destroy the older-damaged unit and
leave the just-damaged one standing, which Duranium then cannot repair this round.

**Why it only shows up here.** The tiebreak is observable only when *both* conditions hold: two
damaged units of the same type alive at once with different damage rounds, and an effect that
distinguishes them. Duranium Armor is the only such effect in the corpus. In a plain fight two
damaged dreadnoughts are genuinely interchangeable and the choice is invisible.

That is also why the corpus's other two repair fixtures agree:

| Fixture | ti4calc attacker | bot attacker (100k, 4 seeds) |
|---|---|---|
| `space-10-duranium` | **69.07%** | **65.86 – 66.17%** |
| `space-11-duranium-vs-dh` | 58.26% | 57.99 – 58.43% |
| `space-13-emergency-repairs` | 82.12% | 81.91 – 82.11% |

`space-11` holds Duranium too, but the opposing Direct Hit destroys each dreadnought as it
sustains, so two differently-aged damaged dreadnoughts rarely coexist. `space-13` repairs
everything at once, which erases the age distinction rather than exploiting it.

**Blast radius in `space-10`.** Attacker win rate, draw rate and defender win rate all move
(69.07/2.76/28.16 → ~65.9/3.3/30.8), as do the attacker's 1- and 2-survivor bins and the
defender's 1-, 2- and 3-survivor bins. The attacker's 3-survivor bin agrees. The direction is
consistent throughout: ti4calc preserves repairable units, so the Duranium side does strictly
better there.

**Why it is recorded rather than fixed.** Kill order is a catalogued, deliberate modelling choice
on the bot side (§A, *Kill order: mech vs carrier*), it is shared by every combat the bot
simulates, and it is pinned by exact-count goldens (`RealGameCorpusTest`). Adding a
damage-recency tiebreak is a real candidate improvement — ti4calc's rule is the better play, and a
human would make it — but it is an engine behavior change with production reach, not something to
slip in under an oracle test. Fixing it would move this fixture into agreement; until then the
disagreement is understood and bounded.

---

When a fixture must intentionally straddle a divergence catalogued above — because the shape is
worth testing despite a known, bounded disagreement — record it on the fixture itself rather than
weakening the shared constraints. Set the fixture's `divergence` field:

```json
"divergence": {
  "summary": "Defender holds both dreadnoughts and a war sun; the engines pick different sustainers. Win rates agree; survivor composition does not.",
  "ref": "DIVERGENCES.md#sustain-order"
}
```

- `summary` — what disagrees, in this specific fixture, and how far. Not a restatement of the §A
  entry; the point is the concrete blast radius here.
- `ref` — anchor of the entry above that explains why.

Then list the fixture under the entry it references, so the relationship is discoverable from both
ends. A comparator is expected to read `divergence` and relax or skip the affected assertion —
which means an entry in this section is a load-bearing part of the test suite, not a comment.
