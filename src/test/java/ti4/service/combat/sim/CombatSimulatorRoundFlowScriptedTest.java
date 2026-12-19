package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Scripted-dice tests for the Milestone 7 round-flow families: the start-of-combat block
 * (Assault Cannon, Impulse Core, injected StartOfCombatHits, START_OF_COMBAT volleys under
 * COMBAT_ALL) and the repair family (Duranium Armor, Emergency Repairs, the repair round cap).
 * Conventions follow {@link CombatSimulatorEffectScriptedTest}: every test asserts exact end
 * states and full script consumption, which pins the RNG contract — the start-of-combat effects
 * and repairs consume zero dice, so only combat and volley dice may appear in a script — and
 * every battle runs through the public {@code simulate} overload, exercising the
 * {@code hasHookContent} dispatch (including the volley terms: a START_OF_COMBAT-phase volley
 * with no other hook content must force the hooked loop by itself).
 */
class CombatSimulatorRoundFlowScriptedTest {

    private static SimUnit ship(int dice, int hitsOn, boolean sustain, double cost) {
        return new SimUnit(dice, hitsOn, sustain, cost);
    }

    private static SimUnit damagedShip(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, hitsOn, true, true, false, true, cost);
    }

    private static SimUnit fighter(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, false, false, true, true, cost);
    }

    private static SimSideEffects effects(SimEffect... effects) {
        return new SimSideEffects(List.of(effects), SustainPolicy.RISK_DIRECT_HIT);
    }

    private static CombatSimResult run(
            List<SimUnit> attacker,
            List<SimUnit> defender,
            List<SimVolley> volleys,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects,
            ScriptedRandomGenerator rng) {
        return CombatSimulator.simulate(attacker, defender, volleys, attackerEffects, defenderEffects, 1, rng);
    }

    // ------------------------------------------------------------------
    // Assault Cannon
    // ------------------------------------------------------------------

    @Test
    void assaultCannonDestroysTheCheapestNonFighterShipBeforeRoundOne() {
        // The defender's destroyer (cost 1) is its cheapest non-fighter ship, so Assault Cannon
        // destroys it outright before round 1 — not the cheaper fighter (cost 0.5). The
        // defender's round-1 roll is the fighter's 2 dice; a fighter victim would leave the
        // destroyer's single die and desync the script.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(fighter(2, 9, 0.5), ship(1, 9, false, 1));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // round 1 attacker: hit -> kills the fighter (cheapest survivor)
                1, 1); // round 1 defender: the fighter's 2 dice miss

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.AssaultCannon()), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void assaultCannonIsANoOpAgainstAFighterOnlyFleet() {
        // No non-fighter ship to destroy: the effect fizzles and both fighters fight round 1.
        // A buggy fighter kill would leave one fighter die unconsumed.
        List<SimUnit> attacker = List.of(ship(3, 3, false, 12));
        List<SimUnit> defender = List.of(fighter(1, 9, 0.5), fighter(1, 9, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, 1, // round 1 attacker: 2 hits -> both fighters die
                1, 1); // round 1 defender: both fighters roll and miss

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.AssaultCannon()), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void attackerAssaultCannonResolvesBeforeTheDefenders() {
        // Both sides hold Assault Cannon and each fields a single cruiser. The attacker's
        // resolves first, destroying the defender's only unit — combat is over the moment a side
        // empties, so the defender's Assault Cannon never fires and the attacker wins without a
        // single die. Reversed (or simultaneous) resolution would produce a both-dead draw.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator();

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                effects(new SimEffect.AssaultCannon()),
                effects(new SimEffect.AssaultCannon()),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // Impulse Core
    // ------------------------------------------------------------------

    @Test
    void impulseCoreSacrificesADamagedSustainerOverACheaperFreshOne() {
        // The attacker's damaged dreadnought (cost 4, 2 dice) is preferred over the cheaper
        // fresh sustainer (cost 2, 1 die): damaged-first beats cheapest-first across the damage
        // divide. The sacrifice's linked hit is sustained by the defender's dreadnought, and the
        // attacker's round-1 roll is the surviving sustainer's single die — sacrificing the
        // cheap unit instead would roll the damaged dreadnought's 2 dice and desync.
        List<SimUnit> attacker = List.of(damagedShip(2, 7, 4), ship(1, 7, true, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // round 1 attacker: the surviving cost-2 sustainer hits
                1); // round 1 defender: the damaged dreadnought misses and dies

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.ImpulseCore()), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void impulseCoreIsANoOpWithoutASustainer() {
        // No sustainer to sacrifice: no sacrifice AND no hit — the defender enters round 1
        // untouched. A buggy unconditional hit would kill the defender's cruiser before any
        // combat die.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // round 1 attacker: hit
                1); // round 1 defender: miss

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.ImpulseCore()), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // StartOfCombatHits
    // ------------------------------------------------------------------

    @Test
    void startOfCombatHitsAssignNonFighterFirst() {
        // With nonFighterFirst, the injected hit must kill the cruiser (cost 2) even though the
        // fighter (cost 0.5) is cheaper. The defender's round-1 roll is the fighter's 2 dice.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(fighter(2, 9, 0.5), ship(1, 7, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // round 1 attacker: hit -> kills the fighter
                1, 1); // round 1 defender: the fighter's 2 dice miss

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                effects(new SimEffect.StartOfCombatHits(1, true)),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void startOfCombatHitsSpendNoCancellationPlays() {
        // Shields Holding is a combat-round card: the 2 injected start-of-combat hits must reach
        // the dreadnought raw (sustain one, die to the other) with the copy unspent — ending the
        // battle before a single die. A buggy engine cancelling them would keep the dreadnought
        // alive into a combat round and run off the empty script.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator();

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                effects(new SimEffect.StartOfCombatHits(2, false)),
                effects(new SimEffect.ShieldsHolding(1)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void directHitFiresOnAStartOfCombatSustain() {
        // The injected hit is sustained by the defender's highest-cost sustainer, which stamps
        // the assignment pass — so the attacker's Direct Hit charge destroys it before round 1.
        // The defender's round-1 roll is the escort cruiser's single die.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4), ship(1, 7, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // round 1 attacker: hit -> kills the escort cruiser
                1); // round 1 defender: the escort's single die misses

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                effects(new SimEffect.StartOfCombatHits(1, false), new SimEffect.DirectHit(1)),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void magenOmegaMachineryInjectsAHitInGroundCombat() {
        // Magen Defense Grid Omega's engine shape — the defender declaring
        // StartOfCombatHits(1, false) — with ground synthetics (non-ship units): the injected
        // hit lands through the standard sustain-capable assignment, so the invading mech
        // sustains it and lives to win round 1.
        List<SimUnit> attacker = List.of(new SimUnit(1, 6, 6, true, false, false, false, 2, 0));
        List<SimUnit> defender = List.of(new SimUnit(1, 8, 8, false, false, false, false, 0.5, 0));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // round 1 attacker: the damaged mech hits -> the infantry dies
                1); // round 1 defender: the infantry misses

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                SimSideEffects.NONE,
                effects(new SimEffect.StartOfCombatHits(1, false)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // START_OF_COMBAT volleys (COMBAT_ALL assignment)
    // ------------------------------------------------------------------

    @Test
    void startOfCombatVolleyHitsCanBeSustainedWithNonEuclidean() {
        // COMBAT_ALL volley assignment is fully sustain-capable: both volley hits are absorbed
        // by a single Non-Euclidean sustain, so the dreadnought enters round 1 damaged but
        // alive. Without sustain (or without NES) it would die during the volley and no combat
        // die would ever roll.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.START_OF_COMBAT, false, SimAssignmentPolicy.COMBAT_ALL, List.of(new SimVolleyUnit(2, 6, -1))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, // START_OF_COMBAT volley: 2 hits -> one NES sustain cancels both
                10, // round 1 attacker: hit -> kills the damaged dreadnought
                1); // round 1 defender: the dreadnought is alive to miss

        CombatSimResult result =
                run(attacker, defender, volleys, SimSideEffects.NONE, effects(new SimEffect.NonEuclidean()), rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    @Test
    void startOfCombatVolleyHitsSpendNoCancellationPlaysAndFeedDirectHit() {
        // The volley hit must NOT be cancelled by the defender's Shields Holding (combat-round
        // card): the dreadnought sustains it, and the attacker's Direct Hit charge destroys the
        // just-sustained ship — the battle ends on the volley's single die. A cancelling engine
        // would leave the dreadnought fresh and roll combat dice the script does not have.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.START_OF_COMBAT, false, SimAssignmentPolicy.COMBAT_ALL, List.of(new SimVolleyUnit(1, 6, -1))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(10); // the volley hits

        CombatSimResult result = run(
                attacker,
                defender,
                volleys,
                effects(new SimEffect.DirectHit(1)),
                effects(new SimEffect.ShieldsHolding(1)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void startOfCombatVolleyBoundShooterSilencedByOpenerCasualty() {
        // No declared effects at all: the START_OF_COMBAT volley alone forces the hooked loop.
        // The attacker's Space Cannon kills the defender's destroyer — the unit carrying the
        // 3-die START_OF_COMBAT volley — so that volley rolls nothing (the Ambush pattern:
        // opener casualties silence bound shooters).
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2), ship(1, 9, false, 1));
        List<SimVolley> volleys = List.of(
                new SimVolley(
                        SimPhase.SPACE_CANNON_OFFENSE,
                        false,
                        SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                        List.of(new SimVolleyUnit(1, 6, -1))),
                new SimVolley(
                        SimPhase.START_OF_COMBAT,
                        true,
                        SimAssignmentPolicy.COMBAT_ALL,
                        List.of(new SimVolleyUnit(3, 7, 1))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // Space Cannon: hit -> kills the destroyer (cheapest ship), silencing its volley
                10, // round 1 attacker: hit -> kills the defender's cruiser
                1); // round 1 defender: the cruiser misses

        CombatSimResult result = run(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    @Test
    void startOfCombatVolleyFiresAfterOpenersWhenItsShooterSurvives() {
        // The positive twin: the Space Cannon misses, so the destroyer lives to fire its 3-die
        // START_OF_COMBAT volley at the attacker, whose lone cruiser dies to the single hit
        // (COMBAT_ALL: no sustainer, cheapest-first kill) before any combat round.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2), ship(1, 9, false, 1));
        List<SimVolley> volleys = List.of(
                new SimVolley(
                        SimPhase.SPACE_CANNON_OFFENSE,
                        false,
                        SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                        List.of(new SimVolleyUnit(1, 6, -1))),
                new SimVolley(
                        SimPhase.START_OF_COMBAT,
                        true,
                        SimAssignmentPolicy.COMBAT_ALL,
                        List.of(new SimVolleyUnit(3, 7, 1))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, // Space Cannon misses: the destroyer survives
                10, 1, 1); // START_OF_COMBAT volley: 1 hit -> kills the attacker's cruiser

        CombatSimResult result = run(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.defenderWins());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {0, 0, 1}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // Duranium Armor
    // ------------------------------------------------------------------

    @Test
    void duraniumRepairsTheHighestCostDamagedUnitProvenByDirectHit() {
        // Both defenders start damaged. Round 1 has no hits, so Duranium repairs the
        // HIGHEST-cost damaged unit: the flagship (cost 8), not the sustainer cruiser (cost 2).
        // Round 2's hit is then sustained by the flagship and the attacker's Direct Hit charge
        // destroys it — leaving the cruiser, which Duranium repairs at that round's end
        // (it did not just sustain), to sustain round 3's hit and die in round 4. Had the
        // cruiser been repaired first, Direct Hit would have taken IT in round 2 and the
        // surviving flagship's 2 dice would desync round 3.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(damagedShip(1, 7, 2), damagedShip(2, 7, 8));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, 1, 1, // round 1: everyone misses; Duranium repairs the flagship
                10, 1, 1, 1, // round 2: hit -> flagship sustains, Direct Hit destroys it
                10, 1, // round 3: hit -> the repaired cruiser sustains it
                10, 1); // round 4: hit -> the cruiser (just sustained in r3, unrepaired) dies
        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                effects(new SimEffect.DirectHit(1)),
                effects(new SimEffect.DuraniumArmor()),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void duraniumSkipsTheUnitThatJustSustained() {
        // The dreadnought sustains round 1's hit, so Duranium may NOT repair it at that round's
        // end — round 2's hit kills it. A repairing engine would keep it alive and run off the
        // script.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, // round 1: hit -> the dreadnought sustains; no repair (just sustained)
                10, 1); // round 2: hit -> the damaged dreadnought dies

        CombatSimResult result =
                run(attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.DuraniumArmor()), rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    @Test
    void duraniumRepairsEvenInARoundWithNoIncomingHits() {
        // The defender's dreadnought starts damaged. Round 1 produces no hits at all, and
        // Duranium still repairs it at that round's end — so it sustains round 2's hit and dies
        // only in round 3. Without the quiet-round repair it would die in round 2 and leave
        // dice unconsumed.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(damagedShip(1, 7, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, // round 1: both miss; Duranium repairs the damaged dreadnought
                10, 1, // round 2: hit -> the repaired dreadnought sustains
                10, 1); // round 3: hit -> the (just-sustained in r2, unrepaired) dreadnought dies

        CombatSimResult result =
                run(attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.DuraniumArmor()), rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // Emergency Repairs
    // ------------------------------------------------------------------

    @Test
    void emergencyRepairsFiresPreRoundOneOnAStartsDamagedFleet() {
        // Both defending dreadnoughts start damaged, so Emergency Repairs fires at combat start
        // and repairs BOTH — they sustain round 1's two hits and die only to round 2's three.
        // Without the pre-round-1 firing, round 1's hits would kill them both outright.
        List<SimUnit> attacker = List.of(ship(3, 3, false, 12));
        List<SimUnit> defender = List.of(damagedShip(1, 7, 4), damagedShip(1, 7, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, 1, // round 1 attacker: 2 hits -> both repaired dreadnoughts sustain
                1, 1, // round 1 defender: both miss
                10, 10, 10, // round 2 attacker: 3 hits -> both damaged dreadnoughts die
                1, 1); // round 2 defender: both roll before dying, both miss

        CombatSimResult result =
                run(attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.EmergencyRepairs()), rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void emergencyRepairsFiresOnlyOnce() {
        // The play is spent at combat start on the starts-damaged dreadnought. When the
        // dreadnought is damaged AGAIN by sustaining round 1's hit, the spent play may not
        // re-fire at the round's end — round 2's hit kills it.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(damagedShip(1, 7, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, // round 1: hit -> the repaired dreadnought sustains; no second firing
                10, 1); // round 2: hit -> the damaged dreadnought dies

        CombatSimResult result =
                run(attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.EmergencyRepairs()), rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    @Test
    void emergencyRepairsWaitsForTheFirstDamagedMoment() {
        // A fresh fleet has nothing to repair at combat start, so the play is NOT spent there:
        // it fires at the end of round 1 (the first moment with a damaged unit), repairing the
        // dreadnought that just sustained — Emergency Repairs, unlike Duranium, repairs
        // just-sustained units too. The dreadnought sustains again in round 2 and dies in
        // round 3.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, // round 1: hit -> sustain; Emergency Repairs fires at the round's end
                10, 1, // round 2: hit -> the repaired dreadnought sustains again
                10, 1); // round 3: hit -> the damaged dreadnought dies

        CombatSimResult result =
                run(attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.EmergencyRepairs()), rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // Repair round cap
    // ------------------------------------------------------------------

    @Test
    void immortalDuraniumFleetTerminatesAsADrawAtTheRoundCap() {
        // A genuinely unkillable configuration: two 0-dice Duranium+NES dreadnoughts against an
        // opponent capped at 2 hits per round. Each round one fresh sustain (NES) absorbs both
        // possible hits, and Duranium repairs the previous round's sustainer — the defender can
        // never lose a unit, and with 0 dice it can never win. The hooked loop must terminate
        // at REPAIR_ROUND_CAP and score the battle through the ordinary terminal logic: a draw
        // with all units standing on both sides.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(
                new SimUnit(0, 11, 11, true, false, false, true, 4),
                new SimUnit(0, 11, 11, true, false, false, true, 4));
        int iterations = 3;

        CombatSimResult result = CombatSimulator.simulate(
                attacker,
                defender,
                List.of(),
                SimSideEffects.NONE,
                new SimSideEffects(
                        List.of(new SimEffect.NonEuclidean(), new SimEffect.DuraniumArmor()),
                        SustainPolicy.RISK_DIRECT_HIT),
                iterations,
                new SplittableRandom(0xCAB0CAB0L));

        assertEquals(iterations, result.draws());
        assertEquals(0, result.attackerWins());
        assertEquals(0, result.defenderWins());
        assertArrayEquals(new int[] {0, 0, iterations}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {0, 0, iterations}, result.defenderSurvivorCounts());
    }
}
