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
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.model.Mapper;
import ti4.service.combat.odds.whatif.WhatIfToggles;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

class CombatOddsWebServiceTest extends BaseTi4Test {

    private final CombatOddsWebService service = new CombatOddsWebService();

    private static CombatOddsRequest.Side side(Player player, Map<String, Integer> units) {
        return new CombatOddsRequest.Side(player.getFaction(), units, Map.of(), null, null, List.of());
    }

    private static CombatOddsRequest.Side withSwitches(CombatOddsRequest.Side side, List<String> switches) {
        return new CombatOddsRequest.Side(
                side.faction(), side.units(), side.damaged(), side.techs(), side.pds(), switches);
    }

    private static CombatOddsRequest.Side withTechs(CombatOddsRequest.Side side, List<String> techs) {
        return new CombatOddsRequest.Side(
                side.faction(), side.units(), side.damaged(), techs, side.pds(), side.switches());
    }

    private static CombatOddsRequest.Side withPds(CombatOddsRequest.Side side, int pds) {
        return new CombatOddsRequest.Side(
                side.faction(), side.units(), side.damaged(), side.techs(), pds, side.switches());
    }

    // Sol attacks two Mentak cruisers in a planetless system. Nobody holds a card.
    private static final class SpaceFixture {
        final CombatTestHarness harness = new CombatTestHarness();
        final Player sol = harness.player("sol");
        final Player mentak = harness.player("mentak");
        final Tile tile = harness.tile("19");

        SpaceFixture() {
            CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        }

        CombatOddsRequest request(CombatOddsRequest.Side attacker) {
            return new CombatOddsRequest(
                    tile.getPosition(), null, CombatOddsScope.SPACE, attacker, side(mentak, Map.of("ca", 2)));
        }

        CombatOddsRequest.Side sol(Map<String, Integer> units) {
            return side(sol, units);
        }
    }

    private static String switchToken(CombatOddsOptions.SideOptions options, String label) {
        return options.switches().stream()
                .filter(option -> option.label().startsWith(label))
                .findFirst()
                .orElseThrow(() -> new AssertionError(label + " is not offered: " + options.switches()))
                .token();
    }

    @Test
    void spaceOddsAreFractionsThatSumToOne() {
        SpaceFixture fixture = new SpaceFixture();

        CombatOddsResponse response =
                service.simulate(fixture.harness.game, fixture.request(fixture.sol(Map.of("dn", 2))));

        CombatOddsResponse.Result result = response.result();
        assertEquals(1.0, result.attackerWins() + result.defenderWins() + result.draws(), 1e-9);
        assertTrue(result.attackerWins() > result.defenderWins(), "two dreadnoughts beat two cruisers");
        assertNull(result.planetTaken());
        assertNull(response.baseline(), "no switch is on, so there is nothing to compare against");
    }

    @Test
    void bothSidesAreOfferedActionCardsFromTheDeckWithoutHoldingThem() {
        SpaceFixture fixture = new SpaceFixture();

        CombatOddsOptions options =
                service.options(fixture.harness.game, fixture.request(fixture.sol(Map.of("dn", 2))));

        switchToken(options.sides().attacker(), "Morale Boost");
        switchToken(options.sides().defender(), "Morale Boost");
        assertTrue(fixture.sol.getActionCards().isEmpty());
    }

    @Test
    void eachSwitchNamesTheKindOfPlayItIs() {
        SpaceFixture fixture = new SpaceFixture();

        CombatOddsOptions options =
                service.options(fixture.harness.game, fixture.request(fixture.sol(Map.of("dn", 2))));

        List<CombatOddsOptions.Switch> switches = options.sides().attacker().switches();
        assertTrue(switches.stream().allMatch(option -> option.kind() != null));
        assertEquals(
                WhatIfToggles.ToggleKind.ACTION_CARD,
                switchNamed(switches, "Morale Boost").kind());
        assertEquals(
                WhatIfToggles.ToggleKind.TACTIC,
                switchNamed(switches, "Don't risk Direct Hit").kind());
        assertFalse(
                switchNamed(switches, "Morale Boost").description().contains("Action Card"),
                "the kind travels as a field, not inside the description");
    }

    private static CombatOddsOptions.Switch switchNamed(List<CombatOddsOptions.Switch> switches, String label) {
        return switches.stream()
                .filter(option -> option.label().equals(label))
                .findFirst()
                .orElseThrow(() -> new AssertionError(label + " is not offered: " + switches));
    }

