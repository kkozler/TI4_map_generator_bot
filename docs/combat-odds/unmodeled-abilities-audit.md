# Combat Odds Simulator — Unmodeled Abilities Audit

Audit date: 2026-07-23. Scope: content coverage of `src/main/resources/data/combat_modifiers/*.json`
(applied via `ti4.helpers.CombatModHelper`) against combat-relevant game content in
`action_cards/`, `technologies/`, `abilities/`, `relics/`, `agendas/`, `leaders/`,
`promissory_notes/`, `breakthroughs/`.

## Method

1. **Modeled set** = every `related` entry (type + alias) in the four combat-modifier files
   (`combat_modifiers.json`, `theodisi.json`, `thundersedge.json`, `twilight_kart.json`): 154 related
   entries across 123 modifier definitions. Entries of type `custom` are matched in code by
   `CombatModHelper.checkModPassesCondition`; the content items they implement (Letnev/Sol agents,
   DS Nivyn/Li-Zho/Toldar commanders, Vaylerian hero, Crown of Thalnos relic, Tekklar owner penalty,
   Naaz-Rokha flagship+mech, nebula defense, Galvanized, etc.) are counted as modeled.
2. **Sweep**: all items in the eight content directories were text-searched for combat signals
   (combat roll / reroll / +N / -N / hit / SUSTAIN DAMAGE / destroy / before-during combat /
   BOMBARDMENT / SPACE CANNON / ANTI-FIGHTER BARRAGE / assign / cancel / die / dice), then each
   match was read and judged.
3. **Classification** of unmodeled combat-relevant items:
   - **MODIFIER-EXPRESSIBLE (ME)** — expressible as combat_modifiers data (die mod / extra rolls).
   - **NEEDS-SIM-LOGIC (NSL)** — requires simulator flow logic (direct hit production, hit
     cancellation/assignment rules, unit add/remove/repair mid-combat, round-structure changes).
   - **DECISION-DEPENDENT (DD)** — hinges on a player choice or hidden information at a timing window.
   - **NEGLIGIBLE (NEG)** — combat-adjacent but not worth modeling (reason given).
4. **Exclusions** (judged not combat-relevant for an odds simulator; not listed item-by-item):
   - Pure out-of-combat effects: movement/move-value boosts, production/cost effects, out-of-combat
     unit destruction actions (e.g. Lucky Shot, Reactor Meltdown, Plague, Stellar Converter,
     Muaat/Nekro/Saar hero purges), agenda-resolution unit destruction, and pre-activation board-state
     changes — the simulator takes board state as input.
   - Unit upgrade technologies whose combat content is only stats (Combat value, AFB/BOMBARDMENT/
     SPACE CANNON values, SUSTAIN DAMAGE): these live in `units/*.json`, which the simulator is
     assumed to consume directly. Only special rider text on unit upgrades is audited (e.g. Strike
     Wing Alpha II's 9/10 rider, Exotrireme II self-destruct, Direct Hit immunity, war sun
     PLANETARY SHIELD removal).
   - `source: deprecated` items.
5. Sources `base`, `pok`, `codex1`–`codex4` = "Official"; `ds` = Discordant Stars; everything else is
   reported in aggregate only.

Faction unit specials (flagships/mechs/unique units) are modeled through `related` entries of type
`unit` and are outside the eight audited directories. For reference, the modeled unit set includes
base/PoK units jolnar/sardakk/winnu/mahact flagships and jolnar/naalu/nekro mechs (plus the
Naaz-Rokha flagship-mech custom), and DS units bentor/cheiran/edyn/gledge/nokar/veldyr/zealots/zelian
flagships and mirveda/zealots mechs. Unmodeled flagship/mech abilities were not audited here.

## Summary

### Coverage counts (combat-relevant items only)

