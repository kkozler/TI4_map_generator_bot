package ti4.service.combat.sim;

/**
 * Why a mapped invasion carries no bombardment-class volleys — the outcome of the mapper's
 * Planetary Shield predicate and Conventions-of-War law check (milestone 8 of
 * docs/combat-odds/DESIGN.md, decision 10). Carried on the battle spec so the odds surfaces can
 * render the matching disclosure note; the engine itself never reads it (a blocked invasion
 * simply contains no {@link SimPhase#BOMBARDMENT} or {@link SimPhase#END_OF_GROUND_ROUND}
 * volleys and no Blitz shooters).
 *
 * <p>Both flags can hold at once (a shielded cultural planet under the law); each names an
 * independent blocking rule, checked independently by the mapper. <b>Loud divergence:</b> the
 * live bot enforces neither — {@code BombardmentService.getBombardablePlanets} checks only
 * ownership and the Conventions-of-War cultural exclusion, and nothing in the bot's roll path
 * reads {@code planetaryShield} — so the sim implements the printed rules and the surfaces
 * disclose it.
 *
 * @param planetaryShield a defender unit's PLANETARY SHIELD blocks bombardment (no bypass:
 *     war-sun-class {@code disablesPlanetaryShield} attacker unit, 2RAM, or a declared
 *     <i>Disable</i> stripping every shield source)
 * @param conventionsOfWar the Conventions of War law forbids bombarding this cultural planet
 */
public record SimBombardmentBlock(boolean planetaryShield, boolean conventionsOfWar) {

    /** Bombardment unblocked — every space mapping and every open invasion. */
    public static final SimBombardmentBlock NONE = new SimBombardmentBlock(false, false);

    /** Whether any blocking rule holds: no bombardment volley, no Harrow, no Blitz shooters. */
    public boolean blocked() {
        return planetaryShield || conventionsOfWar;
    }
}
