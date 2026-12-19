package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ti4.model.Mapper;
import ti4.model.UnitModel;
import ti4.testUtils.BaseTi4Test;

/**
 * Pins the bot unit statistics the ti4calc oracle depends on, unit by unit and field by field.
 *
 * <p><b>Why this exists.</b> {@link Ti4calcFixtureTranslator} reads live {@link UnitModel} data
 * rather than transcribing ti4calc's numbers, which is what makes the agreement test a real
 * cross-check instead of a tautology — but it also means a change to
 * {@code src/main/resources/data/units/baseUnits.json} shows up in
 * {@code Ti4calcFixtureAgreementTest} as an unexplained statistical deviation on some unrelated
 * fixture. That is a terrible failure to debug. This test asserts the same numbers directly, so a
 * data regression fails <b>here first</b>, naming the unit, the field, the expected value and the
 * actual one.
 *
 * <p><b>What the expectations mean.</b> Each row is what ti4calc assumes for the corresponding
 * unit, read from its source at the pinned commit
 * {@code aea6f5a4169a423094502ae1fac924eff6bfc329}:
 *
 * <ul>
 *   <li>Base stats: {@code core/unit.ts:95-293}.
 *   <li>Upgrades: {@code core/battleeffect/unitUpgrades.ts:6-136} — Destroyer II is combat 8 with
 *       barrage 6 (x3); Cruiser II is combat 6; Fighter II is combat 8; Dreadnought II changes
 *       <i>only</i> Direct Hit immunity; PDS II is space cannon 5; and <b>Carrier II changes
 *       nothing at all</b> ({@code transformUnit} is the identity function), which is why
 *       {@code carrier} and {@code carrier2} carry identical expectations below.
 *   <li>Cost is not a ti4calc concept. It is pinned because the bot's engine assigns hits by cost
 *       — Sustain Damage on the highest-cost sustainer, kills on the cheapest unit — and it is
 *       only because the cost order matches ti4calc's hand-assigned {@code diePriority} order
 *       over these units that the two engines destroy the same unit. A cost edit silently
 *       reorders the bot's kills.
 *   <li>Ground rows and the ground-facing columns land here with milestone 9 stage 3. Infantry is
 *       combat 8 and Infantry II combat 7 ({@code core/unit.ts:206-221},
 *       {@code core/battleeffect/unitUpgrades.ts:98-116}); the mech is combat 6 with Sustain
 *       Damage ({@code core/unit.ts:223-239}). {@code bombardDieCount}/{@code bombardHitsOn} are
 *       the dreadnought's 1-at-5 and the war sun's 3-at-3 ({@code :160-163}, {@code :265-269}),
 *       which the translator turns into the ground Bombardment volley;
 *       {@code planetaryShield} on the PDS ({@code :250}) is what suppresses that volley, and
 *       {@code disablesPlanetaryShield} on the war sun is what un-suppresses it
 *       ({@code :280-292}). {@code isGroundForce} is the membership rule for a ground battle in
 *       both engines ({@code core/unitGet.ts:301-309}).
 *   <li>Faction flagship rows land here with milestone 9 stage 4, and for that tier this test
 *       carries more weight than any other. ti4calc's flagship is a stat-less base unit
 *       ({@code core/unit.ts:192-204}) that each faction rewrites through a
 *       {@code type: 'faction'} {@code transformUnit}; the bot ships one {@code UnitModel} per
 *       faction. Nothing structural forces the two to agree, so every row cites the ti4calc
 *       source it was read from and a drift on either side fails here by name rather than as a
 *       win-rate deviation on one faction fixture.
 * </ul>
 *
 * <p><b>Direct Hit immunity is stored inverted between the two engines.</b> ti4calc's
 * {@code immuneToDirectHit} is absent-means-vulnerable ({@code core/unit.ts:33}); the bot's
 * {@code canBeDirectHit} is absent-means-{@code false}-means-<i>immune</i>, because the engine tag
 * is set when the value is false ({@code CombatSimStateMapper.unitTags}). The expectations below
 * are in the bot's polarity, and the ones that matter are the sustainers: {@code dreadnought} and
 * {@code warsun} must be {@code canBeDirectHit = true} (vulnerable, matching ti4calc's unset
 * {@code immuneToDirectHit}) and {@code dreadnought2} must be {@code false} (immune, matching
 * ti4calc's upgrade transform). Non-sustainers never reach the tag at all.
 */
class Ti4calcFixtureDataPinTest extends BaseTi4Test {

