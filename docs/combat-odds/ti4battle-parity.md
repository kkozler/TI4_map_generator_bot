# ti4battle.com Feature-Parity Audit

Audit date: 2026-07-23. Compares every user-facing battle input of ti4battle.com (local source:
`/Users/keegan.kozler/Desktop/git-personal/ti4calc`, a fork that also carries Thunder's Edge
content) against the mechanisms planned in `DESIGN.md`. Reuses the coverage findings of
`unmodeled-abilities-audit.md` (the "audit") rather than re-deriving them.

## Method

Enumerated from source, not from the live site:

- `core/battle-types.ts` — `Participant` (units, unitUpgrades, damagedUnits, galvanizedUnits,
  battleEffects, riskDirectHit), `Place` = space | ground.
- `core/battleeffect/battleEffects.ts` — `getAllBattleEffects()` returns exactly **80** UI-surfaced
  effects (verified by executing the module with tsx); types: general, tech, faction-tech,
  faction-ability, promissary, agent, commander, action-card, agenda, relic (+ non-UI types
  `faction` = auto-applied passives and `unit-upgrade` = the per-row upgrade checkbox).
- `component/optionsView.tsx` — the Options panel renders, in order: Risk direct hit,
  Damaged units, Galvanized units, Tech, Faction specific, Promissary note, Agent, Commander,
  Action card, Relic, Agenda, Other. `symmetrical` effects (Entropic Scar, Publicize Weapon
  Schematics, Conventions of War) check both sides at once; `side`-restricted effects
  (Bunker/defender, Disable/Blitz/attacker, nebula/defender) hide for the other side; `count`
  effects render a number input instead of a checkbox.
- `pages/index.tsx` + `component/unitInput.tsx`, `damagedUnitsView.tsx`, `galvanizedUnitsView.tsx`,
  `factionPicker.tsx` — main-screen inputs.
- Not surfaced in the UI (defined but commented out of the getters): Maneuvering Jets,
  Scramble Frequency, Waylay (action cards), Articles of War (agenda). Excluded from counts.

Classification labels (exactly one per item):

- **AUTO** — derived from real bot game state by the planned mapping layer (mechanism cited).
- **MODIFIER** — covered by an existing `combat_modifiers` data entry that is always-on when the
  related content is owned/unlocked/passed.
- **TOGGLE** — a play/declaration decision whose *effect* is already covered by modifier data;
  handled by the declared-temp-mod + what-if-toggle mechanism.
- **HOOK-PLANNED** — needs sim logic and is in the milestone-7 sim-effect hooks list.
- **HOOK-MISSING** — needs sim logic and is NOT in the planned hooks list (plan gap).
- **STRUCTURAL-GAP** — Participant-level input with no plan yet.
- **OUT-OF-SCOPE** — reasonable to exclude (justification given).

## 1. Summary table

Checkbox/counter items from the Options panel plus structural inputs. (The auto-applied faction
passives are summarized separately below because ti4battle exposes them via the faction dropdown,
not as individual inputs.)

| Category | Items | AUTO | MODIFIER | TOGGLE | HOOK-PLANNED | HOOK-MISSING | STRUCTURAL-GAP | OUT-OF-SCOPE |
|---|---|---|---|---|---|---|---|---|
| Structural inputs (place, faction, unit counts, upgrades, risk-DH, UI conveniences) | 6 | 4 | – | – | – | – | 1 | 1 |
| Damaged units | 1 | – | – | – | – | – | 1 | – |
| Galvanized units | 1 | 1 | – | – | – | – | – | – |
| Tech | 7 | – | 2 | – | 2 | 3 | – | – |
| Faction-specific (checkbox/count items) | 32 | 7 | 1 | 1 | 1 | 22 | – | – |
| Faction passives (auto-applied w/ faction pick) | ~54 | ~38 | – | – | 1 | 14 | – | ~2 |
| Promissory notes | 5 | 2 | – | 2 | – | 1 | – | – |
| Agents | 7 | – | – | 2 | – | 5 | – | – |
| Commanders | 5 | – | 3 | – | – | 2 | – | – |
| Action cards | 13 | – | – | 3 | 2 | 8 | – | – |
| Relics | 4 | 2 | – | – | – | 2 | – | – |
| Agendas | 3 | – | 1 | – | – | 2 | – | – |
| Other/general | 4 | 2 | – | – | – | 2 | – | – |
| **Total (excl. passives row)** | **88** | **18** | **7** | **8** | **5** | **47** | **2** | **1** |

Headline: everything ti4battle can express is representable in the plan's mechanism set, but 47 of
its 82 Options items need sim-effect hooks beyond the 5 already planned. Almost all of the 47 fall
into ~8 reusable hook families (see Plan gaps). Only **two structural gaps** exist: pre-damaged
units and the risk-direct-hit (sustain policy) preference.

## 2. Structural inputs

