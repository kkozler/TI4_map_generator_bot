package ti4.service.combat.sim;

import java.util.LinkedHashMap;
import java.util.Map;
import ti4.discord.interactions.buttons.handlers.faction.homebrew.theodisi.aeterna.AeternaBreakthroughHandler;
import ti4.discord.interactions.buttons.handlers.faction.homebrew.theodisi.xytheris.XytherisAbilityHandler;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.ButtonHelper;
import ti4.helpers.FoWHelper;
import ti4.model.Mapper;
import ti4.model.PlanetModel;
import ti4.model.UnitModel;
import ti4.service.combat.CombatRollType;
import ti4.service.unit.UnitModelValueInjectionService;

/**
 * Shooter discovery and blocking predicates for the invasion opener phases (Bombardment, Space
 * Cannon Defence) — milestone 8 stage 5 of docs/combat-odds/DESIGN.md. Read-only mirror of the
 * real bot's invasion unit collection:
 *
 * <ul>
 *   <li>Bombardment: {@code CombatRollService.getUnitsInBombardment} (tile-wide scan of every
 *       unit holder for units with bombardment dice, the Xytheris hive-echo synthetic, the
 *       Kalora-commander adjacent-tile pull) plus the Articles-of-War L1Z1X-mech strip the roll
 *       path applies afterwards ({@code secondHalfOfCombatRoll}:330-339).
 *   <li>Space Cannon Defence: {@code CombatRollService.getUnitsInSpaceCannonDefence} (planet-only
 *       scan for units with Space Cannon dice, the synthetic planet cannon with the Custodia
 *       Vigilia IIHQ override, the Aeterna twilight defense cannon) plus the Articles-of-War
 *       Xxcha-mech strip ({@code secondHalfOfCombatRoll}:318-329). Unlike Space Cannon Offense
 *       there is no adjacency scan, no deep-space handling and no Entropic-Scar/smother gate —
 *       the real collector has none.
 * </ul>
 *
 * The real collectors are not safely callable from the sim: {@code getUnitsInSpaceCannonDefence}
 * mutates {@code Planet} Space Cannon stats for the Custodia Vigilia override, the Kalora
 * commander pull writes a re-entrancy guard stored value, and both send messages through
 * {@code checkBadUnits}. This class re-derives the same output read-only (the Custodia stats are
 * computed locally; the Kalora pull is one level deep by construction, which is exactly what the
 * real guard enforces; {@code checkBadUnits} is display-only diagnostics and is skipped).
 *
 * <p>Assignment-heuristic decision (the plan's standing doctrine): the bot auto-assigns
 * bombardment hits through {@code ButtonHelperModifyUnits.autoAssignGroundCombatHits} — full
 * ground sustain machinery — which the engine's {@link SimAssignmentPolicy#GROUND_ALL} mirrors.
 * Space Cannon Defence hits have <b>no</b> bot auto-assign path at all (no
 * {@code rollType == SpaceCannonDefence} assignment block exists in
 * {@code CombatRollService.secondHalfOfCombatRoll}; the mech sustain strip of
 * {@code getNumberOfSustainableUnits}:131-133 fires only on its {@code spacecannonoffence} flag,
 * whose sole caller is the Space-Cannon-<i>Offense</i>-against-ships assign at :582), so the sim
 * follows the printed rule: SUSTAIN DAMAGE — mech sustains included — works against Space Cannon
 * Defence hits, and they too assign under {@code GROUND_ALL}.
 *
 * <p>Known divergences from the real path (see also {@link CombatSimStateMapper}):
 *
 * <ul>
 *   <li>The bot only rolls the bombarders (and Plasma-Scoring-class extra dice) the player
 *       assigned to a planet in the bombardment-assignment UI; the sim assumes optimal assignment
 *       of every bombarder and every extra die to the simulated planet.
 *   <li>The Kalora flagship's "Razor's Edge" (an offered full-pool reroll of all bombardment dice
 *       per planet, {@code KaloraUnitHandler.flagshipBombardmentReroll}:25-50) is not modeled: it
 *       rerolls hits along with misses after seeing the result, which the volley
 *       {@code rerollMisses} vocabulary would materially overstate.
 *   <li>Post-total additive bombardment hits (Shard Volley {@code dszelir},
 *       {@code tf-shardsaturation}, the Xytheris commander,
 *       {@code CombatRollService}:1940-1952) and the Conventions-of-War-abandoned ×3 /
 *       Raze ×2 post-multipliers (:1929-1936; {@code RazeFaction} is set and cleared around the
 *       roll — {@code TkHelperActionCards}:542-552 — so it is never observable at map time) stay
 *       outside the volley spec, like their opener-phase family.
 *   <li>Board-reading sources (hive echo, the Kalora adjacent pull, the planet cannons) see the
 *       real board, so hypothetical fleets cannot trigger presence-dependent gates.
 *   <li>The shield bypass checks the attacker's units and leaders only: a third party's war sun
 *       coexisting in the tile also lowers the defender's shield by the printed rule but is not
 *       modeled.
 * </ul>
 */
