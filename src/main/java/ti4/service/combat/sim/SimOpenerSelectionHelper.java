package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ti4.discord.interactions.buttons.handlers.faction.homebrew.beans.Iron.IronUnitsHandler;
import ti4.discord.interactions.buttons.handlers.faction.homebrew.beans.netrunners.NetrunnersLeadersHandler;
import ti4.discord.interactions.buttons.handlers.faction.homebrew.theodisi.aeterna.AeternaBreakthroughHandler;
import ti4.discord.interactions.buttons.handlers.faction.homebrew.theodisi.arcanum.ArcanumTechHandler;
import ti4.discord.interactions.buttons.handlers.faction.homebrew.theodisi.xytheris.XytherisAbilityHandler;
import ti4.discord.interactions.buttons.handlers.faction.homebrew.wftv.vyserix.VyserixUnitHandler;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.ButtonHelper;
import ti4.helpers.Constants;
import ti4.helpers.FoWHelper;
import ti4.helpers.Units.UnitType;
import ti4.helpers.thundersedge.TeHelperUnits;
import ti4.model.Mapper;
import ti4.model.PlanetModel;
import ti4.model.UnitModel;
import ti4.service.combat.CombatRollService;
import ti4.service.combat.CombatRollType;

/**
 * Shooter discovery for the pre-combat opener phases (Space Cannon Offense, Anti-Fighter
 * Barrage) — milestone 3 of docs/combat-odds/DESIGN.md. Read-only mirror of the real bot's
 * opener unit collection:
 *
 * <ul>
 *   <li>AFB: {@code CombatRollService.getUnitsInAFB} plus the synthetic injections in
 *       {@code secondHalfOfCombatRoll} (Metali Void Armaments, Projection of Power)
 *   <li>Space Cannon Offense: {@code CombatRollService.getUnitsInSpaceCannonOffense} (in-tile and
 *       adjacent-tile scans with the ralnel filter, planet cannons, Starfall/Kinematic, hive
 *       echo, Netrunners commander, Sigil of Transmutation), with the participation gates of
 *       {@code ButtonHelper.tileHasPDS2Cover} (battle-tile Entropic Scar blocks all Space Cannon;
 *       smothered shooter tiles are skipped; Articles of War strips the Xxcha mech) and its
 *       alliance handling for third-party target selection
 * </ul>
 *
 * The real collectors are not safely callable from the sim: {@code getUnitsInSpaceCannonOffense}
 * mutates {@code Planet} Space Cannon stats for Mecatol/IIHQ, NPEs on a null event in the
 * Starfall branch, and keys on {@code game.getActivePlayer()}. This class re-derives the same
 * output read-only: planet stats (including the IIHQ Custodia Vigilia override) are computed
 * locally without touching {@code Planet}, and the Starfall/Kinematic hypothetical is counted
 * from the {@link SimSideInput} composition with a {@code treatAsActive} flag instead of the
 * active player. Homebrew helpers verified to be pure queries are called directly
 * ({@code getMetaliAFBUnit}/{@code getProjectionUnit}, {@code getBestHiveEchoUnit},
 * {@code getIronFlagshipAfbUnits}, {@code getVyserixFlagshipAfbUnits},
 * {@code getTwilightDefenseCannon}, {@code getCommanderSpaceCannonUnits},
 * {@code getSigilOfTransmutationSpaceCannon}).
 *
 * <p>Known divergences from the real path (see also {@link CombatSimStateMapper}):
 *
 * <ul>
 *   <li>The non-deep-space cross-edge cap (one unit at quantity 1) picks its unit
 *       deterministically — highest expected hits (dice × hit chance), ties broken by unit id —
 *       where the bot's pick is HashMap-iteration-order arbitrary.
 *   <li>AFB shooters come from the combat composition (space-holder ships), so AFB-capable units
 *       sitting on planet holders outside the composition are not counted (the real AFB scan
 *       covers every unit holder of the tile).
 *   <li>Board-reading sources (hive echo, Iron/Vyserix flagship escorts, Projection-of-Power
 *       spacedock adjacency, Netrunners commander, Sigil of Transmutation) see the real board, so
 *       a hypothetical fleet that has not actually moved cannot trigger presence-dependent gates
 *       (e.g. hive echo's actual-ships-in-system check for AFB).
 *   <li>Hive echo's already-counted check is approximated flat (skip if the model is already an
 *       unbound shooter) where the real path deduplicates per (unit, holder).
 *   <li>Iron mech AFB and Vyserix escort AFB synthetics are unbound: an escort destroyed by
 *       Space Cannon Offense still fires its synthetic AFB die in the sim (the synthetic's id
 *       does not match the carrying combat unit's id, so it cannot be bound).
 *   <li>Firing the Gledge-core space-station battery triggers exploration side effects in the
 *       real path; the sim counts its dice but neither models nor triggers the exploration.
 * </ul>
 */