| ti4battle input | Mechanic | Class | Covering mechanism / gap note |
|---|---|---|---|
| Place switch (space/ground) | Selects combat type | AUTO | In-flow: known from combat context. Planner: implied by target selection (space M1–4, ground M8) |
| Faction pickers (32 factions incl. Neutral + 6 Thunder's Edge) | Applies faction passives/stats | AUTO | `Player.getFaction()`; TE factions exist in bot (`data/factions/te_factions.json`: bastion, crimson, deepwrought, firmament, obsidian, ralnel) |
| Unit count inputs (10 unit types × 2 sides) | Fleet composition | AUTO | `CombatUnitSelectionHelper.collectCombatRoundUnits` from `ti4.game.UnitHolder`; editable attacker composition is planner milestone 4 |
| Per-unit-type upgrade checkbox (faction techs replace generic upgrades in UI) | Swaps unit stat line; some carry riders | AUTO | `Player.getUnitsOwned()` → upgraded `UnitModel` stats (riders like SWA II 9/10, Exotrireme II suicide are separate items below). Direct-hit immunity is data: `UnitModel.canBeDirectHit` |
| Risk direct hit (checkbox per side, default on) | Whether sustain units soak hits first, risking Direct Hit | STRUCTURAL-GAP | Plan hardcodes always-sustain (DESIGN "fixed heuristics"). Expose a per-side sustain-policy toggle when the M7 Direct Hit hook lands — without Direct Hit in the sim the toggle is meaningless, with it it's required |
| Switch-sides button, clear buttons, shareable URL query params, localStorage faction memory | UI conveniences | OUT-OF-SCOPE | Discord planner re-runs are the equivalent; no game-logic content |

## 3. Damaged units

ti4battle: per-unit-type damaged counters (flagship, war sun, dreadnought, carrier*, cruiser*,
mech, PDS*; * = only for factions/upgrades with sustain) — `Participant.damagedUnits`, applied as
`takenDamage` before combat.

| Item | Class | Note |
|---|---|---|
| Pre-damaged unit counts per type | STRUCTURAL-GAP | The bot fully tracks this: `ti4.game.UnitHolder.unitsByState` keyed by `Units.UnitState` {none, dmg, glv, dmg_glv}; read via `UnitHolder.getDamagedUnitCount(...)` (UnitHolder.java:363). But DESIGN's `SimUnit` (dice count, hit value, sustain flag, is-fighter) has no damaged state, and no milestone mentions it. Needed for correct sustain availability, and it is a prerequisite for the already-planned Duranium Armor repair hook. Recommendation: add a `damaged` flag to `SimUnit` in milestone 1 and map it from `UnitHolder` in milestone 2. Note damaged-count-scaled modifiers (`damaged_units`, `damaged_units_max_2` scalings in `CombatModHelper`) already flow through `getCombatRoundProfile`, so only the sim-side flag is missing |

## 4. Galvanized units

ti4battle: per-unit-type galvanize counters (`Participant.galvanizedUnits`); mechanically +1 die on
every roll type of that unit (`core/unit.ts galvanizeUnit`).

| Item | Class | Note |
|---|---|---|
| Galvanized unit counts per type | AUTO | Bot tracks per-unit galvanize state in the same `UnitState` bitfield (`glv`), read via `UnitHolder.getGalvanizedUnitCount`. The +1 die is already modifier data: `thundersedge.json` `roll_1_for_galvanize_{combat,afb,bombard,spacecannon_offense}` (CONDITIONAL `galvanized` custom, scaling `galvanized_unit_count`, incl. deep-space-cannon adjacency) — flows through `CombatModHelper`/`CombatStatsService` untouched. Caveats: (a) hypothetical planner compositions need a way to mark galvanize on edited units (planner UI detail, M4); (b) galvanize-aware hit-assignment heuristics (dying first/last) are the same class of fixed heuristic ti4calc also punts on (its own TODO) |

## 5. Tech

ti4battle's Tech section (7 generic techs; unit-upgrade techs are the per-row checkboxes above).

| ti4battle item | Mechanic | Class | Covering mechanism / gap note |
|---|---|---|---|
| Plasma Scoring | +1 die on one unit's BOMBARDMENT and SPACE CANNON | MODIFIER | `combat_modifiers.json` related `tech ps` (audit modeled set) |
| Antimass Deflectors | −1 to enemy SPACE CANNON rolls | MODIFIER | related `opponent_tech amd` (audit modeled set) |
| Duranium Armor | Repair 1 damaged non-sustaining unit per round | HOOK-PLANNED | M7 hook (requires damaged-state on SimUnit, §3) |
| Assault Cannon | Pre-combat: opponent destroys 1 non-fighter (3+ non-fighter ships) | HOOK-PLANNED | M7 hook |
| Magen Defense Grid (Ω behavior: 1 auto-hit at ground-combat start, defender w/ structure) | Start-of-combat free hit | HOOK-MISSING | Audit NSL (`md_c1`/`md`); "pre-round hit injection" hook family, ground (M8) |
| X-89 Bacterial Weapon (ΩΩ behavior: doubles BOMBARDMENT and ground-combat hits) | Hit multiplication | HOOK-MISSING | Audit NSL (`x89c4`); ground (M8) |
| Graviton Laser System | SPACE CANNON hits must be assigned to non-fighters | HOOK-MISSING | Audit NSL (`gls`); hit-assignment restriction in the M3 space-cannon opener — highest-frequency missing tech |

## 6. Faction-specific abilities

### 6a. "Faction specific" Options items (32 — checkbox/counter, shown only for the matching faction; faction-techs also shown for Nekro)

| ti4battle item (faction) | Mechanic | Class | Covering mechanism / gap note |
|---|---|---|---|
| Non-Euclidean Shielding (Letnev) | Sustain cancels 2 hits | HOOK-PLANNED | M7 hook |
| L4 Disruptors (Letnev) | No SPACE CANNON against you during invasion | HOOK-MISSING | Audit NSL; SC-defence strip, ground opener (M8) |
| Munitions Reserves (Letnev, counter = TG pairs) | Pay 2 TG/round to reroll dice | HOOK-MISSING | Audit DD; reroll hook family |
| Mech deploy (Letnev, counter) | Spend 2r: swap infantry → mech at round start | HOOK-MISSING | Mid-combat unit swap; low priority |
| Gravleash Maneuvers (Letnev breakthrough) | +X to one ship's roll, X = ship types present | MODIFIER | `thundersedge.json` `plusX_letnev_breakthrough` (DIE_MOD, scope `_mostdice_`, scaling `unique_ships`) |
| Dimensional Splicer (Creuss) | 1 hit at space-combat start in wormhole systems | HOOK-MISSING | Audit NSL; pre-round hit injection family (wormhole presence is AUTO-detectable) |
| Flagship active (Crimson Rebellion) | Breach: strips all enemy unit abilities | HOOK-MISSING | TE bespoke; ability-strip at mapping time (same machinery as Entropic Scar) |
| Heaven's Eye (Firmament) | Flagship repaired each round vs puppeted player | HOOK-MISSING | TE bespoke; repair hook family |
| Asail (Firmament) | +1 combat & ability rolls vs puppeted player | AUTO | `plus1_roll_asail_*` modifiers, CONDITIONAL custom `opponent_has_been_asailed` reads plot state (`CombatModHelper.java:573`) |
| Asail (Obsidian) | Same | AUTO | Same mechanism |
| Hacan flagship trade goods (counter) | Spend 1 TG per die for +1 after rolling | HOOK-MISSING | Per-die resource decision; no modifier; low priority (crude flat-+1 what-if toggle possible) |
| I.I.H.Q. MODERNIZATION space cannon (Keleres) | Mecatol gains SPACE CANNON 5 | AUTO | `CombatRollService.java:2435` injects Custodia Vigilia SC when `player.hasIIHQ()` and controls Mecatol — inherited if M3 opener reuses this collection path |
| The Egeiro planet bonus (Last Bastion, counter) | Flagship +1 per non-home planet controlled | AUTO | `thundersedge.json` `plus1_for_each_system_with_planets` (scaling `nonhome_system_with_planet` — bot even counts it itself; ti4battle makes you count) |
| A3 Valiance galvanize (Last Bastion) | Galvanized mech death → galvanize 3 infantry | HOOK-MISSING | TE bespoke; on-death family + galvanize state propagation |
| Last Bastion hero (Lyra Keen) | On galvanized unit death: roll vs every enemy unit | HOOK-MISSING | TE bespoke; on-death family |
| Proxima Targeting VI (Last Bastion) | Cancel 1 bombardment hit per galvanized GF; optional self-hitting Bombardment 8(x3) | HOOK-MISSING | TE bespoke; ground opener (M8) |
| Mahact flagship bonus | +2 if opponent's CC not in your fleet pool | AUTO | `plus_2_opponent_cc_not_in_fleet_flagship` (custom `opponent_no_cc_fleet`); related `unit mahact_flagship` |
| Mentak hero | Clone every enemy ship destroyed this combat | HOOK-MISSING | Audit NSL; mid-combat unit injection family |
| Supercharge (Naaz-Rokha) | Exhaust: +1 all combat rolls for one round | TOGGLE | related `tech sc` modifier exists; exhaust decision → declared temp mod / what-if toggle |
| Eidolon Maximum (Naaz-Rokha breakthrough) | Mech is ship+GF, immune to ability hits, auto-repairs | HOOK-MISSING | TE bespoke; multiple engine rules |
| Codex mech (Naalu) | Opponents cannot use AFB | HOOK-MISSING | Simple AFB-phase strip in M3 opener; not in hooks list |
| Nekro mech bonus | +2 vs opponents with assimilated (X/Y) tech | AUTO | `plus_2_opponent_stolen_faction_tech_conditional_mech` / `_frag_` customs; related `unit nekro_mech` |
| Alarum reinforcements (Ral Nel, counter) | Deploy up to 2 reserve infantry per ground round while a mech lives | HOOK-MISSING | TE bespoke; mid-combat unit injection family |
| Ral Nel PDS in space (counter) | Destroyer fires structure's SPACE CANNON 6 | HOOK-MISSING | TE bespoke (bot flow exists but is button-driven); opener logic |
| Ral Nel galvanized PDS in space (counter) | As above, SC 6(x2) | HOOK-MISSING | Same |
| Ral Nel space dock w/ Lightrail in space (counter) | As above, SC 5(x2) | HOOK-MISSING | Same |
| Ral Nel galvanized space dock w/ Lightrail (counter) | As above, SC 5(x3) | HOOK-MISSING | Same |
| Exotrireme II should suicide (Sardakk) | Post-round self-destruct killing up to 2 ships | HOOK-MISSING | Audit DD (`exo2`); declared/toggled decision needing sim logic |
| Valkyrie Particle Weave (Sardakk) | Extra ground hit whenever opponent hits you | HOOK-MISSING | Audit NSL (`vpw`); ground (M8) |
| Imperator (Winnu breakthrough, counter) | +1 per Support for the Throne in opponent's play area | AUTO | `plus1_per_opponent_sftt` (custom `opponent_has_sftt`, scaling `opponent_sftt`; related `breakthrough winnubt`) — bot counts automatically |
| Devotion (Yin) | Sacrifice cruiser/destroyer after each round → 1 hit | HOOK-MISSING | Audit NSL; on-round-end sacrifice family |
| Impulse Core (Yin) | Sacrifice at combat start → 1 non-fighter hit | HOOK-MISSING | Audit NSL; pre-round hit injection family |

### 6b. Faction passives auto-applied by the faction dropdown (~54 `type:'faction'` entries)

Stats-only flagship/unit definitions (~34 entries: Arborec, Saar, Creuss, Deepwrought, Empyrean,
Firmament, Hacan, Keleres, Bastion, Muaat, Obsidian, Ral Nel, Sol, Titans, Winnu, Xxcha (flagship
SC 5x3 and mech SC are printed stats), Yssaril, the 7 Neutral stat rows, Crimson destroyers,
L1z1x/Neutral/Nomad/Sol/Titans/Naalu/Crimson/Ral Nel unit-slot upgrade stat swaps): **AUTO** via
`UnitModel` JSON — the bot's per-faction unit files already define all of these, including TE
(`data/units/te_units.json`). Ability-bearing passives:

| Passive | Mechanic | Class | Mechanism / gap note |
|---|---|---|---|
| Jol-Nar flagship | −1 to your other units' rolls | AUTO | related `unit jolnar_flagship` (audit modeled) |
| Jol-Nar Fragile | −1 all combat rolls | AUTO | related `ability fragile` |
| Jol-Nar mech | +2 near opponent frag/etc. | AUTO | related `unit jolnar_mech` |
| Sardakk flagship | +1 to your other ships | AUTO | related `unit sardakk_flagship` |
| Sardakk Unrelenting | +1 all combat rolls | AUTO | related `ability unrelenting` |
| Winnu flagship | Dice = # opponent non-fighters | AUTO | related `unit winnu_flagship` |
| Naalu fighters / HCF II | Fighter stat lines | AUTO | UnitModel stats |
| Naalu mech | +2 vs frag holders | AUTO | related `unit naalu_mech` |
| Naaz-Rokha flagship (+mech aura) | Mechs +1 die, fight in space | AUTO | custom `naazFS` (audit modeled custom) |
| Nomad flagship / Memoria II upgrade | Combat 7(x2)/5(x2), AFB, sustain | AUTO | UnitModel stats (`cavalry1/2` analogues) |
| Mahact flagship | (see 6a) | AUTO | custom `opponent_no_cc_fleet` |
| Nekro mech | (see 6a) | AUTO | customs |
| Exotrireme II direct-hit immunity | Cannot be destroyed by Direct Hit | HOOK-PLANNED | M7 Direct Hit hook reads `UnitModel.canBeDirectHit` (data-driven, covers dn2/sdn2/exo2) |
| Argent flagship | Opponents can't use SPACE CANNON in system | HOOK-MISSING | SC strip in M3 opener |
| Argent destroyers (Raid Formation) | Excess AFB hits damage sustain ships | HOOK-MISSING | Audit NSL (`raid_formation`); AFB opener (M3) |
| Strike Wing Alpha II rider | AFB 9/10 also kills infantry | HOOK-MISSING | Audit NSL (`swa2`); stats themselves AUTO |
| L1z1x flagship rider | Flagship+dreadnought hits go to non-fighters | HOOK-MISSING | Assignment-rule family |
| L1z1x Harrow | Bombard after each ground round | HOOK-MISSING | Audit NSL (`harrow`); ground (M8) |
| Mentak flagship | Opponent ships cannot sustain | HOOK-MISSING | Sustain-denial family (mapping-time strip) |
| Mentak mech | Opponent ground forces cannot sustain | HOOK-MISSING | Same |
| Mentak Ambush | Pre-combat rolls for 2 cruisers/destroyers | HOOK-MISSING | Audit NSL (`ambush`); pre-round hit injection |
| Naalu flagship | Your fighters fight as ground forces in invasion | HOOK-MISSING | Ground participation rule (M8) |
| Nekro flagship | Ground forces roll in space combat | HOOK-MISSING | Participation rule |
| Nomad mech | May sustain while transported in space combat | HOOK-MISSING | Sustain-eligibility rule; minor |
| Sardakk mech | Extra hit after using SUSTAIN DAMAGE | HOOK-MISSING | On-sustain family |
| Yin flagship | On death, destroys ALL ships in system | HOOK-MISSING | On-death family; swingy, worth having |
| Ral Nel destroyers | Fire structures' SPACE CANNON (see 6a counters) | HOOK-MISSING | TE bespoke |
| Vuil'Raith flagship (capture), Arborec production abilities | No odds impact | OUT-OF-SCOPE | Capture/production don't change combat odds |

## 7. Promissory notes

| ti4battle item | Mechanic | Class | Covering mechanism / gap note |
|---|---|---|---|
| Strike Wing Ambuscade | +1 die on one unit-ability roll | TOGGLE | Audit ME quick-win: same pattern as existing `argentcommander` modifiers; add the data entry, then the toggle covers it |
| War Funding | Reroll opponent's dice + any of yours | HOOK-MISSING | Audit NSL; reroll hook family |
| Memoria I (The Cavalry) | One ship gains Nomad flagship combat/AFB/sustain | AUTO | The Cavalry is a real board unit in the bot: `Units.UnitType.Cavalry`, `UnitModel` `cavalry1` (7x2, AFB 8x3, sustain) — collected like any unit |
| Memoria II | Upgraded version | AUTO | `cavalry2` (5x2, AFB 5x3, sustain) |
| Tekklar Legion | +1 your ground rolls; −1 to N'orr owner | TOGGLE | related `promissory_notes tekklar` + owner-penalty custom `opponent_tekklar_player_owner` (audit modeled); play decision → declared/toggled |

## 8. Agents

| ti4battle item | Mechanic | Class | Covering mechanism / gap note |
|---|---|---|---|
| Barony Agent (Viscount Unlenn) | +1 die for one ship this round | TOGGLE | `letnev_agent` modifier (custom `letnevagent` stored-value, CombatModHelper.java:515); declared via existing flow, or what-if toggle |
| Sol agent (Evelyn DeLouis) | +1 die for one ground force this round | TOGGLE | `sol_agent` modifier (custom `solagent`, CombatModHelper.java:510) |
| Titans agent (Tellurian) | Cancel 1 hit | HOOK-MISSING | Audit NSL; hit-cancel (soak) family — shares M7 Shields Holding machinery |
| Yin agent (Brother Milor) | Dead unit → 2 fighters / 2 infantry | HOOK-MISSING | Audit NSL; mid-combat unit injection family |
| Firmament Agent | Opponents can't use SPACE CANNON during your move | HOOK-MISSING | TE; SC strip in M3 opener (Solar Flare twin) |
| Last Bastion agent (Dame Briar) | On unit death, galvanize another unit | HOOK-MISSING | TE bespoke; on-death + galvanize propagation |
| Obsidian Agent | Enemy ship dies → force destroy same-type ship | HOOK-MISSING | TE bespoke; on-death family |

## 9. Commanders

| ti4battle item | Mechanic | Class | Covering mechanism / gap note |
|---|---|---|---|
| Argent Flight Commander (Trrakan Aun Zulok) | +1 die on unit-ability rolls | MODIFIER | related `leader argentcommander` (audit modeled); applies when unlocked |
| Jol-Nar commander (Ta-Zern) | Reroll unit-ability dice | HOOK-MISSING | Audit NSL; reroll hook family |
| L1z1x commander (2RAM) | BOMBARDMENT ignores PLANETARY SHIELD | HOOK-MISSING | Audit NSL; ground opener rule (M8) |
| Obsidian Commander (Aroz Hollow) | +1 combat rolls in The Fracture | MODIFIER | `plus1_fracture_all`/`plus2_fracture_all` (custom `fracture_combat`) |
| Winnu commander (Rickar Rickani) | +2 in Mecatol/home/legendary systems | MODIFIER | `plus_2_mr_legendary_home_conditional` (related `leader winnucommander`) |

## 10. Action cards

| ti4battle item | Mechanic | Class | Covering mechanism / gap note |
|---|---|---|---|
| Morale Boost (counter ×4) | +1 all rolls for one round | TOGGLE | related `action_cards mb1–mb4`; declared temp-mod buttons already exist |
| Fighter Prototype | +2 fighters, round 1 | TOGGLE | related `action_cards f_prototype` |
| Bunker | −4 to BOMBARDMENT vs you | TOGGLE | related `action_cards bunker` |
| Direct Hit (counter ×4) | Destroy ship that just sustained | HOOK-PLANNED | M7 hook (+ `canBeDirectHit` immunity) |
| Shields Holding (counter ×4) | Cancel up to 2 space-combat hits | HOOK-PLANNED | M7 hook |
| Courageous to the End | On your ship death: 2 dice, hits force enemy kills | HOOK-MISSING | Audit NSL; on-death family |
| Emergency Repairs | Repair all sustain units once | HOOK-MISSING | Audit NSL; repair family |
| Fire Team | Reroll ground-combat dice | HOOK-MISSING | Audit NSL; reroll family |
| Reflective Shielding | Your sustain → 2 hits back | HOOK-MISSING | Audit NSL; on-sustain family |
| Experimental Battlestation | Space dock fires SC 5(x3) | HOOK-MISSING | Audit NSL; opener unit injection (M3) |
| Solar Flare | No SPACE CANNON against your move | HOOK-MISSING | Audit NSL; SC strip (M3) |
| Disable | Opponent PDS lose SC + Planetary Shield for invasion | HOOK-MISSING | Audit NSL; opener strip (M8) |
| Blitz | Non-fighters w/o BOMBARDMENT gain BOMBARDMENT 6 | HOOK-MISSING | Audit NSL; opener grant (M8) |

Not in ti4battle's UI (commented out): Maneuvering Jets, Scramble Frequency, Waylay — all audit
NSL; no parity obligation, keep on disclaimer list.

## 11. Relics

ti4battle surfaces only Thunder's Edge relics (base/PoK has no combat-roll relics in its UI; the
bot separately models The Crown of Thalnos, which ti4battle lacks).

