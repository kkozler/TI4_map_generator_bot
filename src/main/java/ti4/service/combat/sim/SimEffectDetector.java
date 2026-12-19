package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.ButtonHelper;
import ti4.helpers.FoWHelper;
import ti4.helpers.Units.UnitType;
import ti4.model.UnitModel;
import ti4.service.combat.CombatRollType;

public final class SimEffectDetector {
    private SimEffectDetector() {}

    public static List<SimEffect> detectAutoEffects(
            Game game, Tile tile, Player player, Map<UnitModel, Integer> composition, boolean openersIncluded) {
        List<SimEffect> effects = new ArrayList<>();
        if (player.hasTech("da")) {
            effects.add(new SimEffect.DuraniumArmor());
        }
        if (player.hasTech("nes")) {
            effects.add(new SimEffect.NonEuclidean());
        }
        if (openersIncluded) {
            if (player.hasTech("asc") && assaultCannonCompositionGate(game, player, composition)) {
                effects.add(new SimEffect.AssaultCannon());
            }
            if (player.hasTech("ds") && FoWHelper.doesTileHaveWHs(game, tile.getPosition())) {
                effects.add(new SimEffect.StartOfCombatHits(1, false));
            }
        }
        return effects;
    }

    public static List<SimEffect> detectGroundAutoEffects(
            Game game,
            Planet planet,
            Player player,
            Player opponent,
            Map<UnitModel, Integer> composition,
            boolean openersIncluded) {
        List<SimEffect> effects = new ArrayList<>();
        if (player.hasTech("da")) {
            effects.add(new SimEffect.DuraniumArmor());
        }
        if (player.hasTech("nes")) {
            effects.add(new SimEffect.NonEuclidean());
        }
        if (player.hasTech("x89c4")) {
            effects.add(new SimEffect.HitMultiplier(
                    2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS | SimEffect.HitMultiplier.BOMBARDMENT));
        }
        if (player.hasTech("vpw")) {
            effects.add(new SimEffect.HitReprisal(1));
        }
        if (player.hasUnit("sardakk_mech")
                && !ButtonHelper.isLawInPlay(game, "articles_war")
                && compositionHasMech(composition)) {
            effects.add(new SimEffect.SustainRetaliation(1, Integer.MAX_VALUE, SimUnitTags.MECH, true));
        }
        if (openersIncluded) {
            if ((player.hasTech("md") || player.hasTech("md_c1"))
                    && (planet.getUnitCount(UnitType.Spacedock, player.getColor()) > 0
                            || planet.getUnitCount(UnitType.Pds, player.getColor()) > 0)) {
                effects.add(new SimEffect.StartOfCombatHits(1, false, SimEffect.StartOfCombatHits.Origin.MAGEN_OMEGA));
            }
            if (player.hasAbility("ruthless") && opponent.getExhaustedPlanets().contains(planet.getName())) {
                effects.add(new SimEffect.StartOfCombatHits(1, false, SimEffect.StartOfCombatHits.Origin.RUTHLESS));
            }
        }
        return effects;
    }

    private static boolean compositionHasMech(Map<UnitModel, Integer> composition) {
        return composition.keySet().stream().anyMatch(unit -> "mech".equalsIgnoreCase(unit.getBaseType()));
    }

    private static boolean assaultCannonCompositionGate(Game game, Player player, Map<UnitModel, Integer> composition) {
        int nonFighterShips = 0;
        for (Map.Entry<UnitModel, Integer> entry : composition.entrySet()) {
            UnitModel unit = entry.getKey();
            if ("nekro_flagship".equals(unit.getId()) || "sigma_nekro_flagship_2".equals(unit.getId())) {
                return true;
            }
            if (countsAsNonFighterShip(game, player, unit)) {
                nonFighterShips += entry.getValue();
            }
        }
        return nonFighterShips >= 3;
    }

    private static boolean countsAsNonFighterShip(Game game, Player player, UnitModel unit) {
        if (unit.getIsShip() && !unit.getAsyncId().contains("ff")) {
            return true;
        }
        return "mech".equalsIgnoreCase(unit.getBaseType())
                && player.hasUnit("naaz_mech_space")
                && !player.hasUnit("naaz_voltron")
                && "action".equalsIgnoreCase(game.getPhaseOfGame());
    }

    public static SimVolleySpec ambushVolleySpec(
            Player player, Map<UnitModel, Integer> composition, boolean targetsAttacker) {
        if (!player.hasAbility("ambush")) {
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
        return game.playerHasLeaderUnlockedOrAlliance(player, "jolnarcommander")
                || player.hasTech("tf-tacticalbrilliance");
    }
}
