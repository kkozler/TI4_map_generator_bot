package ti4.spring.api.combatodds;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.model.Mapper;
import ti4.service.combat.odds.whatif.WhatIfToggles;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

class CombatOddsLeaderSwitchesTest extends BaseTi4Test {

    private final CombatOddsWebService service = new CombatOddsWebService();

    private static CombatOddsRequest.Side side(Player player, Map<String, Integer> units) {
        return new CombatOddsRequest.Side(player.getFaction(), units, Map.of(), null, null, List.of());
    }

    private static CombatOddsRequest.Side switchedOn(CombatOddsRequest.Side side, String token) {
        return new CombatOddsRequest.Side(
                side.faction(), side.units(), side.damaged(), side.techs(), side.pds(), List.of(token));
    }

    private static CombatOddsRequest space(
            Tile tile, CombatOddsRequest.Side attacker, CombatOddsRequest.Side defender) {
        return new CombatOddsRequest(tile.getPosition(), null, CombatOddsScope.SPACE, attacker, defender);
    }

    private static CombatOddsRequest ground(
            Tile tile, String planet, CombatOddsRequest.Side attacker, CombatOddsRequest.Side defender) {
        return new CombatOddsRequest(tile.getPosition(), planet, CombatOddsScope.GROUND, attacker, defender);
    }

    private static Optional<CombatOddsOptions.Switch> offered(CombatOddsOptions.SideOptions side, String token) {
        return side.switches().stream()
                .filter(option -> option.token().equals(token))
                .findFirst();
    }

    private static void lock(Player player, String leader) {
        player.getLeader(leader).orElseThrow().setLocked(true);
    }

    @Test
    void aLockedWinnuCommanderIsOfferedInTheMecatolSystemAndUnlockingItRaisesTheOdds() {
        CombatTestHarness harness = new CombatTestHarness();
        Player winnu = harness.player("winnu");
        Player mentak = harness.player("mentak");
        lock(winnu, "winnucommander");
        Tile mecatol = harness.tile("18");
        CombatTestHarness.add(mecatol, mentak, UnitType.Cruiser, 2);
        CombatOddsRequest.Side attacker = side(winnu, Map.of("dd", 2));
        CombatOddsRequest.Side defender = side(mentak, Map.of("ca", 2));

        CombatOddsOptions options = service.options(harness.game, space(mecatol, attacker, defender));
        CombatOddsOptions.Switch commander =
                offered(options.sides().attacker(), "e.commander").orElseThrow();
        CombatOddsResponse response =
                service.simulate(harness.game, space(mecatol, switchedOn(attacker, "e.commander"), defender));

        assertThat(commander.label()).isEqualTo("Rickar Rickani");
        assertThat(commander.kind()).isEqualTo(WhatIfToggles.ToggleKind.LEADER);
        assertThat(response.dropped().attacker()).isEmpty();
        assertThat(response.result().attackerWins())
                .as("+2 on every Winnu roll")
                .isGreaterThan(response.baseline().attackerWins() + 0.1);
        assertThat(winnu.hasLeaderUnlocked("winnucommander"))
                .as("the switch unlocks the commander on a copy, never on the live game")
                .isFalse();
    }

    @Test
    void aCommanderSwitchStaysOffWhereItsEffectCannotApply() {
        CombatTestHarness harness = new CombatTestHarness();
        Player winnu = harness.player("winnu");
        Player mentak = harness.player("mentak");
        lock(winnu, "winnucommander");
        Tile plain = harness.tile("19");
        CombatTestHarness.add(plain, mentak, UnitType.Cruiser, 2);

        CombatOddsOptions options = service.options(
                harness.game, space(plain, side(winnu, Map.of("dd", 2)), side(mentak, Map.of("ca", 2))));

        assertThat(offered(options.sides().attacker(), "e.commander")).isEmpty();
    }

    // Mentak lands three infantry on a planet Sol controls and holds with one infantry.
    private static final class SolDefenseFixture {
        final CombatTestHarness harness = new CombatTestHarness();
        final Player sol = harness.player("sol");
        final Player mentak = harness.player("mentak");
        final Tile tile = harness.tile("26");
        final String planet = tile.getPlanetUnitHolders().getFirst().getName();
        final CombatOddsRequest.Side attacker = side(mentak, Map.of("gf", 3));
        final CombatOddsRequest.Side defender = side(sol, Map.of("gf", 1));

        SolDefenseFixture() {
            sol.addPlanet(planet);
            CombatTestHarness.add(tile, planet, sol, UnitType.Infantry, 1);
        }
    }

    @Test
    void anUnlockedSolCommanderAddsAnInfantryToTheDefenseOfASolPlanet() {
        SolDefenseFixture fixture = new SolDefenseFixture();
        CombatOddsResponse withCommander = service.simulate(
                fixture.harness.game, ground(fixture.tile, fixture.planet, fixture.attacker, fixture.defender));
        lock(fixture.sol, "solcommander");
        CombatOddsResponse withoutCommander = service.simulate(
                fixture.harness.game, ground(fixture.tile, fixture.planet, fixture.attacker, fixture.defender));

        assertThat(withCommander.modelled().defender()).contains("Claire Gibson");
        assertThat(withoutCommander.modelled().defender()).doesNotContain("Claire Gibson");
        assertThat(withCommander.result().planetTaken())
                .isLessThan(withoutCommander.result().planetTaken() - 0.05);
    }