| ti4battle item | Mechanic | Class | Covering mechanism / gap note |
|---|---|---|---|
| Lightrail Ordnance (counter = docks) | Space docks gain SPACE CANNON 5(x2), adjacent reach | AUTO | Bot injects into unit stats when `player.hasRelic("lightrailordnance")` (`UnitModel.java:266,283,541`) |
| Metali Void Armaments | AFB 6(x3) once per combat | AUTO | `CombatRollService.java:220` adds a synthetic AFB unit when relic held — inherited if M3 AFB opener reuses that collection |
| Metali Void Shielding | Non-fighter may pseudo-sustain each round | HOOK-MISSING | Sustain-grant logic; bot side is button-driven (`CombatRollService.java:744,976`) |
| Heart of Ixth | Exhaust: ±1 to one die after rolling | HOOK-MISSING | Bespoke `HeartOfIxthService` flow; decision-dependent single-die adjust; low priority (ti4calc itself over-approximates it as a flat aura) |

## 12. Agendas

| ti4battle item | Mechanic | Class | Covering mechanism / gap note |
|---|---|---|---|
| Prophecy of Ixth | Owner's fighters +1 | MODIFIER | related `agenda prophecy` (audit modeled); ownership tracked in game state |
| Publicize Weapon Schematics | All war suns lose SUSTAIN DAMAGE | HOOK-MISSING | Audit NSL — but law state is AUTO-detectable (`game` laws); trivial mapping-time sustain strip, cheap win |
| Conventions of War | No BOMBARDMENT (vs cultural planets) | HOOK-MISSING | Audit NSL; mapping-time bombardment strip, ground (M8); law + planet trait both AUTO-detectable |

