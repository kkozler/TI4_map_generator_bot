package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Scripted-dice tests for the Milestone 8 engine ground mode: the {@link SimCombatKind#GROUND}
 * dispatch term, the invasion opener phases ({@link SimPhase#BOMBARDMENT} then
 * {@link SimPhase#SPACE_CANNON_DEFENSE}, between Anti-Fighter Barrage and the start-of-combat
 * block), {@link SimAssignmentPolicy#GROUND_ALL} assignment (sustain-everything-first through
 * the full hooked sustain machinery, then the ground kill tiers: infantry class, fighters,
 * {@link SimUnitTags#STRUCTURE_FODDER}, mechs), non-fodder termination and survivor counting,
 * and the bound-shooter silence rule across the new phases (the Xxcha-mech case). Conventions
 * follow {@link CombatSimulatorRoundFlowScriptedTest}: every test asserts exact end states and
 * full script consumption — which pins the RNG contract's phase positions (BOMBARDMENT dice
 * directly after the AFB phase, SPACE_CANNON_DEFENSE dice directly after the BOMBARDMENT
 * assignment) — and every battle runs through a public {@code simulate} overload, exercising
 * the {@code hasHookContent} dispatch (the GROUND kind is a named term and must force the
 * hooked loop with no other hook content at all).
 */
class CombatSimulatorGroundScriptedTest {

    private static SimUnit infantry(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, hitsOn, false, false, false, false, cost, 0);
    }

    private static SimUnit committedFighter(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, hitsOn, false, false, true, true, cost, 0);
    }

    private static SimUnit mech(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, hitsOn, true, false, false, false, cost, SimUnitTags.MECH);
    }

    private static SimUnit damagedMech(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, hitsOn, true, true, false, false, cost, SimUnitTags.MECH);
    }

    /** A PDS mapped as ground fodder: 0 dice, can never hit, absorbs kills in tier 3 only. */
    private static SimUnit pdsFodder(double cost) {
        return new SimUnit(0, 11, 11, false, false, false, false, cost, SimUnitTags.STRUCTURE_FODDER);
    }

    private static SimVolley bombardment(int dice, int hitsOn) {
        return new SimVolley(
                SimPhase.BOMBARDMENT,
                false,
                SimAssignmentPolicy.GROUND_ALL,
                List.of(new SimVolleyUnit(dice, hitsOn, -1)));
    }

    private static SimVolley spaceCannonDefense(int dice, int hitsOn, int boundIndex) {
        return new SimVolley(
                SimPhase.SPACE_CANNON_DEFENSE,
                true,
                SimAssignmentPolicy.GROUND_ALL,
                List.of(new SimVolleyUnit(dice, hitsOn, boundIndex)));
    }

    private static SimSideEffects effects(SimEffect... effects) {
        return new SimSideEffects(List.of(effects), SustainPolicy.RISK_DIRECT_HIT);
    }

    private static CombatSimResult runGround(
            List<SimUnit> attacker,
            List<SimUnit> defender,
            List<SimVolley> volleys,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects,
            ScriptedRandomGenerator rng) {
        return CombatSimulator.simulate(
                SimCombatKind.GROUND, attacker, defender, volleys, attackerEffects, defenderEffects, 1, rng);
    }

    // ------------------------------------------------------------------
    // GROUND kind dispatch and fodder termination
    // ------------------------------------------------------------------

    @Test
    void groundKindAloneDispatchesHookedAndAFodderOnlyDefenderLosesImmediately() {
        // No effects, no volleys, no behavior-tag — the GROUND kind is the only hook content,
        // and it must force the hooked loop by itself: a defender holding nothing but structure
        // fodder has lost before a single die (fodder does not keep the battle alive, and the
        // attacker need not kill it). The legacy loop would instead roll combat rounds until
        // the fodder unit died — the empty script pins that it never ran.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(pdsFodder(2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator();

        CombatSimResult result =
                runGround(attacker, defender, List.of(), SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void aSideReducedToFodderOnlyHasLostWithoutFurtherHits() {
        // Round 1 kills the defender's only infantry; the standing PDS fodder does not keep the
        // battle alive, so no round 2 is fought (a second round would consume dice the script
        // does not have) and the surviving fodder records 0 defender survivors.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(infantry(1, 8, 0.5), pdsFodder(2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                8, // round 1 attacker: hit -> kills the defender's infantry (tier 1)
                1); // round 1 defender: the infantry misses before dying

        CombatSimResult result =
                runGround(attacker, defender, List.of(), SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void mutualNonFodderAnnihilationIsADrawDespiteStandingFodder() {
        // Both infantry kill each other in round 1. The defender's fodder is still physically
        // standing, but ground draws are keyed on both sides' NON-fodder units being gone
        // simultaneously — the fodder neither wins the battle for the defender nor counts as a
        // survivor.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(infantry(1, 8, 0.5), pdsFodder(2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                8, // round 1 attacker: hit
                8); // round 1 defender: hit — simultaneous fire, both infantry die

        CombatSimResult result =
                runGround(attacker, defender, List.of(), SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.draws());
        assertEquals(0, result.attackerWins());
        assertEquals(0, result.defenderWins());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void groundWinnerHistogramCountsOnlyNonFodderSurvivors() {
        // The winning side's histogram excludes fodder too: the attacker ends with its infantry
        // plus an (engine-general) fodder unit standing, and records exactly 1 survivor.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5), pdsFodder(2));
        List<SimUnit> defender = List.of(infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                8, // round 1 attacker: the infantry hits (the fodder rolls no dice)
                1); // round 1 defender: miss

        CombatSimResult result =
                runGround(attacker, defender, List.of(), SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertEquals(1.0, result.expectedAttackerSurvivors());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // GROUND_ALL assignment: sustain-everything-first, then the kill tiers
    // ------------------------------------------------------------------

    @Test
    void ledgerWorkedExampleFodderAbsorbsTheFourthBombardmentKill() {
        // The design ledger's worked example: 2 infantry + 1 PDS fodder + 1 mech take 4
        // bombardment hits. Sustain-everything-first spends the mech's Sustain Damage on hit 1;
        // the kills then run the tiers — both infantry (tier 1), then the fodder (tier 3) — so
        // the mech ends the bombardment alive-damaged ONLY because the fodder absorbed the
        // fourth kill. Its 3 round-1 dice pin that it survived.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(mech(3, 6, 2), pdsFodder(2), infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, 10, 10, // bombardment: 4 hits -> mech sustains, 2 infantry + fodder die
                8, // round 1 attacker: hit -> the damaged mech cannot sustain and dies
                1, 1, 1); // round 1 defender: the surviving mech's 3 dice miss

        CombatSimResult result = runGround(
                attacker, defender, List.of(bombardment(4, 5)), SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void withoutFodderTheFourthBombardmentHitKillsTheMech() {
        // The worked example's counterfactual: remove the fodder and the same 4 hits are mech
        // sustain + 2 infantry + the damaged mech — the defender is wiped during the
        // bombardment and no combat die is ever rolled.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(mech(3, 6, 2), infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng =
                new ScriptedRandomGenerator(10, 10, 10, 10); // bombardment: 4 hits wipe the defender before round 1

        CombatSimResult result = runGround(
                attacker, defender, List.of(bombardment(4, 5)), SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void nonEuclideanSustainCancelsTwoBombardmentHits() {
        // Bombardment hits run the FULL ground sustain machinery: with Non-Euclidean Shielding
        // the mech's single sustain cancels 2 of the 3 volley hits, so only the infantry dies
        // and the damaged mech lives to roll its 3 dice in round 1. Without NES the third hit
        // would have killed the mech during the volley and the combat dice would go unconsumed.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(mech(3, 6, 2), infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, 10, // bombardment: 3 hits -> NES sustain cancels 2, the third kills the infantry
                8, // round 1 attacker: hit -> the damaged mech dies
                1, 1, 1); // round 1 defender: the mech's 3 dice miss

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(bombardment(3, 5)),
                SimSideEffects.NONE,
                effects(new SimEffect.NonEuclidean()),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void nonEuclideanCeilSpendsASustainOnASingleBombardmentHit() {
        // Ceil semantics on the volley: a single bombardment hit still spends the NES mech's
        // sustain (mirroring the real assign path's (hits + 1) / 2), so the infantry is
        // untouched — the defender rolls 3 dice in round 1 — and the mech enters combat already
        // damaged, dying with the infantry to round 1's two hits.
        List<SimUnit> attacker = List.of(infantry(2, 8, 0.5));
        List<SimUnit> defender = List.of(mech(2, 6, 2), infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // bombardment: 1 hit -> the NES mech sustains it (ceil), no kill
                8, 8, // round 1 attacker: 2 hits -> the infantry and the damaged mech die
                1, 1, 1); // round 1 defender: the mech's 2 dice and the infantry's 1 die miss

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(bombardment(1, 5)),
                SimSideEffects.NONE,
                effects(new SimEffect.NonEuclidean()),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void bombardmentKillsInfantryClassBeforeCheaperFighters() {
        // Tier 1 beats raw cost: the single bombardment hit must kill the cost-1 infantry, not
        // the cheaper cost-0.5 committed fighter (tier 2). The defender's 5 round-1 dice (mech 3
        // + fighter 2) pin that the fighter survived the volley.
        List<SimUnit> attacker = List.of(mech(3, 4, 2));
        List<SimUnit> defender = List.of(damagedMech(3, 6, 2), committedFighter(2, 9, 0.5), infantry(1, 8, 1));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // bombardment: 1 hit -> kills the infantry (tier 1), not the cheaper fighter
                10, 10, 1, // round 1 attacker: 2 hits -> the fighter and the damaged mech die
                1, 1, 1, 1, 1); // round 1 defender: mech 3 dice + fighter 2 dice, all miss

        CombatSimResult result = runGround(
                attacker, defender, List.of(bombardment(1, 5)), SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void groundTiersGovernBothVolleyAndCombatRoundAssignment() {
        // The bombardment's 2 hits kill the infantry (tier 1) then the fighter (tier 2),
        // leaving the damaged mech and the fodder. Round 1's single hit then runs the SAME tier
        // order inside the combat round: the fodder (tier 3) absorbs it and the mech survives
        // to round 2 — plain cheapest-first would have killed the mech (cost tie, earlier input
        // order) and ended the battle a round early, leaving 4 scripted dice unconsumed.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender =
                List.of(damagedMech(3, 6, 2), pdsFodder(2), committedFighter(2, 9, 0.5), infantry(1, 8, 1));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, // bombardment: 2 hits -> the infantry (tier 1) and the fighter (tier 2) die
                8, // round 1 attacker: hit -> the fodder (tier 3) absorbs it, not the mech
                1, 1, 1, // round 1 defender: the mech's 3 dice miss
                8, // round 2 attacker: hit -> now the damaged mech (tier 4) dies
                1, 1, 1); // round 2 defender: the mech's 3 dice miss before it dies

        CombatSimResult result = runGround(
                attacker, defender, List.of(bombardment(2, 5)), SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // Phase order and bound-shooter silence across phases
    // ------------------------------------------------------------------

    @Test
    void xxchaMechKilledByBombardmentRollsNoSpaceCannonDefense() {
        // The Xxcha-mech case: the defender's cheap mech carries the bound Space Cannon Defense
        // shooter. Bombardment resolves first — even though the SCD volley is declared first in
        // the input list — and its third hit kills that mech (tier 4, cheapest first), so the
        // 3-die SCD volley rolls nothing at all. Sustain-everything-first is also pinned: both
        // mechs sustain (highest cost first) before the kill lands on the cheaper one.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(mech(2, 6, 2), mech(3, 6, 4));
        List<SimVolley> volleys = List.of(spaceCannonDefense(3, 6, 0), bombardment(3, 5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10,
                10,
                10, // bombardment: 3 hits -> both mechs sustain, the cheap (Xxcha) mech dies
                // Space Cannon Defense: its shooter is bound to the dead mech — no dice at all
                8, // round 1 attacker: hit -> the damaged big mech dies
                1,
                1,
                1); // round 1 defender: the big mech's 3 dice miss

        CombatSimResult result = runGround(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void survivingXxchaMechRollsSpaceCannonDefenseAtTheLandingParty() {
        // The positive twin: bombardment scores a single hit, which the HIGHEST-cost mech
        // sustains — the cheap Xxcha mech stays fresh and its bound SCD volley fires, wiping
        // the landing infantry before any combat round (the defender wins without a combat
        // die). Also pins that Space Cannon Defense sees the post-bombardment state.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(mech(2, 6, 2), mech(3, 6, 4));
        List<SimVolley> volleys = List.of(spaceCannonDefense(3, 6, 0), bombardment(3, 5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, 1, // bombardment: 1 hit -> the big mech (highest cost) sustains it
                10, 1, 1); // Space Cannon Defense: 1 hit -> the landing infantry dies

        CombatSimResult result = runGround(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.defenderWins());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {0, 0, 1}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void spaceCannonDefenseResolvesBeforeTheStartOfCombatBlock() {
        // The SCD hit kills the attacker's infantry (tier 1 — the damaged mech cannot sustain),
        // silencing the 4-die START_OF_COMBAT volley bound to it: SCD resolves in the opener
        // loop, strictly before the start-of-combat block. A reversed order would roll the
        // 4-die volley first and desync the script.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5), damagedMech(2, 6, 2));
        List<SimUnit> defender = List.of(infantry(1, 8, 0.5));
        List<SimVolley> volleys = List.of(
                new SimVolley(
                        SimPhase.START_OF_COMBAT,
                        false,
                        SimAssignmentPolicy.COMBAT_ALL,
                        List.of(new SimVolleyUnit(4, 6, 0))),
                spaceCannonDefense(1, 6, -1));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // Space Cannon Defense: hit -> kills the infantry, silencing its bound volley
                10, 1, // round 1 attacker: the damaged mech's 2 dice score 1 hit
                1); // round 1 defender: the infantry misses before dying

        CombatSimResult result = runGround(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void antiFighterBarrageResolvesBeforeBombardment() {
        // Phase order below the new phases: AFB kills the attacker's fighter — the unit carrying
        // the bombardment ability — before the BOMBARDMENT phase rolls, so the 2-die bombardment
        // volley is silenced even though it is declared first in the input list. Runs through
        // the kind-less (SPACE) overload: the phase machinery is kind-agnostic and must resolve
        // deterministically regardless of what a request declares.
        List<SimUnit> attacker = List.of(committedFighter(2, 9, 0.5), new SimUnit(1, 7, false, 2));
        List<SimUnit> defender = List.of(new SimUnit(1, 7, false, 2));
        List<SimVolley> volleys = List.of(
                new SimVolley(
                        SimPhase.BOMBARDMENT,
                        false,
                        SimAssignmentPolicy.GROUND_ALL,
                        List.of(new SimVolleyUnit(2, 5, 0))),
                new SimVolley(
                        SimPhase.ANTI_FIGHTER_BARRAGE,
                        true,
                        SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                        List.of(new SimVolleyUnit(1, 6, -1))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // AFB: hit -> kills the fighter, silencing the bombardment volley bound to it
                10, // round 1 attacker: the cruiser hits
                1); // round 1 defender: the cruiser misses and dies

        CombatSimResult result =
                CombatSimulator.simulate(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // Bombardment sustains feed the existing repair machinery
    // ------------------------------------------------------------------

    @Test
    void duraniumRepairsABombardmentSustainedMechAtRoundOneEnd() {
        // Bombardment sustains are stamped at round 0, so Duranium Armor may repair the mech at
        // round 1's end (it did not sustain IN round 1) — it then sustains again in round 2 and
        // dies only in round 3. Without the repair, round 2's hit would kill it and leave the
        // round 3 dice unconsumed.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(mech(2, 6, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // bombardment: 1 hit -> the mech sustains (round-0 stamp)
                1, 1, 1, // round 1: everyone misses; Duranium repairs the mech at the round's end
                8, 1, 1, // round 2: hit -> the repaired mech sustains again
                8, 1, 1); // round 3: hit -> the (just-sustained, unrepaired) mech dies

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(bombardment(1, 5)),
                SimSideEffects.NONE,
                effects(new SimEffect.DuraniumArmor()),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }
}