| Source group | Combat-relevant | Modeled | Unmodeled | ME | NSL | DD | NEG |
|---|---|---|---|---|---|---|---|
| Official (base+PoK+Codex) | 124 | 18 | 106 | 1 | 58 | 23 | 24 |
| Discordant Stars (ds) | 128 | 9 | 119 | 3 | 63 | 10 | 43 |

### Official, per content type

| Type | Combat-relevant | Modeled | ME | NSL | DD | NEG |
|---|---|---|---|---|---|---|
| action_cards | 42 | 6 | 0 | 22 | 13 | 1 |
| technologies | 32 | 3 | 0 | 18 | 2 | 9 |
| abilities | 13 | 2 | 0 | 4 | 3 | 4 |
| relics | 2 | 1 | 0 | 0 | 0 | 1 |
| agendas | 6 | 1 | 0 | 4 | 0 | 1 |
| leaders | 22 | 4 | 0 | 8 | 3 | 7 |
| promissory_notes | 7 | 1 | 1 | 2 | 2 | 1 |

Modeled official items (18): Bunker, Fighter Prototype, Morale Boost x4 (ACs); Antimass Deflectors,
Plasma Scoring, Supercharge (techs); Fragile, Unrelenting (abilities); The Crown of Thalnos relic
(custom `thalnosPlusOne`); Prophecy of Ixth (agenda); Viscount Unlenn, Evelyn DeLouis,
Trrakan Aun Zulok, Rickar Rickani (leaders); Tekklar Legion (PN, incl. owner-penalty custom).

### DS, per content type

| Type | Combat-relevant | Modeled | ME | NSL | DD | NEG |
|---|---|---|---|---|---|---|
| action_cards | 18 | 1 | 1 | 11 | 3 | 2 |
| technologies | 28 | 0 | 1 | 19 | 0 | 8 |
| abilities | 25 | 1 | 0 | 8 | 2 | 14 |
| relics | 1 | 1 | 0 | 0 | 0 | 0 |
| leaders | 28 | 5 | 0 | 10 | 1 | 12 |
| promissory_notes | 14 | 1 | 1 | 8 | 2 | 2 |
| breakthroughs | 14 | 0 | 0 | 7 | 2 | 5 |

Modeled DS items (9): Morale Boost (ds copy); Vassalage (PN, +1 fighters part only — the
fighter-capture rider is not modeled); Starfall Array (relic); Rule of Two (ability); Issac of Sinci,
Assault Machina, Dhume Tathu, Thussad Krath (commanders, last two via custom), Dyln Harthuul (hero,
via custom).

## Official (base + PoK + Codex) — unmodeled items

### Action cards

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| courageous | Courageous to the End | On your ship's death, roll 2 dice; hits force opponent ship kills | NSL |
| dh1–dh4 | Direct Hit (x4) | Destroy a ship that just used SUSTAIN DAMAGE | NSL |
| disable | Disable | Opponent PDS lose PLANETARY SHIELD and SPACE CANNON for the invasion | NSL |
| emergency | Emergency Repairs | Repair all your SUSTAIN units at start/end of a combat round | NSL |
| experimental | Experimental Battlestation | A space dock fires SPACE CANNON 5(x3) at active player's ships | NSL |
| fire_team | Fire Team | Reroll any of your ground-combat dice | NSL |
| mjets1–mjets4 | Maneuvering Jets (x4) | Cancel 1 SPACE CANNON hit | NSL |
| sh1–sh4 | Shields Holding (x4) | Cancel up to 2 hits in space combat | NSL |
| blitz | Blitz | Non-fighter ships without BOMBARDMENT gain BOMBARDMENT 6 for the invasion | NSL |
| reflective | Reflective Shielding | When your ship sustains, produce 2 hits against opponent ships | NSL |
| scramble | Scramble Frequency | Force full reroll of an opponent BOMBARDMENT/SPACE CANNON/AFB roll | NSL |
| solar_flare | Solar Flare | No SPACE CANNON against your ships during movement | NSL |
| waylay | Waylay | AFB hits apply to all ships, not just fighters | NSL |
| intercept | Intercept | Opponent cannot retreat this round after declaring | DD |
| sabo1–sabo4 | Sabotage (x4) | Cancel an action card (meta-counter to combat ACs) | DD |
| s_retreat1–4 | Skilled Retreat (x4) | Move your ships out; combat ends in a draw | DD |
| reveal_prototype | Reveal Prototype | Spend 4r at combat start to research a matching unit upgrade | DD |
| rout | Rout | Defender forces opponent to announce a retreat | DD |
| parley | Parley | Return committed ground forces to space; ground combat averted | DD |
| ghost_squad | Ghost Squad | Move your ground forces between planets in the active system on commit | DD |
| decoy | Decoy Operation | Pull up to 2 of your ground forces off the board pre-invasion (board-state input) | NEG |

