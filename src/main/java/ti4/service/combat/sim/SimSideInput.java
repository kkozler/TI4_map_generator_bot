package ti4.service.combat.sim;

import java.util.HashMap;
import java.util.Map;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.Constants;
import ti4.model.UnitModel;
import ti4.service.combat.CombatUnitSelectionHelper;

public record SimSideInput(
        Player player,
        Map<UnitModel, Integer> unitCounts,
        Map<UnitModel, Integer> damagedCounts,
        SimHypotheticals hypotheticals,
        boolean staged) {
    public SimSideInput(
            Player player,
            Map<UnitModel, Integer> unitCounts,
            Map<UnitModel, Integer> damagedCounts,
            SimHypotheticals hypotheticals) {
        this(player, unitCounts, damagedCounts, hypotheticals, false);
    }

    public SimSideInput(Player player, Map<UnitModel, Integer> unitCounts, Map<UnitModel, Integer> damagedCounts) {
        this(player, unitCounts, damagedCounts, SimHypotheticals.NONE);
    }

    public SimSideInput withHypotheticals(SimHypotheticals hypotheticals) {
        return new SimSideInput(player, unitCounts, damagedCounts, hypotheticals, staged);
    }

    public static SimSideInput fromTile(Tile tile, Player player) {
        UnitHolder space = tile.getUnitHolders().get(Constants.SPACE);
        Map<UnitModel, Integer> units = CombatUnitSelectionHelper.collectCombatRoundUnits(tile, space, player);
        Map<UnitModel, Integer> damaged = new HashMap<>();
        String colorID = player.getColorID();
        for (Map.Entry<UnitModel, Integer> entry : units.entrySet()) {
            UnitModel unit = entry.getKey();
            if (!unit.getSustainDamage()) continue;
            int damagedCount = 0;
            for (UnitHolder holder : tile.getUnitHolders().values()) {
                damagedCount += holder.getDamagedUnitCount(unit.getUnitType(), colorID);
            }
            damagedCount = Math.min(damagedCount, entry.getValue());
            if (damagedCount > 0) {
                damaged.put(unit, damagedCount);
            }
        }
        return new SimSideInput(player, units, damaged);
    }

    public static SimSideInput fromPlanet(Tile tile, Planet planet, Player player) {
        Map<UnitModel, Integer> units = CombatUnitSelectionHelper.collectCombatRoundUnits(tile, planet, player);
        Map<UnitModel, Integer> damaged = new HashMap<>();
        String colorID = player.getColorID();
        for (Map.Entry<UnitModel, Integer> entry : units.entrySet()) {
            UnitModel unit = entry.getKey();
            if (!unit.getSustainDamage()) continue;
            int damagedCount = Math.min(planet.getDamagedUnitCount(unit.getUnitType(), colorID), entry.getValue());
            if (damagedCount > 0) {
                damaged.put(unit, damagedCount);
            }
        }
        return new SimSideInput(player, units, damaged);
    }

    public static SimSideInput hypothetical(Player player, Map<String, Integer> countsByAsyncId) {
        Map<UnitModel, Integer> units = new HashMap<>();
        for (Map.Entry<String, Integer> entry : countsByAsyncId.entrySet()) {
            if (entry.getValue() == null || entry.getValue() <= 0) continue;
            UnitModel unit = player.getPriorityUnitByAsyncID(entry.getKey(), null);
            if (unit == null || !unit.getIsShip()) continue;
            units.merge(unit, entry.getValue(), Integer::sum);
        }
        return new SimSideInput(player, units, Map.of(), SimHypotheticals.NONE, true);
    }

    public static SimSideInput hypotheticalGround(Player player, Map<String, Integer> countsByAsyncId) {
        Map<UnitModel, Integer> units = new HashMap<>();
        for (Map.Entry<String, Integer> entry : countsByAsyncId.entrySet()) {
            if (entry.getValue() == null || entry.getValue() <= 0) continue;
            UnitModel unit = player.getPriorityUnitByAsyncID(entry.getKey(), null);
            if (unit == null || !unit.getIsGroundForce()) continue;
            units.merge(unit, entry.getValue(), Integer::sum);
        }
        return new SimSideInput(player, units, Map.of(), SimHypotheticals.NONE, true);
    }
}