final class SimOpenerSelectionHelper {

    private SimOpenerSelectionHelper() {}

    /**
     * One player's shooters for one opener phase. {@code bound} units are combat participants
     * (keys come from the {@link SimSideInput} composition) whose volley shooters die with their
     * combat unit; {@code unbound} shooters fire regardless of the battle's casualties.
     */
    record ShooterCollection(Map<UnitModel, Integer> bound, Map<UnitModel, Integer> unbound) {

        static final ShooterCollection EMPTY = new ShooterCollection(Map.of(), Map.of());

        boolean isEmpty() {
            return bound.isEmpty() && unbound.isEmpty();
        }
    }

    /**
     * A third party's Space Cannon Offense contribution: who shoots, which side they target
     * (attacker unless they are the attacker's ally, mirroring {@code tileHasPDS2Cover}'s
     * alliance handling), and their shooters (always all unbound — third parties have no units in
     * the battle).
     */
    record ThirdPartyScoShooters(Player shooter, boolean targetsAttacker, ShooterCollection shooters) {}

    /**
     * Collects {@code self}'s Anti-Fighter Barrage shooters for a space battle in {@code tile}:
     * composition units with AFB dice (bound), plus the unbound synthetics the real roll path
     * injects — Metali Void Armaments, Projection of Power (tech and ability variants), hive
     * echo, and the Iron/Vyserix flagship escort batteries.
     */
    static ShooterCollection collectAfbShooters(Game game, Tile tile, SimSideInput self) {
        Player player = self.player();
        Map<UnitModel, Integer> bound = new LinkedHashMap<>();
        for (Map.Entry<UnitModel, Integer> entry : self.unitCounts().entrySet()) {
            if (entry.getKey().getAfbDieCount(player) > 0) {
                bound.put(entry.getKey(), entry.getValue());
            }
        }

        Map<UnitModel, Integer> unbound = new LinkedHashMap<>();
        // Synthetic injections mirrored from CombatRollService.secondHalfOfCombatRoll.
        if (player.hasRelic("metalivoidarmaments")) {
            unbound.put(CombatRollService.getMetaliAFBUnit(player), 1);
        }
        if (player.hasTech("tf-projectionofpow")) {
            unbound.put(CombatRollService.getProjectionUnit(player, true), 1);
        }
        if (player.hasAbility("projection_of_power")) {
            boolean adjacentDock =
                    ButtonHelper.getTilesOfPlayersSpecificUnits(game, player, UnitType.Spacedock).stream()
                            .anyMatch(dockTile -> FoWHelper.getAdjacentTiles(
                                            game, dockTile.getPosition(), player, false, true)
                                    .contains(tile.getPosition()));
            if (adjacentDock) {
                unbound.put(CombatRollService.getProjectionUnit(player, false), 1);
            }
        }
        // Remote/escort AFB sources mirrored from CombatRollService.getUnitsInAFB (all verified
        // pure queries).
        XytherisAbilityHandler.getBestHiveEchoUnit(tile, player, CombatRollType.AFB)
                .ifPresent(unit -> unbound.putIfAbsent(unit.getLeft(), 1));
        if (player.hasUnit("iron_flagship")) {
            IronUnitsHandler.getIronFlagshipAfbUnits(player, tile).forEach(unbound::put);
        }
        if (player.hasUnit("vyserix_flagship")) {
            VyserixUnitHandler.getVyserixFlagshipAfbUnits(player, tile).forEach(unbound::put);
        }
        return new ShooterCollection(bound, unbound);
    }