### Technologies

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| x89 | X-89 Bacterial Weapon Ω | Bombardment infantry kill escalates to all infantry on planet | NSL |
| x89c4 | X-89 Bacterial Weapon ΩΩ | Doubles hits from BOMBARDMENT and ground-combat rolls | NSL |
| md_base | Magen Defense Grid (base) | Opponent skips combat rolls for one ground-combat round | NSL |
| md_c1 | Magen Defense Grid Ω | Produce 1 hit at start of ground combat near your structures | NSL |
| md | Magen Defense Grid ΩΩ | Free infantry on activation + 1 auto-hit at ground-combat start | NSL |
| da | Duranium Armor | Repair 1 damaged unit each combat round | NSL |
| asc | Assault Cannon | Opponent destroys 1 non-fighter ship at space-combat start (3+ ships) | NSL |
| gls | Graviton Laser System | SPACE CANNON hits must be assigned to non-fighters | NSL |
| l4 | L4 Disruptors | No SPACE CANNON against your units during invasion | NSL |
| nes | Non-Euclidean Shielding | SUSTAIN DAMAGE cancels 2 hits instead of 1 | NSL |
| ds | Dimensional Splicer | 1 auto-hit at space-combat start in wormhole systems | NSL |
| vpw | Valkyrie Particle Weave | Extra ground-combat hit whenever opponent hits you | NSL |
| ic | Impulse Core | Sacrifice cruiser/destroyer at combat start for 1 non-fighter hit | NSL |
| swa2 | Strike Wing Alpha II | AFB results of 9/10 also kill infantry in the space area | NSL |
| dn2, sdn2 | Dreadnought II / Super-Dreadnought II | Immune to Direct Hit (interacts with DH modeling) | NSL |
| ws, pws2 | War Sun / Prototype War Sun II | Removes opponents' PLANETARY SHIELD (bombardment flow) | NSL |
| exo2 | Exotrireme II | Self-destruct after a round to destroy up to 2 ships | DD |
| it | Instinct Training | Cancel an action card (meta-counter) | DD |
| x89_base | X-89 Bacterial Weapon (base) | Out-of-combat action: destroy all infantry on a planet | NEG (out-of-combat action) |
| dxa | Dacxive Animators | Post-win infantry placement; no odds impact | NEG |
| so | Salvage Operations | Post-combat trade good / production | NEG |
| sar | Self-Assembly Routines | Trade good on mech death; production rider | NEG |
| inf2, lw2, so2, cl2 | Infantry II-class revival units | Post-death revival roll; does not change combat odds | NEG |
| nekroc4y | Valefar Assimilator-Y (NULL REFERENCE) | Rebuild destroyed ship post-combat | NEG |

### Abilities (faction)

