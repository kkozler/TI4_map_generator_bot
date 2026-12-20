package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.model.UnitModel;
import ti4.service.combat.CombatRollType;

public final class SimEffectDetector {
    private SimEffectDetector() {}

    public static List<SimEffect> detectAutoEffects(
            Game game, Tile tile, Player player, Map<UnitModel, Integer> composition, boolean openersIncluded) {
        return SimEffectCatalog.autoEffects(SimEffectContext.space(game, tile, player, composition, openersIncluded));
    }

    public static List<SimEffect> detectGroundAutoEffects(
            Game game,
            Planet planet,
            Player player,
            Player opponent,
            Map<UnitModel, Integer> composition,
            boolean openersIncluded) {
        return SimEffectCatalog.autoEffects(
                SimEffectContext.ground(game, planet, player, opponent, composition, openersIncluded));
    }

    public static SimVolleySpec ambushVolleySpec(
            Player player, Map<UnitModel, Integer> composition, boolean targetsAttacker) {
        SimEffectContext context = SimEffectContext.space(player.getGame(), null, player, composition, true);
        if (!SimEffectCatalog.autoGrants(SimEffectType.AMBUSH, context)) {
            return null;
        }
        List<SimVolleyGroup> groups = new ArrayList<>();
        int remaining = 2;
        for (String baseType : List.of("cruiser", "destroyer")) {
            remaining = addAmbushShooters(player, composition, baseType, remaining, groups);
        }
        if (groups.isEmpty()) {
            return null;
        }
        return new SimVolleySpec(SimPhase.START_OF_COMBAT, targetsAttacker, SimAssignmentPolicy.COMBAT_ALL, groups);
    }

    private static int addAmbushShooters(
            Player player,
            Map<UnitModel, Integer> composition,
            String baseType,
            int remaining,
            List<SimVolleyGroup> groups) {
        List<Map.Entry<UnitModel, Integer>> matches = composition.entrySet().stream()
                .filter(entry -> baseType.equalsIgnoreCase(entry.getKey().getBaseType()))
                .sorted(Comparator.<Map.Entry<UnitModel, Integer>>comparingDouble(
                                entry -> entry.getKey().getCost())
                        .thenComparing(entry -> entry.getKey().getId()))
                .toList();
        for (Map.Entry<UnitModel, Integer> entry : matches) {
            if (remaining == 0) {
                break;
            }
            int quantity = Math.min(remaining, entry.getValue());
            if (quantity <= 0) {
                continue;
            }
            UnitModel unit = entry.getKey();
            int hitsOn = Math.clamp(unit.getCombatDieHitsOnForAbility(CombatRollType.combatround, player), 1, 11);
            groups.add(new SimVolleyGroup(
                    unit.getId(), unit.getAsyncId(), player.getFaction(), quantity, 1, 0, hitsOn, true));
            remaining -= quantity;
        }
        return remaining;
    }

    public static boolean rerollsVolleyMisses(Game game, Player player) {
        return SimEffectCatalog.autoGrants(
                SimEffectType.REROLL_VOLLEY_MISSES, SimEffectContext.space(game, null, player, Map.of(), true));
    }
}
