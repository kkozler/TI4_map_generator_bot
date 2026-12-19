package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Simple performance check per the design doc's Performance section: 30,000 iterations of a
 * ~20-unit-per-side battle must complete well within interactive latency. The 2 s bound is a
 * generous CI ceiling; expected time is tens of milliseconds.
 */
class CombatSimulatorPerfTest {

    private static final int ITERATIONS = 30_000;

    @Test
    void thirtyThousandIterationsOfTwentyVersusTwentyIsFast() {
        List<SimUnit> attacker = bigFleet();
        List<SimUnit> defender = bigFleet();

        // Warm-up so the JIT does not dominate the measurement.
        CombatSimulator.simulate(attacker, defender, 3000, new SplittableRandom(7L));

        long start = System.nanoTime();
        CombatSimResult result = CombatSimulator.simulate(attacker, defender, ITERATIONS, new SplittableRandom(42L));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        System.out.printf(
                "Combat sim perf: %d iterations of %dv%d units in %d ms (attacker win %.3f)%n",
                ITERATIONS, attacker.size(), defender.size(), elapsedMs, result.attackerWinProbability());
        assertTrue(elapsedMs < 2000, "30k iterations took " + elapsedMs + " ms (bound: 2000 ms)");
    }

    @Test
    void openerVolleysOnTopOfTwentyVersusTwentyAreFast() {
        List<SimUnit> attacker = bigFleet();
        List<SimUnit> defender = bigFleet();
        List<SimVolley> volleys = List.of(
                // 6 unbound SPACE CANNON dice at the attacker (third-party/planet-style shooters).
                new SimVolley(
                        SimPhase.SPACE_CANNON_OFFENSE,
                        true,
                        SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                        List.of(new SimVolleyUnit(3, 6, -1), new SimVolleyUnit(3, 6, -1))),
                // 6 AFB dice bound to three of the attacker's destroyers (bigFleet indices 8-10).
                new SimVolley(
                        SimPhase.ANTI_FIGHTER_BARRAGE,
                        false,
                        SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                        List.of(new SimVolleyUnit(2, 6, 8), new SimVolleyUnit(2, 6, 9), new SimVolleyUnit(2, 6, 10))));

        // Warm-up so the JIT does not dominate the measurement.
        CombatSimulator.simulate(attacker, defender, volleys, 3000, new SplittableRandom(9L));

        long start = System.nanoTime();
        CombatSimResult result =
                CombatSimulator.simulate(attacker, defender, volleys, ITERATIONS, new SplittableRandom(43L));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        System.out.printf(
                "Combat sim perf: %d iterations of %dv%d units + 12 opener dice in %d ms (attacker win %.3f)%n",
                ITERATIONS, attacker.size(), defender.size(), elapsedMs, result.attackerWinProbability());
        assertTrue(elapsedMs < 2000, "30k iterations with openers took " + elapsedMs + " ms (bound: 2000 ms)");
    }