| Alias | Faction/Name | Effect (one line) | Class |
|---|---|---|---|
| harrow | L1Z1X — Harrow | Bombard after each ground-combat round | NSL |
| ambush | Mentak — Ambush | Pre-combat rolls for 2 cruisers/destroyers produce hits | NSL |
| devotion | Yin — Devotion | Sacrifice ship after each round for 1 auto-hit | NSL |
| raid_formation | Argent — Raid Formation | Excess AFB hits damage opponent SUSTAIN ships | NSL |
| munitions | Letnev — Munitions Reserves | Pay 2 TG per round to reroll dice | DD |
| indoctrination | Yin — Indoctrination | Pay 2 influence to convert an opponent infantry | DD |
| foresight | Naalu — Foresight | Move fleet out before combat (combat avoidance) | DD |
| coalescence | Cabal — Coalescence | Forces combat participation; no odds change | NEG |
| devour | Cabal — Devour | Captures destroyed units; no odds change | NEG |
| edict | Mahact — Edict | Post-win command-token gain | NEG |
| technological_singularity | Nekro | Tech gain on first kill; no odds change | NEG |

### Relics

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| stellarconverter | Stellar Converter | Out-of-combat action: destroy all units on a planet | NEG (out-of-combat action) |

### Agendas

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| conventions | Conventions of War | Law: no BOMBARDMENT against cultural planets | NSL |
| schematics | Publicize Weapon Schematics | Law: all war suns lose SUSTAIN DAMAGE | NSL |
| crown_of_thalnos | The Crown of Thalnos (base agenda) | Reroll any dice; non-hitting rerollers die (relic version is modeled, agenda version is not) | NSL |
| articles_war | Articles of War | Law: mechs lose printed abilities (partially honored in code for some customs) | NSL |
| shard_of_the_throne | Shard of the Throne | VP transfer on combat win; no odds change | NEG |

### Leaders (PoK)

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| titansagent | Tellurian | Cancel 1 hit before assignment | NSL |
| yinagent | Brother Milor | Replace a destroyed unit with 2 fighters/infantry | NSL |
| jolnarcommander | Ta-Zern (data: Agnlan Oln) | Reroll unit-ability dice | NSL |
| l1z1xcommander | 2RAM | BOMBARDMENT ignores PLANETARY SHIELD | NSL |
| solcommander | Claire Gibson | Free infantry at ground-combat start on own planet | NSL |
| mentakhero | Ipswitch, Loose Cannon | Clone each opponent ship destroyed during the combat | NSL |
| yinhero | Dannel of the Tenth | Commit 3 infantry anywhere; immune to SPACE CANNON | NSL |
| titanshero | Ul the Progenitor | Elysium gains SPACE CANNON 5(x3) | NSL |
| nomadagentthundarian | The Thundarian | Void and re-run the Roll Dice step | DD |
| keleresherokuuasi | Kuuasi Aun Jalatai | Place flagship + 2 ships at combat start | DD |
| redcreusshero | "A Tall Stranger" | Dump stockpiled ships into combat at start | DD |
| mahacthero | Airo Shir Aur | Forces a space combat where neither side can retreat | NEG (out-of-combat trigger; no-retreat rider) |
| sardakkcommander | G'hom Sek'kus | Commit ground forces from adjacent systems (input-level) | NEG |
| sardakkhero | Sh'val, Harbinger | Skip to Commit Ground Forces, return ships (pre-combat flow) | NEG |
| orlandohero | F.S.S. Orlando | Ordinian-scenario catalyst roll | NEG (scenario-specific) |
| redcreusscommander | "Total Mystery" | Post-combat commodity | NEG |
| mentakcommander | S'ula Mentarion | Post-win PN steal | NEG |
| letnevcommander | Rear Admiral Farran | Trade good on SUSTAIN use | NEG |

### Promissory notes

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| ambuscade | Strike Wing Ambuscade | +1 die on a unit-ability roll (same pattern as modeled `argentcommander` mods) | ME |
| war_funding | War Funding | Reroll all opponent dice and any of yours | NSL |
| cavalry | The Cavalry | One ship borrows Nomad flagship combat/AFB/SUSTAIN stats | NSL |
| greyfire | Greyfire Mutagen | Convert 1 opponent infantry at ground-combat start | DD |
| ragh | Ragh's Call | Remove all Saar ground forces from the contested planet | DD |
| antivirus | Antivirus | Blocks Nekro tech steal; no odds change | NEG |

