package ti4.service.combat.sim;

/**
 * One shooter within an opener volley ({@link SimVolley}): its dice and hit threshold for the
 * volley's roll, plus an optional binding to a combat participant.
 *
 * @param diceCount number of dice this shooter rolls in the volley (may be 0)
 * @param hitsOn a d10 roll of this value or better scores a hit; 11 means the shooter can never
 *     hit
 * @param boundUnitIndex index into the opposing-of-target side's {@code SimUnit} list of the
 *     combat participant carrying this shooter's ability (e.g. a destroyer's AFB, the Xxcha
 *     flagship's Space Cannon), or −1 for an unbound shooter (third-party PDS, planet cannons,
 *     units outside the battle). A shooter bound to a unit that is dead when the volley's phase
 *     rolls fires nothing; unbound shooters always fire. The upper bound is validated against the
 *     actual unit list by {@code CombatSimulator#simulate}.
 */
public record SimVolleyUnit(int diceCount, int hitsOn, int boundUnitIndex) {

    public SimVolleyUnit {
        if (diceCount < 0) {
            throw new IllegalArgumentException("diceCount must be >= 0, got " + diceCount);
        }
        if (hitsOn < 1 || hitsOn > 11) {
            throw new IllegalArgumentException("hitsOn must be within [1, 11], got " + hitsOn);
        }
        if (boundUnitIndex < -1) {
            throw new IllegalArgumentException("boundUnitIndex must be >= -1, got " + boundUnitIndex);
        }
    }
}