    @Test
    void aSwitchedOnActionCardComesWithABaseline() {
        SpaceFixture fixture = new SpaceFixture();
        CombatOddsRequest plain = fixture.request(fixture.sol(Map.of("dn", 2)));
        String moraleBoost =
                switchToken(service.options(fixture.harness.game, plain).sides().attacker(), "Morale Boost");

        CombatOddsResponse response = service.simulate(
                fixture.harness.game,
                fixture.request(withSwitches(fixture.sol(Map.of("dn", 2)), List.of(moraleBoost))));

        assertNotNull(response.baseline());
        assertTrue(response.result().attackerWins() >= response.baseline().attackerWins());
        assertTrue(response.dropped().attacker().isEmpty());
    }

    @Test
    void aTokenTheSideCannotUseIsReportedAsDropped() {
        SpaceFixture fixture = new SpaceFixture();

        CombatOddsResponse response = service.simulate(
                fixture.harness.game,
                fixture.request(withSwitches(fixture.sol(Map.of("dn", 2)), List.of("a.notacard"))));

        assertEquals(List.of("a.notacard"), response.dropped().attacker());
        assertEquals(List.of(), response.dropped().defender());
        assertNull(response.baseline());
    }

    @Test
    void researchingAUnitUpgradeInTheScenarioChangesTheOddsButNotTheGame() {
        SpaceFixture fixture = new SpaceFixture();
        CombatOddsOptions options =
                service.options(fixture.harness.game, fixture.request(fixture.sol(Map.of("dd", 2))));
        CombatOddsOptions.Tech destroyerII = options.sides().attacker().techs().stream()
                .filter(tech -> "dd2".equals(tech.id()))
                .findFirst()
                .orElseThrow();
        assertFalse(destroyerII.researched());
        assertTrue(destroyerII.unitUpgrade());

        CombatOddsResponse plain =
                service.simulate(fixture.harness.game, fixture.request(fixture.sol(Map.of("dd", 2))));
        CombatOddsResponse upgraded = service.simulate(
                fixture.harness.game, fixture.request(withTechs(fixture.sol(Map.of("dd", 2)), List.of("dd2"))));

        assertTrue(
                upgraded.result().attackerWins() > plain.result().attackerWins(),
                "destroyers hit on 8 instead of 9 once upgraded");
        assertFalse(fixture.sol.getTechs().contains("dd2"));
        assertFalse(fixture.sol.getUnitsOwned().contains("destroyer2"));
    }

    @Test
    void theOfferedUnitsFollowTheUpgradesChosenInTheScenario() {
        SpaceFixture fixture = new SpaceFixture();
        CombatOddsOptions upgraded = service.options(
                fixture.harness.game, fixture.request(withTechs(fixture.sol(Map.of("dd", 2)), List.of("dd2"))));

        CombatOddsOptions.Unit destroyer = upgraded.sides().attacker().units().stream()
                .filter(unit -> "dd".equals(unit.asyncId()))
                .findFirst()
                .orElseThrow();
        assertEquals("Destroyer II", destroyer.name());
    }

    @Test
    void aSideIsOfferedGenericTechnologiesAndOnlyItsOwnFactionTechnologies() {
        SpaceFixture fixture = new SpaceFixture();
        List<CombatOddsOptions.Tech> techs = service.options(
                        fixture.harness.game, fixture.request(fixture.sol(Map.of("dd", 2))))
                .sides()
                .attacker()
                .techs();

        List<String> factions = techs.stream()
                .map(tech -> Mapper.getTech(tech.id()).getFaction().orElse(""))
                .toList();
        assertTrue(factions.contains("sol"), "Sol's own faction technologies are offered");
        assertTrue(
                factions.stream().allMatch(faction -> faction.isEmpty() || "sol".equals(faction)),
                "no other faction's technologies, in the game or not, are offered: " + factions);
    }

    @Test
    void anUnknownTechnologyIsABadRequest() {
        SpaceFixture fixture = new SpaceFixture();

        CombatOddsRefusedException refused = assertThrows(
                CombatOddsRefusedException.class,
                () -> service.simulate(
                        fixture.harness.game,
                        fixture.request(withTechs(fixture.sol(Map.of("dn", 2)), List.of("notatech")))));

        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
    }

