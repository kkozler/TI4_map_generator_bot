package ti4.service.combat.odds;

import java.util.Objects;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Tile;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimSideInput;

/**
 * A fully-specified campaign odds question — the battle planner's integrated card: one space
 * battle over {@code tile} chained into one invasion of {@code planet}, computed from a single
 * consistent sample by {@code CombatOddsService.computeCampaign}. The four side inputs are
 * deliberately separate: the space sides carry ships (the staged fleet vs the tile's defenders),
 * the ground sides carry ground forces (the staged landing party vs the planet's garrison), and
 * the campaign mapper cross-binds the invasion's bombardment-class shooters to the space
 * attacker by unit identity (see {@code CombatSimStateMapper.mapCampaign}).
 *
 * <p>Requests are read-only descriptions: computing odds from one must leave no footprint on
 * {@code Game}/{@code Player}/{@code Tile}/{@code Planet} state.
 *
 * @param game the game the campaign is simulated in
 * @param tile the system being fought over
 * @param planet the invaded planet — a unit holder of {@code tile}
 * @param spaceAttacker the attacking fleet, typically {@link SimSideInput#hypothetical}
 * @param spaceDefender the defending fleet, typically {@link SimSideInput#fromTile}; an empty
 *     composition maps the uncontested gauntlet (the invasion then always runs)
 * @param groundAttacker the landing party, typically {@link SimSideInput#hypotheticalGround}
 * @param groundDefender the planet's defenders, typically {@link SimSideInput#fromPlanet}
 * @param options the attacker's declared invasion options
 *     ({@link CombatSimStateMapper.InvasionOptions#NONE} for the plain mapping)
 */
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

    /** Request without declared invasion options; see the canonical constructor. */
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
