package ti4.service.combat.odds;

import ti4.game.Game;
import ti4.game.Tile;
import ti4.service.combat.sim.SimSideInput;

/**
 * A fully-specified space-combat odds question: which game and tile the battle happens in, and
 * both sides' compositions. Independent of the surface that assembled it — the milestone-4
 * battle planner builds one from its planner card (hypothetical attacker, defender re-derived
 * from the live tile), and the milestone-5 in-flow buttons and milestone-6 what-if toggles will
 * assemble theirs the same way — so {@link CombatOddsService} stays the single compute choke
 * point for every entry point in docs/combat-odds/DESIGN.md.
 *
 * <p>Requests are read-only descriptions: computing odds from one must leave no footprint on
 * {@code Game}/{@code Player}/{@code Tile} state.
 *
 * @param game the game the battle is simulated in (modifiers, laws, stored declarations)
 * @param tile the system being fought over (anomalies, planet units, third-party shooters)
 * @param attacker the attacking side, typically {@link SimSideInput#hypothetical}
 * @param defender the defending side, typically {@link SimSideInput#fromTile}; an empty
 *     composition is legal (e.g. a planet-units-only tile whose Space Cannon still fires)
 */
public record OddsRequest(Game game, Tile tile, SimSideInput attacker, SimSideInput defender) {}