    @Test
    void allEffectsLoadedTwentyVersusTwentyIsFast() {
        // Every Milestone 7 hook family at once, on both sides: assignment (NES, Direct Hit,
        // hit cancellation, the AVOID policy), start-of-combat (Assault Cannon, Impulse Core,
        // injected hits, a rerollMisses START_OF_COMBAT volley), repairs (Duranium, Emergency),
        // death/sustain triggers (Courageous, retaliation, Devotion over tagged fodder), and
        // the reroll family (SelfReroll, War Funding, a rerollMisses AFB volley).
        List<SimUnit> attacker = taggedBigFleet();
        List<SimUnit> defender = taggedBigFleet();
        List<SimVolley> volleys = List.of(
                new SimVolley(
                        SimPhase.START_OF_COMBAT,
                        false,
                        SimAssignmentPolicy.COMBAT_ALL,
                        List.of(new SimVolleyUnit(2, 8, -1)),
                        true),
                new SimVolley(
                        SimPhase.ANTI_FIGHTER_BARRAGE,
                        false,
                        SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                        List.of(new SimVolleyUnit(2, 6, 8), new SimVolleyUnit(2, 6, 9)),
                        true));
        SimSideEffects attackerEffects = new SimSideEffects(
                List.of(
                        new SimEffect.NonEuclidean(),
                        new SimEffect.DirectHit(2),
                        new SimEffect.ShieldsHolding(1),
                        new SimEffect.DuraniumArmor(),
                        new SimEffect.CourageousToTheEnd(),
                        new SimEffect.AssaultCannon(),
                        new SimEffect.StartOfCombatHits(1, false),
                        new SimEffect.SelfReroll(3),
                        new SimEffect.WarFunding()),
                SustainPolicy.RISK_DIRECT_HIT);
        SimSideEffects defenderEffects = new SimSideEffects(
                List.of(
                        new SimEffect.NonEuclidean(),
                        new SimEffect.DirectHit(1),
                        new SimEffect.HitCancel(1),
                        new SimEffect.EmergencyRepairs(),
                        new SimEffect.SustainRetaliation(2, 1, 0),
                        new SimEffect.Devotion(),
                        new SimEffect.ImpulseCore(),
                        new SimEffect.SelfReroll(2),
                        new SimEffect.WarFunding()),
                SustainPolicy.AVOID_DIRECT_HIT);

        // Warm-up so the JIT does not dominate the measurement.
        CombatSimulator.simulate(
                attacker, defender, volleys, attackerEffects, defenderEffects, 3000, new SplittableRandom(11L));

        long start = System.nanoTime();
        CombatSimResult result = CombatSimulator.simulate(
                attacker, defender, volleys, attackerEffects, defenderEffects, ITERATIONS, new SplittableRandom(44L));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        System.out.printf(
                "Combat sim perf: %d iterations of %dv%d units, all effect families loaded, in %d ms "
                        + "(attacker win %.3f)%n",
                ITERATIONS, attacker.size(), defender.size(), elapsedMs, result.attackerWinProbability());
        assertTrue(elapsedMs < 2000, "30k all-effects iterations took " + elapsedMs + " ms (bound: 2000 ms)");
    }

    @Test
    void thirtyThousandInvasionIterationsWithTheGroundEffectSetAreFast() {
        // The milestone-8 worst-case shape: a 20v20-class invasion — bombardment volley, Space
        // Cannon Defence volley, recurring Harrow volley, ground rounds — with a realistic effect
        // load on both sides: X-89 ΩΩ (round + bombardment multiplier), Duranium, Sardakk mech
        // retaliation on ground volleys (attacker); Non-Euclidean, Valkyrie reprisal, Duranium
        // (defender).
        List<SimUnit> attacker = bigGroundForce();
        List<SimUnit> defender = bigGroundForce();
        List<SimVolley> volleys = List.of(
                // 8 bombardment dice (a war sun and a dreadnought line, unbound — ships are not
                // ground participants).
                new SimVolley(
                        SimPhase.BOMBARDMENT,
                        false,
                        SimAssignmentPolicy.GROUND_ALL,
                        List.of(new SimVolleyUnit(3, 3, -1), new SimVolleyUnit(5, 5, -1))),
                // 3 Space Cannon Defence dice, one shooter bound to the defender's first mech.
                new SimVolley(
                        SimPhase.SPACE_CANNON_DEFENSE,
                        true,
                        SimAssignmentPolicy.GROUND_ALL,
                        List.of(new SimVolleyUnit(2, 6, -1), new SimVolleyUnit(1, 6, 0))),
                // Harrow: the same bombardment barrage re-made at every round's end.
                new SimVolley(
                        SimPhase.END_OF_GROUND_ROUND,
                        false,
                        SimAssignmentPolicy.GROUND_ALL,
                        List.of(new SimVolleyUnit(3, 3, -1), new SimVolleyUnit(5, 5, -1))));
        SimSideEffects attackerEffects = new SimSideEffects(
                List.of(
                        new SimEffect.HitMultiplier(
                                2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS | SimEffect.HitMultiplier.BOMBARDMENT),
                        new SimEffect.DuraniumArmor(),
                        new SimEffect.SustainRetaliation(1, Integer.MAX_VALUE, SimUnitTags.MECH, true)),
                SustainPolicy.RISK_DIRECT_HIT);
        SimSideEffects defenderEffects = new SimSideEffects(
                List.of(new SimEffect.NonEuclidean(), new SimEffect.HitReprisal(1), new SimEffect.DuraniumArmor()),
                SustainPolicy.RISK_DIRECT_HIT);

        // Warm-up so the JIT does not dominate the measurement.
        CombatSimulator.simulate(
                SimCombatKind.GROUND,
                attacker,
                defender,
                volleys,
                attackerEffects,
                defenderEffects,
                3000,
                new SplittableRandom(13L));

        long start = System.nanoTime();
        CombatSimResult result = CombatSimulator.simulate(
                SimCombatKind.GROUND,
                attacker,
                defender,
                volleys,
                attackerEffects,
                defenderEffects,
                ITERATIONS,
                new SplittableRandom(45L));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        System.out.printf(
                "Combat sim perf: %d invasion iterations of %dv%d ground units, 11 opener dice + recurring "
                        + "Harrow, ground effect set loaded, in %d ms (attacker win %.3f)%n",
                ITERATIONS, attacker.size(), defender.size(), elapsedMs, result.attackerWinProbability());
        assertTrue(elapsedMs < 2000, "30k invasion iterations took " + elapsedMs + " ms (bound: 2000 ms)");
    }

