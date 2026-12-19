package ti4.service.combat.odds.planner;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.Constants;
import ti4.helpers.FoWHelper;
import ti4.model.Mapper;
import ti4.model.UnitModel;
import ti4.service.combat.odds.CombatOddsService;

/**
 * Pure decision logic for the milestone-4 battle planner: which tiles a player may target, who
 * defends there, which ship types the fleet-editing button grid offers, and how a &plusmn; press
 * transforms the fleet. Everything here is JDA-free and read-only with respect to game state —
 * the Discord adapters (view assembly, the slash command, and the button handlers) sit on top of
 * these methods and contribute no game logic of their own.
 *
 * <p>Opponent enumeration matches the real combat checks ({@code
 * StartCombatService.spaceCombatCheck} via {@code ButtonHelper.getPlayersWithShipsInTheSystem}):
 * {@link Game#getRealPlayersNDummies()} rather than {@code getRealPlayers()}, because a dummy
 * player with an assigned color fields real units that trigger real space combats — exactly the
 * battles the planner simulates — while the alliance filter mirrors {@code spaceCombatCheck}'s
 * {@code !player.isPlayerMemberOfAlliance(other)} (alliance members never fight each other).
 */
public final class BattlePlannerService {

    /**
     * Per-ship-type ceiling the &plusmn; editor clamps against. Two digits keep anchor-line
     * tokens and button labels compact; the per-side total is separately capped at
     * {@link CombatOddsService#MAX_UNITS_PER_SIDE}.
     */
    public static final int MAX_UNITS_PER_TYPE = 99;

    private BattlePlannerService() {}

    /**
     * Tiles the requester may target: every tile where at least one opponent — another real (or
     * colored dummy) player who is not the requester and not an alliance member — has any units
     * at all, in space or on planets. Planet-units-only tiles are included on purpose: a lone
     * enemy PDS is a legal planner target (the "survive the Space Cannon fire" battle). Sorted
     * by tile position for a deterministic picker order.
     */
    public static List<Tile> candidateTiles(Game game, Player requester) {
        List<Player> opponents = opponentsOf(game, requester);
        return game.getTileMap().values().stream()
                .filter(tile ->
                        opponents.stream().anyMatch(opponent -> FoWHelper.playerHasUnitsInSystem(opponent, tile)))
                .sorted(Comparator.comparing(Tile::getPosition))
                .toList();
    }

    /**
     * Who defends {@code tile} against the requester: opponents with ships in the tile's space
     * area, in game player order — the same order {@code StartCombatService.spaceCombatCheck}
     * enumerates combatants in. Only when nobody has ships there does the list fall back to
     * opponents with planet units in the tile (so a planet-PDS-only tile still yields its owner
     * as the defender). When ships are present, a planet-units-only co-occupant is deliberately
     * not offered — their Space Cannon still fires as a third-party volley in the simulation
     * regardless of who the chosen defender is.
     */
    public static List<Player> defenderCandidates(Game game, Tile tile, Player requester) {
        List<Player> opponents = opponentsOf(game, requester);
        List<Player> withShips = opponents.stream()
                .filter(opponent -> FoWHelper.playerHasShipsInSystem(opponent, tile))
                .toList();
        if (!withShips.isEmpty()) {
            return withShips;
        }
        return opponents.stream()
                .filter(opponent -> hasPlanetUnits(opponent, tile))
                .toList();
    }

    /**
     * The requester's ships in {@code tile} plus all adjacent tiles (hyperlanes, wormholes, and
     * custom adjacencies included, via {@code FoWHelper.getAdjacentTilesAndNotThisTile}), as
     * counts by async unit id, merged across tiles. Ships only — PDS, infantry, and space docks
     * riding in space are filtered out by resolving each async id against the requester's owned
     * units. Sorted by async id for determinism.
     *
     * <p>This powers only the opt-in {@code [Add nearby ships]} convenience button; the planner
     * never seeds a fleet automatically (the fleet starts empty by design).
     */
    public static Map<String, Integer> nearbyShips(Game game, Tile tile, Player requester) {
        Map<String, Integer> counts = new TreeMap<>();
        mergeShipCounts(tile, requester, counts);
        for (String adjacentPosition :
                FoWHelper.getAdjacentTilesAndNotThisTile(game, tile.getPosition(), requester, false)) {
            Tile adjacentTile = game.getTileByPosition(adjacentPosition);
            if (adjacentTile != null) {
                mergeShipCounts(adjacentTile, requester, counts);
            }
        }
        return counts;
    }