    /**
     * Collects {@code self}'s Space Cannon Offense shooters for a space battle in {@code tile},
     * mirroring {@code CombatRollService.getUnitsInSpaceCannonOffense} item by item (see the
     * class javadoc). Bound shooters are the composition's ships with Space Cannon; everything
     * else — in-tile units beyond the composition, planet cannons, adjacent-tile units passing
     * the deep-space/spacedock/Mirveda-commander reach gates, and the synthetics — is unbound.
     *
     * @param treatAsActive whether {@code self} counts as the active player: the Starfall
     *     Gunnery / Kinematic Starfall synthetics only fire for the active player, and their ship
     *     count comes from the composition's non-fighter ships without Space Cannon (the real
     *     branch counts the tile and requires {@code game.getActivePlayer()})
     */
    static ShooterCollection collectScoShooters(Game game, Tile tile, SimSideInput self, boolean treatAsActive) {
        Player player = self.player();
        if (tile.isScar(game)) {
            // tileHasPDS2Cover: an Entropic Scar battle tile blocks all Space Cannon.
            return ShooterCollection.EMPTY;
        }
        boolean articlesWar = ButtonHelper.isLawInPlay(game, "articles_war");
        boolean tileSmothered = ButtonHelper.isTileSmothered(game, tile, player);
        UnitHolder space = tile.getUnitHolders().get(Constants.SPACE);

        Map<UnitModel, Integer> bound = new LinkedHashMap<>();
        Map<UnitModel, Integer> unbound = new LinkedHashMap<>();

        if (!tileSmothered) {
            // Bound: composition ships with Space Cannon, with the ralnel_destroyer2 space-holder
            // filter from getUnitsOnHolderByAsyncIdForSpaceCannon applied against the real board.
            boolean ralnel = player.hasUnit("ralnel_destroyer2");
            for (Map.Entry<UnitModel, Integer> entry : self.unitCounts().entrySet()) {
                UnitModel unit = entry.getKey();
                if (ralnel) {
                    String asyncId = unit.getAsyncId();
                    if ("pd".equalsIgnoreCase(asyncId) || "sd".equalsIgnoreCase(asyncId)) continue;
                    if ("dd".equalsIgnoreCase(asyncId) && space.getUnitCount(UnitType.Pds, player) < 1) continue;
                }
                if (articlesWar && "xxcha_mech".equalsIgnoreCase(unit.getAlias())) continue;
                if (unit.getSpaceCannonDieCount(player) > 0) {
                    bound.put(unit, entry.getValue());
                }
            }

            // Unbound in-tile: board scan of every unit holder minus per-model composition counts
            // (composition units are already bound; leftovers such as planet-based PDS fire
            // unbound).
            for (UnitHolder holder : tile.getUnitHolders().values()) {
                scanHolderForSpaceCannon(holder, player, articlesWar).forEach((model, count) -> {
                    int remaining = count - self.unitCounts().getOrDefault(model, 0);
                    if (remaining > 0) {
                        unbound.merge(model, remaining, Integer::sum);
                    }
                });
            }
            collectTilePlanetCannons(game, tile, player, unbound);
        }

        collectAdjacentShooters(game, tile, player, articlesWar, unbound);
        collectStarfallSynthetics(player, self, treatAsActive, unbound);
        XytherisAbilityHandler.getBestHiveEchoUnit(tile, player, CombatRollType.SpaceCannonOffence)
                .ifPresent(unit -> unbound.putIfAbsent(unit.getLeft(), 1));
        if (game.playerHasLeaderUnlockedOrAlliance(player, "netrunnerscommander")) {
            NetrunnersLeadersHandler.getCommanderSpaceCannonUnits(game, player, tile)
                    .forEach((model, count) -> unbound.merge(model, count, Integer::sum));
        }
        UnitModel sigilCannon = ArcanumTechHandler.getSigilOfTransmutationSpaceCannon(game, player, tile);
        if (sigilCannon != null) {
            unbound.put(sigilCannon, 1);
        }
        return new ShooterCollection(bound, unbound);
    }