    /**
     * One pinned unit.
     *
     * @param id bot {@code UnitModel} id
     * @param combatDieCount combat dice per unit per round
     * @param combatHitsOn combat hit threshold on a d10
     * @param sustainDamage whether the unit may Sustain Damage
     * @param canBeDirectHit bot polarity: {@code true} means Direct-Hit-vulnerable
     * @param cost the engine's hit-assignment priority
     * @param isShip whether the unit is a ship (space-combat membership on both sides)
     * @param afbDieCount Anti-Fighter Barrage dice
     * @param afbHitsOn Anti-Fighter Barrage hit threshold
     * @param spaceCannonDieCount Space Cannon dice
     * @param spaceCannonHitsOn Space Cannon hit threshold
     */
    private record UnitPin(
            String id,
            int combatDieCount,
            int combatHitsOn,
            boolean sustainDamage,
            boolean canBeDirectHit,
            double cost,
            boolean isShip,
            boolean isGroundForce,
            int afbDieCount,
            int afbHitsOn,
            int spaceCannonDieCount,
            int spaceCannonHitsOn,
            int bombardDieCount,
            int bombardHitsOn,
            boolean planetaryShield,
            boolean disablesPlanetaryShield) {}

    private static final List<UnitPin> PINS = List.of(
            //        id           cdc cho  sus    dh    cost ship  grnd afbC afbH scC scH bmbC bmbH shld disShld
            new UnitPin("warsun", 3, 3, true, true, 12.0, true, false, 0, 0, 0, 0, 3, 3, false, true),
            new UnitPin("dreadnought", 1, 5, true, true, 4.0, true, false, 0, 0, 0, 0, 1, 5, false, false),
            new UnitPin("dreadnought2", 1, 5, true, false, 4.0, true, false, 0, 0, 0, 0, 1, 5, false, false),
            new UnitPin("carrier", 1, 9, false, false, 3.0, true, false, 0, 0, 0, 0, 0, 0, false, false),
            new UnitPin("carrier2", 1, 9, false, false, 3.0, true, false, 0, 0, 0, 0, 0, 0, false, false),
            new UnitPin("cruiser", 1, 7, false, false, 2.0, true, false, 0, 0, 0, 0, 0, 0, false, false),
            new UnitPin("cruiser2", 1, 6, false, false, 2.0, true, false, 0, 0, 0, 0, 0, 0, false, false),
            new UnitPin("destroyer", 1, 9, false, false, 1.0, true, false, 2, 9, 0, 0, 0, 0, false, false),
            new UnitPin("destroyer2", 1, 8, false, false, 1.0, true, false, 3, 6, 0, 0, 0, 0, false, false),
            new UnitPin("fighter", 1, 9, false, false, 0.5, true, false, 0, 0, 0, 0, 0, 0, false, false),
            new UnitPin("fighter2", 1, 8, false, false, 0.5, true, false, 0, 0, 0, 0, 0, 0, false, false),
            new UnitPin("pds", 0, 0, false, false, 0.0, false, false, 0, 0, 1, 6, 0, 0, true, false),
            new UnitPin("pds2", 0, 0, false, false, 0.0, false, false, 0, 0, 1, 5, 0, 0, true, false),
            new UnitPin("infantry", 1, 8, false, false, 0.5, false, true, 0, 0, 0, 0, 0, 0, false, false),
            new UnitPin("infantry2", 1, 7, false, false, 0.5, false, true, 0, 0, 0, 0, 0, 0, false, false),
            new UnitPin("mech", 1, 6, true, false, 2.0, false, true, 0, 0, 0, 0, 0, 0, false, false),
            // Faction flagships (milestone 9 stage 4). ti4calc's base flagship carries no combat
            // roll at all (core/unit.ts:192-204) — sustainDamage true, isShip true, isGroundForce
            // false, diePriority 20, useSustainDamagePriority 20, and no immuneToDirectHit, hence
            // canBeDirectHit = true on every row below. The whole stat line comes from that
            // faction's type:'faction' transformUnit, cited per row. Cost is 8 throughout, which
            // is what keeps the bot's cost-descending sustain order and cost-ascending kill order
            // lined up against ti4calc's priority tables (flagship between war sun and
            // dreadnought in both).
            // Columns are the same as above.
            // Deepwrought D.W.S. Luminous — core/factions/deepwrought.ts:8-19, combat 7 x2.
            new UnitPin("deepwrought_flagship", 2, 7, true, true, 8.0, true, false, 0, 0, 0, 0, 0, 0, false, false),
            // Vuil'Raith The Terror Between — core/factions/vuilRaith.ts:8-23, combat 5 x2 plus
            // Bombardment 5 (count 1, from defaultRoll). The bombard columns are pinned even
            // though space combat never fires them: a ground fixture cannot field a flagship, so
            // the value's only job is to stay equal to ti4calc's.
            new UnitPin("cabal_flagship", 2, 5, true, true, 8.0, true, false, 0, 0, 0, 0, 1, 5, false, false),
            // Obsidian Heaven's Hollow — core/factions/obsidian.ts:9-24, combat 5 x3.
            new UnitPin("obsidian_flagship", 3, 5, true, true, 8.0, true, false, 0, 0, 0, 0, 0, 0, false, false),
            // Muaat The Inferno — core/factions/muaat.ts:8-19, combat 5 x2.
            new UnitPin("muaat_flagship", 2, 5, true, true, 8.0, true, false, 0, 0, 0, 0, 0, 0, false, false),
            // Last Bastion The Egeiro — core/factions/lastBastion.ts:18-30, combat 9 COUNT 1. That
            // entry's own description string says "Combat 9x2" and disagrees with its code; the
            // code is what runs and what the bot's data matches, so 1 is the pinned value and a
            // future ti4calc fix to either half would surface here.
            new UnitPin("bastion_flagship", 1, 9, true, true, 8.0, true, false, 0, 0, 0, 0, 0, 0, false, false),
            // Clan of Saar Son of Ragh — core/factions/clanOfSaar.ts:8-26, combat 5 x2 plus
            // ANTI-FIGHTER BARRAGE 6 (x4). The only faction flagship in the corpus that shoots an
            // opener, and the only reason faction-03 is not symmetric.
            new UnitPin("saar_flagship", 2, 5, true, true, 8.0, true, false, 4, 6, 0, 0, 0, 0, false, false),
            // Crimson Rebellion Quietus — core/factions/crimsonRebellion.ts:8-23, combat 5 x2.
            new UnitPin("crimson_flagship", 2, 5, true, true, 8.0, true, false, 0, 0, 0, 0, 0, 0, false, false),
            // Firmament Heaven's Eye — core/factions/firmament.ts:8-23, combat 5 x2.
            new UnitPin("firmament_flagship", 2, 5, true, true, 8.0, true, false, 0, 0, 0, 0, 0, 0, false, false),
            // Ral Nel Consortium Last Dispatch — core/factions/ralNelConsortium.ts:27-40, combat 8 x2.
            new UnitPin("ralnel_flagship", 2, 8, true, true, 8.0, true, false, 0, 0, 0, 0, 0, 0, false, false),
            // Yssaril Y'sia Y'ssrila — core/factions/yssaril.ts:8-19, combat 5 x2.
            new UnitPin("yssaril_flagship", 2, 5, true, true, 8.0, true, false, 0, 0, 0, 0, 0, 0, false, false));

