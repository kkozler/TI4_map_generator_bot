package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Units.UnitType;
import ti4.model.UnitModel;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Membership-relative tests for {@link SimEffectDetector#detectGroundAutoEffects} — the
 * milestone-8 ground detector split — plus the both-direction leak pins: the ground family never
 * appears in space detection and the space family never appears in ground detection, whatever
 * the player holds.
 */
class SimEffectDetectorGroundTest extends BaseTi4Test {

    private static final SimEffect X89 = new SimEffect.HitMultiplier(
            2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS | SimEffect.HitMultiplier.BOMBARDMENT);
    private static final SimEffect SARDAKK_MECH =
            new SimEffect.SustainRetaliation(1, Integer.MAX_VALUE, SimUnitTags.MECH, true);
    private static final SimEffect MAGEN =
            new SimEffect.StartOfCombatHits(1, false, SimEffect.StartOfCombatHits.Origin.MAGEN_OMEGA);
    private static final SimEffect RUTHLESS =
            new SimEffect.StartOfCombatHits(1, false, SimEffect.StartOfCombatHits.Origin.RUTHLESS);

    @Test
    void groundDurationEffectsFollowTechMembershipOnBothGroundSurfaces() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        Map<UnitModel, Integer> party =
                SimSideInput.hypotheticalGround(sol, Map.of("gf", 2)).unitCounts();

        List<SimEffect> before = detectGround(harness, wellon, sol, mentak, party, true);
        assertFalse(before.contains(new SimEffect.DuraniumArmor()));
        assertFalse(before.contains(new SimEffect.NonEuclidean()));
        assertFalse(before.contains(X89));

        sol.addTech("da");
        sol.addTech("nes");
        sol.addTech("x89c4");
        for (boolean openersIncluded : new boolean[] {true, false}) {
            List<SimEffect> effects = detectGround(harness, wellon, sol, mentak, party, openersIncluded);
            assertTrue(effects.contains(new SimEffect.DuraniumArmor()));
            assertTrue(effects.contains(new SimEffect.NonEuclidean()));
            assertTrue(effects.contains(X89), "X-89 ΩΩ doubles ground rounds too, so both surfaces detect it");
        }
    }

    @Test
    void valkyrieParticleWeaveFollowsTheSardakkTech() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        Map<UnitModel, Integer> party =
                SimSideInput.hypotheticalGround(sol, Map.of("gf", 2)).unitCounts();

        assertFalse(detectGround(harness, wellon, sol, mentak, party, true).contains(new SimEffect.HitReprisal(1)));
        sol.addTech("vpw");
        assertTrue(detectGround(harness, wellon, sol, mentak, party, true).contains(new SimEffect.HitReprisal(1)));
        assertTrue(
                detectGround(harness, wellon, sol, mentak, party, false).contains(new SimEffect.HitReprisal(1)),
                "the reprisal recurs every round, so the combat-start surface detects it too");
    }

    @Test
    void sardakkMechRetaliationNeedsTheMechInTheCompositionAndNoArticlesOfWar() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sardakk = harness.player("sardakk");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        Map<UnitModel, Integer> withMech = SimSideInput.hypotheticalGround(sardakk, Map.of("gf", 2, "mf", 1))
                .unitCounts();
        Map<UnitModel, Integer> infantryOnly =
                SimSideInput.hypotheticalGround(sardakk, Map.of("gf", 2)).unitCounts();

        assertTrue(detectGround(harness, wellon, sardakk, sol, withMech, true).contains(SARDAKK_MECH));
        assertFalse(
                detectGround(harness, wellon, sardakk, sol, infantryOnly, true).contains(SARDAKK_MECH),
                "no mech in the sim composition, nothing to trigger the retaliation");
        assertFalse(
                detectGround(harness, wellon, sol, sardakk, withMechFor(sol), true)
                        .contains(SARDAKK_MECH),
                "a non-Sardakk mech owner has no retaliation");

        harness.game.addLaw("articles_war", null);
        assertFalse(
                detectGround(harness, wellon, sardakk, sol, withMech, true).contains(SARDAKK_MECH),
                "Articles of War silences the mech's ability (ButtonHelperModifyUnits:366-375)");
    }

    @Test
    void magenOmegaNeedsTheTechAndAnOwnStructureOnThePlanetOpeneredOnly() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        Map<UnitModel, Integer> party =
                SimSideInput.hypotheticalGround(sol, Map.of("gf", 2)).unitCounts();

        sol.addTech("md");
        assertFalse(
                detectGround(harness, wellon, sol, mentak, party, true).contains(MAGEN),
                "no own PDS or space dock on the planet");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Pds, 1);
        assertTrue(detectGround(harness, wellon, sol, mentak, party, true).contains(MAGEN));
        assertFalse(
                detectGround(harness, wellon, sol, mentak, party, false).contains(MAGEN),
                "start-of-ground-combat hits never re-fire on the combat-start surface");

        sol.removeTech("md");
        assertFalse(detectGround(harness, wellon, sol, mentak, party, true).contains(MAGEN));
        sol.addTech("md_c1");
        assertTrue(
                detectGround(harness, wellon, sol, mentak, party, true).contains(MAGEN),
                "the Ω printing gates the same hit as ΩΩ (StartCombatService:2380)");
    }

    @Test
    void ruthlessNeedsTheAbilityAndTheOpponentsExhaustedPlanetOpeneredOnly() {
        CombatTestHarness harness = new CombatTestHarness();
        Player kortali = harness.player("kortali");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        Map<UnitModel, Integer> party =
                SimSideInput.hypotheticalGround(kortali, Map.of("gf", 2)).unitCounts();
        assertTrue(kortali.hasAbility("ruthless"), "test premise: the DS Kortali carry Ruthless");

        assertFalse(
                detectGround(harness, wellon, kortali, sol, party, true).contains(RUTHLESS),
                "the planet is not exhausted on the opponent");
        sol.getPlanets().add("wellon");
        sol.exhaustPlanet("wellon");
        assertTrue(detectGround(harness, wellon, kortali, sol, party, true).contains(RUTHLESS));
        assertFalse(
                detectGround(harness, wellon, kortali, sol, party, false).contains(RUTHLESS),
                "start-of-ground-combat hits never re-fire on the combat-start surface");
        assertFalse(
                detectGround(harness, wellon, sol, kortali, party, true).contains(RUTHLESS),
                "the ability holder's own side, not the opponent's");
    }

    @Test
    void groundDetectionNeverEmitsTheSpaceFamily() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        // Tile 25 (Quann) has a wormhole, so a space mapping here WOULD detect Dimensional
        // Splicer — the strongest leak fixture.
        Tile tile = harness.tile("25");
        Planet quann = (Planet) tile.getUnitHolders().get("quann");
        sol.addTech("asc");
        sol.addTech("ds");
        Map<UnitModel, Integer> party =
                SimSideInput.hypotheticalGround(sol, Map.of("gf", 3, "mf", 2)).unitCounts();

        List<SimEffect> effects = detectGround(harness, quann, sol, mentak, party, true);
        assertTrue(
                effects.stream().noneMatch(effect -> effect instanceof SimEffect.AssaultCannon),
                "Assault Cannon is space-only");
        assertTrue(
                effects.stream()
                        .noneMatch(effect -> effect instanceof SimEffect.StartOfCombatHits hits
                                && hits.origin() == SimEffect.StartOfCombatHits.Origin.SPLICER),
                "Dimensional Splicer is space-only");
    }

    @Test
    void spaceDetectionNeverEmitsTheGroundFamily() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sardakk = harness.player("sardakk");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", sardakk, UnitType.Pds, 1);
        sardakk.addTech("x89c4");
        sardakk.addTech("md");
        // The Sardakk carry vpw as a faction tech already (harness players are fully kitted);
        // give the fleet a mech-capable composition to arm every ground gate at once.
        Map<UnitModel, Integer> fleet =
                SimSideInput.hypothetical(sardakk, Map.of("dn", 3, "ca", 1)).unitCounts();
        assertTrue(sardakk.hasTech("vpw"), "test premise: the ground gates are armed");

        List<SimEffect> effects = SimEffectDetector.detectAutoEffects(harness.game, tile, sardakk, fleet, true);
        assertTrue(effects.stream().noneMatch(effect -> effect instanceof SimEffect.HitMultiplier));
        assertTrue(effects.stream().noneMatch(effect -> effect instanceof SimEffect.HitReprisal));
        assertTrue(effects.stream().noneMatch(effect -> effect instanceof SimEffect.SustainRetaliation));
        assertTrue(
                effects.stream()
                        .noneMatch(effect -> effect instanceof SimEffect.StartOfCombatHits hits
                                && hits.origin() != SimEffect.StartOfCombatHits.Origin.SPLICER),
                "no ground-origin start-of-combat hits on a space mapping");
        assertTrue(SimEffectDetector.detectAutoEffects(harness.game, tile, sol, fleet, true).stream()
                .noneMatch(effect -> effect instanceof SimEffect.HitMultiplier));
    }

    private static Map<UnitModel, Integer> withMechFor(Player player) {
        return SimSideInput.hypotheticalGround(player, Map.of("gf", 2, "mf", 1)).unitCounts();
    }

    private static List<SimEffect> detectGround(
            CombatTestHarness harness,
            Planet planet,
            Player player,
            Player opponent,
            Map<UnitModel, Integer> composition,
            boolean openersIncluded) {
        return SimEffectDetector.detectGroundAutoEffects(
                harness.game, planet, player, opponent, composition, openersIncluded);
    }
}