    @Test
    void fogOfWarGamesAreRefused() {
        SpaceFixture fixture = new SpaceFixture();
        fixture.harness.game.setFowMode(true);

        CombatOddsRefusedException refused = assertThrows(
                CombatOddsRefusedException.class,
                () -> service.simulate(fixture.harness.game, fixture.request(fixture.sol(Map.of("dn", 2)))));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, refused.getStatus());
    }

    @Test
    void aSideCannotFightItself() {
        SpaceFixture fixture = new SpaceFixture();
        CombatOddsRequest request = new CombatOddsRequest(
                fixture.tile.getPosition(),
                null,
                CombatOddsScope.SPACE,
                fixture.sol(Map.of("dn", 1)),
                fixture.sol(Map.of("dn", 1)));

        CombatOddsRefusedException refused =
                assertThrows(CombatOddsRefusedException.class, () -> service.simulate(fixture.harness.game, request));

        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
    }

    @Test
    void anUnknownUnitIsABadRequest() {
        SpaceFixture fixture = new SpaceFixture();

        CombatOddsRefusedException refused = assertThrows(
                CombatOddsRefusedException.class,
                () -> service.simulate(fixture.harness.game, fixture.request(fixture.sol(Map.of("zz", 1)))));

        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
    }

    // Sol lands four infantry on a planet Mentak holds with one infantry.
    private static final class GroundFixture {
        final CombatTestHarness harness = new CombatTestHarness();
        final Player sol = harness.player("sol");
        final Player mentak = harness.player("mentak");
        final Tile tile = harness.tile("26");
        final String planet = tile.getPlanetUnitHolders().getFirst().getName();

        GroundFixture() {
            CombatTestHarness.add(tile, planet, mentak, UnitType.Infantry, 1);
        }

        CombatOddsRequest request(CombatOddsRequest.Side defender) {
            return new CombatOddsRequest(
                    tile.getPosition(), planet, CombatOddsScope.GROUND, side(sol, Map.of("gf", 4)), defender);
        }

        CombatOddsRequest.Side mentak() {
            return side(mentak, Map.of("gf", 1));
        }
    }

    @Test
    void groundOddsReportTheChanceOfTakingThePlanet() {
        GroundFixture fixture = new GroundFixture();

        CombatOddsResponse response = service.simulate(fixture.harness.game, fixture.request(fixture.mentak()));

        assertNotNull(response.result().planetTaken());
        assertTrue(response.result().planetTaken() > 0.8, "four infantry take a planet held by one");
        assertFalse(response.result().planetTaken() > 1.0);
    }

    @Test
    void defendingPdsInTheScenarioShootTheLandingForceButStayOffTheBoard() {
        GroundFixture fixture = new GroundFixture();

        CombatOddsResponse without = service.simulate(fixture.harness.game, fixture.request(fixture.mentak()));
        CombatOddsResponse with = service.simulate(fixture.harness.game, fixture.request(withPds(fixture.mentak(), 3)));

        assertTrue(
                with.result().planetTaken() < without.result().planetTaken(),
                "three PDS fire space cannon defense at the landing infantry");
        assertEquals(
                0,
                fixture.tile
                        .getUnitHolderFromPlanet(fixture.planet)
                        .getUnitCount(Units.getUnitKey(UnitType.Pds, fixture.mentak.getColorID())));
    }

    @Test
    void theDefenderIsOfferedBunkerAgainstAnInvasion() {
        GroundFixture fixture = new GroundFixture();

        CombatOddsOptions options = service.options(fixture.harness.game, fixture.request(fixture.mentak()));

        assertTrue(
                options.sides().defender().switches().stream().anyMatch(option -> "e.bunker".equals(option.token())));
        assertTrue(
                options.sides().attacker().switches().stream().noneMatch(option -> "e.bunker".equals(option.token())));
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
                side(sol, Map.of("dn", 2, "gf", 4)),
                side(mentak, Map.of("dd", 1, "gf", 1)));

        CombatOddsResponse response = service.simulate(harness.game, request);

        CombatOddsResponse.Result result = response.result();
        assertEquals(1.0, result.attackerWins() + result.defenderWins() + result.draws(), 1e-9);
        assertTrue(result.planetTaken() > 0.7, "two dreadnoughts clear one destroyer, then four infantry land");
    }
}
