package ti4.service.combat.sim;

/**
 * Lightweight description of one combat participant for the Monte Carlo combat simulator
 * (see docs/combat-odds/DESIGN.md). Pure data: no references to Game, Player, JDA or any
 * other heavyweight bot state, so per-request setup is cheap and the engine stays testable.
 *
 * @param diceCount number of combat dice this unit rolls each combat round (may be 0)
 * @param hitsOn steady-state hit threshold, rolled from the second combat round on: a d10 roll of
 *     this value or better scores a hit, so P(hit) = (11 - hitsOn) / 10; a value of 11 means the
 *     unit can never hit
 * @param firstRoundHitsOn hit threshold rolled on the sim's first combat round only — declared
 *     ONE_ROUND temporary modifiers (Morale Boost, Fighter Prototype) land here, mirroring the
 *     real roll path consuming them after one combat round; equals {@code hitsOn} when no
 *     first-round-only modifier applies
 * @param sustainDamage whether the unit can absorb one hit with Sustain Damage
 * @param startsDamaged whether the unit enters the battle already damaged, i.e. its Sustain
 *     Damage is already spent (only meaningful for sustainers; the state mapper seeds this from
 *     {@code UnitHolder}'s damaged-unit tracking)
 * @param fighter whether the unit is a fighter — the only legal target class for Anti-Fighter
 *     Barrage hits (implies {@code ship})
 * @param ship whether the unit is a ship — the only legal target class for Space Cannon hits;
 *     non-ship combat participants (mechs, boarded ground forces) can neither sustain nor die
 *     to Space Cannon fire
 * @param cost assignment-priority hint (typically the unit's resource cost): hits are assigned by
 *     using Sustain Damage on the highest-cost sustainers first, then destroying the
 *     cheapest units first
 * @param tags {@link SimUnitTags} bitfield of per-unit sim-effect metadata (0 for none); inert
 *     unless an effect or engine rule reads it, except {@link SimUnitTags#WIPES_SIDES_ON_DEATH},
 *     which is hook content by itself
 */
public record SimUnit(
        int diceCount,
        int hitsOn,
        int firstRoundHitsOn,
        boolean sustainDamage,
        boolean startsDamaged,
        boolean fighter,
        boolean ship,
        double cost,
        int tags) {

    public SimUnit {
        if (diceCount < 0) {
            throw new IllegalArgumentException("diceCount must be >= 0, got " + diceCount);
        }
        if (hitsOn < 1 || hitsOn > 11) {
            throw new IllegalArgumentException("hitsOn must be within [1, 11], got " + hitsOn);
        }
        if (firstRoundHitsOn < 1 || firstRoundHitsOn > 11) {
            throw new IllegalArgumentException("firstRoundHitsOn must be within [1, 11], got " + firstRoundHitsOn);
        }
        if (!Double.isFinite(cost)) {
            throw new IllegalArgumentException("cost must be finite, got " + cost);
        }
        if (startsDamaged && !sustainDamage) {
            throw new IllegalArgumentException("startsDamaged requires sustainDamage");
        }
        if (fighter && !ship) {
            throw new IllegalArgumentException("fighter requires ship");
        }
    }

    /** Untagged unit ({@code tags = 0}); see the canonical constructor. */
    public SimUnit(
            int diceCount,
            int hitsOn,
            int firstRoundHitsOn,
            boolean sustainDamage,
            boolean startsDamaged,
            boolean fighter,
            boolean ship,
            double cost) {
        this(diceCount, hitsOn, firstRoundHitsOn, sustainDamage, startsDamaged, fighter, ship, cost, 0);
    }

    /** Unit with no first-round-only modifier ({@code firstRoundHitsOn = hitsOn}); see the canonical constructor. */
    public SimUnit(
            int diceCount,
            int hitsOn,
            boolean sustainDamage,
            boolean startsDamaged,
            boolean fighter,
            boolean ship,
            double cost) {
        this(diceCount, hitsOn, hitsOn, sustainDamage, startsDamaged, fighter, ship, cost);
    }

    /** Non-fighter ship; see the canonical constructor. */
    public SimUnit(int diceCount, int hitsOn, boolean sustainDamage, boolean startsDamaged, double cost) {
        this(diceCount, hitsOn, sustainDamage, startsDamaged, false, true, cost);
    }

    /** Undamaged non-fighter ship; see the canonical constructor. */
    public SimUnit(int diceCount, int hitsOn, boolean sustainDamage, double cost) {
        this(diceCount, hitsOn, sustainDamage, false, cost);
    }

    /** Probability that a single die of this unit scores a hit from the second combat round on. */
    public double hitProbability() {
        return (11 - hitsOn) / 10.0;
    }

    /** Probability that a single die of this unit scores a hit in the first combat round. */
    public double firstRoundHitProbability() {
        return (11 - firstRoundHitsOn) / 10.0;
    }

    /**
     * Whether this unit can ever score a hit from the second combat round on (rolls at least one
     * die that can hit at the steady-state threshold) — the basis of stalemate detection.
     */
    public boolean canEverHit() {
        return diceCount > 0 && hitsOn <= 10;
    }

    /** Whether this unit can score a hit in the first combat round. */
    public boolean canHitOnFirstRound() {
        return diceCount > 0 && firstRoundHitsOn <= 10;
    }
}