    /**
     * The ship types the &plusmn; button grid offers for {@code player}: each async id among the
     * player's owned units that resolves to a ship, represented by the player's priority model
     * for that id (so an owned upgrade and its base unit collapse to one entry — the upgrade).
     * Sorted by async id, matching the canonical anchor-line ordering of {@code
     * FleetLineCodec.render}, so the button grid and the fleet line always list types in the
     * same sequence.
     */
    public static List<UnitModel> editableShipTypes(Player player) {
        TreeSet<String> shipAsyncIds = player.getUnitsOwned().stream()
                .map(Mapper::getUnit)
                .filter(Objects::nonNull)
                .filter(UnitModel::getIsShip)
                .map(UnitModel::getAsyncId)
                .collect(Collectors.toCollection(TreeSet::new));
        List<UnitModel> shipTypes = new ArrayList<>();
        for (String asyncId : shipAsyncIds) {
            UnitModel priorityModel = player.getPriorityUnitByAsyncID(asyncId, null);
            if (priorityModel != null) {
                shipTypes.add(priorityModel);
            }
        }
        return shipTypes;
    }

    /**
     * Applies one &plusmn; press to a fleet: returns a new map (the input is never mutated) with
     * {@code delta} applied to {@code asyncId}, holding the invariants the planner guarantees —
     * per-type counts in {@code [1, MAX_UNITS_PER_TYPE]} (entries at zero are removed), side
     * total at most {@link CombatOddsService#MAX_UNITS_PER_SIDE}. A decrement floors at zero; an
     * increment that would breach either cap is a no-op (the returned map equals the cleaned
     * input, and the caller renders a notice). Null and non-positive entries in the input are
     * dropped from the copy, so the result is always in canonical positive-counts form.
     */
    public static Map<String, Integer> applyDelta(Map<String, Integer> counts, String asyncId, int delta) {
        Map<String, Integer> updated = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (entry.getValue() != null && entry.getValue() > 0) {
                updated.put(entry.getKey(), entry.getValue());
            }
        }
        int current = updated.getOrDefault(asyncId, 0);
        int target = current + delta;
        if (delta > 0) {
            int total = updated.values().stream().mapToInt(Integer::intValue).sum();
            if (target > MAX_UNITS_PER_TYPE || total + delta > CombatOddsService.MAX_UNITS_PER_SIDE) {
                return updated;
            }
        }
        if (target <= 0) {
            updated.remove(asyncId);
        } else {
            updated.put(asyncId, target);
        }
        return updated;
    }

    // -----------------------------------------------------------------------------------------
    // Milestone 8: invasion targets (the entry picker's invasion entries and the invasion card)
    // -----------------------------------------------------------------------------------------

    /**
     * The planets of {@code tile} the requester may plan an invasion of: every planet unit
     * holder where at least one opponent has any units at all — ground forces, committed
     * fighters, or bare structures (a lone enemy space dock is a legal invasion target: the
     * planet is taken by landing, structures never fight). Holder order (the tile's own planet
     * order) is kept for a deterministic picker.
     */
    public static List<Planet> invadablePlanets(Game game, Tile tile, Player requester) {
        List<Player> opponents = opponentsOf(game, requester);
        return tile.getPlanetUnitHolders().stream()
                .filter(planet -> opponents.stream().anyMatch(opponent -> hasUnitsOn(planet, opponent)))
                .toList();
    }

    /**
     * Who defends {@code planet} against an invasion by the requester: opponents with ground
     * combatants on the planet — units passing the ground-combat participation filter
     * ({@code getIsGroundForce() || getIsShip()}, the {@code SimSideInput.fromPlanet} rule, so
     * Naalu-committed fighters make their owner a defender) — in game player order. Only when no
     * opponent has combatants does the list fall back to opponents with any units there (the
     * structure owner defends a garrison-less planet). More than one candidate (rare mixed
     * occupancy) sends the handler through the invasion defender picker.
     */
    public static List<Player> groundDefenderCandidates(Game game, Tile tile, Planet planet, Player requester) {
        List<Player> opponents = opponentsOf(game, requester);
        List<Player> withCombatants = opponents.stream()
                .filter(opponent -> hasGroundCombatantsOn(planet, opponent))
                .toList();
        if (!withCombatants.isEmpty()) {
            return withCombatants;
        }
        return opponents.stream()
                .filter(opponent -> hasUnitsOn(planet, opponent))
                .toList();
    }

    /**
     * The unit types the invasion card's &plusmn; grid offers: the requester's owned ships
     * <b>and</b> owned ground forces, one entry per async id (priority model), sorted by async
     * id — the invasion twin of {@link #editableShipTypes}, matching the shared anchor-line
     * ordering. Ships stage the space leg, ground forces the landing party; the codec and the
     * &plusmn; editor treat both identically.
     */
    public static List<UnitModel> editableInvasionUnitTypes(Player player) {
        TreeSet<String> asyncIds = player.getUnitsOwned().stream()
                .map(Mapper::getUnit)
                .filter(Objects::nonNull)
                .filter(model -> model.getIsShip() || model.getIsGroundForce())
                .map(UnitModel::getAsyncId)
                .collect(Collectors.toCollection(TreeSet::new));
        List<UnitModel> unitTypes = new ArrayList<>();
        for (String asyncId : asyncIds) {
            UnitModel priorityModel = player.getPriorityUnitByAsyncID(asyncId, null);
            if (priorityModel != null && (priorityModel.getIsShip() || priorityModel.getIsGroundForce())) {
                unitTypes.add(priorityModel);
            }
        }
        return unitTypes;
    }

    /**
     * Whether a player other than the requester and the chosen defender has ground forces on
     * {@code planet} — the gate for the invasion card's allied-forces-skipped notice (the
     * simulation models exactly two sides).
     */
    public static boolean thirdPartyHasGroundForcesOnPlanet(
            Game game, Planet planet, Player requester, Player defender) {
        return game.getRealPlayersNDummies().stream()
                .filter(player -> player != requester && player != defender)
                .anyMatch(player -> hasGroundCombatantsOn(planet, player));
    }

    /**
     * Whether any opponent other than {@code defender} holds ships in {@code tile}'s space area
     * — the gate for the invasion card's other-fleet notice (the card simulates one defender;
     * a third party's fleet is not fought).
     */
    public static boolean otherOpponentHoldsSpace(Game game, Tile tile, Player requester, Player defender) {
        return opponentsOf(game, requester).stream()
                .filter(opponent -> opponent != defender)
                .anyMatch(opponent -> FoWHelper.playerHasShipsInSystem(opponent, tile));
    }

    /** Whether {@code player} has any units on {@code planet}. */
    private static boolean hasUnitsOn(Planet planet, Player player) {
        return planet.getUnitAsyncIdsOnHolder(player.getColorID()).values().stream()
                .anyMatch(count -> count != null && count > 0);
    }

    /** Whether {@code player} has ground-combat participants on {@code planet} (see above). */
    private static boolean hasGroundCombatantsOn(Planet planet, Player player) {
        return planet.getUnitAsyncIdsOnHolder(player.getColorID()).entrySet().stream()
                .anyMatch(entry -> {
                    if (entry.getValue() == null || entry.getValue() <= 0) {
                        return false;
                    }
                    UnitModel model = player.getPriorityUnitByAsyncID(entry.getKey(), null);
                    return model != null && (model.getIsGroundForce() || model.getIsShip());
                });
    }

    /**
     * The requester's potential opponents: real players and colored dummies, minus the requester
     * and their alliance members — the {@code spaceCombatCheck} combatant filter.
     */
    private static List<Player> opponentsOf(Game game, Player requester) {
        return game.getRealPlayersNDummies().stream()
                .filter(other -> other != requester)
                .filter(other -> !requester.isPlayerMemberOfAlliance(other))
                .toList();
    }

    /** Whether {@code player} has any units on any planet in {@code tile}. */
    private static boolean hasPlanetUnits(Player player, Tile tile) {
        return tile.getPlanetUnitHolders().stream()
                .anyMatch(planet -> planet.getUnitAsyncIdsOnHolder(player.getColorID()).values().stream()
                        .anyMatch(count -> count != null && count > 0));
    }

    /**
     * Merges the requester's ships in {@code tile}'s space area into {@code counts} by async id.
     * Reads the raw holder counts rather than {@code CombatUnitSelectionHelper} because the
     * nearby-ships shortcut wants plain ships to move, not combat participants (which can
     * include e.g. ground forces pulled in by faction abilities).
     */
    private static void mergeShipCounts(Tile tile, Player requester, Map<String, Integer> counts) {
        UnitHolder space = tile.getUnitHolders().get(Constants.SPACE);
        if (space == null) {
            return;
        }
        for (Map.Entry<String, Integer> entry :
                space.getUnitAsyncIdsOnHolder(requester.getColorID()).entrySet()) {
            if (entry.getValue() == null || entry.getValue() <= 0) {
                continue;
            }
            UnitModel model = requester.getPriorityUnitByAsyncID(entry.getKey(), null);
            if (model == null || !model.getIsShip()) {
                continue;
            }
            counts.merge(entry.getKey(), entry.getValue(), Integer::sum);
        }
    }
}