    /**
     * Every real player outside the battle with a non-empty Space Cannon Offense collection.
     * Target side mirrors {@code tileHasPDS2Cover}'s alliance handling: the attacker, unless the
     * third party is the attacker's ally — then the defender. Players are visited in
     * {@code game.getRealPlayers()} order.
     */
    static List<ThirdPartyScoShooters> collectThirdPartyScoShooters(
            Game game, Tile tile, Player attacker, Player defender) {
        List<ThirdPartyScoShooters> thirdParties = new ArrayList<>();
        for (Player player : game.getRealPlayers()) {
            if (player == attacker || player == defender) continue;
            ShooterCollection shooters =
                    collectScoShooters(game, tile, new SimSideInput(player, Map.of(), Map.of()), false);
            if (shooters.isEmpty()) continue;
            boolean attackersAlly = attacker.getAllianceMembers().contains(player.getFaction());
            thirdParties.add(new ThirdPartyScoShooters(player, !attackersAlly, shooters));
        }
        return thirdParties;
    }

    /**
     * Mirrors {@code getUnitsOnHolderByAsyncIdForSpaceCannon} plus the downstream Space Cannon
     * die filter for one unit holder: the player's units by async id, with the ralnel_destroyer2
     * space-holder exclusions, resolved to unit models and kept only when they have Space Cannon
     * dice (and survive the Articles of War Xxcha-mech strip).
     */
    private static Map<UnitModel, Integer> scanHolderForSpaceCannon(
            UnitHolder holder, Player player, boolean articlesWar) {
        Map<UnitModel, Integer> units = new LinkedHashMap<>();
        String colorID = Mapper.getColorID(player.getColor());
        boolean ralnelSpace = player.hasUnit("ralnel_destroyer2") && "space".equalsIgnoreCase(holder.getName());
        for (Map.Entry<String, Integer> entry :
                holder.getUnitAsyncIdsOnHolder(colorID).entrySet()) {
            if (ralnelSpace) {
                if ("pd".equalsIgnoreCase(entry.getKey()) || "sd".equalsIgnoreCase(entry.getKey())) continue;
                if ("dd".equalsIgnoreCase(entry.getKey()) && holder.getUnitCount(UnitType.Pds, player) < 1) continue;
            }
            UnitModel model = player.getPriorityUnitByAsyncID(entry.getKey(), null);
            if (model == null || model.getSpaceCannonDieCount(player) <= 0) continue;
            if (articlesWar && "xxcha_mech".equalsIgnoreCase(model.getAlias())) continue;
            units.merge(model, entry.getValue(), Integer::sum);
        }
        return units;
    }