final class SimInvasionSelectionHelper {

    private SimInvasionSelectionHelper() {}

    /**
     * Collects {@code player}'s bombardment shooters against a planet of {@code tile}, mirroring
     * {@code CombatRollService.getUnitsInBombardment} (:2383-2406): every tile holder's units
     * with {@code getBombardDieCount(player) > 0} (the L1Z1X mech bombards from its planet; the
     * Blitz/Tnelis-agent/pink-flagship stored-value branches ride the same accessor the real
     * collector calls), the hive-echo synthetic, and — for an unlocked Kalora commander — the
     * adjacent tiles' bombardment units one level deep (:2402-2404;
     * {@code KaloraLeaderHandler.addCommanderBombardmentUnits}:55-73, whose stored-value guard
     * enforces exactly this non-recursion). The Articles-of-War strip removes the L1Z1X mech
     * ({@code secondHalfOfCombatRoll}:330-339). All shooters are unbound: bombarding ships are
     * never ground-combat participants (the third-party Space Cannon precedent).
     *
     * <p>{@code blitzDeclared} additionally mirrors the declared-Blitz branch of
     * {@code UnitModel.getBombardDieCount/getBombardHitsOn} (:338-351, :365-378): each of the
     * player's non-fighter ships in the tile without printed bombardment gains 1 die hitting on
     * 6, as a read-only injected copy of the real unit model (so unit-scoped modifiers keep
     * applying). The {@code pinktf_flagship} is excluded — its id branch precedes the Blitz
     * branch in the real accessor. The real card's {@code BlitzFaction} stored value is set
     * immediately before the roll and removed immediately after
     * ({@code ButtonHelperActionCards.resolveBlitz}:1140-1153), so a declared Blitz is never
     * observable at map time and the option flag is the only trigger.
     */
    static SimOpenerSelectionHelper.ShooterCollection collectBombardmentShooters(
            Game game, Tile tile, Player player, boolean blitzDeclared) {
        Map<UnitModel, Integer> tileUnits = scanTileUnits(tile, player);

        Map<UnitModel, Integer> unbound = new LinkedHashMap<>();
        tileUnits.forEach((model, count) -> {
            if (model.getBombardDieCount(player) > 0) {
                unbound.merge(model, count, Integer::sum);
            }
        });
        XytherisAbilityHandler.getBestHiveEchoUnit(tile, player, CombatRollType.bombardment)
                .ifPresent(unit -> unbound.putIfAbsent(unit.getLeft(), 1));

        if (game.playerHasLeaderUnlockedOrAlliance(player, "kaloracommander")) {
            for (String adjacentPosition : FoWHelper.getAdjacentTiles(game, tile.getPosition(), player, false, false)) {
                Tile adjacentTile = game.getTileByPosition(adjacentPosition);
                if (adjacentTile == null) continue;
                Map<UnitModel, Integer> adjacentBombarders = new LinkedHashMap<>();
                scanTileUnits(adjacentTile, player).forEach((model, count) -> {
                    if (model.getBombardDieCount(player) > 0) {
                        adjacentBombarders.merge(model, count, Integer::sum);
                    }
                });
                XytherisAbilityHandler.getBestHiveEchoUnit(adjacentTile, player, CombatRollType.bombardment)
                        .ifPresent(unit -> adjacentBombarders.putIfAbsent(unit.getLeft(), 1));
                adjacentBombarders.forEach((model, count) -> unbound.merge(model, count, Integer::sum));
            }
        }

        if (blitzDeclared) {
            tileUnits.forEach((model, count) -> {
                boolean blitzEligible = model.getIsShip()
                        && !"fighter".equalsIgnoreCase(model.getBaseType())
                        && model.getBombardDieCount() == 0
                        && !"pinktf_flagship".equalsIgnoreCase(model.getId());
                if (blitzEligible) {
                    UnitModel blitzShip = UnitModelValueInjectionService.injectValues(
                            model,
                            UnitModelValueInjectionService.IntegerValueInjection.create()
                                    .bombardDieCount(1)
                                    .bombardHitsOn(6));
                    unbound.merge(blitzShip, count, Integer::sum);
                }
            });
        }

        if (ButtonHelper.isLawInPlay(game, "articles_war")) {
            unbound.keySet().removeIf(model -> "l1z1x_mech".equalsIgnoreCase(model.getAlias()));
        }
        return new SimOpenerSelectionHelper.ShooterCollection(Map.of(), unbound);
    }

