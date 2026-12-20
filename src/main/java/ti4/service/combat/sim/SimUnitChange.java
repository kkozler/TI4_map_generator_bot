package ti4.service.combat.sim;

import java.util.LinkedHashMap;
import java.util.Map;
import ti4.game.Player;
import ti4.model.UnitModel;

public record SimUnitChange(Map<String, Integer> deltaByAsyncId) {
    public SimUnitChange {
        deltaByAsyncId = Map.copyOf(deltaByAsyncId);
    }

    public SimSideInput applyTo(SimSideInput side) {
        Player player = side.player();
        Map<UnitModel, Integer> units = new LinkedHashMap<>(side.unitCounts());
        if (!removeAll(player, units) || !addAll(player, units)) return side;
        if (units.equals(side.unitCounts())) return side;
        return new SimSideInput(player, units, damagedWithin(side, units), side.hypotheticals(), side.staged());
    }

    private boolean removeAll(Player player, Map<UnitModel, Integer> units) {
        for (Map.Entry<String, Integer> delta : deltaByAsyncId.entrySet()) {
            if (delta.getValue() >= 0) continue;
            UnitModel unit = player.getPriorityUnitByAsyncID(delta.getKey(), null);
            if (unit == null || units.getOrDefault(unit, 0) < -delta.getValue()) return false;
        }
        for (Map.Entry<String, Integer> delta : deltaByAsyncId.entrySet()) {
            if (delta.getValue() >= 0) continue;
            UnitModel unit = player.getPriorityUnitByAsyncID(delta.getKey(), null);
            int left = units.get(unit) + delta.getValue();
            if (left > 0) {
                units.put(unit, left);
            } else {
                units.remove(unit);
            }
        }
        return true;
    }

    private boolean addAll(Player player, Map<UnitModel, Integer> units) {
        boolean swap = deltaByAsyncId.values().stream().anyMatch(delta -> delta < 0);
        for (Map.Entry<String, Integer> delta : deltaByAsyncId.entrySet()) {
            if (delta.getValue() <= 0) continue;
            UnitModel unit = player.getPriorityUnitByAsyncID(delta.getKey(), null);
            int current = unit == null ? 0 : units.getOrDefault(unit, 0);
            int cap = player.getUnitCap(delta.getKey());
            int added = unit == null ? 0 : cap > 0 ? Math.min(delta.getValue(), cap - current) : delta.getValue();
            if (swap && added < delta.getValue()) return false;
            if (added > 0) units.put(unit, current + added);
        }
        return true;
    }

    private static Map<UnitModel, Integer> damagedWithin(SimSideInput side, Map<UnitModel, Integer> units) {
        Map<UnitModel, Integer> damaged = new LinkedHashMap<>();
        side.damagedCounts().forEach((unit, count) -> {
            int capped = Math.min(count, units.getOrDefault(unit, 0));
            if (capped > 0) damaged.put(unit, capped);
        });
        return damaged;
    }
}