    private static List<SimUnit> bigFleet() {
        List<SimUnit> fleet = new ArrayList<>();
        fleet.add(new SimUnit(3, 3, true, 12)); // war sun
        for (int i = 0; i < 3; i++) {
            fleet.add(new SimUnit(1, 5, true, 4)); // dreadnoughts
        }
        for (int i = 0; i < 4; i++) {
            fleet.add(new SimUnit(1, 7, false, 2)); // cruisers
        }
        for (int i = 0; i < 4; i++) {
            fleet.add(new SimUnit(1, 9, false, 1)); // destroyers
        }
        for (int i = 0; i < 8; i++) {
            // Flagged as real fighters so the opener perf case has legal AFB targets; the flags
            // are inert in the plain no-volley case.
            fleet.add(new SimUnit(1, 9, false, false, true, true, 0.5)); // fighters
        }
        return fleet; // 20 units, 22 dice per round at full strength
    }

    /**
     * {@link #bigFleet()} with the Milestone 7 tags the mapper would set: an immune war sun and
     * Devotion-fodder cruisers/destroyers (same 20-unit shape and dice; AFB shooters stay bound
     * to indices 8-10).
     */
    private static List<SimUnit> taggedBigFleet() {
        List<SimUnit> fleet = new ArrayList<>();
        fleet.add(new SimUnit(3, 3, 3, true, false, false, true, 12, SimUnitTags.DIRECT_HIT_IMMUNE)); // war sun
        for (int i = 0; i < 3; i++) {
            fleet.add(new SimUnit(1, 5, true, 4)); // dreadnoughts
        }
        for (int i = 0; i < 4; i++) {
            fleet.add(new SimUnit(1, 7, 7, false, false, false, true, 2, SimUnitTags.DEVOTION_FODDER)); // cruisers
        }
        for (int i = 0; i < 4; i++) {
            fleet.add(new SimUnit(1, 9, 9, false, false, false, true, 1, SimUnitTags.DEVOTION_FODDER)); // destroyers
        }
        for (int i = 0; i < 8; i++) {
            fleet.add(new SimUnit(1, 9, false, false, true, true, 0.5)); // fighters
        }
        return fleet;
    }

    /**
     * A 20-unit ground army for the invasion perf case: 6 mechs (sustainers, tagged for the
     * Sardakk retaliation), 12 infantry, 2 committed fighters. The first unit is a mech so the
     * bound Space Cannon Defence shooter has a real carrier to be silenced with.
     */
    private static List<SimUnit> bigGroundForce() {
        List<SimUnit> force = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            force.add(new SimUnit(1, 6, 6, true, false, false, false, 2, SimUnitTags.MECH)); // mechs
        }
        for (int i = 0; i < 12; i++) {
            force.add(new SimUnit(1, 8, 8, false, false, false, false, 0.5, 0)); // infantry
        }
        for (int i = 0; i < 2; i++) {
            force.add(new SimUnit(1, 9, false, false, true, true, 0.5)); // committed fighters
        }
        return force; // 20 units, 20 dice per round at full strength
    }
}