    /**
     * The staged twin of {@link #collectBombardmentShooters} (milestone-8 decision 4: staged
     * bombard-capable ships bombard): collects bombardment shooters from a <b>staged</b>
     * space-attacker composition ({@link SimSideInput#staged()}) instead of the real board —
     * composition units with bombardment dice, plus the declared-Blitz synthetics over the
     * staged non-fighter bombard-less ships (same eligibility branch as the tile scan, including
     * the {@code pinktf_flagship} exclusion). All shooters unbound, like the tile scan's — in a
     * campaign they cross-bind to the space leg by unit id ({@code mapCampaign}), which matches
     * the staged groups naturally because they ARE the staged fleet.
     *
     * <p>Deliberately absent from the staged branch, because these read presence on the real
     * board that a staged fleet does not have: the Xytheris hive-echo synthetic and the
     * Kalora-commander adjacent-tile pull (both board-presence gates — a hypothetical fleet
     * cannot trigger them; the class-doc divergence note covers this), and the Articles-of-War
     * L1Z1X-mech strip (a staged composition is ships-only by {@link SimSideInput#hypothetical}'s
     * filter, so the mech can never appear in it).
     */
    static SimOpenerSelectionHelper.ShooterCollection collectStagedBombardmentShooters(
            SimSideInput spaceAttacker, boolean blitzDeclared) {
        Player player = spaceAttacker.player();
        Map<UnitModel, Integer> unbound = new LinkedHashMap<>();
        spaceAttacker.unitCounts().forEach((model, count) -> {
            if (model.getBombardDieCount(player) > 0) {
                unbound.merge(model, count, Integer::sum);
            }
        });
        if (blitzDeclared) {
            spaceAttacker.unitCounts().forEach((model, count) -> {
                boolean blitzEligible = model.getIsShip()
                        && !"fighter".equalsIgnoreCase(model.getBaseType())
                        && model.getBombardDieCount() == 0
                        && !"pinktf_flagship".equalsIgnoreCase(model.getId());
                if (blitzEligible) {
                    UnitModel blitzShip = UnitModelValueInjectionService.injectValues(
                            model,
                            UnitModelValueInjectionService.IntegerValueInjection.create()
                                    .bombardDieCount(1)
                                    .bombardHitsOn(6));
                    unbound.merge(blitzShip, count, Integer::sum);
                }
            });
        }
        return new SimOpenerSelectionHelper.ShooterCollection(Map.of(), unbound);
    }

