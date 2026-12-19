package ti4.spring.api.combatodds;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Units.UnitType;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

class CombatOddsWebServiceTest extends BaseTi4Test {

    private final CombatOddsWebService service = new CombatOddsWebService();

    // Sol attacks a Mentak fleet sitting in a planetless system; Sol is the viewer.
    private static final class SpaceFixture {
        final CombatTestHarness harness = new CombatTestHarness();
        final Player sol = harness.player("sol");
        final Player mentak = harness.player("mentak");
        final Tile tile = harness.tile("19");

        SpaceFixture() {
            CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        }

        CombatOddsRequest request(Map<String, Integer> solUnits, List<String> toggles) {
            return new CombatOddsRequest(
                    tile.getPosition(),
                    null,
                    CombatOddsScope.SPACE,
                    new CombatOddsRequest.Side(sol.getFaction(), solUnits, Map.of()),
                    new CombatOddsRequest.Side(mentak.getFaction(), Map.of("ca", 2), Map.of()),
                    toggles,
                    List.of());
        }
    }

    @Test
    void spaceOddsAreFractionsThatSumToOne() {
        SpaceFixture fixture = new SpaceFixture();

        CombatOddsResponse response =
                service.simulate(fixture.harness.game, fixture.sol, fixture.request(Map.of("dn", 2), List.of()));

        CombatOddsResponse.Result result = response.result();
        assertEquals(1.0, result.attackerWins() + result.defenderWins() + result.draws(), 1e-9);
        assertTrue(result.attackerWins() > result.defenderWins(), "two dreadnoughts beat two cruisers");
        assertNull(result.planetTaken());
        assertNull(response.baseline(), "no switch is on, so there is nothing to compare against");
    }

    @Test
    void aSwitchedOnActionCardComesWithABaselineAndEchoesAsOn() {
        SpaceFixture fixture = new SpaceFixture();
        fixture.sol.setActionCard("mb1");
        CombatOddsResponse offered =
                service.simulate(fixture.harness.game, fixture.sol, fixture.request(Map.of("dn", 2), List.of()));
        String moraleBoost = offered.toggles().stream()
                .filter(toggle -> toggle.token().startsWith("a.mb"))
                .findFirst()
                .orElseThrow()
                .token();

        CombatOddsResponse response = service.simulate(
                fixture.harness.game, fixture.sol, fixture.request(Map.of("dn", 2), List.of(moraleBoost)));

        assertNotNull(response.baseline());
        assertTrue(response.result().attackerWins() >= response.baseline().attackerWins());
        assertTrue(response.toggles().stream()
                .filter(toggle -> toggle.token().equals(moraleBoost))
                .allMatch(CombatOddsResponse.Toggle::on));
        assertTrue(response.dropped().isEmpty());
    }

    @Test
    void aTokenTheViewerCannotUseIsReportedAsDropped() {
        SpaceFixture fixture = new SpaceFixture();

        CombatOddsResponse response = service.simulate(
                fixture.harness.game, fixture.sol, fixture.request(Map.of("dn", 2), List.of("a.notacard")));

        assertEquals(List.of("a.notacard"), response.dropped());
        assertNull(response.baseline());
    }

    @Test
    void fogOfWarGamesAreRefused() {
        SpaceFixture fixture = new SpaceFixture();
        fixture.harness.game.setFowMode(true);

        CombatOddsRefusedException refused = assertThrows(
                CombatOddsRefusedException.class,
                () -> service.simulate(fixture.harness.game, fixture.sol, fixture.request(Map.of("dn", 2), List.of())));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, refused.getStatus());
    }

    @Test
    void aViewerWhoFightsNeitherSideIsRefused() {
        SpaceFixture fixture = new SpaceFixture();
        Player hacan = fixture.harness.player("hacan");

        CombatOddsRefusedException refused = assertThrows(
                CombatOddsRefusedException.class,
                () -> service.simulate(fixture.harness.game, hacan, fixture.request(Map.of("dn", 2), List.of())));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, refused.getStatus());
    }

    @Test
    void anUnknownUnitIsABadRequest() {
        SpaceFixture fixture = new SpaceFixture();

        CombatOddsRefusedException refused = assertThrows(
                CombatOddsRefusedException.class,
                () -> service.simulate(fixture.harness.game, fixture.sol, fixture.request(Map.of("zz", 1), List.of())));

        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
    }

    @Test
    void theDefendingViewerGetsTheirOwnSwitches() {
        SpaceFixture fixture = new SpaceFixture();
        fixture.mentak.setActionCard("mb1");

        CombatOddsResponse response =
                service.simulate(fixture.harness.game, fixture.mentak, fixture.request(Map.of("dn", 2), List.of()));

        assertTrue(response.toggles().stream().anyMatch(toggle -> toggle.token().startsWith("a.mb")));
    }

    @Test
    void groundOddsReportTheChanceOfTakingThePlanet() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("26");
        String planet = tile.getPlanetUnitHolders().getFirst().getName();
        CombatTestHarness.add(tile, planet, mentak, UnitType.Infantry, 1);
        CombatOddsRequest request = new CombatOddsRequest(
                tile.getPosition(),
                planet,
                CombatOddsScope.GROUND,
                new CombatOddsRequest.Side(sol.getFaction(), Map.of("gf", 4), Map.of()),
                new CombatOddsRequest.Side(mentak.getFaction(), Map.of("gf", 1), Map.of()),
                List.of(),
                List.of());

        CombatOddsResponse response = service.simulate(harness.game, sol, request);

        assertNotNull(response.result().planetTaken());
        assertTrue(response.result().planetTaken() > 0.8, "four infantry take a planet held by one");
        assertFalse(response.result().planetTaken() > 1.0);
    }

    @Test
    void aCampaignInvadesAfterWinningSpace() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("26");
        String planet = tile.getPlanetUnitHolders().getFirst().getName();
        CombatTestHarness.add(tile, mentak, UnitType.Destroyer, 1);
        CombatTestHarness.add(tile, planet, mentak, UnitType.Infantry, 1);
        CombatOddsRequest request = new CombatOddsRequest(
                tile.getPosition(),
                planet,
                CombatOddsScope.CAMPAIGN,
                new CombatOddsRequest.Side(sol.getFaction(), Map.of("dn", 2, "gf", 4), Map.of()),
                new CombatOddsRequest.Side(mentak.getFaction(), Map.of("dd", 1, "gf", 1), Map.of()),
                List.of(),
                List.of());

        CombatOddsResponse response = service.simulate(harness.game, sol, request);

        CombatOddsResponse.Result result = response.result();
        assertEquals(1.0, result.attackerWins() + result.defenderWins() + result.draws(), 1e-9);
        assertTrue(result.planetTaken() > 0.7, "two dreadnoughts clear one destroyer, then four infantry land");
    }
}
