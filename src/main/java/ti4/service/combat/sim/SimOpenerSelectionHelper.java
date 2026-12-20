package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.lang3.tuple.Pair;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.UnitHolder;
import ti4.helpers.ButtonHelper;
import ti4.model.Mapper;
import ti4.model.UnitModel;
import ti4.service.combat.CombatRollService;
import ti4.service.combat.CombatRollType;

final class SimOpenerSelectionHelper {
    private SimOpenerSelectionHelper() {}

    record ShooterCollection(Map<UnitModel, Integer> bound, Map<UnitModel, Integer> unbound) {
        static final ShooterCollection EMPTY = new ShooterCollection(Map.of(), Map.of());

        boolean isEmpty() {
            return bound.isEmpty() && unbound.isEmpty();
        }
    }

    record ThirdPartyScoShooters(Player shooter, boolean targetsAttacker, ShooterCollection shooters) {}

    static ShooterCollection collectAfbShooters(SimBoard board, SimSideInput self) {
        return collectRollingUnits(board, board.space(), self, CombatRollType.AFB);
    }

    static List<Player> spaceCannonOffenceParticipants(SimBoard board, Player attacker) {
        List<Player> participants = new ArrayList<>(ButtonHelper.getPlayersWithPds2Cover(
                attacker, board.game(), board.tile().getPosition()));
        for (Player player : board.game().getRealPlayers()) {
            if (player != attacker && !participants.contains(player) && controlsPlanetSpaceCannon(board, player)) {
                participants.add(player);
            }
        }
        return participants;
    }

    private static boolean controlsPlanetSpaceCannon(SimBoard board, Player player) {
        String controlId = Mapper.getControlID(player.getColor());
        for (Planet planet : board.tile().getPlanetUnitHolders()) {
            if (planet.getSpaceCannonDieCount() > 0 && planet.getControlList().contains(controlId)) return true;
        }
        return false;
    }

    static ShooterCollection collectScoShooters(SimBoard board, SimSideInput self, List<Player> participants) {
        if (!participants.contains(self.player())) {
            return ShooterCollection.EMPTY;
        }
        return collectRollingUnits(board, board.space(), self, CombatRollType.SpaceCannonOffence);
    }

    static List<ThirdPartyScoShooters> collectThirdPartyScoShooters(
            SimBoard board, Player attacker, Player defender, List<Player> participants) {
        List<ThirdPartyScoShooters> thirdParties = new ArrayList<>();
        for (Player player : board.game().getRealPlayers()) {
            if (player == attacker || player == defender || !participants.contains(player)) continue;
            ShooterCollection shooters = collectRollingUnits(
                    board,
                    board.space(),
                    new SimSideInput(player, Map.of(), Map.of()),
                    CombatRollType.SpaceCannonOffence);
            if (shooters.isEmpty()) continue;
            boolean attackersAlly = attacker.getAllianceMembers().contains(player.getFaction());
            thirdParties.add(new ThirdPartyScoShooters(player, !attackersAlly, shooters));
        }
        return thirdParties;
    }

    static ShooterCollection collectRollingUnits(
            SimBoard board, UnitHolder battleHolder, SimSideInput self, CombatRollType rollType) {
        Player player = self.player();
        Map<Pair<UnitModel, UnitHolder>, Integer> rolling =
                CombatRollService.getRollingUnits(board.tile(), battleHolder, player, null, rollType, board.game());
        List<String> suppressed = CombatRollService.getAliasesSuppressedByArticlesOfWar(board.game(), rollType);

        Map<String, Integer> bindable = new HashMap<>();
        self.unitCounts().forEach((model, count) -> bindable.merge(model.getId(), count, Integer::sum));
        Map<UnitModel, Integer> bound = new LinkedHashMap<>();
        Map<UnitModel, Integer> unbound = new LinkedHashMap<>();
        for (Map.Entry<Pair<UnitModel, UnitHolder>, Integer> entry : rolling.entrySet()) {
            UnitModel model = entry.getKey().getLeft();
            if (model == null
                    || suppressed.contains(model.getAlias())
                    || model.getCombatDieCountForAbility(rollType, player) <= 0) continue;
            int count = entry.getValue();
            int boundCount = entry.getKey().getRight() == battleHolder
                    ? Math.min(count, bindable.getOrDefault(model.getId(), 0))
                    : 0;
            if (boundCount > 0) {
                bound.merge(model, boundCount, Integer::sum);
                bindable.merge(model.getId(), -boundCount, Integer::sum);
            }
            if (count > boundCount) {
                unbound.merge(model, count - boundCount, Integer::sum);
            }
        }
        return new ShooterCollection(bound, unbound);
    }
}
