package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Scripted-dice tests for the Milestone 7 on-death, on-sustain, and end-of-round families:
 * Courageous to the End, SustainRetaliation (Reflective Shielding, the Sardakk mech's ground
 * machinery), HitReprisal (Valkyrie Particle Weave, ground), and Devotion — including the chains
 * between them and the earlier families. Conventions follow
 * {@link CombatSimulatorEffectScriptedTest}: exact end states, full script consumption. The dice
 * contract extends here: a Courageous resolution consumes exactly 2 dice, rolled after the
 * round's assignment (attacker-side triggers before defender-side), or exactly 0 when the
 * resolving side's opponent is already empty; retaliation, reprisal and Devotion consume none.
 */
class CombatSimulatorDeathTriggerScriptedTest {

    private static SimUnit ship(int dice, int hitsOn, boolean sustain, double cost) {
        return new SimUnit(dice, hitsOn, sustain, cost);
    }

    private static SimUnit taggedShip(int dice, int hitsOn, boolean sustain, double cost, int tags) {
        return new SimUnit(dice, hitsOn, hitsOn, sustain, false, false, true, cost, tags);
    }

    private static SimUnit fighter(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, false, false, true, true, cost);
    }

    private static SimUnit ground(int dice, int hitsOn, boolean sustain, double cost, int tags) {
        return new SimUnit(dice, hitsOn, hitsOn, sustain, false, false, false, cost, tags);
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
    // Courageous to the End
    // ------------------------------------------------------------------

    @Test
    void courageousForceKillDestroysThroughSustain() {
        // The attacker's destroyer dies to round 1's assignment, queueing Courageous at the
        // destroyer's threshold (9). The 2 avenging dice roll AFTER the assignment: one hit
        // force-destroys the defender's dreadnought outright — "must destroy", its fresh Sustain
        // Damage notwithstanding — ending the battle.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(1, 9, false, 1));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, // round 1 attacker: cruiser and destroyer miss
                10, // round 1 defender: hit -> kills the destroyer (cheapest)
                10, 1); // Courageous: one hit at threshold 9 -> the dreadnought dies unsustained

        CombatSimResult result = run(
                attacker, defender, List.of(), effects(new SimEffect.CourageousToTheEnd()), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void courageousDiceUseTheDeadShipsSteadyThreshold() {
        // The dead destroyer hits on 9, so Courageous faces of 8 MISS. An engine rolling at the
        // surviving cruiser's threshold (7) would score two force-kills and end the battle in
        // round 1 with the later dice unconsumed.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(1, 9, false, 1));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, 10, // round 1: attacker misses; the defender's hit kills the destroyer
                8, 8, // Courageous: both dice miss at the destroyer's threshold of 9
                10, 1, // round 2: hit -> the dreadnought sustains
                10, 1); // round 3: hit -> the damaged dreadnought dies

        CombatSimResult result = run(
                attacker, defender, List.of(), effects(new SimEffect.CourageousToTheEnd()), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    @Test
    void openerDeathsDoNotTriggerOrConsumeCourageous() {
        // The Space Cannon volley kills the attacker's destroyer at round 0: NO Courageous dice
        // (opener deaths are not combat-round deaths) and the once-per-battle play stays
        // available — round 1's cruiser death then triggers it, and its force-kill destroys the
        // sustaining dreadnought for a mutual-annihilation draw.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(1, 9, false, 1));
        List<SimUnit> defender = List.of(ship(2, 5, true, 4));
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.SPACE_CANNON_OFFENSE,
                true,
                SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                List.of(new SimVolleyUnit(1, 6, -1))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // Space Cannon: hit -> kills the destroyer; no Courageous dice follow
                1, // round 1 attacker: the cruiser misses
                10, 1, // round 1 defender: one hit -> kills the cruiser, queueing Courageous
                10, 1); // Courageous: one hit -> force-destroys the dreadnought

        CombatSimResult result =
                run(attacker, defender, volleys, effects(new SimEffect.CourageousToTheEnd()), SimSideEffects.NONE, rng);

        assertEquals(1, result.draws());
        assertArrayEquals(new int[] {1, 0, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void courageousFiresOnlyOnce() {
        // Round 1's destroyer death triggers Courageous (both dice miss). Round 2's cruiser
        // death may NOT re-trigger it: no dice between rounds 2 and 3. The war sun then finishes
        // the attacker in round 3.
        List<SimUnit> attacker = List.of(ship(1, 9, false, 1), ship(1, 7, false, 2), ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(3, 3, true, 12));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, 1, // round 1 attacker: all miss
                10, 1, 1, // round 1 defender: one hit -> kills the destroyer
                1, 1, // Courageous: both dice miss
                1, 1, // round 2 attacker: both cruisers miss
                10, 1, 1, // round 2 defender: one hit -> kills a cruiser; NO Courageous dice
                10, // round 3 attacker: the last cruiser hits -> the war sun sustains
                10, 1, 1); // round 3 defender: one hit -> kills the last cruiser

        CombatSimResult result = run(
                attacker, defender, List.of(), effects(new SimEffect.CourageousToTheEnd()), SimSideEffects.NONE, rng);

        assertEquals(1, result.defenderWins());
        assertArrayEquals(new int[] {1, 0, 0, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {0, 1}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void courageousSkipsRollingWhenTheOpponentIsWiped() {
        // Mutual annihilation in round 1: the attacker's cruiser death queues Courageous, but at
        // resolution the defender is already empty — the roll is skipped entirely, keeping dice
        // consumption deterministic at 0.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(10, 10); // both hit, both die

        CombatSimResult result = run(
                attacker, defender, List.of(), effects(new SimEffect.CourageousToTheEnd()), SimSideEffects.NONE, rng);

        assertEquals(1, result.draws());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // SustainRetaliation (Reflective Shielding, Sardakk mech machinery)
    // ------------------------------------------------------------------

    @Test
    void reflectiveShieldingRetaliatesTwoHitsOnTheFirstSustain() {
        // The defender's dreadnought sustains round 1's hit, queueing Reflective Shielding's 2
        // hits. They resolve after the assignment through the standard (sustain-capable,
        // no-cancel) path: the attacker has no sustainers, so both fighters die — having already
        // rolled their round-1 dice, which pins the post-assignment timing.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), fighter(1, 9, 0.5), fighter(1, 9, 0.5));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, 1, // round 1 attacker: one hit; the fighters roll before they die
                1, // round 1 defender: miss; the dreadnought sustains -> 2 hits back
                10, // round 2 attacker: only the cruiser is left; hit -> kills the dreadnought
                1); // round 2 defender: the damaged dreadnought misses

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                SimSideEffects.NONE,
                effects(new SimEffect.SustainRetaliation(2, 1, 0)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0, 0}, result.attackerSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void reflectiveShieldingRespectsItsSingleUse() {
        // Round 1's sustain spends the single use (2 hits kill both fighters). Round 2's sustain
        // by the second dreadnought may NOT retaliate again — the cruiser survives to grind both
        // dreadnoughts down in rounds 3 and 4. A re-triggering engine would kill the cruiser in
        // round 2 and leave 5 dice unconsumed.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), fighter(1, 9, 0.5), fighter(1, 9, 0.5));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4), ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, 1, 1, 1, // round 1: hit -> first dreadnought sustains -> both fighters die
                10, 1, 1, // round 2: hit -> second dreadnought sustains; no retaliation
                10, 1, 1, // round 3: hit -> kills the first damaged dreadnought
                10, 1); // round 4: hit -> kills the second

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                SimSideEffects.NONE,
                effects(new SimEffect.SustainRetaliation(2, 1, 0)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void sardakkMechRetaliationTriggersOnlyOnTaggedSustains() {
        // Ground machinery: SustainRetaliation(1, MAX, MECH). Round 1's two hits are sustained
        // by the MECH-tagged mech AND the untagged shielded infantry — only the mech's sustain
        // retaliates (1 hit, killing the attacker's cheap infantry). An engine ignoring the tag
        // mask would send 2 hits and wipe the attacker.
        List<SimUnit> attacker = List.of(ground(2, 8, false, 1, 0), ground(1, 8, false, 0.5, 0));
        List<SimUnit> defender = List.of(ground(1, 6, true, 2, SimUnitTags.MECH), ground(1, 8, true, 1, 0));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, 1, // round 1 attacker: 2 hits -> both defenders sustain
                1, 1, // round 1 defender: both miss; the mech's sustain sends 1 hit back
                10, 10, // round 2 attacker: 2 hits -> both damaged defenders die
                1, 1); // round 2 defender: both roll before dying

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                SimSideEffects.NONE,
                effects(new SimEffect.SustainRetaliation(1, Integer.MAX_VALUE, SimUnitTags.MECH)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // HitReprisal (Valkyrie Particle Weave machinery)
    // ------------------------------------------------------------------

    @Test
    void hitReprisalOnlyFiresWhenTheOpponentHitsThatRound() {
        // Ground machinery: the defender holds HitReprisal(1). Round 1 has no attacker hits, so
        // no reprisal — an unconditional reprisal would kill the cheap infantry a round early
        // and desync. Round 2's attacker hits trigger it: the defender's outgoing pool becomes
        // 0 rolled + 1 reprisal, killing the cheap infantry even as the defender itself dies.
        List<SimUnit> attacker = List.of(ground(2, 8, false, 1, 0), ground(1, 8, false, 0.5, 0));
        List<SimUnit> defender = List.of(ground(1, 10, false, 1, 0));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, 1, // round 1 attacker: no hits
                1, // round 1 defender: miss; no reprisal
                10, 10, 1, // round 2 attacker: 2 hits -> the defender dies
                1); // round 2 defender: miss, plus the reprisal hit -> the cheap infantry dies

        CombatSimResult result =
                run(attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.HitReprisal(1)), rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // Devotion
    // ------------------------------------------------------------------

    @Test
    void devotionSacrificesTheCheapestFodderForASustainableHit() {
        // At round 1's end the attacker sacrifices its cheapest DEVOTION_FODDER unit — the
        // destroyer (cost 1, 2 dice), not the cruiser (cost 2, 1 die) — and the produced hit is
        // sustained by the defender's dreadnought. Round 2's attacker roll is the cruiser's
        // single die, pinning the sacrifice choice.
        List<SimUnit> attacker = List.of(
                taggedShip(1, 7, false, 2, SimUnitTags.DEVOTION_FODDER),
                taggedShip(2, 9, false, 1, SimUnitTags.DEVOTION_FODDER));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, 1, // round 1 attacker: all miss
                1, // round 1 defender: miss; Devotion then sacrifices the destroyer for 1 hit
                10, // round 2 attacker: the cruiser hits -> the damaged dreadnought dies
                1); // round 2 defender: miss

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.Devotion()), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void devotionResolvesBeforeDuraniumAtRoundEnd() {
        // End-of-round order: Devotion, THEN repairs. The Devotion hit is sustained by the
        // defender's fresh cost-4 dreadnought — stamping it as just-sustained — and only then
        // does Duranium run, repairing the starts-damaged cost-8 dreadnought. With the order
        // reversed, Duranium would repair the cost-8 first, the Devotion hit would re-damage it,
        // and Duranium would repair it AGAIN at round 2's end — surviving round 3 and running
        // off the script.
        List<SimUnit> attacker =
                List.of(ship(3, 3, false, 12), taggedShip(1, 9, false, 1, SimUnitTags.DEVOTION_FODDER));
        List<SimUnit> defender = List.of(new SimUnit(1, 7, 7, true, true, false, true, 8), ship(1, 7, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1,
                1,
                1,
                1,
                1,
                1, // round 1: everyone misses; Devotion damages the cost-4,
                // Duranium repairs the cost-8
                10,
                10,
                1,
                1,
                1, // round 2: 2 hits -> the cost-8 sustains one, the cost-4 dies
                10,
                1,
                1,
                1); // round 3: hit -> the (just-sustained, unrepaired) cost-8 dies

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                effects(new SimEffect.Devotion()),
                effects(new SimEffect.DuraniumArmor()),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void devotionIsANoOpWithoutFodder() {
        // No DEVOTION_FODDER unit: nothing is sacrificed and no hit is produced.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, // round 1: both miss; Devotion finds no fodder
                10, 1); // round 2: hit -> the defender dies

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.Devotion()), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void devotionSacrificeDoesNotTriggerOwnCourageous() {
        // The Devotion sacrifice is a self-sacrifice: the attacker's own destroyer dying at the
        // round's end must NOT queue the attacker's Courageous — no avenging dice appear between
        // rounds 1 and 2.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), taggedShip(1, 9, false, 1, SimUnitTags.DEVOTION_FODDER));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, 1, // round 1: everyone misses; Devotion's hit is sustained; no Courageous
                10, 1); // round 2: hit -> the damaged dreadnought dies

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                effects(new SimEffect.Devotion(), new SimEffect.CourageousToTheEnd()),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // Chains
    // ------------------------------------------------------------------

    @Test
    void directHitKillTriggersTheVictimsCourageous() {
        // The defender's dreadnought sustains and is destroyed by the attacker's Direct Hit — a
        // combat-round death through the funnel, so the DEFENDER's Courageous triggers at the
        // dreadnought's threshold (5): one avenging hit force-destroys the attacker's only
        // cruiser, winning the battle for the defender.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4), ship(1, 7, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // round 1 attacker: hit -> the dreadnought sustains and is Direct Hit
                1, 1, // round 1 defender: both miss
                10, 1); // Courageous: one hit -> force-destroys the attacker's cruiser

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                effects(new SimEffect.DirectHit(1)),
                effects(new SimEffect.CourageousToTheEnd()),
                rng);

        assertEquals(1, result.defenderWins());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {0, 1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void courageousForceKillTriggersTheWipe() {
        // The attacker's destroyer death queues Courageous; its force-kill destroys the
        // defender's cheapest ship — which wipes both sides on death. The second Courageous die
        // is still rolled (consumption is 0 or exactly 2), and the battle scores as the
        // both-empty draw.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(1, 9, false, 1));
        List<SimUnit> defender =
                List.of(taggedShip(1, 9, false, 1, SimUnitTags.WIPES_SIDES_ON_DEATH), ship(1, 7, false, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, // round 1 attacker: both miss
                1, 10, // round 1 defender: one hit -> kills the attacker's destroyer
                10, 1); // Courageous: first die force-kills the wipe ship -> everything dies

        CombatSimResult result = run(
                attacker, defender, List.of(), effects(new SimEffect.CourageousToTheEnd()), SimSideEffects.NONE, rng);

        assertEquals(1, result.draws());
        assertArrayEquals(new int[] {1, 0, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void retaliationChainsAcrossSides() {
        // Both sides hold Reflective Shielding. Round 1: the defender's dreadnought sustains the
        // attacker's hit and retaliates 2 hits; assigning those makes the ATTACKER's dreadnought
        // sustain (killing its fighter), queueing the attacker's own retaliation; its 2 hits then
        // finish the defender's damaged dreadnought and fighter. Three trigger waves, zero extra
        // dice — the chain is bounded by each side's single use.
        List<SimUnit> attacker = List.of(ship(1, 5, true, 4), fighter(1, 9, 0.5));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4), fighter(1, 9, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, // round 1 attacker: the dreadnought hits
                1, 1); // round 1 defender: both miss; the chain then ends the battle

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                effects(new SimEffect.SustainRetaliation(2, 1, 0)),
                effects(new SimEffect.SustainRetaliation(2, 1, 0)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }
}
