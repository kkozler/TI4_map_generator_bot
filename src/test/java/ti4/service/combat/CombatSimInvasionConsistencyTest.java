package ti4.service.combat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import ti4.contest.replay.core.CombatRollPayload;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.Constants;
import ti4.helpers.Units.UnitType;
import ti4.model.Mapper;
import ti4.service.combat.sim.CombatSimResult;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.CombatSimulator;
import ti4.service.combat.sim.SimCombatKind;
import ti4.service.combat.sim.SimEffect;
import ti4.service.combat.sim.SimPhase;
import ti4.service.combat.sim.SimSideEffects;
import ti4.service.combat.sim.SimSideInput;
import ti4.service.combat.sim.SimUnit;
import ti4.service.combat.sim.SimVolleyGroup;
import ti4.service.combat.sim.SimVolleySpec;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Milestone 8 consistency oracle for the invasion opener volleys (docs/combat-odds/DESIGN.md):
 * for a corpus of planet fixtures, the Bombardment and Space Cannon Defence volley specs produced
 * by {@link CombatSimStateMapper#mapInvasion} must match exactly the per-group roll specs —
 * quantity, dice per unit, extra dice, effective hit threshold — that the production roll path
 * rolls with for the same {@link CombatRollType}, on the roll's real holder (<b>the space holder
 * for Bombardment, the invaded planet for Space Cannon Defence</b> — the real path's
 * {@code combatOnHolder}), as captured by the holder-parameterized {@link SpoofedRealRollDriver}.
 * The mapper always runs first (the mapping must be read-only; the real path may mutate).
 *
 * <p>The real bombardment path's per-planet assignment filter never engages in this corpus: the
 * driver leaves {@code bombardmentTarget<faction>} unset (see the driver's class doc) and every
 * fixture tile has exactly one bombardable planet, so "all bombarders roll" — the sim's
 * optimal-assignment assumption — is byte-equivalent to the real assigned roll.
 *
 * <p>The X-89 ΩΩ case is a matched scripted-dice comparison, not an all-miss profile check: the
 * doubling ({@code CombatRollService.rollForUnitsWithResult}:1926-1928, {@code totalHits *= 2})
 * is invisible at zero hits, so the same d10 faces are fed through the real path AND the sim
 * engine and the final hit totals compared. The real path's planet-exhaust side effect
 * (:933-946) lives in {@code secondHalfOfCombatRoll}, above the layer the driver calls, so no
 * spoofed roll can exhaust a planet — asserted explicitly.
 */
class CombatSimInvasionConsistencyTest extends BaseTi4Test {

    @Test
    void dreadnoughtAndWarSunBombardmentMatchesTheRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player muaat = harness.player("muaat");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, muaat, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, muaat, UnitType.Warsun, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness.game, tile, wellon, muaat, mentak);

        SimVolleySpec bombardment = findPhase(spec, SimPhase.BOMBARDMENT);
        assertEquals(2, bombardment.groups().size(), "dreadnought and war sun both bombard");
        assertVolleyMatchesRealRoll(
                harness.game, tile, spaceHolder(tile), muaat, mentak, CombatRollType.bombardment, bombardment);
    }

    @Test
    void plasmaScoringBombardmentExtraDieMatchesTheRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        sol.addTech("ps");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness.game, tile, wellon, sol, mentak);

        SimVolleySpec bombardment = findPhase(spec, SimPhase.BOMBARDMENT);
        int totalExtraDice = bombardment.groups().stream()
                .mapToInt(SimVolleyGroup::extraDice)
                .sum();
        assertEquals(1, totalExtraDice, "Plasma Scoring adds one _best_-scoped bombardment die");
        // The per-group comparison pins the die to the same group the real path attaches it to.
        assertVolleyMatchesRealRoll(
                harness.game, tile, spaceHolder(tile), sol, mentak, CombatRollType.bombardment, bombardment);
    }

    @Test
    void articlesOfWarL1z1xMechBombardmentStripMatchesTheRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player l1z1x = harness.player("l1z1x");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, l1z1x, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", l1z1x, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimVolleySpec before = findPhase(mapInvasion(harness.game, tile, wellon, l1z1x, mentak), SimPhase.BOMBARDMENT);
        assertTrue(
                before.groups().stream().anyMatch(group -> "mf".equals(group.asyncId())),
                "the Annihilator bombards from the planet before the law");
        assertVolleyMatchesRealRoll(
                harness.game, tile, spaceHolder(tile), l1z1x, mentak, CombatRollType.bombardment, before);

        harness.game.addLaw("articles_war", null);
        SimVolleySpec after = findPhase(mapInvasion(harness.game, tile, wellon, l1z1x, mentak), SimPhase.BOMBARDMENT);
        assertTrue(
                after.groups().stream().noneMatch(group -> "mf".equals(group.asyncId())),
                "Articles of War strips the Annihilator (CombatRollService:330-339)");
        List<CombatRollPayload.UnitRoll> realRolls = SpoofedRealRollDriver.runRealRoll(
                harness.game, tile, spaceHolder(tile), l1z1x, mentak, CombatRollType.bombardment);
        assertTrue(
                realRolls.stream().noneMatch(roll -> "mf".equals(roll.asyncId())),
                "the real path must also strip the mech: " + realRolls);
        assertVolleyMatchesRealRoll(
                harness.game, tile, spaceHolder(tile), l1z1x, mentak, CombatRollType.bombardment, after);
    }

    /**
     * X-89 ΩΩ doubling, matched-faces: the same d10 faces through the real path and the sim
     * engine must produce the same final hit total — the real path's post-roll
     * {@code totalHits *= 2} equals the sim's {@link SimEffect.HitMultiplier} post-multiply.
     * Single-threshold shooter group, so face-to-die matching is order-insensitive.
     */
    @Test
    void x89DoublingMatchesTheSimPostMultiplySemanticsOnMatchedDice() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 3);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        // Control, before the tech: mapper first, then the scripted real roll — faces {5, 1}
        // against the dreadnoughts' Bombardment 5 realize exactly one raw hit.
        CombatSimStateMapper.SimBattleSpec control = mapInvasion(harness.game, tile, wellon, sol, mentak);
        assertTrue(
                control.attackerEffects().effects().stream().noneMatch(e -> e instanceof SimEffect.HitMultiplier),
                "control premise: no multiplier before the tech");
        SimVolleySpec controlVolley = findPhase(control, SimPhase.BOMBARDMENT);
        assertEquals(1, controlVolley.groups().size());
        assertEquals(5, controlVolley.groups().getFirst().hitsOn(), "premise: printed Bombardment 5, unshifted");
        assertEquals(2, controlVolley.groups().getFirst().totalDice(), "premise: exactly the two scripted dice");
        SpoofedRealRollDriver.ScriptedRollOutcome controlRoll = SpoofedRealRollDriver.runRealRollScripted(
                harness.game, tile, spaceHolder(tile), sol, mentak, CombatRollType.bombardment, 5, 1);
        assertEquals(1, controlRoll.totalHits(), "one raw hit, undoubled without the tech");

        sol.addTech("x89c4");
        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness.game, tile, wellon, sol, mentak);
        assertTrue(
                spec.attackerEffects()
                        .effects()
                        .contains(new SimEffect.HitMultiplier(
                                2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS | SimEffect.HitMultiplier.BOMBARDMENT)),
                "the mapper must detect X-89 ΩΩ as the bombardment-scoped doubling");

        SpoofedRealRollDriver.ScriptedRollOutcome doubled = SpoofedRealRollDriver.runRealRollScripted(
                harness.game, tile, spaceHolder(tile), sol, mentak, CombatRollType.bombardment, 5, 1);
        assertEquals(2, doubled.totalHits(), "the real path doubles the one raw hit (totalHits *= 2)");

        // The sim engine, fed the SAME faces through the mapped volley + mapped effects, must
        // kill exactly the real path's final hit total: 6 passive defenders lose 2.
        ScriptedD10 rng = new ScriptedD10(5, 1);
        CombatSimResult sim = CombatSimulator.simulate(
                SimCombatKind.GROUND,
                passiveInfantry(1),
                passiveInfantry(6),
                spec.volleys(),
                spec.attackerEffects(),
                SimSideEffects.NONE,
                1,
                rng);
        assertEquals(0, rng.remaining(), "the volley consumes exactly the matched faces");
        assertEquals(1, sim.draws(), "no combat round is rollable: the iteration is a no-round stalemate");
        assertArrayEquals(
                new int[] {0, 0, 0, 0, 1, 0, 0},
                sim.defenderSurvivorCounts(),
                "2 of 6 passive defenders die — the doubled total, matching the real path");

        // The X-89 planet exhaust (:933-946) lives above the driver's layer and cannot fire.
        assertTrue(mentak.getExhaustedPlanets().isEmpty(), "no spoofed roll may exhaust a planet");
    }

    @Test
    void plainPdsSpaceCannonDefenceMatchesTheRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Pds, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness.game, tile, wellon, mentak, sol);

        SimVolleySpec scd = findPhase(spec, SimPhase.SPACE_CANNON_DEFENSE);
        SimVolleyGroup pds = findGroup(scd, "pd");
        assertEquals(6, pds.hitsOn(), "printed PDS threshold, unshifted");
        assertFalse(pds.boundToCombatUnits(), "plain PDS is no ground participant");
        assertVolleyMatchesRealRoll(harness.game, tile, wellon, sol, mentak, CombatRollType.SpaceCannonDefence, scd);
    }

    @Test
    void upgradedPdsSpaceCannonDefenceMatchesTheRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player sol = harness.player("sol");
        sol.addOwnedUnitByID("pds2");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Pds, 2);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness.game, tile, wellon, mentak, sol);

        SimVolleySpec scd = findPhase(spec, SimPhase.SPACE_CANNON_DEFENSE);
        SimVolleyGroup pds = findGroup(scd, "pd");
        assertEquals("pds2", pds.unitId());
        assertEquals(2, pds.quantity());
        assertEquals(5, pds.hitsOn(), "printed PDS II threshold");
        assertVolleyMatchesRealRoll(harness.game, tile, wellon, sol, mentak, CombatRollType.SpaceCannonDefence, scd);
    }

    @Test
    void xxchaMechScdWithArticlesStripMatchesTheRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Pds, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimVolleySpec before =
                findPhase(mapInvasion(harness.game, tile, wellon, mentak, xxcha), SimPhase.SPACE_CANNON_DEFENSE);
        SimVolleyGroup mech = findGroup(before, "mf");
        assertTrue(mech.boundToCombatUnits(), "Indomitus is a ground participant — bombardment can silence it");
        assertVolleyMatchesRealRoll(
                harness.game, tile, wellon, xxcha, mentak, CombatRollType.SpaceCannonDefence, before);

        harness.game.addLaw("articles_war", null);
        SimVolleySpec after =
                findPhase(mapInvasion(harness.game, tile, wellon, mentak, xxcha), SimPhase.SPACE_CANNON_DEFENSE);
        assertTrue(
                after.groups().stream().noneMatch(group -> "mf".equals(group.asyncId())),
                "Articles of War silences Indomitus (CombatRollService:318-329)");
        List<CombatRollPayload.UnitRoll> realRolls = SpoofedRealRollDriver.runRealRoll(
                harness.game, tile, wellon, xxcha, mentak, CombatRollType.SpaceCannonDefence);
        assertTrue(
                realRolls.stream().noneMatch(roll -> "mf".equals(roll.asyncId())),
                "the real path must also strip the mech: " + realRolls);
        assertVolleyMatchesRealRoll(
                harness.game, tile, wellon, xxcha, mentak, CombatRollType.SpaceCannonDefence, after);
    }

    @Test
    void helTitanSpaceCannonDefenceMatchesTheRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player titans = harness.player("titans");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", titans, UnitType.Pds, 2);
        CombatTestHarness.add(tile, "wellon", titans, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness.game, tile, wellon, mentak, titans);

        SimVolleySpec scd = findPhase(spec, SimPhase.SPACE_CANNON_DEFENSE);
        SimVolleyGroup helTitan = findGroup(scd, "pd");
        assertEquals(2, helTitan.quantity());
        assertTrue(helTitan.boundToCombatUnits(), "Hel Titans are real ground participants");
        assertVolleyMatchesRealRoll(harness.game, tile, wellon, titans, mentak, CombatRollType.SpaceCannonDefence, scd);
    }

    @Test
    void planetCannonSyntheticSpaceCannonDefenceMatchesTheRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        // Geoform grants the planet SPACE CANNON 5 (x3); attachments survive the board copy.
        tile.addToken("attachment_titanshero.png", "wellon");
        wellon.addControl(Mapper.getControlID(sol.getColor()));

        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness.game, tile, wellon, mentak, sol);

        SimVolleySpec scd = findPhase(spec, SimPhase.SPACE_CANNON_DEFENSE);
        SimVolleyGroup planetCannon = scd.groups().stream()
                .filter(group -> "wellonpds".equals(group.unitId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no synthetic planet cannon in " + scd.groups()));
        assertEquals(3, planetCannon.dicePerUnit());
        assertEquals(5, planetCannon.hitsOn());
        assertFalse(planetCannon.boundToCombatUnits());
        assertVolleyMatchesRealRoll(harness.game, tile, wellon, sol, mentak, CombatRollType.SpaceCannonDefence, scd);
    }

    @Test
    void antimassDeflectorsShiftScdThresholdMatchesTheRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Pds, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        assertTrue(sol.hasTech("amd"), "test premise: the invader owns Antimass Deflectors");
        // The opponent_tech modifier block applies only when the shooter or its opponent is the
        // active player — always true when SPACE CANNON DEFENCE really fires (an invasion is the
        // active player's tactical action). The milestone-3 SCO oracle set the same gate.
        harness.game.setActivePlayerID(sol.getUserID());

        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness.game, tile, wellon, sol, mentak);

        SimVolleySpec scd = findPhase(spec, SimPhase.SPACE_CANNON_DEFENSE);
        SimVolleyGroup pds = findGroup(scd, "pd");
        assertEquals(7, pds.hitsOn(), "Antimass Deflectors: -1 to SPACE CANNON against its owner");
        assertVolleyMatchesRealRoll(harness.game, tile, wellon, mentak, sol, CombatRollType.SpaceCannonDefence, scd);
    }

    private static CombatSimStateMapper.SimBattleSpec mapInvasion(
            Game game, Tile tile, Planet planet, Player attacker, Player defender) {
        return CombatSimStateMapper.mapInvasion(
                game,
                tile,
                planet,
                SimSideInput.hypotheticalGround(attacker, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, planet, defender),
                CombatSimStateMapper.InvasionOptions.NONE);
    }

    private static UnitHolder spaceHolder(Tile tile) {
        return tile.getUnitHolders().get(Constants.SPACE);
    }

    private static SimVolleySpec findPhase(CombatSimStateMapper.SimBattleSpec spec, SimPhase phase) {
        return spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == phase)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no volley in phase " + phase));
    }

    private static SimVolleyGroup findGroup(SimVolleySpec volley, String asyncId) {
        return volley.groups().stream()
                .filter(group -> asyncId.equals(group.asyncId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no volley group with asyncId " + asyncId));
    }

    private static List<SimUnit> passiveInfantry(int count) {
        return java.util.stream.IntStream.range(0, count)
                .mapToObj(i -> new SimUnit(0, 11, 11, false, false, false, false, 0.5, 0))
                .collect(Collectors.toList());
    }

    /**
     * Runs the production roll path for {@code shooter}'s {@code rollType} phase on
     * {@code holder} against {@code target} and asserts the mapped volley groups carry exactly
     * the specs it rolled with — the milestone-3 comparison, holder-parameterized.
     */
    private static void assertVolleyMatchesRealRoll(
            Game game,
            Tile tile,
            UnitHolder holder,
            Player shooter,
            Player target,
            CombatRollType rollType,
            SimVolleySpec volley) {
        List<CombatRollPayload.UnitRoll> unitRolls =
                SpoofedRealRollDriver.runRealRoll(game, tile, holder, shooter, target, rollType);
        Map<String, CombatRollPayload.UnitRoll> realById = unitRolls.stream()
                .filter(roll -> roll.segmentType() == CombatRollPayload.RollSegmentType.PRIMARY)
                .collect(Collectors.toMap(CombatRollPayload.UnitRoll::unitId, Function.identity()));
        Map<String, SimVolleyGroup> mappedById =
                volley.groups().stream().collect(Collectors.toMap(SimVolleyGroup::unitId, Function.identity()));

        for (CombatRollPayload.UnitRoll real : realById.values()) {
            SimVolleyGroup mapped = mappedById.get(real.unitId());
            assertTrue(mapped != null, "real " + rollType + " roll had a group the mapper missed: " + real.unitId());
            assertEquals(real.quantity(), mapped.quantity(), "quantity for " + real.unitId());
            assertEquals(real.dicePerUnit(), mapped.dicePerUnit(), "dice per unit for " + real.unitId());
            assertEquals(real.extraDice(), mapped.extraDice(), "extra dice for " + real.unitId());
            assertEquals(
                    Math.clamp(real.effectiveThreshold(), 1, 11),
                    mapped.hitsOn(),
                    "effective hit threshold for " + real.unitId());
        }
        // Volley groups are pre-filtered to rollable dice, so every mapped group must have rolled.
        for (SimVolleyGroup mapped : mappedById.values()) {
            assertTrue(
                    realById.containsKey(mapped.unitId()),
                    "mapper volley group " + mapped.unitId() + " rolls dice but the real path skipped it");
        }
    }

    /**
     * Test-local scripted d10 for matched-faces engine runs — the sim package's scripted
     * generator is package-private, and this suite must live in {@code ti4.service.combat} for
     * driver access. Same contract: {@code nextInt(10)} only, faces 1-10 in order, throws past
     * the end.
     */
    private static final class ScriptedD10 implements RandomGenerator {

        private final int[] faces;
        private int cursor;

        ScriptedD10(int... faces) {
            this.faces = faces.clone();
        }

        @Override
        public int nextInt(int bound) {
            if (bound != 10) {
                throw new IllegalStateException("Simulator must only roll d10s (nextInt(10)), got bound " + bound);
            }
            if (cursor >= faces.length) {
                throw new IllegalStateException("Dice script exhausted after " + faces.length + " rolls");
            }
            return faces[cursor++] - 1;
        }

        @Override
        public long nextLong() {
            throw new UnsupportedOperationException("Only nextInt(10) is scripted");
        }

        int remaining() {
            return faces.length - cursor;
        }
    }
}