    @Test
    void botUnitDataMatchesWhatTheTi4calcOracleAssumes() {
        List<String> failures = new ArrayList<>();
        for (UnitPin pin : PINS) {
            UnitModel model = Mapper.getUnit(pin.id());
            if (model == null) {
                failures.add(pin.id() + ": no such UnitModel — the ti4calc translator's Table A points at a"
                        + " unit id that no longer exists");
                continue;
            }
            check(failures, pin.id(), "combatDieCount", pin.combatDieCount(), model.getCombatDieCount());
            check(failures, pin.id(), "combatHitsOn", pin.combatHitsOn(), model.getCombatHitsOn());
            check(failures, pin.id(), "sustainDamage", pin.sustainDamage(), model.getSustainDamage());
            check(failures, pin.id(), "canBeDirectHit", pin.canBeDirectHit(), model.getCanBeDirectHit());
            checkCost(failures, pin.id(), pin.cost(), model.getCost());
            check(failures, pin.id(), "isShip", pin.isShip(), model.getIsShip());
            check(failures, pin.id(), "isGroundForce", pin.isGroundForce(), model.getIsGroundForce());
            check(failures, pin.id(), "afbDieCount", pin.afbDieCount(), model.getAfbDieCount());
            check(failures, pin.id(), "afbHitsOn", pin.afbHitsOn(), model.getAfbHitsOn());
            check(failures, pin.id(), "spaceCannonDieCount", pin.spaceCannonDieCount(), model.getSpaceCannonDieCount());
            check(failures, pin.id(), "spaceCannonHitsOn", pin.spaceCannonHitsOn(), model.getSpaceCannonHitsOn());
            check(failures, pin.id(), "bombardDieCount", pin.bombardDieCount(), model.getBombardDieCount());
            check(failures, pin.id(), "bombardHitsOn", pin.bombardHitsOn(), model.getBombardHitsOn());
            check(failures, pin.id(), "planetaryShield", pin.planetaryShield(), model.getPlanetaryShield());
            check(
                    failures,
                    pin.id(),
                    "disablesPlanetaryShield",
                    pin.disablesPlanetaryShield(),
                    model.getDisablesPlanetaryShield());
        }
        assertTrue(
                failures.isEmpty(),
                () -> failures.size()
                        + " bot unit stat(s) no longer match what the ti4calc oracle assumes. Either the bot's unit"
                        + " data changed (fix the data, or the fixtures are now measuring a different game), or"
                        + " ti4calc's pin moved (regenerate the corpus and update these expectations together):\n"
                        + String.join("\n", failures));
    }

