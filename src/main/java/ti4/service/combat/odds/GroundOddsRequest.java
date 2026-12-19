package ti4.service.combat.odds;

import java.util.Objects;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Tile;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimSideInput;

/**
 * A fully-specified ground-combat odds question — the ground twin of {@link OddsRequest}, adding
 * the invaded planet and the declared invasion options. One record serves both ground computes:
 * {@code CombatOddsService.computeInvasion} (the openered ground leg — Bombardment, Space Cannon
 * Defence, Harrow, ground rounds; the landing-preview and planner surfaces) reads every
 * component, while {@code CombatOddsService.computeGroundRoundsOnly} (the mid-ground-combat
 * surface) ignores {@link #options} — <i>Disable</i> and <i>Blitz</i> only exist during the
 * invasion's opener steps, which a rounds-only computation excludes by definition.
 *
 * <p>Requests are read-only descriptions: computing odds from one must leave no footprint on
 * {@code Game}/{@code Player}/{@code Tile}/{@code Planet} state.
 *
 * @param game the game the battle is simulated in (modifiers, laws, stored declarations)
 * @param tile the system containing the planet (bombarder scan, holder-scoped modifiers)
 * @param planet the invaded planet — a unit holder of {@code tile}
 * @param attacker the landing party, typically {@link SimSideInput#hypotheticalGround} (planner)
 *     or {@link SimSideInput#fromPlanet} (mid-combat)
 * @param defender the defending side, typically {@link SimSideInput#fromPlanet}; an empty
 *     composition is legal (a structures-only planet whose Space Cannon Defence still fires)
 * @param options the attacker's declared invasion options
 *     ({@link CombatSimStateMapper.InvasionOptions#NONE} for the plain mapping)
 */
public record GroundOddsRequest(
        Game game,
        Tile tile,
        Planet planet,
        SimSideInput attacker,
        SimSideInput defender,
        CombatSimStateMapper.InvasionOptions options) {

    public GroundOddsRequest {
        Objects.requireNonNull(options, "options");
    }

    /** Request without declared invasion options; see the canonical constructor. */
    public GroundOddsRequest(Game game, Tile tile, Planet planet, SimSideInput attacker, SimSideInput defender) {
        this(game, tile, planet, attacker, defender, CombatSimStateMapper.InvasionOptions.NONE);
    }
}