    /**
     * The battle tile's planet-carried cannons, mirroring the planet loop of
     * {@code getUnitsInSpaceCannonOffense}: controlled planets with Space Cannon (with the IIHQ
     * Custodia Vigilia stats computed locally — the real branch mutates the {@code Planet}, this
     * never does), Aeterna twilight defense cannons, and the Gledge-core / deep-installation
     * space-station batteries.
     */
    private static void collectTilePlanetCannons(Game game, Tile tile, Player player, Map<UnitModel, Integer> unbound) {
        String ccID = Mapper.getControlID(player.getColor());
        for (UnitHolder holder : tile.getUnitHolders().values()) {
            if (!(holder instanceof Planet planet)) continue;

            int planetScDice = planet.getSpaceCannonDieCount();
            int planetScHitsOn = planet.getSpaceCannonHitsOn();
            if (player.controlsMecatol(true) && game.mecatols().contains(planet.getName()) && player.hasIIHQ()) {
                PlanetModel custodiaVigilia = Mapper.getPlanet("custodiavigilia");
                planetScDice = custodiaVigilia.getSpaceCannonDieCount();
                planetScHitsOn = custodiaVigilia.getSpaceCannonHitsOn();
            }
            if (planet.getControlList().contains(ccID) && planetScDice > 0) {
                unbound.put(syntheticPds(player, planet.getName() + "pds", planetScDice, planetScHitsOn, false), 1);
            }
            if (player.hasUnlockedBreakthrough("aeternabt")) {
                UnitModel twilightCannon = AeternaBreakthroughHandler.getTwilightDefenseCannon(player, planet, true);
                if (twilightCannon != null) {
                    unbound.put(twilightCannon, 1);
                }
            }
            boolean gledgeStation = (player.hasUnlockedBreakthrough("gledgebt") || player.hasTech("tf-mantlecracking"))
                    && planet.getTokenList().contains(Constants.GLEDGE_CORE_PNG);
            if ((planet.isSpaceStation(game) || gledgeStation)
                    && player.getPlanets().contains(planet.getName())) {
                if (player.hasUnlockedBreakthrough("gledgebt")) {
                    unbound.put(syntheticPds(player, planet.getName() + "pds", 1, 5, false), 1);
                }
                if (player.hasTech("tf-deepinstallations")) {
                    unbound.put(syntheticPds(player, planet.getName() + "pds", 2, 5, false), 1);
                }
            }
        }
    }

    /**
     * Adjacent-tile shooters, mirroring {@code getUnitsInSpaceCannonOffense}'s adjacency scan:
     * {@code FoWHelper.getAdjacentTiles} without the battle tile itself, skipping Quietus-locked,
     * Entropic Scar, and (per {@code tileHasPDS2Cover}) smothered tiles; per-planet Aeterna
     * twilight cannons ride along as deep-space units. Deep Space Cannon units all fire; units
     * qualifying only via spacedock base type or the Mirveda commander are capped to exactly one
     * unit at quantity 1, picked deterministically (see the class javadoc).
     */
    private static void collectAdjacentShooters(
            Game game, Tile tile, Player player, boolean articlesWar, Map<UnitModel, Integer> unbound) {
        Map<UnitModel, Integer> adjacentCandidates = new LinkedHashMap<>();
        for (String adjacentPosition : FoWHelper.getAdjacentTiles(game, tile.getPosition(), player, false)) {
            if (adjacentPosition.equals(tile.getPosition())) continue;
            Tile adjacentTile = game.getTileByPosition(adjacentPosition);
            if (adjacentTile == null
                    || TeHelperUnits.affectedByQuietus(game, player, adjacentTile)
                    || adjacentTile.isScar(game)
                    || ButtonHelper.isTileSmothered(game, adjacentTile, player)) {
                continue;
            }
            for (UnitHolder holder : adjacentTile.getUnitHolders().values()) {
                scanHolderForSpaceCannon(holder, player, articlesWar)
                        .forEach((model, count) -> adjacentCandidates.merge(model, count, Integer::sum));
                if (holder instanceof Planet planet && player.hasUnlockedBreakthrough("aeternabt")) {
                    UnitModel twilightCannon =
                            AeternaBreakthroughHandler.getTwilightDefenseCannon(player, planet, true);
                    if (twilightCannon != null) {
                        adjacentCandidates.put(twilightCannon, 1);
                    }
                }
            }
        }

        boolean mirveda = game.playerHasLeaderUnlockedOrAlliance(player, "mirvedacommander");
        UnitModel cappedPick = null;
        for (Map.Entry<UnitModel, Integer> entry : adjacentCandidates.entrySet()) {
            UnitModel model = entry.getKey();
            if (model.getDeepSpaceCannon(player)) {
                unbound.merge(model, entry.getValue(), Integer::sum);
            } else if (mirveda || "spacedock".equalsIgnoreCase(model.getBaseType())) {
                cappedPick = betterCappedPick(cappedPick, model, player);
            }
        }
        if (cappedPick != null) {
            unbound.merge(cappedPick, 1, Integer::sum);
        }
    }

