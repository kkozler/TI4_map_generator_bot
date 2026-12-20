# Combat odds: leader coverage

Which official faction leaders can change a space combat, a ground combat or the steps before
them (space cannon offense and defense, anti-fighter barrage, bombardment, invasion), and how the
odds engine (`ti4.service.combat.sim` with `ti4.service.combat.odds.whatif`) handles each one.
ti4calc (ti4battle.com, `core/factions/*.ts`) is the comparison point.

Scope: leaders whose `source` is `base`, `pok`, `codex1`–`codex4` or `thunders_edge` in
`src/main/resources/data/leaders/` (`pok.json`, `te_leaders.json`). Twilight's Fall has its own
short section. Homebrew and other non-official sources are excluded: `ds`, `keleresplus`,
`theodisi`, `beans`, `goose`, `gamma`, `endlesst`, `blue_reverie`, `black_spectrum`, `wftv`,
`voices_of_the_council`, `pbd2000`, `nomadfalcon`, `luminous`, `ignis_aurora`, `project_pi`,
`bigcityleif`, `memephilosopher`, `twilight_ds`, `tk_nova_cup`, `frmisc`, `franken`, `admins`,
`other` (Arachian, Zooid) and `fow`.

## Legend

Bot engine status:

- `auto`: the engine applies it when the leader state on the board allows. CombatModHelper reads
  leader modifiers only for unlocked, unexhausted leaders (`CombatModHelper.java:281-300`).
- `switch`: offered as a what-if switch. Switches come from `data/sim_effects` entries; leader
  switches live in `data/sim_effects/leaders.json`.
- `data-unreachable`: a modifier or code exists, but nothing in the odds path can satisfy its
  condition.
- `none`: not modelled.

Fit:

- `data`: a combat modifier entry or a toggle over one does it.
- `state`: set state on the scenario copy so the real code applies it.
- `bespoke`: needs a new `SimEffect` or simulator hook.
- `out of scope`: decision-heavy, outside the combat, or something the scenario's unit inputs
  already express.