## Discordant Stars (ds) — unmodeled items

### Action cards

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| classified_weapons | Classified Weapons | +4 to unit-ability rolls, hits uncancelable (the `classified_weapons_mod` modifier exists but is wired only to the acd2 alias `classified_weapons1`; uncancelable rider needs logic) | ME |
| carapace_plating | Carapace Plating | Cancel up to 2 ground-combat hits | NSL |
| shields_holding_ds | Shields Holding | Cancel up to 2 space-combat hits | NSL |
| freedom_fighters_ds | Freedom Fighters | Add infantry equal to planet influence at ground-combat start | NSL |
| direct_hit_ds | Direct Hit | Destroy ship that used SUSTAIN DAMAGE | NSL |
| safety_overrides_ds | Safety Overrides | On your mech's death, opponent destroys 2 of their units | NSL |
| contagion | Contagion | After killing infantry, destroy half the rest on the planet | NSL |
| hostile_world_ds | Hostile World | Dice vs landing ground forces (hits on 6+) | NSL |
| illusory_duplication_ds | Illusory Duplication | Non-SUSTAIN ships gain SUSTAIN DAMAGE for a round | NSL |
| singularity_charge_ds | Singularity Charge | All participating units become damaged | NSL |
| echo_shielding | Echo Shielding | Your units gain PLANETARY SHIELD for the invasion | NSL |
| maneuvering_jets_ds | Maneuvering Jets | Cancel 1 SPACE CANNON hit | NSL |
| sabotage_ds | Sabotage | Cancel an action card | DD |
| confused_sage | Confused Sage | +3 or -3 to one die after it is rolled | DD |
| skilled_retreat_ds | Skilled Retreat | Leave combat; ends in a draw | DD |
| meditative_firing_cycles | Meditative Firing Cycles | Out-of-combat SPACE CANNON usage | NEG (out-of-combat rolls) |
| micrometeoroid_storm_ds | Micrometeoroid Storm | Out-of-combat action: dice vs fighters | NEG (out-of-combat) |

### Technologies

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| dskolur | Omniscience Field | +1 or -1 to all of one player's rolls for the tactical action | ME |
| dsceldsd | Trade Port II | AFB usable every round of space combat | NSL |
| dscheidn | Chitin Hulk II | On death, spawn a fighter or destroyer | NSL |
| dsdihmdn | Aegis II | Absorb another ship's destruction as damage | NSL |
| dsfreey | Covert Strike Teams | Pre-ground-combat rolls produce assignable hits | NSL |
| dsghemcv | Combat Transport II | Reroll 1 combat die per ground-combat round (small garrisons) | NSL |
| dskjalg | Zhrgar Stimulants | Let any player reroll any combat dice | NSL |
| dskollb | Shrouded Skirmishers | Pre-space-combat roll produces a hit for a newly arrived ship | NSL |
| dskortr | Deliverance Engine | 1 hit vs non-carrier after your non-fighter dies | NSL |
| dslaner | ATS Armaments | Spend stored tokens to reroll dice in combat | NSL |
| dsmirvr | Orbital Defense Grid | Grant PLANETARY SHIELD; destroy 1 landing unit | NSL |
| dsmykog | Psychoactive Armaments | Reroll opponent misses; their new hits hit themselves | NSL |
| dsnivyy | Voidwake Missiles | Damage own SUSTAIN unit to reroll its combat roll | NSL |
| dsnokadd | Sabre II | On death in combat, roll for 1 parting hit | NSL |
| dsrohdws | Terrafactory II | War-sun-style PLANETARY SHIELD removal | NSL |
| dstnely | Daedalon Flight System | Damage a mech post-round for 1 targeted ship hit | NSL |
| dsvadey | Krovoz Strike Teams | Destroy a sustaining unit; buy +1 hit for 1 TG | NSL |
| dsvaylcr | Raider II | Uncancelable, non-fighter-assigned hits when retreat impossible | NSL |
| dsveldr | Seidr Project | Free SPACE CANNON shot after each space-combat round | NSL |
| dszelir | Shard Volley | +1 hit whenever BOMBARDMENT produces a hit | NSL |
| dscymiinf, dszeliinf | Unholy Abomination II / Impactor II | Post-death revival roll; no in-combat odds change | NEG |
| dsmortr | Fractal Plating | Post-death placement in adjacent system | NEG |
| dsghemg | War Song Implants | Post-win planet ready | NEG |
| dsgledpds | Orion Platform II | Explore-on-hit rider | NEG |
| dskortg | Tempest Drive | Post-win token removal | NEG |
| dsvaylr | Scavenger Exos | Post-win AC draw | NEG |
| dsnivymf | Voidflare Warden II | Self-damage utility (Wound token); no roll effect | NEG |