Not surfaced (commented out): Articles of War.

## 13. Other / general

| ti4battle item | Mechanic | Class | Covering mechanism / gap note |
|---|---|---|---|
| Defending in nebula | Defender +1 in space combat | AUTO | `plus1_roll_in_nebula` (custom `nebula_defender`); tile anomaly known to bot — ti4battle makes you check a box, the bot knows |
| Entropic Scar | Strips all unit abilities (AFB/bomb/SC/PS/sustain) both sides | HOOK-MISSING | TE anomaly, tile-derived (bot tracks scar tiles in `Tile`/`Game`); mapping-time ability strip — same machinery as Crimson breach |
| Empyrean flagship repair (counter = 2-influence uses) | Repair a unit after it sustains | HOOK-MISSING | Decision + resource dependent; repair family; low priority |
| Titans hero (Ul the Progenitor) | Home planet gains SPACE CANNON 5(x3) | AUTO | `titanshero` attachment carries `spaceCannonHitsOn:5, dieCount:3` (`attachments.json`); planet-SC fake-unit collection in `CombatRollService.java:2440` picks it up |

## 14. Plan gaps — definitive list

### Structural gaps (2)

| # | Gap | Recommendation |
|---|---|---|
| 1 | **Pre-damaged units** — no damaged state in `SimUnit`/mapping | Add `damaged` flag to `SimUnit` in milestone 1; map from `UnitHolder.unitsByState` (`getDamagedUnitCount`) in milestone 2. Prerequisite for the already-planned Duranium hook; also needed so damaged sustainers don't soak hits |
| 2 | **Risk-direct-hit / sustain policy** — plan hardcodes always-sustain | Add per-side "risk direct hit" planner toggle in milestone 7, alongside the Direct Hit hook (meaningless before it, mandatory with it) |