Switch availability follows `SwitchSource.catalog`: an agent is offered to either side when any
seated player has it; other leaders only to their own faction. Commander switches ("what if it were
unlocked") appear only while the commander is locked and only where its effect can apply, and share
the token `e.commander`; hero switches share `e.hero`. A switch that changes the board (unlocking a
leader, attaching a card) runs on a second copy of the scenario that only the what-if run sees; a
switch that places units changes that side's unit inputs.

## Agents

| Leader | Combat effect | ti4calc | Bot engine | Fit |
| --- | --- | --- | --- | --- |
| Viscount Unlenn (Letnev, `letnevagent`) | At the start of a space combat round, 1 ship rolls 1 extra die that round | Modelled, "Barony Agent" (round 1, highest-hit ship) | `data-unreachable`: `letnev_agent` extrarolls `_best_` (`combat_modifiers.json:484`) is CONDITIONAL on stored value `letnevagent` (`CombatModHelper.java:671-675`), set only by the agent button flow (`NextRollAgent.java:17`) | `bespoke` (small): the sim has no first-round-only extra die (`SimUnitGroup` carries one `extraDice` for every round), so setting the stored value (`state`) would grant the die every round |
| Evelyn DeLouis (Sol, `solagent`) | At the start of a ground combat round, 1 ground force rolls 1 extra die that round | Modelled, "Sol agent" (round 1, first ground force found) | `data-unreachable`: `sol_agent` extrarolls `_best_` (`combat_modifiers.json:516`) is CONDITIONAL on stored value `solagent` (`CombatModHelper.java:658-662`), set only by the button flow | `bespoke` (small): same first-round extra die as the Letnev agent; one change covers both |
| Tellurian (Titans, `titansagent`) | Cancel 1 hit before it is assigned | Modelled, "Titans agent" (`soakHits`, any step) | `switch` `e.ta`, `HIT_CANCEL` 1 (`data/sim_effects` entry `titans_agent`), space and ground; spent only on combat-round hits (`CombatSimulator.java:1336`) | Extend `HitCancel` to opener volleys (`bespoke`, small) |
| Brother Milor Ω (Yin, `yinagent`) | When a unit dies in combat, its owner places 2 fighters (ship) or 2 infantry (ground force); combat goes on | Modelled, "Yin agent" (first own death, once) | `none` | `bespoke`: on-death unit injection, shared with the Mentak hero |
| The Thundarian (Nomad, `nomadagentthundarian`) | After the Roll Dice step, void the hits and roll that round again for both sides | Not modelled | `none` | `bespoke`: one-time round reroll with a "rolled below expectation" trigger, like War Funding |
| Dame Briar (Last Bastion, `bastionagent`) | When a unit dies, galvanize another of that player's units in the system | Modelled, "Last Bastion agent" (highest-worth unit) | `none` | `bespoke`: on-death galvanize; galvanized units must gain their extra die mid-combat |
| Vos Hollow (Obsidian, `obsidianagent`) | When a player's ship dies in combat, that player's opponent destroys 1 of their ships of the same type | Modelled, "Obsidian Agent", but triggered by an enemy ship's death (see disagreements) | `none`; the bot's module only posts a reminder (`ObsidianAgent.java`) | `bespoke`: on-death forced destroy, once |
| Myru Vos (Firmament, `firmamentagent`) | SPACE CANNON cannot be used against the moved ships | Modelled, "Firmament Agent" (strips enemy space cannon) | `none` | `bespoke` (small): drop the opponent's space cannon offense volley, as the Disable flag does for the invasion |
| I48S (L1Z1X, `l1z1xagent`) | After a system is activated, 1 infantry there becomes a mech | Not modelled | `switch` `e.l1agent` for the attacker in a ground combat: 1 infantry becomes 1 mech when the side has both an infantry and room for a mech (`l1z1x_agent`) | Done |
| Emissary Taivra (Creuss, `ghostagent`) | The active system becomes adjacent to every wormhole system, so PDS there can fire space cannon offense | Not modelled | `none` | `out of scope`: an adjacency override for the PDS collection; adjacent PDS come from the board |
| Ssruu (Yssaril, `yssarilagent`) | Has the text of every other seated player's agent | Not modelled | `none`; the catalogue already offers other seated players' agents, but not a second copy | `out of scope`: a second use of the copied agent |

## Commanders

| Leader | Combat effect | ti4calc | Bot engine | Fit |
| --- | --- | --- | --- | --- |
| Trrakan Aun Zulok (Argent, `argentcommander`) | 1 unit rolls 1 extra die on each unit-ability roll (space cannon, AFB, bombardment) | Modelled, "Argent Flight Commander" | `auto` when unlocked: four ALWAYS extrarolls `_best_` mods (`combat_modifiers.json:548, 702, 720, 738`) | Done: switch `e.commander` while locked (`argent_commander_unlocked`) |
| Agnlan Oln / Ta Zern (Jol-Nar, `jolnarcommander`) | Reroll any unit-ability dice (not combat rolls) | Modelled, "Jol-Nar commander" (reroll on space cannon, AFB, bombardment) | `auto` when unlocked: volley misses reroll (`data/sim_effects` entry `reroll_volley_misses`) | Done: switch `e.commander` while locked (`jolnar_commander_unlocked`) |
| 2RAM (L1Z1X, `l1z1xcommander`) | PLANETARY SHIELD does not stop your BOMBARDMENT | Modelled, "L1z1x commander" | `auto` when unlocked (`SimInvasionSelectionHelper.java:46`) | Done: switch `e.commander` while locked (`l1z1x_commander_unlocked`) |
| Rickar Rickani (Winnu, `winnucommander`) | +2 to combat rolls in Mecatol Rex, the home system and legendary-planet systems | Modelled, "Winnu commander" (unconditional once ticked) | `auto` when unlocked and the system qualifies: `plus_2_mr_legendary_home_conditional` (`combat_modifiers.json:1298`) | Done: switch `e.commander` while locked (`winnu_commander_unlocked`) |
| Aroz Hollow (Obsidian, `obsidiancommander`) | +1 to combat rolls in The Fracture | Modelled, "Obsidian Commander" (unconditional once ticked) | `auto` when unlocked and in The Fracture: `plus1_fracture_all` (`combat_modifiers.json:949`) | Done: switch `e.commander` while locked (`obsidian_commander_unlocked`) |
| Claire Gibson (Sol, `solcommander`) | At the start of a ground combat on a planet you control, place 1 infantry there | Not modelled | `auto` when unlocked: +1 infantry for Sol on a planet it controls (`sol_commander_infantry`); switch `e.commander` while locked (`sol_commander_unlocked`) | Done |
| G'hom Sek'kus (Sardakk, `sardakkcommander`) | Commit 1 ground force from each planet in the active and adjacent systems | Not modelled | `none` | `out of scope`: the committed units are a unit input |
| Sai Seravus (Creuss, `ghostcommander`) | After moving through wormholes, place 1 fighter per capacity ship | Not modelled | `none` | `out of scope`: the fighters are a unit input |
| Dirzuga Rophal (Arborec, `arboreccommander`) | When another player activates a system with your PRODUCTION units, produce 1 unit there before combat | Not modelled | `none` | `out of scope`: the produced unit is a unit input |
| Watchful Ojz (Ral Nel, `ralnelcommander`) | On retreat, 2 ships leave at once | Not modelled | `none` | `out of scope`: the sim does not model retreat |

## Heroes

| Leader | Combat effect | ti4calc | Bot engine | Fit |
| --- | --- | --- | --- | --- |
| Ul the Progenitor (Titans, `titanshero`) | Elysium gains SPACE CANNON 5 (x3) | Modelled, "Titans hero" | `auto` once played: the `titanshero` attachment on Elysium becomes a planet space cannon shooter (`CombatRollService.java:3660-3670`); switch `e.hero` before it is played attaches it on the what-if copy (`titans_hero_played`) | Done |
| Ipswitch, Loose Cannon (Mentak, `mentakhero`) | For each enemy ship destroyed this combat, place 1 ship of that type | Modelled, "Mentak hero" | `none`: a start-of-combat button (`StartCombatService.java:1931`) | `bespoke`: on-death unit injection, shared with the Yin agent |
| Kuuasi Aun Jalatai (Keleres, `keleresherokuuasi`) | At the start of a space combat round in a system with your planet, place your flagship and up to 2 cruisers/destroyers | Not modelled | `switch` `e.hero` in a system with a Keleres planet: adds the flagship and 2 cruisers to the side (`kuuasi_hero`). The added ships also face space cannon and AFB, which the hero's round timing avoids | Exact timing is `bespoke` |
| "A Tall Stranger" (Crimson, Codex, `redcreusshero`) | At the start of a space combat, place all ships stored on this card | Not modelled | `switch` `e.hero`: adds the player's own ships in the nombox to the side (`crimson_hero`, as `OtherHeroButtonHandler.java:190` places them) | Done |
| Homesick Phantom (Crimson, TE, `crimsonhero`) | Same as "A Tall Stranger" | Not modelled | `switch` `e.hero` (same entry) | Done |
| Lyra Keen (Last Bastion, `bastionhero`) | When your galvanized unit dies, roll 1 die per enemy unit in the system; destroy each one rolled at or above its combat value | Modelled, "Last Bastion hero" | `none`: a button (`StartCombatService.java:3054`) | `bespoke`: on-death volley |
| Sh'val, Harbinger (Sardakk, `sardakkhero`) | Skip to Commit Ground Forces (no space combat or bombardment), then return the ships | Not modelled | `none` | `out of scope`: a ground-only scenario with no bombardment expresses it |
| Dannel of the Tenth (Yin, `yinhero`) | Commit 3 infantry to any non-home planets; no SPACE CANNON against them | Not modelled | `none` | `out of scope`: a ground scenario of 3 infantry with no space cannon defense |
| Airo Shir Aur (Mahact, `mahacthero`) | Forces a space combat in which neither side can retreat | Not modelled | `none` | `out of scope`: the sim never retreats |
| F.S.S. Orlando (`orlandohero`) | When your unit in the Ordinian system dies, roll against each other unit there | Not modelled | `none` (button, `StartCombatService.java:3107`) | `out of scope`: one scenario system |

## Twilight's Fall

`twilights_fall` is an official source; its genome agents and heroes are drafted components, not
faction leaders. Only one bears on combat. The Twilight's Fall texts of the PoK leaders
(`tfAbilityText`) are not covered here.

| Leader | Combat effect | ti4calc | Bot engine | Fit |
| --- | --- | --- | --- | --- |
| Valiant Genome (`valiantagent`) | When a unit dies in combat, roll 1 die; at or above its combat value, the opponent destroys 1 unit | Not modelled | `none`: a button (`StartCombatService.java:2326`) | `bespoke`: on-death roll, like the Bastion hero |

## Summary

Official leaders with combat bearing: 31 (11 agents, 10 commanders, 10 heroes), plus the Valiant
Genome.

| Status | Count | Leaders |
| --- | --- | --- |
| `auto`, with a switch before it applies | 7 | Argent, Jol-Nar, L1Z1X, Winnu, Obsidian and Sol commanders; Titans hero |
| `switch` | 5 | Titans agent, L1Z1X agent, Keleres hero Kuuasi, both Crimson heroes |
| `data-unreachable` | 2 | Letnev agent, Sol agent |
| `none` | 17 | the rest (the Valiant Genome is `none` too, counted apart) |

ti4calc models 15 of the 31: 7 agents, 5 commanders, 3 heroes. Eight of those are `none` or
`data-unreachable` in the bot: the Letnev, Sol, Yin, Bastion, Obsidian and Firmament agents, and
the Mentak and Bastion heroes. The bot also models five that ti4calc does not: the Sol commander,
the L1Z1X agent, the Keleres hero Kuuasi and both Crimson heroes.

### Highest-value gaps

Ranked by faction play rate, size of the swing and cost of the fit. Every `state` fit is done.

1. **Sol agent** (`bespoke`, small): a first-round-only extra die. The modifier exists. Ground
   combats are small, so one die moves the odds a lot.
2. **Letnev agent** (`bespoke`, small): the same change as the Sol agent. A seated Letnev offers it
   to both sides.
3. **Mentak hero** (`bespoke`): on-death ship cloning. The largest single swing in the list.
4. **Yin agent** (`bespoke`): on-death 2 fighters or 2 infantry, using the same injection hook as
   the Mentak hero.
5. **Titans agent against openers** (`bespoke`, small): let `HitCancel` absorb space cannon, AFB
   and bombardment hits.
6. **Firmament agent** (`bespoke`, small): drop the opponent's space cannon offense.
7. **The Thundarian** (`bespoke`): one round rerolled when it went badly, in the style of War
   Funding.
8. **Keleres hero round timing** (`bespoke`): the added ships skip space cannon and AFB.
9. **Obsidian agent** (`bespoke`): on-death forced destroy.
10. **Bastion agent and hero** (`bespoke`): on-death galvanize and on-death volley.

### Disagreements between the bot's combat code and ti4calc

- **Titans agent scope**: the bot spends `HitCancel` only on combat-round hits
  (`CombatSimulator.java:1336`, called from the round loop at `:348`). ti4calc soaks the first hit
  from any step, including space cannon, AFB and bombardment (`battle.ts:442`). The card cancels
  any hit before it is assigned.
- **Letnev and Sol agent duration**: in play, the bot clears the stored value after one roll
  (`CombatMessageHelper.java:428-433`). If the sim reached the CONDITIONAL modifiers, it would add
  the die on every simulated round. ti4calc applies it for one round only. Targeting differs too:
  the bot uses the `_best_` unit, ti4calc's Letnev agent takes the highest-hit ship, and its Sol
  agent takes the first ground force found.
- **Obsidian agent trigger**: the bot's text says that when a player's ship dies, that player's
  opponent destroys a ship of the same type, so Obsidian answers its own losses. ti4calc fires when
  an enemy ship dies and makes that same enemy lose a second ship of that type.
- **Planet space cannon participation**: the live bot decides who may fire space cannon offense
  with `ButtonHelper.getPlayersWithPds2Cover`, which counts units with SPACE CANNON and Custodia
  Vigilia but not other planets with their own cannon, such as Elysium with the Titans hero
  attached. The odds engine adds any player who controls a planet in the system with a space
  cannon (`SimOpenerSelectionHelper.spaceCannonOffenceParticipants`), so it fires where the
  rules say it does.
- **Winnu and Obsidian commander gating**: ti4calc applies +2 or +1 whenever the box is ticked. The
  bot checks the system (Mecatol Rex, home or legendary; The Fracture). The rules agree; only the
  gating differs.

## No combat bearing

Arborec agent, Argent agent, Cabal agent, Empyrean agent, Hacan agent, Jol-Nar agent, Keleres
agent, Mahact agent, Mentak agent, Muaat agent, Naalu agent (PoK and TE), Naaz agent, Nekro
agent, Artuno, Field Marshal Mercer, T'ro, Saar agent, Winnu agent, Xxcha agent, "Who Knows?",
Ahk Ravin, Doctor Carrina, Kan Kip Rel; Cabal, Empyrean, Hacan, Keleres, Letnev (Farran), Mahact,
Mentak (S'ula Mentarion), Muaat, Naalu, Naaz, Nekro, Nomad, Saar, Titans, Xxcha, Yin and Yssaril
commanders, "Total Mystery", Ahk Siever, Nip and Tuck, Aello, Captain Aroz; Arborec, Argent,
Cabal, Creuss, Empyrean, Hacan, Jol-Nar, Odlynn Myrr, Harka Leeds, L1Z1X, Letnev, Muaat, Naalu,
Naaz, Nekro, Nomad, Saar, Sol, Winnu, Xxcha (PoK and TE) and Yssaril heroes, Ta Zern, Director
Nel, Sharsiss, Sharsiss Hollow; the other Twilight's Fall genomes and heroes. The Cabal, Muaat,
Nekro and Saar heroes destroy or capture units outside any combat, so they replace a battle
rather than change its odds.
