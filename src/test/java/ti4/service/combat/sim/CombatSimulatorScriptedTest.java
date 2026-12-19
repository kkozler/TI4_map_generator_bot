package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Testing layer 2 of docs/combat-odds/DESIGN.md: with a scripted RNG a full multi-round battle is
 * exactly deterministic, so these tests assert precise end states — sustain-before-kill ordering,
 * cheapest-first assignment, draw handling, multi-round flow — with zero statistics.
 *
 * <p>Dice order contract (from {@link CombatSimulator}): each round the attacker's surviving
 * units roll first in input order (each unit's dice consecutively), then the defender's. Every
 * test also asserts the script was fully consumed, which pins down exactly which units were
 * alive and rolling in every round.
 */
class CombatSimulatorScriptedTest {

    private static SimUnit unit(int dice, int hitsOn, boolean sustain, double cost) {
        return new SimUnit(dice, hitsOn, sustain, cost);
    }

    @Test
    void attackerKillsDefenderInOneRound() {
        List<SimUnit> attacker = List.of(unit(1, 8, false, 2));
        List<SimUnit> defender = List.of(unit(1, 8, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(8, 7); // attacker hits, defender misses

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 1, rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, result.defenderWins());
        assertEquals(0, result.draws());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void mutualEliminationInSameRoundIsDraw() {
        List<SimUnit> attacker = List.of(unit(1, 8, false, 2));
        List<SimUnit> defender = List.of(unit(1, 8, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(9, 9); // both hit

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 1, rng);

        assertEquals(1, result.draws());
        assertEquals(0, result.attackerWins());
        assertEquals(0, result.defenderWins());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void battleContinuesThroughMissedRounds() {
        List<SimUnit> attacker = List.of(unit(1, 8, false, 2));
        List<SimUnit> defender = List.of(unit(1, 8, false, 2));
        // Round 1: both miss. Round 2: attacker hits, defender misses.
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(1, 1, 10, 1);

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 1, rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    @Test
    void sustainAbsorbsHitBeforeAnyUnitDies() {
        // Attacker: two units so the defender's later hit visibly kills the cheapest one.
        List<SimUnit> attacker = List.of(unit(1, 5, false, 1), unit(1, 5, false, 3));
        // Defender: a cheap fighter and a sustaining dreadnought. Round 1's single hit must be
        // sustained by the dreadnought, NOT kill the fighter — proven in round 2, where the
        // still-alive fighter both consumes a scripted die and scores the hit that kills the
        // cheap attacker unit. A kill-first engine would consume fewer dice and lose no attacker.
        List<SimUnit> defender = List.of(unit(1, 9, false, 0.5), unit(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, // round 1 attacker: hit, miss -> 1 hit on defender
                1, 1, // round 1 defender: fighter miss, dread miss
                10, 10, // round 2 attacker: 2 hits -> kills fighter and damaged dread
                9, 1); // round 2 defender: fighter hits (proves it survived round 1), dread misses

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts()); // cheap attacker died
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void preDamagedSustainerCannotSustainAndDiesFirstAmongEquals() {
        List<SimUnit> attacker = List.of(unit(2, 8, false, 2));
        // Two identical dreadnoughts, the first one seeded as already damaged (sustain spent).
        List<SimUnit> defender = List.of(new SimUnit(1, 5, true, true, 4), new SimUnit(1, 5, true, false, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                8, 8, // round 1 attacker: 2 hits -> fresh dread sustains, damaged dread dies
                1, 1, // round 1 defender: both dreads miss
                8, 1, // round 2 attacker: 1 hit -> kills the now-damaged survivor
                1); // round 2 defender: exactly ONE die left, proving one dread died in round 1

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void hitsKillCheapestUnitFirstRegardlessOfInputOrder() {
        // Expensive unit listed FIRST: input order must not drive assignment.
        List<SimUnit> defender = List.of(unit(1, 5, false, 5), unit(2, 9, false, 1));
        List<SimUnit> attacker = List.of(unit(1, 6, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // round 1 attacker: hit -> must kill the cheap 2-dice unit
                1, 1, 1, // round 1 defender: expensive misses, cheap misses twice
                1, // round 2 attacker: miss
                6); // round 2 defender: exactly ONE die left (the expensive unit), which hits on 5
        // If the engine killed the expensive unit instead, round 2's defender would roll two
        // dice (face 6 misses on 9) and exhaust the script.

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 1, rng);

        assertEquals(1, result.defenderWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.defenderSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void sustainIsUsedOnHighestCostSustainerFirst() {
        // Sustain order among sustainers does not change Milestone 1 outcomes (damage does not
        // alter behavior and kill order is cost-based), so assert the heuristic directly on the
        // package-private assignment state.
        SimUnit dread = unit(1, 5, true, 4);
        SimUnit warSun = unit(3, 3, true, 12);
        CombatSimulator.SideState side = new CombatSimulator.SideState(List.of(dread, warSun));

        side.assignHits(1);
        assertEquals(2, side.hp(0), "dreadnought must be untouched");
        assertEquals(1, side.hp(1), "war sun (highest cost) must sustain first");
        assertEquals(2, side.alive());

        side.assignHits(1);
        assertEquals(1, side.hp(0), "dreadnought sustains second");
        assertEquals(2, side.alive());

        side.assignHits(1);
        assertEquals(0, side.hp(0), "with no sustains left, the cheapest unit dies first");
        assertEquals(1, side.hp(1));
        assertEquals(1, side.alive());
    }

    @Test
    void excessHitsAreDiscarded() {
        CombatSimulator.SideState side =
                new CombatSimulator.SideState(List.of(unit(1, 9, false, 0.5), unit(1, 5, true, 4)));
        side.assignHits(10); // far more than the side can absorb
        assertEquals(0, side.alive());
        assertEquals(0, side.hp(0));
        assertEquals(0, side.hp(1));

        // End to end: 3 attacker hits against a single fighter simply end the battle.
        List<SimUnit> attacker = List.of(unit(3, 3, true, 12));
        List<SimUnit> defender = List.of(unit(1, 9, false, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(3, 10, 5, 8); // 3 hits vs miss

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void sustainersDyingTogetherInLaterRoundIsDraw() {
        List<SimUnit> attacker = List.of(unit(1, 5, true, 4));
        List<SimUnit> defender = List.of(unit(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                5, 5, // round 1: both hit, both sustain
                10, 10); // round 2: both hit, both die

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 1, rng);

        assertEquals(1, result.draws());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void emptySidesResolveWithoutRollingAnyDice() {
        SimUnit fighter = unit(1, 9, false, 0.5);
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator();

        CombatSimResult defenderWins = CombatSimulator.simulate(List.of(), List.of(fighter), 1, rng);
        assertEquals(1, defenderWins.defenderWins());
        assertArrayEquals(new int[] {1}, defenderWins.attackerSurvivorCounts());
        assertArrayEquals(new int[] {0, 1}, defenderWins.defenderSurvivorCounts());

        CombatSimResult attackerWins = CombatSimulator.simulate(List.of(fighter), List.of(), 1, rng);
        assertEquals(1, attackerWins.attackerWins());

        CombatSimResult bothEmpty = CombatSimulator.simulate(List.of(), List.of(), 1, rng);
        assertEquals(1, bothEmpty.draws());

        assertEquals(0, rng.remaining());
    }

    @Test
    void stalemateWhereNeitherSideCanHitIsDrawWithSurvivors() {
        // Zero-dice units on both sides: the battle can never end, so it scores as a draw with
        // both sides' survivors intact, and no dice are rolled.
        List<SimUnit> attacker = List.of(unit(0, 5, false, 1));
        List<SimUnit> defender = List.of(unit(1, 11, false, 1)); // rolls a die that can never hit
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator();

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 1, rng);

        assertEquals(1, result.draws());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {0, 1}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void firstRoundThresholdAppliesOnlyToRoundOne() {
        // Attacker hits on 5 in round 1 (declared ONE_ROUND modifier) but on 7 afterwards.
        List<SimUnit> attacker = List.of(new SimUnit(1, 7, 5, false, false, false, true, 2));
        List<SimUnit> defender = List.of(unit(1, 8, false, 1), unit(1, 8, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                6, // round 1 attacker: face 6 HITS against the first-round threshold 5
                1, 1, // round 1 defender: both miss; the cheap defender dies to the hit
                6, // round 2 attacker: the SAME face 6 now MISSES against the steady 7
                8); // round 2 defender: one die left (proving the round-1 kill), hits on 8

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 1, rng);

        assertEquals(1, result.defenderWins());
        assertEquals(0, result.attackerWins());
        assertEquals(0, result.draws());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {0, 1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void roundOneOnlyCapableFleetRollsExactlyOneRoundThenStalemates() {
        // Synthetic: the attacker can hit ONLY in round 1 (steady 11), the defender never. The
        // engine must roll exactly one combat round — assigning its hit — and then terminate as
        // a stalemate draw with both sides' survivors, never hang and never skip round 1.
        List<SimUnit> attacker = List.of(new SimUnit(1, 11, 6, false, false, false, true, 2));
        List<SimUnit> defender = List.of(unit(1, 11, false, 1), unit(1, 11, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // round 1 attacker: hits against the first-round threshold 6
                1, 1); // round 1 defender: both roll their (never-hitting) dice

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 1, rng);

        assertEquals(1, result.draws());
        assertEquals(0, result.attackerWins());
        assertEquals(0, result.defenderWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {0, 1, 0}, result.defenderSurvivorCounts()); // cheap unit died in round 1
        assertEquals(0, rng.remaining()); // exactly one round was rolled
    }

    @Test
    void perIterationStateIsFullyReset() {
        List<SimUnit> attacker = List.of(unit(1, 8, false, 2));
        List<SimUnit> defender = List.of(unit(1, 8, false, 2));
        // Iteration 1: attacker hits / defender misses. Iteration 2: the reverse.
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(8, 7, 7, 8);

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, 2, rng);

        assertEquals(2, result.iterations());
        assertEquals(1, result.attackerWins());
        assertEquals(1, result.defenderWins());
        assertEquals(0, result.draws());
        assertArrayEquals(new int[] {1, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 1}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void invalidInputsAreRejected() {
        List<SimUnit> fleet = List.of(unit(1, 8, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator();

        assertThrows(IllegalArgumentException.class, () -> CombatSimulator.simulate(fleet, fleet, 0, rng));
        assertThrows(IllegalArgumentException.class, () -> unit(-1, 8, false, 2));
        assertThrows(IllegalArgumentException.class, () -> unit(1, 0, false, 2));
        assertThrows(IllegalArgumentException.class, () -> unit(1, 12, false, 2));
    }
}