### HOOK-MISSING items, grouped into hook families and ordered by real-play impact

Most of the 47+14 HOOK-MISSING items collapse into ~8 engine hooks. Recommended treatment per family:

| # | Hook family (engine capability) | Items covered | Recommendation |
|---|---|---|---|
| 1 | **SC/AFB opener strips & assignment rules** (nullify space cannon / AFB; hits-to-non-fighters) | Graviton Laser System, Solar Flare, Firmament agent, Argent flagship, Naalu Codex mech, Disable, L4 Disruptors, L1z1x flagship rider | Fold into milestone 3 (space cannon/AFB openers) — they are opener *rules*, cheapest when the opener is built; Graviton is the single most-played missing official tech |
| 2 | **Reroll engine** (reroll own/opponent dice, worse/better-than-average detection) | Fire Team, War Funding, Munitions Reserves, Jol-Nar commander (+ audit long-tail: Zhrgar Stimulants, ATS Armaments, Crown of Thalnos agenda...) | Add "reroll hook" to the milestone-7 list — one mechanism, many ubiquitous cards |
| 3 | **Pre-/per-round hit injection** (free hits at a timing window) | Magen Defense Grid Ω, Dimensional Splicer, Mentak Ambush, Impulse Core, Devotion, Experimental Battlestation | Add generic "inject N hits at phase X" hook in milestone 7; conditions (wormhole, structures) are AUTO-detectable |
| 4 | **On-death / on-sustain triggers** | Courageous to the End, Reflective Shielding, Sardakk mech, Yin flagship wipe, Obsidian agent, Yin agent (spawn), Bastion agent/hero, A3 Valiance | Add on-death/on-sustain event bus to the sim core in milestone 1 (cheap while designing the round loop), implement effects opportunistically |
| 5 | **Repair effects** beyond Duranium | Emergency Repairs, Heaven's Eye, Empyrean flagship repair | Share the M7 Duranium machinery (repair = clear damaged flag); Emergency Repairs first (generic AC) |
| 6 | **Hit-cancel (soak) beyond Shields Holding** | Titans agent, Metali Void Shielding, Proxima Targeting VI, (audit: Maneuvering Jets, DS cancels) | Share the M7 Shields Holding soak mechanism, parameterized |
| 7 | **Mapping-time unit-property strips** (no dice logic at all) | Publicize Weapon Schematics, Conventions of War, Entropic Scar, Crimson breach strip, Mentak flagship/mech sustain-denial | Do in milestone 2 as mapping rules — law/tile/faction state is already AUTO-detectable; near-free credibility wins |
| 8 | **Mid-combat unit injection / participation changes** | Mentak hero, Naalu flagship (fighters as GF), Nekro flagship (GF in space), Alarum, Letnev mech deploy, Nomad mech sustain-in-space | Defer; disclaimer list. Naalu/Nekro flagship participation rules belong with milestone 8 ground work |
| 9 | **Ground-combat multipliers/riders** | X-89 ΩΩ, Valkyrie Particle Weave, L1z1x Harrow, 2RAM, Blitz, Strike Wing Alpha II rider, Raid Formation | Bundle with milestone 8 (ground combat) |
| 10 | **Low-priority TE/decision one-offs** | Heart of Ixth, Hacan flagship TG, Exotrireme II suicide, Ral Nel structure-SC, Eidolon Maximum, Lyra Keen, Proxima VI bombardment mode | Disclaimer list; revisit on demand |