    /**
     * The engine's Direct-Hit-immunity derivation, restated end to end so the inverted default
     * cannot silently flip: the tag is set from {@code sustainDamage && !canBeDirectHit}, exactly
     * as {@code CombatSimStateMapper.unitTags} does it and as
     * {@link Ti4calcFixtureTranslator} mirrors it.
     */
    @Test
    void directHitImmunityDerivationMatchesTheEngineTag() {
        List<String> failures = new ArrayList<>();
        record ImmunityPin(String id, boolean immune) {}
        List<ImmunityPin> immunity = List.of(
                new ImmunityPin("dreadnought", false),
                new ImmunityPin("dreadnought2", true),
                new ImmunityPin("warsun", false),
                new ImmunityPin("cruiser", false),
                new ImmunityPin("carrier", false),
                new ImmunityPin("fighter", false),
                new ImmunityPin("destroyer", false),
                // The ground tier's only sustainer, and the worked example of the inverted default
                // in DIVERGENCES.md §B: baseUnits.json omits canBeDirectHit for the factionless
                // mech, so the bot derives IMMUNE while ti4calc's unset immuneToDirectHit means
                // vulnerable. Inert in this corpus — no ground fixture holds Direct Hit and none
                // sets riskDirectHit=false — but pinned so the day it stops being inert, it fails
                // here by name.
                new ImmunityPin("mech", true),
                new ImmunityPin("infantry", false),
                // Every faction flagship in the corpus. ti4calc's base flagship leaves
                // immuneToDirectHit unset (core/unit.ts:192-204) and no faction transform in
                // Table C sets it, so all ten must derive NOT immune here. They are sustainers
                // that are also Direct-Hit-vulnerable, which is the combination the inverted
                // default would silently flip: a flagship whose JSON dropped canBeDirectHit
                // would become immune in the bot and stay vulnerable in ti4calc.
                new ImmunityPin("deepwrought_flagship", false),
                new ImmunityPin("cabal_flagship", false),
                new ImmunityPin("obsidian_flagship", false),
                new ImmunityPin("muaat_flagship", false),
                new ImmunityPin("bastion_flagship", false),
                new ImmunityPin("saar_flagship", false),
                new ImmunityPin("crimson_flagship", false),
                new ImmunityPin("firmament_flagship", false),
                new ImmunityPin("ralnel_flagship", false),
                new ImmunityPin("yssaril_flagship", false));
        for (ImmunityPin pin : immunity) {
            UnitModel model = Mapper.getUnit(pin.id());
            boolean actual = model.getSustainDamage() && !model.getCanBeDirectHit();
            check(failures, pin.id(), "SimUnitTags.DIRECT_HIT_IMMUNE", pin.immune(), actual);
        }
        assertTrue(
                failures.isEmpty(),
                () -> "Direct Hit immunity no longer derives as the ti4calc oracle assumes:\n"
                        + String.join("\n", failures));
    }

    /** Every unit id the translator can reach resolves; catches a Table A typo directly. */
    @Test
    void everyModelTheTranslatorUsesResolves() {
        List<String> failures = new ArrayList<>();
        for (Ti4calcFixture fixture : Ti4calcFixture.loadAll()) {
            for (boolean attacking : new boolean[] {true, false}) {
                Ti4calcFixture.Side side = fixture.side(attacking);
                for (String unitType : side.units().keySet()) {
                    try {
                        Ti4calcFixtureTranslator.modelFor(fixture, side, unitType);
                    } catch (RuntimeException e) {
                        failures.add(fixture.id() + " " + (attacking ? "attacker" : "defender") + " " + unitType + ": "
                                + e.getMessage());
                    }
                }
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }

    private static void check(List<String> failures, String unitId, String field, Object expected, Object actual) {
        if (!expected.equals(actual)) {
            failures.add(unitId + "." + field + ": expected " + expected + ", actual " + actual);
        }
    }

    private static void checkCost(List<String> failures, String unitId, double expected, float actual) {
        if (Math.abs(expected - actual) > 1e-6) {
            failures.add(unitId + ".cost: expected " + expected + ", actual " + actual);
        }
    }
}