    /**
     * Collects the defender's Space Cannon Defence shooters on {@code planet}, mirroring
     * {@code CombatRollService.getUnitsInSpaceCannonDefence} (:2408-2465): the planet's own units
     * with Space Cannon dice, the synthetic planet cannon when the defender's control token sits
     * on a planet with Space Cannon stats (with the Custodia Vigilia IIHQ override computed
     * locally — the real branch mutates the {@code Planet}, this never does; :2432-2450), and the
     * Aeterna twilight defense cannon (:2451-2456). The Articles-of-War strip removes the Xxcha
     * mech ({@code secondHalfOfCombatRoll}:318-329). Shooters whose model is part of the
     * defender's ground composition bind to it (the Xxcha mech, a Hel Titan — a shooter killed by
     * Bombardment rolls nothing); plain PDS and the synthetics fire unbound.
     *
     * <p>{@code disableDeclared} mirrors the <i>Disable</i> action card ("Your opponents' PDS
     * units lose PLANETARY SHIELD and SPACE CANNON during this invasion",
     * action_cards.json:203-210): planet-scan units of the pds base type are skipped. The
     * synthetic planet cannon and the Aeterna cannon are planet installations, not PDS units, and
     * keep firing; so does the Xxcha mech.
     */
    static SimOpenerSelectionHelper.ShooterCollection collectScdShooters(
            Game game, Planet planet, SimSideInput defender, boolean disableDeclared) {
        Player player = defender.player();
        boolean articlesWar = ButtonHelper.isLawInPlay(game, "articles_war");

        Map<UnitModel, Integer> shooters = new LinkedHashMap<>();
        scanPlanetUnits(planet, player).forEach((model, count) -> {
            if (model.getSpaceCannonDieCount(player) <= 0) return;
            if (articlesWar && "xxcha_mech".equalsIgnoreCase(model.getAlias())) return;
            if (disableDeclared && "pds".equalsIgnoreCase(model.getBaseType())) return;
            shooters.merge(model, count, Integer::sum);
        });

        int planetScDice = planet.getSpaceCannonDieCount();
        int planetScHitsOn = planet.getSpaceCannonHitsOn();
        if (player.controlsMecatol(true) && game.mecatols().contains(planet.getName()) && player.hasIIHQ()) {
            PlanetModel custodiaVigilia = Mapper.getPlanet("custodiavigilia");
            planetScDice = custodiaVigilia.getSpaceCannonDieCount();
            planetScHitsOn = custodiaVigilia.getSpaceCannonHitsOn();
        }
        String ccID = Mapper.getControlID(player.getColor());
        if (planet.getControlList().contains(ccID) && planetScDice > 0) {
            shooters.put(
                    SimOpenerSelectionHelper.syntheticPds(
                            player, planet.getName() + "pds", planetScDice, planetScHitsOn, false),
                    1);
        }
        if (player.hasUnlockedBreakthrough("aeternabt")) {
            UnitModel twilightCannon = AeternaBreakthroughHandler.getTwilightDefenseCannon(player, planet, true);
            if (twilightCannon != null) {
                shooters.put(twilightCannon, 1);
            }
        }

        Map<UnitModel, Integer> bound = new LinkedHashMap<>();
        Map<UnitModel, Integer> unbound = new LinkedHashMap<>();
        shooters.forEach((model, count) -> {
            int boundCount = Math.min(count, defender.unitCounts().getOrDefault(model, 0));
            if (boundCount > 0) {
                bound.put(model, boundCount);
            }
            if (count - boundCount > 0) {
                unbound.put(model, count - boundCount);
            }
        });
        return new SimOpenerSelectionHelper.ShooterCollection(bound, unbound);
    }

    /**
     * Whether no Space Cannon Defence volley may be mapped against {@code attacker}:
     *
     * <ul>
     *   <li>L4 Disruptors — "During an invasion, units cannot use SPACE CANNON against your
     *       units" (pok.json:477-488, alias {@code l4}); the bot leaves it to manual play (no
     *       automation exists), so the sim enforces the printed rule on the attacker's public
     *       tech holding.
     *   <li>the Netrunners flagship's E.M.P. — Space Cannon cannot be used against a player whose
     *       {@code netrunners_flagship} is in the tile, which the bot does enforce for this roll
     *       type ({@code NetrunnersUnitsHandler.empBlocksSpaceCannonAgainst}:116-120, blocking the
     *       roll at {@code CombatRollService}:398-401 and the offer at
     *       {@code StartCombatService}:2484-2488).
     * </ul>
     */
    static boolean isScdBlocked(Game game, Tile tile, Player attacker) {
        return attacker.hasTech("l4") || ButtonHelper.doesPlayerHaveFSHere("netrunners_flagship", attacker, tile);
    }

    /**
     * The invasion's bombardment block (plan decision 10) — the printed rules the live bot does
     * not enforce, computed read-only:
     *
     * <ul>
     *   <li><b>Planetary Shield</b>: up iff any defender unit on the planet — the real planet
     *       holder's defender-owned models unioned with the defender's sim composition, so
     *       hypothetical defenders gate on what the battle would contain — has
     *       {@code planetaryShield} (plain PDS carries it without being a combat participant),
     *       with no bypass. Bypasses: an attacker unit in the tile with
     *       {@code disablesPlanetaryShield} ("Other player's units in this system lose PLANETARY
     *       SHIELD", baseUnits.json:296-317 — one war sun lowers the whole shield, so every
     *       bombarder fires); the L1Z1X commander 2RAM ("Units that have PLANETARY SHIELD do not
     *       prevent you from using BOMBARDMENT", leaders/pok.json:607-623 — an "At any time"
     *       passive on public unlock state, so
     *       {@code playerHasLeaderUnlockedOrAlliance("l1z1xcommander")} auto-derives it); a
     *       declared <i>Disable</i> when every shield source is a PDS unit (Hel Titans are PDS
     *       units and lose theirs; an Xxcha mech keeps its Space Cannon but never had a shield —
     *       units/pok.json:1350-1368).
     *   <li><b>Conventions of War</b>: the law forbids bombarding cultural planets — mirroring
     *       {@code BombardmentService.getBombardablePlanets}'s law gate (:23-35), checked
     *       independently of the shield.
     * </ul>
     */
    static SimBombardmentBlock bombardmentBlock(
            Game game,
            Tile tile,
            Planet planet,
            SimSideInput attacker,
            SimSideInput defender,
            boolean disableDeclared) {
        return bombardmentBlock(game, tile, planet, attacker, defender, disableDeclared, null);
    }