### Cheap data fixes (no engine work — remove items from the disclaimer)

- **Strike Wing Ambuscade**: add a `combat_modifiers` entry (audit already recommends; twin of
  `argentcommander` entries). Also the audit's other quick wins (Shared Misery, Omniscience Field,
  DS Classified Weapons wiring) still stand.

## 15. ti4battle inputs with no counterpart needed

- Switch-sides / clear buttons, URL sharing, localStorage faction memory — UI conveniences.
- The `Neutral` faction — bot represents third-party/neutral units natively where relevant.
- ti4battle's per-effect side restrictions and `symmetrical` enforcement — subsumed by real game
  state (the bot knows who owns what; symmetrical laws apply globally from `game` state).

## 16. Milestone 7 closure addendum (2026-07-26)

The tables above are the 2026-07-23 snapshot and are left unedited. Milestone 7 (sim-effect
hook families, `combat-odds-m7-hooks`) closed the following items; DESIGN.md's decision log is
the authority on semantics:

- **Structural gap #2 (risk-direct-hit / sustain policy): CLOSED** — per-side toggle
  (`e.norisk` / assumption `o.norisk`), conditional semantics (vulnerable sustains skipped only
  while opponent Direct Hit charges remain; immune units always sustain first). Gap #1
  (pre-damaged seeding) had already closed with M2/M6.