    @Test
    void unlockingTheSolCommanderInTheWhatIfAddsItsInfantryThere() {
        SolDefenseFixture fixture = new SolDefenseFixture();
        lock(fixture.sol, "solcommander");

        CombatOddsOptions options = service.options(
                fixture.harness.game, ground(fixture.tile, fixture.planet, fixture.attacker, fixture.defender));
        CombatOddsResponse response = service.simulate(
                fixture.harness.game,
                ground(fixture.tile, fixture.planet, fixture.attacker, switchedOn(fixture.defender, "e.commander")));

        assertThat(offered(options.sides().defender(), "e.commander"))
                .map(CombatOddsOptions.Switch::label)
                .contains("Claire Gibson");
        assertThat(offered(options.sides().attacker(), "e.commander")).isEmpty();
        assertThat(response.modelled().defender()).contains("Claire Gibson");
        assertThat(response.result().planetTaken())
                .isLessThan(response.baseline().planetTaken() - 0.05);
    }

    @Test
    void theL1z1xAgentLetsTheAttackerSwapAnInfantryForAMech() {
        CombatTestHarness harness = new CombatTestHarness();
        Player l1z1x = harness.player("l1z1x");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("26");
        String planet = tile.getPlanetUnitHolders().getFirst().getName();
        CombatTestHarness.add(tile, planet, mentak, UnitType.Infantry, 2);
        CombatOddsRequest.Side attacker = side(l1z1x, Map.of("gf", 2));
        CombatOddsRequest.Side defender = side(mentak, Map.of("gf", 2));

        CombatOddsOptions options = service.options(harness.game, ground(tile, planet, attacker, defender));
        CombatOddsResponse response =
                service.simulate(harness.game, ground(tile, planet, switchedOn(attacker, "e.l1agent"), defender));

        assertThat(offered(options.sides().attacker(), "e.l1agent")).isPresent();
        assertThat(offered(options.sides().defender(), "e.l1agent"))
                .as("the agent acts for the player who activated the system")
                .isEmpty();
        assertThat(response.result().planetTaken())
                .isGreaterThan(response.baseline().planetTaken());
    }

    @Test
    void theKeleresHeroAddsTheFlagshipAndTwoCruisersInASystemWithItsPlanet() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player keleres = harness.player("keleresa");
        Tile tile = harness.tile("26");
        keleres.addPlanet(tile.getPlanetUnitHolders().getFirst().getName());
        CombatTestHarness.add(tile, keleres, UnitType.Destroyer, 1);
        CombatOddsRequest.Side attacker = side(sol, Map.of("dn", 2));
        CombatOddsRequest.Side defender = side(keleres, Map.of("dd", 1));

        CombatOddsOptions options = service.options(harness.game, space(tile, attacker, defender));
        CombatOddsResponse response =
                service.simulate(harness.game, space(tile, attacker, switchedOn(defender, "e.hero")));

        assertThat(offered(options.sides().defender(), "e.hero"))
                .map(CombatOddsOptions.Switch::label)
                .contains("Kuuasi Aun Jalatai");
        assertThat(response.result().defenderWins())
                .isGreaterThan(response.baseline().defenderWins() + 0.1);
    }

    @Test
    void theCrimsonHeroPlacesTheShipsStoredOnIt() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player crimson = harness.player("crimson");
        Tile tile = harness.tile("19");
        crimson.getNombox().addUnit(Units.getUnitKey(UnitType.Cruiser, crimson.getColorID()), 2);
        CombatTestHarness.add(tile, crimson, UnitType.Destroyer, 1);
        CombatOddsRequest.Side attacker = side(sol, Map.of("ca", 2));
        CombatOddsRequest.Side defender = side(crimson, Map.of("dd", 1));

        CombatOddsOptions options = service.options(harness.game, space(tile, attacker, defender));
        CombatOddsResponse response =
                service.simulate(harness.game, space(tile, attacker, switchedOn(defender, "e.hero")));

        assertThat(offered(options.sides().defender(), "e.hero"))
                .map(CombatOddsOptions.Switch::description)
                .contains("Places the 2 ships stored on your hero into the combat");
        assertThat(response.result().defenderWins())
                .isGreaterThan(response.baseline().defenderWins() + 0.1);
    }

    @Test
    void theTitansHeroGivesElysiumSpaceCannonInTheWhatIfOnly() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player titans = harness.player("titans");
        Tile elysium = harness.tile("55");
        elysium.getUnitHolderFromPlanet("elysium").addControl(Mapper.getControlID(titans.getColor()));
        CombatTestHarness.add(elysium, titans, UnitType.Cruiser, 1);
        CombatOddsRequest.Side attacker = side(sol, Map.of("dd", 3));
        CombatOddsRequest.Side defender = side(titans, Map.of("ca", 1));

        CombatOddsOptions options = service.options(harness.game, space(elysium, attacker, defender));
        CombatOddsResponse response =
                service.simulate(harness.game, space(elysium, attacker, switchedOn(defender, "e.hero")));

        assertThat(offered(options.sides().defender(), "e.hero"))
                .map(CombatOddsOptions.Switch::label)
                .contains("Ul the Progenitor");
        assertThat(response.result().defenderWins())
                .isGreaterThan(response.baseline().defenderWins() + 0.1);
        assertThat(elysium.getUnitHolderFromPlanet("elysium").getTokenList())
                .as("the attachment lands on a copy, never on the live game")
                .noneMatch(token -> token.contains("titanshero"));
    }

    @Test
    void theTitansHeroIsNotOfferedOnceItIsAttached() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player titans = harness.player("titans");
        Tile elysium = harness.tile("55");
        elysium.addToken("attachment_titanshero.png", "elysium");
        CombatTestHarness.add(elysium, titans, UnitType.Cruiser, 1);

        CombatOddsOptions options = service.options(
                harness.game, space(elysium, side(sol, Map.of("dd", 3)), side(titans, Map.of("ca", 1))));

        assertThat(offered(options.sides().defender(), "e.hero")).isEmpty();
    }
}