    /**
     * The staged-campaign shape of {@link #bombardmentBlock(Game, Tile, Planet, SimSideInput,
     * SimSideInput, boolean)}: with a non-null <b>staged</b> {@code stagedAttackerShips} (the
     * campaign's staged space-attacker input), the war-sun shield bypass is checked against the
     * staged composition instead of the attacker's real in-tile units — a staged war sun lowers
     * the shield, and a real war sun the player did not stage does not (the staged fleet is the
     * battle's fiction, consistently with the staged bombardment shooters). The
     * L1Z1X-commander bypass is player state, not board presence, and applies either way.
     */
    static SimBombardmentBlock bombardmentBlock(
            Game game,
            Tile tile,
            Planet planet,
            SimSideInput attacker,
            SimSideInput defender,
            boolean disableDeclared,
            SimSideInput stagedAttackerShips) {
        boolean conventionsBlocked =
                planet.getPlanetTypes().contains("cultural") && ButtonHelper.isLawInPlay(game, "conventions");

        boolean shieldUp = hasActiveShieldSource(planet, defender, disableDeclared);
        if (shieldUp) {
            boolean bypassed = game.playerHasLeaderUnlockedOrAlliance(attacker.player(), "l1z1xcommander");
            if (!bypassed) {
                Iterable<UnitModel> bypassCandidates = stagedAttackerShips != null && stagedAttackerShips.staged()
                        ? stagedAttackerShips.unitCounts().keySet()
                        : scanTileUnits(tile, attacker.player()).keySet();
                for (UnitModel model : bypassCandidates) {
                    if (model.getDisablesPlanetaryShield()) {
                        bypassed = true;
                        break;
                    }
                }
            }
            shieldUp = !bypassed;
        }
        return new SimBombardmentBlock(shieldUp, conventionsBlocked);
    }

    /** Any defender shield carrier on the planet or in the composition surviving a declared Disable. */
    private static boolean hasActiveShieldSource(Planet planet, SimSideInput defender, boolean disableDeclared) {
        for (UnitModel model : scanPlanetUnits(planet, defender.player()).keySet()) {
            if (isShieldSource(model, disableDeclared)) {
                return true;
            }
        }
        for (UnitModel model : defender.unitCounts().keySet()) {
            if (isShieldSource(model, disableDeclared)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isShieldSource(UnitModel model, boolean disableDeclared) {
        return model.getPlanetaryShield() && !(disableDeclared && "pds".equalsIgnoreCase(model.getBaseType()));
    }

    /**
     * The player's units across every holder of {@code tile} as priority unit models, mirroring
     * the async-id scan of {@code getUnitsInBombardment} (:2385-2391).
     */
    private static Map<UnitModel, Integer> scanTileUnits(Tile tile, Player player) {
        String colorID = Mapper.getColorID(player.getColor());
        Map<String, Integer> unitsByAsyncId = new LinkedHashMap<>();
        tile.getUnitHolders()
                .values()
                .forEach(holder -> holder.getUnitAsyncIdsOnHolder(colorID)
                        .forEach((asyncId, count) -> unitsByAsyncId.merge(asyncId, count, Integer::sum)));
        return resolvePriorityModels(player, unitsByAsyncId);
    }

    /** The player's units on {@code planet} as priority unit models (:2418-2430). */
    private static Map<UnitModel, Integer> scanPlanetUnits(Planet planet, Player player) {
        String colorID = Mapper.getColorID(player.getColor());
        return resolvePriorityModels(player, planet.getUnitAsyncIdsOnHolder(colorID));
    }

    private static Map<UnitModel, Integer> resolvePriorityModels(Player player, Map<String, Integer> unitsByAsyncId) {
        Map<UnitModel, Integer> models = new LinkedHashMap<>();
        unitsByAsyncId.forEach((asyncId, count) -> {
            UnitModel model = player.getPriorityUnitByAsyncID(asyncId, null);
            if (model != null) {
                models.merge(model, count, Integer::sum);
            }
        });
        return models;
    }
}
