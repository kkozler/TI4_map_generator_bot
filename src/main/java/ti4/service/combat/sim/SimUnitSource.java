package ti4.service.combat.sim;

import java.util.LinkedHashMap;
import java.util.Map;
import ti4.game.Player;
import ti4.game.UnitHolder;
import ti4.helpers.Units.UnitKey;
import ti4.model.UnitModel;

public enum SimUnitSource {
    HERO_CARD_SHIPS;

    Map<String, Integer> resolve(SimEffectContext context) {
        return switch (this) {
            case HERO_CARD_SHIPS -> ownShipsInNombox(context.player());
        };
    }

    private static Map<String, Integer> ownShipsInNombox(Player player) {
        Map<String, Integer> ships = new LinkedHashMap<>();
        UnitHolder nombox = player.getNombox();
        if (nombox == null) return ships;
        for (UnitKey key : nombox.getUnitKeys()) {
            if (!player.getColorID().equals(key.colorID())) continue;
            UnitModel unit = player.getUnitFromUnitKey(key);
            if (unit == null || !unit.getIsShip()) continue;
            ships.merge(unit.getAsyncId(), nombox.getUnitCount(key), Integer::sum);
        }
        return ships;
    }
}
