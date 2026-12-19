package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.List;

/**
 * One combat-round roll group produced by the state mapper: {@code quantity} identical units with
 * their effective (modifier-adjusted) combat profile. Mirrors the per-group spec the real roll
 * path computes in {@code CombatRollService.rollForUnitsWithResult} (quantity, dice per unit,
 * group-wide extra dice, effective hit threshold), plus the sim-only state the engine needs:
 * whether the units may Sustain Damage after mapping-time strips, and how many enter the battle
 * already damaged.
 *
 * @param unitId {@code UnitModel} id, e.g. {@code sol_carrier}
 * @param asyncId {@code UnitModel} async id, e.g. {@code cv}
 * @param quantity number of units in the group (> 0)
 * @param dicePerUnit combat dice each unit rolls per round (from the unit's effective profile)
 * @param extraDice group-wide bonus dice from extra-roll modifiers (may be negative); the real
 *     roll path rolls {@code quantity * dicePerUnit + extraDice} dice for the group
 * @param hitsOn steady-state effective hit threshold after flat persistent modifiers, clamped to
 *     [1, 11] — rolled from the second simulated combat round on
 * @param firstRoundHitsOn effective hit threshold for the sim's first combat round, additionally
 *     including declared ONE_ROUND temporary modifiers (which the real roll path consumes after
 *     one combat round); equals {@code hitsOn} when no first-round-only modifier applies
 * @param sustainDamage whether these units may Sustain Damage, after mapping-time strips
 *     (Mentak flagship denial, Publicize Weapon Schematics, Entropic Scar, ...)
 * @param startsDamagedCount how many of the units enter with their Sustain Damage already spent
 *     (0 when {@code sustainDamage} is false)
 * @param fighter whether these units are fighters — the only legal target class for Anti-Fighter
 *     Barrage hits (implies {@code ship})
 * @param ship whether these units are ships — the only legal target class for Space Cannon hits
 * @param cost hit-assignment priority hint, the unit's resource cost
 * @param tags {@link SimUnitTags} bitfield of per-unit sim-effect metadata shared by every unit
 *     in the group (0 for none), threaded through {@link #expand()}
 */
public record SimUnitGroup(
        String unitId,
        String asyncId,
        int quantity,
        int dicePerUnit,
        int extraDice,
        int hitsOn,
        int firstRoundHitsOn,
        boolean sustainDamage,
        int startsDamagedCount,
        boolean fighter,
        boolean ship,
        double cost,
        int tags) {

    public SimUnitGroup {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be > 0, got " + quantity);
        }
        if (dicePerUnit < 0) {
            throw new IllegalArgumentException("dicePerUnit must be >= 0, got " + dicePerUnit);
        }
        if (hitsOn < 1 || hitsOn > 11) {
            throw new IllegalArgumentException("hitsOn must be within [1, 11], got " + hitsOn);
        }
        if (firstRoundHitsOn < 1 || firstRoundHitsOn > 11) {
            throw new IllegalArgumentException("firstRoundHitsOn must be within [1, 11], got " + firstRoundHitsOn);
        }
        if (startsDamagedCount < 0 || startsDamagedCount > quantity) {
            throw new IllegalArgumentException(
                    "startsDamagedCount must be within [0, quantity], got " + startsDamagedCount);
        }
        if (startsDamagedCount > 0 && !sustainDamage) {
            throw new IllegalArgumentException("startsDamagedCount requires sustainDamage");
        }
        if (fighter && !ship) {
            throw new IllegalArgumentException("fighter requires ship");
        }
    }

    /** Untagged group ({@code tags = 0}); see the canonical constructor. */
    public SimUnitGroup(
            String unitId,
            String asyncId,
            int quantity,
            int dicePerUnit,
            int extraDice,
            int hitsOn,
            int firstRoundHitsOn,
            boolean sustainDamage,
            int startsDamagedCount,
            boolean fighter,
            boolean ship,
            double cost) {
        this(
                unitId,
                asyncId,
                quantity,
                dicePerUnit,
                extraDice,
                hitsOn,
                firstRoundHitsOn,
                sustainDamage,
                startsDamagedCount,
                fighter,
                ship,
                cost,
                0);
    }

    /** Group with no first-round-only modifier ({@code firstRoundHitsOn = hitsOn}); see the canonical constructor. */
    public SimUnitGroup(
            String unitId,
            String asyncId,
            int quantity,
            int dicePerUnit,
            int extraDice,
            int hitsOn,
            boolean sustainDamage,
            int startsDamagedCount,
            boolean fighter,
            boolean ship,
            double cost) {
        this(
                unitId,
                asyncId,
                quantity,
                dicePerUnit,
                extraDice,
                hitsOn,
                hitsOn,
                sustainDamage,
                startsDamagedCount,
                fighter,
                ship,
                cost);
    }

    /** Non-fighter ship group with no first-round-only modifier; see the canonical constructor. */
    public SimUnitGroup(
            String unitId,
            String asyncId,
            int quantity,
            int dicePerUnit,
            int extraDice,
            int hitsOn,
            boolean sustainDamage,
            int startsDamagedCount,
            double cost) {
        this(
                unitId,
                asyncId,
                quantity,
                dicePerUnit,
                extraDice,
                hitsOn,
                sustainDamage,
                startsDamagedCount,
                false,
                true,
                cost);
    }

    /** Total dice the group rolls in a full-strength round, never negative. */
    public int totalDice() {
        return Math.max(0, quantity * dicePerUnit + extraDice);
    }

    /**
     * Expands the group into individual engine units. Damaged units come first so that, all else
     * equal, the engine's stable kill order removes them before their full-strength twins. The
     * group's extra dice are attached to the last unit — the one that survives longest within the
     * group — approximating that extra-roll sources usually persist for the whole combat. Negative
     * extra dice are likewise deducted from the back of the group.
     */
    public List<SimUnit> expand() {
        List<SimUnit> units = new ArrayList<>(quantity);
        int[] dice = distributeDice(quantity, dicePerUnit, extraDice);
        for (int i = 0; i < quantity; i++) {
            units.add(new SimUnit(
                    dice[i],
                    hitsOn,
                    firstRoundHitsOn,
                    sustainDamage,
                    i < startsDamagedCount,
                    fighter,
                    ship,
                    cost,
                    tags));
        }
        return units;
    }

    /**
     * Distributes {@code quantity * dicePerUnit + extraDice} dice over {@code quantity} units:
     * every unit rolls {@code dicePerUnit}, positive extra dice all attach to the last unit, and
     * negative extra dice are deducted from the back of the group. Shared by {@link #expand()}
     * and the volley-spec expansion in {@code CombatSimStateMapper.SimBattleSpec#volleys()} so
     * both follow the same extra-dice-on-last convention.
     */
    static int[] distributeDice(int quantity, int dicePerUnit, int extraDice) {
        int[] dice = new int[quantity];
        java.util.Arrays.fill(dice, dicePerUnit);
        int remaining = extraDice;
        for (int i = quantity - 1; i >= 0 && remaining != 0; i--) {
            if (remaining > 0) {
                dice[i] += remaining;
                remaining = 0;
            } else {
                int reduction = Math.min(dice[i], -remaining);
                dice[i] -= reduction;
                remaining += reduction;
            }
        }
        return dice;
    }
}
