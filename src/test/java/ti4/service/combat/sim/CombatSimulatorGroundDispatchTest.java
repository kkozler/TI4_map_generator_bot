package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Pins the Milestone 8 additions to the {@code hasHookContent} dispatch predicate, mirroring how
 * Milestone 7's COMBAT_ALL term is covered: each new term — the BOMBARDMENT phase, the
 * SPACE_CANNON_DEFENSE phase, and the GROUND_ALL policy — must force the hooked loop BY ITSELF
 * (no declared effects, kind-less SPACE overload), because the legacy loop would silently drop
 * the volley (unknown phase) or its hits (unknown policy) — the exact bug class the exhaustive
 * predicate doctrine exists to prevent. The {@link SimCombatKind#GROUND} term itself is pinned
 * in {@link CombatSimulatorGroundScriptedTest}. Also pins the flip side: the
 * {@link SimUnitTags#STRUCTURE_FODDER} tag is NOT a dispatch term and is completely inert in
 * SPACE battles, and the new kind-taking {@code simulate} overload with SPACE is
 * behavior-identical to the kind-less overload (delegation stability).
 */
class CombatSimulatorGroundDispatchTest {

    private static SimUnit ship(int dice, int hitsOn, boolean sustain, double cost) {
        return new SimUnit(dice, hitsOn, sustain, cost);
    }

    /** A 0-dice fodder-tagged SPACE ship: the tag must be inert metadata in space combat. */
    private static SimUnit taggedSpaceStructure(double cost) {
        return new SimUnit(0, 11, 11, false, false, false, true, cost, SimUnitTags.STRUCTURE_FODDER);
    }

    // ------------------------------------------------------------------
    // The three new volley terms, each forcing the hooked loop alone
    // ------------------------------------------------------------------

    @Test
    void bombardmentPhaseVolleyAloneForcesTheHookedLoop() {
        // No effects, SPACE kind, and a legacy-mappable policy (SPACE_CANNON_SHIPS) — the
        // BOMBARDMENT phase is the only hook content. The legacy opener loop iterates only
        // SCO/AFB and would silently drop the volley; the hooked loop resolves it, killing the
        // defender's destroyer before round 1 (the defender's single round-1 die pins it).
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2), ship(1, 9, false, 1));
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.BOMBARDMENT,
                false,
                SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                List.of(new SimVolleyUnit(1, 6, -1))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // bombardment: hit -> kills the destroyer (cheapest ship)
                10, // round 1 attacker: hit -> kills the cruiser
                1); // round 1 defender: the cruiser misses

        CombatSimResult result =
                CombatSimulator.simulate(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void spaceCannonDefensePhaseVolleyAloneForcesTheHookedLoop() {
        // The SPACE_CANNON_DEFENSE twin: the phase alone is hook content, and its hit kills the
        // attacker's destroyer before round 1.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(1, 9, false, 1));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2));
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.SPACE_CANNON_DEFENSE,
                true,
                SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                List.of(new SimVolleyUnit(1, 6, -1))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // Space Cannon Defense: hit -> kills the attacker's destroyer
                10, // round 1 attacker: the cruiser hits
                1); // round 1 defender: the cruiser misses and dies

        CombatSimResult result =
                CombatSimulator.simulate(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void groundAllPolicyAloneForcesTheHookedLoop() {
        // A volley in a LEGACY phase (Space Cannon Offense) carrying GROUND_ALL: only the
        // policy is hook content. The legacy loop would roll the die but silently DROP the hit
        // (its assignment switch cannot map the policy) — the M7 COMBAT_ALL bug class. The
        // hooked loop assigns it through the ground tiers: both defenders are tier-1 units, so
        // the cheaper destroyer dies.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2), ship(1, 9, false, 1));
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.SPACE_CANNON_OFFENSE,
                false,
                SimAssignmentPolicy.GROUND_ALL,
                List.of(new SimVolleyUnit(1, 6, -1))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // Space Cannon volley under GROUND_ALL: hit -> kills the destroyer
                10, // round 1 attacker: hit -> kills the cruiser
                1); // round 1 defender: the cruiser misses

        CombatSimResult result =
                CombatSimulator.simulate(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // STRUCTURE_FODDER is inert in SPACE (and never a dispatch term)
    // ------------------------------------------------------------------

    @Test
    void structureFodderTagIsAnOrdinaryUnitInSpaceCombat() {
        // In SPACE the tag is inert: the fodder-tagged 0-dice structure keeps the battle alive
        // after the cruiser dies (no early termination — unlike the GROUND tests' immediate
        // loss) and must be killed in round 2 like any other unit. This request has no hook
        // content at all, so it also pins that the tag is not a dispatch term (it runs the
        // legacy loop, which allocates no tag state whatsoever).
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2), taggedSpaceStructure(3));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // round 1 attacker: hit -> kills the cruiser (cheapest)
                1, // round 1 defender: the cruiser misses before dying
                10); // round 2 attacker: hit -> kills the tagged structure (0 dice of its own)

        CombatSimResult result = CombatSimulator.simulate(
                attacker, defender, List.of(), SimSideEffects.NONE, SimSideEffects.NONE, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void structureFodderTagProducesIdenticalSpaceResultsToUntagged() {
        // Seeded exactness across many iterations: tagging a space unit STRUCTURE_FODDER must
        // change nothing at all — same wins, draws and survivor histograms for the same seed.
        List<SimUnit> attacker = List.of(ship(1, 9, false, 1), ship(1, 5, true, 4));
        List<SimUnit> taggedDefender = List.of(ship(1, 7, false, 2), taggedSpaceStructure(3));
        List<SimUnit> untaggedDefender =
                List.of(ship(1, 7, false, 2), new SimUnit(0, 11, 11, false, false, false, true, 3, 0));
        long seed = 0x60D0FDDE7L;

        CombatSimResult tagged =
                CombatSimulator.simulate(attacker, taggedDefender, List.of(), 20_000, new SplittableRandom(seed));
        CombatSimResult untagged =
                CombatSimulator.simulate(attacker, untaggedDefender, List.of(), 20_000, new SplittableRandom(seed));

        assertEquals(untagged.attackerWins(), tagged.attackerWins());
        assertEquals(untagged.defenderWins(), tagged.defenderWins());
        assertEquals(untagged.draws(), tagged.draws());
        assertArrayEquals(untagged.attackerSurvivorCounts(), tagged.attackerSurvivorCounts());
        assertArrayEquals(untagged.defenderSurvivorCounts(), tagged.defenderSurvivorCounts());
    }

    // ------------------------------------------------------------------
    // Overload delegation stability
    // ------------------------------------------------------------------

    @Test
    void spaceKindOverloadDelegatesIdenticallyToTheKindlessOverload() {
        // The kind-taking overload with SPACE must be the kind-less overload exactly — for a
        // legacy-eligible request and for a hooked one (effects declared) alike.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(1, 9, false, 1));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.SPACE_CANNON_OFFENSE,
                false,
                SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                List.of(new SimVolleyUnit(2, 6, -1))));
        SimSideEffects directHit =
                new SimSideEffects(List.of(new SimEffect.DirectHit(1)), SustainPolicy.RISK_DIRECT_HIT);
        long seed = 0x5EEDD1CEL;

        for (SimSideEffects attackerEffects : List.of(SimSideEffects.NONE, directHit)) {
            CombatSimResult kindless = CombatSimulator.simulate(
                    attacker,
                    defender,
                    volleys,
                    attackerEffects,
                    SimSideEffects.NONE,
                    10_000,
                    new SplittableRandom(seed));
            CombatSimResult spaceKind = CombatSimulator.simulate(
                    SimCombatKind.SPACE,
                    attacker,
                    defender,
                    volleys,
                    attackerEffects,
                    SimSideEffects.NONE,
                    10_000,
                    new SplittableRandom(seed));

            assertEquals(kindless.attackerWins(), spaceKind.attackerWins());
            assertEquals(kindless.defenderWins(), spaceKind.defenderWins());
            assertEquals(kindless.draws(), spaceKind.draws());
            assertArrayEquals(kindless.attackerSurvivorCounts(), spaceKind.attackerSurvivorCounts());
            assertArrayEquals(kindless.defenderSurvivorCounts(), spaceKind.defenderSurvivorCounts());
        }
    }
}