### Abilities (faction)

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| projection_of_power | Projection of Power | Grant one ship AFB 6 near your space docks | NSL |
| mercenaries | Mercenaries | Move/add fighters into the combat at start | NSL |
| meteor_slings | Meteor Slings | Convert BOMBARDMENT hits into landed infantry | NSL |
| valor | Valor | Natural 10s produce an extra hit near Glory tokens | NSL |
| starfall_gunnery | Starfall Gunnery | Up to 3 non-fighters gain SPACE CANNON 8; limits defensive SC | NSL |
| ruthless | Ruthless | 1 auto-hit at ground-combat start on exhausted planets | NSL |
| facsimile | Facsimile | Copy an opponent ship into the combat (defender, pay influence) | NSL |
| collateralized_loans | Collateralized Loans | Replace an opponent's destroyed ship with your own copy | NSL |
| divination | Divination | Substitute a pre-rolled Omen die for any roll | DD |
| cargo_raiders | Cargo Raiders | Block retreat in round 1 unless opponent pays | DD |
| moult | Moult | Post-win discounted ship production | NEG |
| for_glory / glory | For Glory / Glory | Post-win Glory token / research economy | NEG |
| heroic_tales / heroism | Heroic Tales / Heroism | Capture own dead fighters/infantry; economy | NEG |
| plague_reservoir | Plague Reservoir | Forces a ground combat vs empty planet | NEG (combat trigger only) |
| subversive | Subversive | Draws count as wins; outcome labeling only | NEG |
| war_stories | War Stories | Post-win explore | NEG |
| necrophage | Necrophage | Post-round commodity | NEG |
| prescient_memories | Prescient Memories | Provides Omen dice (enabler for Divination) | NEG |
| hired_guns | Hired Guns | Lends ships to the active player pre-combat (participant change, input-level) | NEG |
| stealth_insertion | Stealth Insertion | Forces participation; no odds change | NEG |
| combat_drones | Combat Drones | Fighters become infantry at invasion (input-level swap) | NEG |
| raze | Raze | Commodity refresh on structure kill | NEG |

