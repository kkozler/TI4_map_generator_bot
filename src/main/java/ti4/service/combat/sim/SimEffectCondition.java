package ti4.service.combat.sim;

import java.util.Map;
import ti4.game.Game;
import ti4.game.Player;
import ti4.helpers.ButtonHelper;
import ti4.helpers.CombatModHelper;
import ti4.helpers.FoWHelper;
import ti4.helpers.Units.UnitType;
import ti4.model.UnitModel;

public enum SimEffectCondition {
    WORMHOLE_IN_SYSTEM,
    ASSAULT_CANNON_FLEET,
    OWN_STRUCTURE_ON_PLANET,
    OPPONENT_EXHAUSTED_THE_PLANET,
    ARTICLES_OF_WAR_NOT_IN_PLAY,
    MECH_IN_FORCE,
    GRAVITON_UNUSED,
    NO_JUSTICAR_RAIL,
    CONTROLS_THE_PLANET,
    CONTROLS_A_PLANET_IN_SYSTEM,
    MECATOL_HOME_OR_LEGENDARY_SYSTEM,
    IN_THE_FRACTURE;

    boolean holds(SimEffectContext context) {
        Player player = context.player();
        return switch (this) {
            case WORMHOLE_IN_SYSTEM ->
                context.tile() != null
                        && FoWHelper.doesTileHaveWHs(
                                context.game(), context.tile().getPosition());
            case ASSAULT_CANNON_FLEET -> assaultCannonFleet(context.game(), player, context.composition());
            case OWN_STRUCTURE_ON_PLANET ->
                context.planet() != null
                        && (context.planet().getUnitCount(UnitType.Spacedock, player.getColor()) > 0
                                || context.planet().getUnitCount(UnitType.Pds, player.getColor()) > 0);
            case OPPONENT_EXHAUSTED_THE_PLANET ->
                context.planet() != null
                        && context.opponent() != null
                        && context.opponent()
                                .getExhaustedPlanets()
                                .contains(context.planet().getName());
            case ARTICLES_OF_WAR_NOT_IN_PLAY -> !ButtonHelper.isLawInPlay(context.game(), "articles_war");
            case MECH_IN_FORCE ->
                context.composition().keySet().stream().anyMatch(unit -> "mech".equalsIgnoreCase(unit.getBaseType()));
            case GRAVITON_UNUSED ->
                context.game().getStoredValue(player.getFaction() + "graviton").isEmpty();
            case NO_JUSTICAR_RAIL -> !player.ownsUnit("tf-justicerrail");
            case CONTROLS_THE_PLANET ->
                context.planet() != null
                        && player.getPlanets().contains(context.planet().getName());
            case CONTROLS_A_PLANET_IN_SYSTEM ->
                context.tile() != null
                        && context.tile().getPlanetUnitHolders().stream()
                                .anyMatch(planet -> player.getPlanets().contains(planet.getName()));
            case MECATOL_HOME_OR_LEGENDARY_SYSTEM ->
                context.tile() != null
                        && CombatModHelper.isMecatolHomeOrLegendarySystem(
                                context.game(), player, context.tile().getTileModel());
            case IN_THE_FRACTURE -> context.tile() != null && context.tile().isFracture();
        };
    }

    private static boolean assaultCannonFleet(Game game, Player player, Map<UnitModel, Integer> composition) {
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
}
