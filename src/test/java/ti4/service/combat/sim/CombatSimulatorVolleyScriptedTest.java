package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Scripted-dice tests for the Milestone 3 opener volleys (docs/combat-odds/DESIGN.md): Space
 * Cannon Offense and Anti-Fighter Barrage resolve before round 1, phase by phase, all of a
 * phase's volleys rolling before any of its hits are assigned. Like
 * {@link CombatSimulatorScriptedTest}, every test asserts exact end states and that the dice
 * script was fully consumed — which pins down exactly which shooters fired in each phase (a
 * shooter bound to a dead unit rolls nothing, so a wrongly-skipped or wrongly-fired volley
 * changes the number of dice consumed).
 */
class CombatSimulatorVolleyScriptedTest {

    private static SimUnit ship(int dice, int hitsOn, boolean sustain, double cost) {
        return new SimUnit(dice, hitsOn, sustain, cost);
    }

    private static SimUnit fighter(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, false, false, true, true, cost);
    }

    private static SimUnit sustainingFighter(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, true, false, true, true, cost);
    }

    private static SimUnit mech(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, true, false, false, false, cost);
    }

    private static SimVolleyUnit unbound(int dice, int hitsOn) {
        return new SimVolleyUnit(dice, hitsOn, -1);
    }

    private static SimVolley sco(boolean targetsAttacker, SimVolleyUnit... shooters) {
        return new SimVolley(
                SimPhase.SPACE_CANNON_OFFENSE,
                targetsAttacker,
                SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                List.of(shooters));
    }

    private static SimVolley afb(boolean targetsAttacker, SimVolleyUnit... shooters) {
        return new SimVolley(
                SimPhase.ANTI_FIGHTER_BARRAGE,
                targetsAttacker,
                SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                List.of(shooters));
    }

    @Test
    void exactDiceOrderThroughOpenersIntoRoundOne() {
        // Attacker: destroyer (carries the AFB, bound index 0) and a cruiser.
        List<SimUnit> attacker = List.of(ship(1, 9, false, 1), ship(1, 7, false, 2));
        // Defender: a fighter (the AFB target) and a sustaining dreadnought.
        List<SimUnit> defender = List.of(fighter(1, 9, 0.5), ship(1, 5, true, 4));
        List<SimVolley> volleys = List.of(
                sco(true, unbound(2, 6)), // defender PDS at the attacker, rolls first
                sco(false, unbound(1, 6)), // attacker Space Cannon at the defender, rolls second
                afb(false, new SimVolleyUnit(2, 9, 0))); // destroyer AFB at the defender, rolls third
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 2, // SCO volley 1: defender PDS misses twice
                10, // SCO volley 2: attacker hits -> dreadnought sustains, enters round 1 damaged
                9, 3, // AFB: one hit -> kills the defender fighter
                9, 7, // round 1 attacker: destroyer and cruiser both hit
                4); // round 1 defender: only the dreadnought is left, and it misses
        // 2 round-1 hits: no sustain left (spent vs SCO), the dreadnought dies, 1 hit discarded.

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, volleys, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void boundScoShooterKilledWithinScoPhaseStillFiredItsDice() {
        // The attacker's cruiser carries Space Cannon (bound index 0). The defender's PDS kills
        // it in the same SCO phase — but all SCO volleys roll before any hits are assigned, so
        // the cruiser's shot still lands and both sides are wiped: a draw, not a defender win.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 9, false, 1));
        List<SimVolley> volleys = List.of(sco(true, unbound(1, 6)), sco(false, new SimVolleyUnit(1, 6, 0)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(10, 10); // both Space Cannons hit

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, volleys, 1, rng);

        assertEquals(1, result.draws());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void scoKilledBoundAfbShooterRollsNoAfbDice() {
        // The defender's PDS kills the attacker's destroyer (cheapest ship) during SCO; the AFB
        // volley bound to it must roll nothing. The script contains zero AFB dice, so full
        // consumption proves the skip.
        List<SimUnit> attacker = List.of(ship(1, 9, false, 1), ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(fighter(1, 9, 0.5));
        List<SimVolley> volleys = List.of(sco(true, unbound(1, 6)), afb(false, new SimVolleyUnit(3, 9, 0)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                8, // SCO: hit -> destroyer dies
                10, // round 1 attacker: the surviving cruiser hits
                2); // round 1 defender: fighter misses, then dies to the cruiser's hit

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, volleys, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void afbHitsKillOnlyFightersEvenSustainingOnesAndExcessIsDiscarded() {
        // A sustaining fighter at full hp dies outright to a single AFB hit; non-fighters are
        // untouched no matter how many hits remain.
        CombatSimulator.SideState side = new CombatSimulator.SideState(
                List.of(sustainingFighter(1, 9, 0.5), fighter(1, 9, 0.5), ship(1, 7, false, 2), ship(1, 5, true, 4)));

        side.assignVolleyHits(4, SimAssignmentPolicy.AFB_FIGHTERS_ONLY);

        assertEquals(0, side.hp(0), "sustaining fighter must die outright to one AFB hit");
        assertEquals(0, side.hp(1));
        assertEquals(1, side.hp(2), "cruiser must not absorb AFB hits");
        assertEquals(2, side.hp(3), "dreadnought must not sustain AFB hits");
        assertEquals(2, side.alive());
    }

    @Test
    void scoSustainGoesToHighestCostShipSustainerAndMechsNeverSustainOrDie() {
        CombatSimulator.SideState side =
                new CombatSimulator.SideState(List.of(ship(1, 5, true, 4), ship(2, 7, true, 8), mech(1, 6, 2)));

        side.assignVolleyHits(1, SimAssignmentPolicy.SPACE_CANNON_SHIPS);
        assertEquals(1, side.hp(1), "highest-cost ship sustainer (flagship) must sustain first");
        assertEquals(2, side.hp(0));
        assertEquals(2, side.hp(2));

        side.assignVolleyHits(2, SimAssignmentPolicy.SPACE_CANNON_SHIPS);
        assertEquals(0, side.hp(0), "dreadnought sustains the first hit, then dies as cheapest ship");
        assertEquals(1, side.hp(1));
        assertEquals(2, side.hp(2));

        side.assignVolleyHits(5, SimAssignmentPolicy.SPACE_CANNON_SHIPS);
        assertEquals(0, side.hp(1));
        assertEquals(2, side.hp(2), "mech must neither sustain nor die to Space Cannon");
        assertEquals(1, side.alive());
    }

    @Test
    void scoSustainingShipEntersRoundOneDamaged() {
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        List<SimVolley> volleys = List.of(sco(false, unbound(1, 6)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                9, // SCO: hit -> dreadnought sustains
                10, // round 1 attacker: hit
                1); // round 1 defender: miss
        // The dreadnought entered round 1 with its sustain spent, so ONE round-1 hit kills it —
        // an undamaged dreadnought would have survived the round.

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, volleys, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void mechIgnoresScoButSustainsNormallyInCombatRound() {
        // Two SCO hits on [mech, cruiser]: the mech can neither sustain nor die to Space Cannon,
        // so the cruiser dies and the excess hit is discarded. In round 1 the same mech sustains
        // the destroyer's hit like any sustainer.
        List<SimUnit> attacker = List.of(mech(1, 6, 2), ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 9, false, 1));
        List<SimVolley> volleys = List.of(sco(true, unbound(2, 6)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, // SCO: two hits -> cruiser dies, second hit discarded
                6, // round 1 attacker: the mech hits
                9); // round 1 defender: the destroyer hits -> the mech sustains

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, volleys, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void gravitonPolicyKillsFightersLast() {
        List<SimUnit> units = List.of(fighter(1, 9, 0.5), ship(1, 9, false, 1), ship(1, 7, false, 2));

        CombatSimulator.SideState plain = new CombatSimulator.SideState(units);
        plain.assignVolleyHits(1, SimAssignmentPolicy.SPACE_CANNON_SHIPS);
        assertEquals(0, plain.hp(0), "without Graviton the cheapest ship (the fighter) dies first");
        assertEquals(1, plain.hp(1));

        CombatSimulator.SideState graviton = new CombatSimulator.SideState(units);
        graviton.assignVolleyHits(1, SimAssignmentPolicy.SPACE_CANNON_SHIPS_FIGHTERS_LAST);
        assertEquals(1, graviton.hp(0), "with Graviton fighters die last");
        assertEquals(0, graviton.hp(1), "cheapest non-fighter ship dies first");

        graviton.assignVolleyHits(2, SimAssignmentPolicy.SPACE_CANNON_SHIPS_FIGHTERS_LAST);
        assertEquals(0, graviton.hp(2));
        assertEquals(0, graviton.hp(0), "the fighter dies once every other ship is gone");
        assertEquals(0, graviton.alive());
    }

    @Test
    void thirdPartyVolleyOfUnboundShootersWipesTheAttacker() {
        // A third party's Space Cannon (all shooters unbound, so they always fire) targets the
        // attacker: sustain then kill wipes the lone dreadnought before any combat round.
        List<SimUnit> attacker = List.of(ship(1, 5, true, 4));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2));
        List<SimVolley> volleys = List.of(sco(true, unbound(1, 6), unbound(1, 6)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(6, 7); // both third-party dice hit

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, volleys, 1, rng);

        assertEquals(1, result.defenderWins());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {0, 1}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void openersWipingTheDefenderWinWithZeroCombatDice() {
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(fighter(1, 9, 0.5));
        List<SimVolley> volleys = List.of(afb(false, unbound(2, 5)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(5, 2); // one AFB hit kills the fighter

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, volleys, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining(), "no combat-round dice may be rolled after an opener wipe");
    }

    @Test
    void mutualOpenerWipeIsADraw() {
        List<SimUnit> attacker = List.of(fighter(1, 9, 0.5));
        List<SimUnit> defender = List.of(fighter(1, 9, 0.5));
        List<SimVolley> volleys = List.of(afb(false, unbound(1, 5)), afb(true, unbound(1, 5)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(9, 8); // both AFB volleys hit

        CombatSimResult result = CombatSimulator.simulate(attacker, defender, volleys, 1, rng);

        assertEquals(1, result.draws());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void emptyVolleyListMatchesTheFourArgOverloadForTheSameSeed() {
        List<SimUnit> attacker =
                List.of(ship(1, 5, true, 4), ship(1, 7, false, 2), fighter(1, 9, 0.5), fighter(1, 9, 0.5));
        List<SimUnit> defender = List.of(ship(2, 7, true, 8), ship(1, 9, false, 1), fighter(1, 9, 0.5));

        CombatSimResult fourArg = CombatSimulator.simulate(attacker, defender, 500, new SplittableRandom(42));
        CombatSimResult fiveArg =
                CombatSimulator.simulate(attacker, defender, List.of(), 500, new SplittableRandom(42));

        assertEquals(fourArg.attackerWins(), fiveArg.attackerWins());
        assertEquals(fourArg.defenderWins(), fiveArg.defenderWins());
        assertEquals(fourArg.draws(), fiveArg.draws());
        assertArrayEquals(fourArg.attackerSurvivorCounts(), fiveArg.attackerSurvivorCounts());
        assertArrayEquals(fourArg.defenderSurvivorCounts(), fiveArg.defenderSurvivorCounts());
    }

    @Test
    void invalidVolleyInputsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new SimVolleyUnit(-1, 5, -1));
        assertThrows(IllegalArgumentException.class, () -> new SimVolleyUnit(1, 0, -1));
        assertThrows(IllegalArgumentException.class, () -> new SimVolleyUnit(1, 12, -1));
        assertThrows(IllegalArgumentException.class, () -> new SimVolleyUnit(1, 5, -2));
        assertThrows(
                NullPointerException.class,
                () -> new SimVolley(null, true, SimAssignmentPolicy.SPACE_CANNON_SHIPS, List.of()));
        assertThrows(
                NullPointerException.class, () -> new SimVolley(SimPhase.ANTI_FIGHTER_BARRAGE, true, null, List.of()));
        assertThrows(
                NullPointerException.class,
                () -> new SimVolley(SimPhase.ANTI_FIGHTER_BARRAGE, true, SimAssignmentPolicy.AFB_FIGHTERS_ONLY, null));

        // A bound index past the shooting side's unit list is rejected when the battle is built.
        SimVolley badBinding = afb(false, new SimVolleyUnit(1, 9, 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> CombatSimulator.simulate(
                        List.of(ship(1, 7, false, 2)),
                        List.of(fighter(1, 9, 0.5)),
                        List.of(badBinding),
                        1,
                        new ScriptedRandomGenerator()));
    }

    @Test
    void volleyShootersAreDefensivelyCopied() {
        List<SimVolleyUnit> shooters = new ArrayList<>(List.of(unbound(1, 5)));
        SimVolley volley =
                new SimVolley(SimPhase.SPACE_CANNON_OFFENSE, true, SimAssignmentPolicy.SPACE_CANNON_SHIPS, shooters);

        shooters.clear();

        assertEquals(1, volley.shooters().size());
    }
}
