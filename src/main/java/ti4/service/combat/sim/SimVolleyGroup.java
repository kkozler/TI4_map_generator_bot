package ti4.service.combat.sim;

import java.util.Objects;

/**
 * One shooter group within an opener volley spec ({@link SimVolleySpec}): {@code quantity}
 * identical shooters with their effective (modifier-adjusted) opener profile, produced by the
 * state mapper's roll-type-parameterized pipeline — the opener-ability twin of
 * {@link SimUnitGroup}.
 *
 * @param unitId {@code UnitModel} id, e.g. {@code destroyer2}, or a synthetic id such as
 *     {@code MetaliAFB} or {@code <planet>pds}
 * @param asyncId {@code UnitModel} async id, e.g. {@code dd}
 * @param ownerName the shooting player's faction, for display and debugging
 * @param quantity number of shooters in the group (> 0)
 * @param dicePerUnit opener dice each shooter rolls (from the unit's effective ability profile)
 * @param extraDice group-wide bonus dice from extra-roll modifiers (may be negative); attached to
 *     the group's last shooter on expansion, mirroring {@link SimUnitGroup#expand()}
 * @param hitsOn effective hit threshold after flat modifiers, clamped to [1, 11]
 * @param boundToCombatUnits whether these shooters are combat participants of the volley's
 *     shooting side (e.g. a destroyer's AFB, the Xxcha flagship's Space Cannon). Bound groups are
 *     resolved by {@code unitId} against the shooting side's combat groups on expansion — a
 *     shooter whose carrier died earlier rolls nothing. {@code false} for shooters outside the
 *     battle: planet cannons, adjacent PDS, synthetics, third-party units.
 */
public record SimVolleyGroup(
        String unitId,
        String asyncId,
        String ownerName,
        int quantity,
        int dicePerUnit,
        int extraDice,
        int hitsOn,
        boolean boundToCombatUnits) {

    public SimVolleyGroup {
        Objects.requireNonNull(unitId, "unitId");
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be > 0, got " + quantity);
        }
        if (dicePerUnit < 0) {
            throw new IllegalArgumentException("dicePerUnit must be >= 0, got " + dicePerUnit);
        }
        if (hitsOn < 1 || hitsOn > 11) {
            throw new IllegalArgumentException("hitsOn must be within [1, 11], got " + hitsOn);
        }
    }

    /** Total dice the group rolls in a full-strength volley, never negative. */
    public int totalDice() {
        return Math.max(0, quantity * dicePerUnit + extraDice);
    }
}