### Leaders

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| gheminaagent | Skarvald & Torvar | +1 hit when active player produces hits | NSL |
| tnelisagent | Davish S'Norri | One ship's AFB fires as BOMBARDMENT for the invasion | NSL |
| cheirancommander | Spc. Phquaiset | Pay 1 commodity/TG to cancel a ground-combat hit (defending) | NSL |
| dihmohncommander | Clona Bathru | 1 auto-hit at space-combat start with 3+ ship types | NSL |
| kortalicommander | Queen Lorena | Cancel 1 hit in the first combat round | NSL |
| mortheuscommander | Komat | Grant a defending ship SUSTAIN DAMAGE | NSL |
| mykomentoricommander | Amanita Muscaria | Pay 1 commodity/TG to cancel a space-combat hit | NSL |
| nokarcommander | Jack Hallard | Cancel 2 hits when retreating; retreat adjacency | NSL |
| zeliancommander | Zelian B | Dreadnoughts/war suns gain AFB 5 | NSL |
| dihmohnhero | Verrisus Ypru | All ships damaged; your ships undestroyable for the round | NSL |
| mykomentoriagent | Lactarius Indigo | Substitute an Omen die for any player's roll | DD |
| kjalengardagent | Merkismathr Asvand | Moves Glory token (enabler for Valor) at combat start | NEG |
| kortaliagent | Queen Lucreia | Post-win relic-fragment steal | NEG |
| kyroagent | Tox | Post-loss commodity/infantry refund | NEG |
| nokaragent | Sal Sparrow | Post-movement destroyer placement (input-level) | NEG |
| dihmohnagent | Jgin Faru | +1 infantry on commit (input-level) | NEG |
| zelianagent | Zelian A | Swap infantry for mech at invasion (input-level) | NEG |
| khraskcommander | Hkot Tokal | Free infantry in space area at invasion (input-level) | NEG |
| gheminacommander | Jarl Vel & Jarl Jotrun | Post-win trade good | NEG |
| kortalihero | Queen Nadalia | Post-win relic steal | NEG |
| kolumehero | Wonell the Silent | Out-of-combat SPACE CANNON after component actions | NEG (out-of-combat rolls) |
| mirvedahero | Wrath Machina | Out-of-combat PDS placement + SC/BOMBARDMENT strike | NEG (out-of-combat rolls) |
| nivynhero | Kwill Drakkon | Globally damages SUSTAIN units (pre-combat state, input-level) | NEG |

### Promissory notes

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| dspnblex | Shared Misery | -1 to opponent's ground-combat rolls (Tekklar-style die mod) | ME |
| dspnchei | Carcinisation | Spawn 2 fighters when your non-fighter dies | NSL |
| dspndihm | Combat Drills | Save one ship from destruction (once) | NSL |
| dspnghem | Raid Leaders | Grant a ship BOMBARDMENT 5(x2) for the action | NSL |
| dspnkhra | Stone Speakers | Convert BOMBARDMENT hits into placed infantry | NSL |
| dspnkolu | Combinatorial Bypass | Opponents lose SPACE CANNON and PLANETARY SHIELD for the invasion | NSL |
| dspnlizh | Trusted Counselor | Add 2 fighters at space-combat start | NSL |
| dspnmort | Secrets of the Weave | Copy an opponent ship into the combat (defender) | NSL |
| dspnzeli | Hyperkinetic Ordinance | +1 hit on a hitting BOMBARDMENT roll | NSL |
| dspnmyko | Gift of Insight | Reroll one die per turn | DD |
| dspnvayl | Clan's Favor | Forced draw-retreat at round start | DD |
| dspnlane | Spoils of War | Post-win explore | NEG |
| dspnnoka | Nokar Navigator | Retreat adjacency only | NEG |

### Breakthroughs

| Alias | Name | Effect (one line) | Class |
|---|---|---|---|
| cymiaebt | Cybernetic Armoring | Discard AC to cancel 2 ground hits or add infantry | NSL |
| gheminabt | Raiding Parties | Roll one unit's combat roll twice, keep either | NSL |
| gledgebt | Dhonraz Installations | Stations gain SPACE CANNON 5 | NSL |
| khraskbt | Mended Grove | Reroll BOMBARDMENT via coexistence | NSL |
| mykomentoribt | Dreamwalkers | Capture and revive infantry each ground-combat round (7+) | NSL |
| veldyrbt | Aurora Research Base | Combat/ability hits in nebulae uncancelable | NSL |
| zelianbt | Awakened Planetoids | Planets fight as units (combat value 10 - resource) | NSL |
| mortheusbt | Mirage Craft | Swap ships in/out at start and end of space combat | DD |
| tnelisbt | Hidden Hardpoints | Escape ground combat via coexistence | DD |
| dihmohnbt | Exodus Engineering | Post-kill frontier token / production | NEG |
| kjalengardbt | Bannerhalls | Glory-token economy on combat wins | NEG |
| kyrobt | Strain Dispersal | Post-win commodity per opponent tech | NEG |
| mirvedabt | Stabilization Arrays | PDS mobility/adjacency (input-level SC reach) | NEG |
| nokarbt | Mercenary Captains | Neutral ships; post-combat commodities | NEG |

