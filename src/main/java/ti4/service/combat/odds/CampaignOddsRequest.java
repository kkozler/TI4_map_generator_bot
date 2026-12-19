package ti4.service.combat.odds;

import java.util.Objects;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Tile;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimSideInput;

public record CampaignOddsRequest(
        Game game,
        Tile tile,
        Planet planet,
        SimSideInput spaceAttacker,
        SimSideInput spaceDefender,
        SimSideInput groundAttacker,
        SimSideInput groundDefender,
        CombatSimStateMapper.InvasionOptions options) {
    public CampaignOddsRequest {
        Objects.requireNonNull(options, "options");
    }

    public CampaignOddsRequest(
            Game game,
            Tile tile,
            Planet planet,
            SimSideInput spaceAttacker,
            SimSideInput spaceDefender,
            SimSideInput groundAttacker,
            SimSideInput groundDefender) {
        this(
                game,
                tile,
                planet,
                spaceAttacker,
                spaceDefender,
                groundAttacker,
                groundDefender,
                CombatSimStateMapper.InvasionOptions.NONE);
    }
}