- **HOOK-PLANNED (all 5): MODELED** — Direct Hit (+ `canBeDirectHit` immunity, now backed by a
  20-ship data audit; the flag's absence-default is trusted for ships only), Shields Holding,
  Duranium Armor, Non-Euclidean Shielding (real ceil semantics — not the `+1 HP` fairness
  approximation), Assault Cannon (composition-gated incl. the Nekro-flagship branch).
- **Family 2 (reroll engine): BUILT** — War Funding (full-pool forced re-pass, strict
  expectation rule), Munitions Reserves (⌊TG/2⌋ front-loaded rounds), Jol-Nar commander
  (+ `tf-tacticalbrilliance` twin, volley rolls, third-party shooters included, AUTO);
  Fire Team has engine machinery (`SelfReroll(1)`), surfaces with M8 ground combat.
- **Family 3 (pre-/per-round hit injection): BUILT** — Dimensional Splicer (AUTO, wormhole
  gate), Mentak Ambush (AUTO volley at printed values, bound shooters), Impulse Core (toggle),
  Devotion (toggle/assumption); Magen Ω has engine machinery, surfaces at M8. Experimental
  Battlestation remains M3 declared-stored-value only.
- **Family 4 (on-death / on-sustain): BUILT** — Courageous to the End (toggle), Reflective
  Shielding (toggle), Yin flagship wipe (AUTO — where the Lazax minigame excludes such combats
  as unmodelable, the sim models the wipe); Sardakk mech has engine machinery
  (`SustainRetaliation(1,∞,MECH)`), surfaces at M8.
- **Family 5 (repair): BUILT** — Duranium Armor (AUTO), Emergency Repairs (toggle/assumption);
  Heaven's Eye / Empyrean flagship repair stay disclaimed (decision/resource-dependent TE
  one-offs).