## Other homebrew sources (aggregate only)

Counts are raw keyword-signal matches (unvetted; expect ~40-60% false positives based on the vetted
groups above). "Modeled" = items with a combat_modifiers `related` entry.

| Source | Items (8 dirs) | Signal matches | Modeled |
|---|---|---|---|
| black_spectrum | 254 | 86 | 0 |
| absol | 163 | 63 | 2 |
| twilights_fall | 166 | 59 | 3 |
| project_pi | 97 | 56 | 0 |
| blue_reverie | 147 | 54 | 1 |
| action_deck_2 | 140 | 49 | 2 |
| miltymod | 90 | 49 | 0 |
| endlesst | 121 | 40 | 0 |
| thunders_edge | 112 | 39 | 4 |
| theodisi | 142 | 38 | 1 |
| balacasi | 84 | 37 | 1 |
| beans | 74 | 36 | 0 |
| ignis_aurora | 131 | 32 | 2 |
| twilight_ds | 76 | 30 | 0 |
| gamma | 89 | 29 | 0 |
| voices_of_the_council | 85 | 17 | 0 |
| keleresplus | 69 | 16 | 0 |
| promises_promises | 40 | 16 | 1 |
| luminous | 32 | 13 | 0 |
| twilight_kart | 30 | 12 | 2 |
| byz_agendas | 29 | 12 | 0 |
| nomadfalcon | 41 | 10 | 0 |
| little_omega | 39 | 10 | 1 |
| sigma | 37 | 8 | 0 |
| other | 29 | 9 | 0 |
| asteroid | 38 | 7 | 0 |
| memephilosopher | 10 | 6 | 0 |
| pbd2000 | 38 | 4 | 0 |
| remaining 14 sources | 37 | 12 | 1 |

## Reverse gap: stale `related` entries

None. Every non-`custom` `related` entry in all four combat-modifier files (131 of the 154 total:
54 unit, 18 tech, 16 action_cards, 12 leader, 9 ability, 8 relic, 6 opponent_tech,
4 promissory_notes, 2 breakthrough, 2 agenda; the other 23 are `custom` code-condition entries)
resolves to an existing content item, including all `unit` aliases against `units/*.json`. One near-miss worth noting: the DS action card `classified_weapons`
is a functional twin of acd2's `classified_weapons1`, but only the latter is wired to
`classified_weapons_mod` — not stale, but an inconsistency.

## Implications for the disclaimer list

The combat_modifiers layer covers only flat die modifiers and extra dice; it models 18 of 124
combat-relevant official items and 9 of 128 combat-relevant DS items. A simulator built solely on it
must disclaim, at minimum, the NEEDS-SIM-LOGIC and DECISION-DEPENDENT items above (81 official,
73 DS by id count) — dominated by hit cancellation (Shields Holding, Maneuvering Jets, sustain
mechanics, Non-Euclidean Shielding), direct hit production (Assault Cannon, Dimensional Splicer,
Magen Ω, Ambush, Devotion), rerolls (Fire Team, War Funding, Jol-Nar commander, Crown of Thalnos
agenda), assignment rules (Graviton Laser System, Waylay), mid-combat unit changes (Yin agent,
Mentak hero, DS reinforcement effects), and round-structure/retreat effects (Skilled Retreat, Rout,
Intercept, Thundarian). NEGLIGIBLE items can be omitted from the disclaimer without materially
misleading users; the ME items (Strike Wing Ambuscade, Shared Misery, Omniscience Field, DS
Classified Weapons) could instead be removed from the disclaimer cheaply by adding combat_modifiers
entries.