    /**
     * Deterministic pick for the non-deep-space cross-edge cap: highest expected hits (dice ×
     * hit chance), ties broken by unit id ascending. The real bot fires whichever qualifying unit
     * its HashMap iteration yields first — arbitrary — so the sim standardizes on the best one.
     * Expected hits are compared as tenfold integers ({@code dice * (11 - hitsOn)}) — the same
     * ordering as {@code dice * (11 - hitsOn) / 10.0} without floating-point equality.
     */
    private static UnitModel betterCappedPick(UnitModel current, UnitModel candidate, Player player) {
        if (current == null) return candidate;
        int currentExpectedTenths =
                current.getSpaceCannonDieCount(player) * (11 - current.getSpaceCannonHitsOn(player));
        int candidateExpectedTenths =
                candidate.getSpaceCannonDieCount(player) * (11 - candidate.getSpaceCannonHitsOn(player));
        if (candidateExpectedTenths != currentExpectedTenths) {
            return candidateExpectedTenths > currentExpectedTenths ? candidate : current;
        }
        return candidate.getId().compareTo(current.getId()) < 0 ? candidate : current;
    }

    /**
     * Starfall Gunnery / Kinematic Starfall synthetics, active player only: the real branch
     * counts the tile's non-fighter ships without Space Cannon
     * ({@code ButtonHelper.checkNumberNonFighterShipsWithoutSpaceCannon}); this counts the
     * composition the same way (ship, non-fighter async id, zero printed Space Cannon dice) so a
     * hypothetical fleet gets its own count.
     */
    private static void collectStarfallSynthetics(
            Player player, SimSideInput self, boolean treatAsActive, Map<UnitModel, Integer> unbound) {
        if (!treatAsActive) return;
        if (player.hasAbility("starfall_gunnery")) {
            int count = Math.min(3, compositionNonFighterShipsWithoutSpaceCannon(self));
            if (count > 0) {
                unbound.put(syntheticPds(player, "starfallpds", 1, 8, false), count);
            }
        }
        if (player.hasTech("tf-kinematicstarfall")) {
            int count = Math.min(2, compositionNonFighterShipsWithoutSpaceCannon(self));
            if (count > 0) {
                unbound.put(syntheticPds(player, "starfallpds", 1, 9, false), count);
            }
        }
    }

    private static int compositionNonFighterShipsWithoutSpaceCannon(SimSideInput self) {
        int count = 0;
        for (Map.Entry<UnitModel, Integer> entry : self.unitCounts().entrySet()) {
            UnitModel unit = entry.getKey();
            if (unit.getIsShip() && !unit.getAsyncId().contains("ff") && unit.getSpaceCannonDieCount() == 0) {
                count += entry.getValue();
            }
        }
        return count;
    }

    /**
     * Fresh synthetic Space Cannon carrier, mirroring the fake units the real collector builds.
     * Shared with {@link SimInvasionSelectionHelper} for the Space Cannon Defence planet cannon.
     */
    static UnitModel syntheticPds(Player player, String id, int dieCount, int hitsOn, boolean deepSpaceCannon) {
        UnitModel fakeUnit = new UnitModel();
        fakeUnit.setSpaceCannonDieCount(dieCount);
        fakeUnit.setSpaceCannonHitsOn(hitsOn);
        fakeUnit.setDeepSpaceCannon(deepSpaceCannon);
        fakeUnit.setName(id + " space cannon");
        fakeUnit.setAsyncId(id);
        fakeUnit.setId(id);
        fakeUnit.setBaseType("pds");
        fakeUnit.setFaction(player.getFaction());
        return fakeUnit;
    }
}