- **Family 6 (hit-cancel soak): BUILT** — Shields Holding (toggle/assumption ×N), Titans agent
  (`HitCancel(1)`, toggle/assumption, public-gated); Metali Void Shielding / Proxima VI stay
  disclaimed.
- **New in M7, beyond this audit's inputs**: opponent-assumption toggles (a fixed requester-set
  catalog with `-# Assumed for <faction>:` labeling — never derived from the opponent's hand or
  hand size; the audit's §2 risk-direct-hit row and ti4battle's per-side checkboxes are the
  closest analogue), and a `-# Modeled automatically:` disclosure line naming active AUTO
  effects per side.
- **Still open after M7**: families 8–10 (mid-combat unit injection, ground riders, low-priority
  TE one-offs), the ground applications of families 2–4 (M8), and Valkyrie (engine machinery
  present, ground surface at M8).

## 17. Milestone 8 closure addendum (2026-08-01)

Milestone 8 closed **family 9 (ground riders)** and the ground applications of families 2–4.
Mechanisms shipped (tables above remain the 2026-07-23 snapshot):

- **Ground combat core**: explicit `SimCombatKind.GROUND` engine mode — bot kill tiers
  (infantry → committed fighters → mechs; plain structures proved un-killable in the bot's own
  auto-assign and map as nothing), full mech sustain, NES ceil, Duranium, non-fodder
  termination. Bombardment and Space Cannon Defence are hooked-only opener phases with
  `GROUND_ALL` assignment; SCD hits sustain per the LRR (the bot has no SCD auto-assign at
  all).
- **Ground riders**: X-89 ΩΩ = `HitMultiplier(2, rounds|bombardment)` post-multiply (the bot's
  `totalHits *= 2`, distribution-oracle-pinned); Harrow = recurring `END_OF_GROUND_ROUND`
  bombardment volley (printed rule — zero bot automation); Blitz = staged/declared synthetic
  BOMBARDMENT-6 shooters via `InvasionOptions` (stored value transient, toggle-only); Valkyrie
  = `HitReprisal(1)` AUTO; Sardakk mech = `SustainRetaliation(…, MECH, groundVolleys=true)` —
  bombardment/SCD sustains fire the bonus, mirroring the bot's shared assignment path; Magen Ω
  = `StartOfCombatHits(1, false, MAGEN_OMEGA)` AUTO (tech + own structure); Fire Team =
  `SelfReroll(1)` toggle + assumption; Ruthless = origin-labeled start-of-combat hit
  (exhaust-gated); Proxima Targeting VI / Maneuvering Jets = `VolleyHitCancel` toggles
  (printed-rule galvanized count for Proxima; the bot's attacker-count quirk documented).
- **Strips/bypasses**: Planetary Shield modeled from the printed rule (the bot enforces NO
  shield check — loud card divergence note), war-sun `disablesPlanetaryShield` + the L1Z1X
  commander (2RAM, public passive) + Disable as bypasses, Conventions-of-War cultural
  exclusion, L4 Disruptors SCD suppression, Mentak-mech ground sustain denial (Articles-gated),
  Netrunners-flagship EMP SCD block (bot-enforced, mirrored).
- **Surfaces**: three ground surfaces (planner invasion entries with chained space→landing
  campaign odds; live-state landing preview; per-planet ground-combat-start button), full
  what-if + assumption parity via `CombatScope`.
- **Still open after M8**: family 8 (mid-combat unit injection — Mentak hero class, Naalu/Nekro
  flagship pull-ins beyond live-board reads), family 10 (low-priority TE one-offs), and the
  disclaimed set: X-89 base/Ω infantry wipes, Stealth Corps, Yin Indoctrination, Kalora
  flagship full-pool reroll, defender-side Harrow, Conventions-abandoned ×3 / Raze ×2
  auto-emission (display-name decision pending), Meteor Slings, post-total additives.
