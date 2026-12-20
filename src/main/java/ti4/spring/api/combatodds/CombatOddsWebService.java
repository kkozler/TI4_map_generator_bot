package ti4.spring.api.combatodds;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.springframework.stereotype.Service;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.persistence.GameSnapshots;
import ti4.model.Mapper;
import ti4.model.UnitModel;
import ti4.service.combat.odds.CampaignOddsRequest;
import ti4.service.combat.odds.CombatOddsService;
import ti4.service.combat.odds.GroundOddsRequest;
import ti4.service.combat.odds.OddsRequest;
import ti4.service.combat.odds.SimEffectLabels;
import ti4.service.combat.odds.whatif.CombatScope;
import ti4.service.combat.odds.whatif.SwitchSource;
import ti4.service.combat.odds.whatif.WhatIfToggles;
import ti4.service.combat.sim.CombatSimCampaignResult;
import ti4.service.combat.sim.CombatSimResult;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimBoardChange;
import ti4.service.combat.sim.SimCombatKind;
import ti4.service.combat.sim.SimEffectContext;
import ti4.service.combat.sim.SimHypotheticals;
import ti4.service.combat.sim.SimPhase;
import ti4.service.combat.sim.SimSideInput;
import ti4.service.combat.sim.SimUnitChange;

@Service
public class CombatOddsWebService {

    private static final Predicate<UnitModel> SHIPS = UnitModel::getIsShip;
    private static final Predicate<UnitModel> GROUND_FORCES = UnitModel::getIsGroundForce;

    public CombatOddsOptions options(Game game, CombatOddsRequest request) {
        CombatOddsScenario scenario = CombatOddsScenario.of(game, request);
        return new CombatOddsOptions(new PerSide<>(
                new CombatOddsOptions.SideOptions(
                        units(scenario.attacker()),
                        scenario.techs().attacker(),
                        switchOptions(scenario, request.scope(), true)),
                new CombatOddsOptions.SideOptions(
                        units(scenario.defender()),
                        scenario.techs().defender(),
                        switchOptions(scenario, request.scope(), false))));
    }

    private static List<CombatOddsOptions.Unit> units(Player player) {
        Map<String, CombatOddsOptions.Unit> units = new LinkedHashMap<>();
        for (String unitId : player.getUnitsOwned()) {
            UnitModel model = Mapper.getUnit(unitId);
            if (model == null || units.containsKey(model.getAsyncId())) continue;
            UnitModel owned = player.getUnitFromAsyncID(model.getAsyncId());
            if (owned == null) continue;
            units.put(
                    owned.getAsyncId(),
                    new CombatOddsOptions.Unit(owned.getAsyncId(), owned.getName(), owned.getSustainDamage()));
        }
        return List.copyOf(units.values());
    }

    public CombatOddsResponse simulate(Game game, CombatOddsRequest request) {
        Battle battle = new Battle(CombatOddsScenario.of(game, request), request);
        return switch (request.scope()) {
            case SPACE -> space(battle);
            case GROUND -> ground(battle);
            case CAMPAIGN -> campaign(battle);
        };
    }

    private record Battle(CombatOddsScenario scenario, CombatOddsRequest request) {

        Board baseline() {
            return new Board(
                    scenario.game(), scenario.tile(), scenario.planet(), scenario.attacker(), scenario.defender());
        }

        Switches switches() {
            return new Switches(
                    resolve(scenario, request.scope(), true, request.attacker().switches()),
                    resolve(scenario, request.scope(), false, request.defender().switches()));
        }

        SimSideInput input(Board board, boolean attackerSide, Predicate<UnitModel> kind) {
            return input(board, attackerSide, kind, List.of());
        }

        SimSideInput input(Board board, boolean attackerSide, Predicate<UnitModel> kind, List<SimUnitChange> switched) {
            CombatOddsRequest.Side side = attackerSide ? request.attacker() : request.defender();
            SimSideInput input = sideInput(board.player(attackerSide), side, kind);
            for (WhatIfToggles.NamedUnitChange auto : board.autoUnitChanges(attackerSide, kind == GROUND_FORCES)) {
                input = auto.change().applyTo(input);
            }
            for (SimUnitChange change : switched) {
                input = change.applyTo(input);
            }
            return input;
        }
    }

    private record Board(Game game, Tile tile, Planet planet, Player attacker, Player defender) {

        Player player(boolean attackerSide) {
            return attackerSide ? attacker : defender;
        }

        Board with(Switches switches) {
            List<SimBoardChange> attackerChanges = switches.attacker().boardChanges();
            List<SimBoardChange> defenderChanges = switches.defender().boardChanges();
            if (attackerChanges.isEmpty() && defenderChanges.isEmpty()) return this;
            Game copy = GameSnapshots.copy(game);
            Tile copyTile = copy.getTileByPosition(tile.getPosition());
            Planet copyPlanet = planet == null ? null : copyTile.getUnitHolderFromPlanet(planet.getName());
            Player copyAttacker = copy.getPlayer(attacker.getUserID());
            Player copyDefender = copy.getPlayer(defender.getUserID());
            attackerChanges.forEach(change -> change.apply(copy, copyTile, copyAttacker));
            defenderChanges.forEach(change -> change.apply(copy, copyTile, copyDefender));
            return new Board(copy, copyTile, copyPlanet, copyAttacker, copyDefender);
        }

        List<WhatIfToggles.NamedUnitChange> autoUnitChanges(boolean attackerSide, boolean ground) {
            SimEffectContext context = new SimEffectContext(
                    game,
                    tile,
                    ground ? planet : null,
                    player(attackerSide),
                    player(!attackerSide),
                    Map.of(),
                    ground,
                    true,
                    attackerSide);
            return WhatIfToggles.autoUnitChanges(context);
        }
    }

    private record Switches(WhatIfToggles.Resolution attacker, WhatIfToggles.Resolution defender) {
        static final Switches NONE = new Switches(
                new WhatIfToggles.Resolution(SimHypotheticals.NONE, List.of(), List.of()),
                new WhatIfToggles.Resolution(SimHypotheticals.NONE, List.of(), List.of()));

        boolean anyApplied() {
            return !attacker.applied().isEmpty() || !defender.applied().isEmpty();
        }

        List<SimUnitChange> unitChanges(boolean attackerSide) {
            return (attackerSide ? attacker : defender).unitChanges();
        }
    }

    private static CombatScope switchScope(CombatOddsScenario scenario, CombatOddsScope scope, boolean attackerSide) {
        return scope == CombatOddsScope.SPACE
                ? new CombatScope(SimCombatKind.SPACE, true, attackerSide, null)
                : new CombatScope(SimCombatKind.GROUND, true, attackerSide, scenario.planet());
    }

    private static SwitchSource source(CombatOddsScenario scenario, boolean attackerSide) {
        return SwitchSource.catalog(scenario.game(), attackerSide ? scenario.attacker() : scenario.defender());
    }

    private static List<CombatOddsOptions.Switch> switchOptions(
            CombatOddsScenario scenario, CombatOddsScope scope, boolean attackerSide) {
        return WhatIfToggles.availableToggles(
                        scenario.game(),
                        scenario.tile(),
                        source(scenario, attackerSide),
                        switchScope(scenario, scope, attackerSide))
                .stream()
                .map(option -> new CombatOddsOptions.Switch(
                        option.token(), option.label(), option.kind(), option.description()))
                .toList();
    }

    private static WhatIfToggles.Resolution resolve(
            CombatOddsScenario scenario, CombatOddsScope scope, boolean attackerSide, List<String> tokens) {
        return WhatIfToggles.resolve(
                scenario.game(),
                scenario.tile(),
                source(scenario, attackerSide),
                switchScope(scenario, scope, attackerSide),
                tokens);
    }

    private static SimSideInput sideInput(Player player, CombatOddsRequest.Side side, Predicate<UnitModel> kind) {
        Map<UnitModel, Integer> units = units(player, side.units(), kind);
        Map<UnitModel, Integer> damaged = new LinkedHashMap<>();
        units(player, side.damaged(), kind).forEach((unit, count) -> {
            int capped = Math.min(count, units.getOrDefault(unit, 0));
            if (capped > 0 && unit.getSustainDamage()) damaged.put(unit, capped);
        });
        return new SimSideInput(player, units, damaged, SimHypotheticals.NONE, true);
    }

    private static Map<UnitModel, Integer> units(
            Player player, Map<String, Integer> countsByAsyncId, Predicate<UnitModel> kind) {
        Map<UnitModel, Integer> units = new LinkedHashMap<>();
        int total = 0;
        for (Map.Entry<String, Integer> entry : countsByAsyncId.entrySet()) {
            int count = entry.getValue() == null ? 0 : entry.getValue();
            if (count < 0 || count > CombatOddsService.MAX_UNITS_PER_TYPE) {
                throw CombatOddsRefusedException.badRequest(
                        "Unit counts must be between 0 and " + CombatOddsService.MAX_UNITS_PER_TYPE + ".");
            }
            UnitModel unit = player.getPriorityUnitByAsyncID(entry.getKey(), null);
            if (unit == null) throw CombatOddsRefusedException.badRequest("Unknown unit: " + entry.getKey() + ".");
            if (count == 0 || !kind.test(unit)) continue;
            units.merge(unit, count, Integer::sum);
            total += count;
        }
        if (total > CombatOddsService.MAX_UNITS_PER_SIDE) {
            throw CombatOddsRefusedException.badRequest(
                    "A side can have at most " + CombatOddsService.MAX_UNITS_PER_SIDE + " units.");
        }
        return units;
    }

    private static CombatOddsResponse space(Battle battle) {
        Switches switches = battle.switches();
        Board board = battle.baseline();
        OddsRequest baseline = new OddsRequest(
                board.game(), board.tile(), battle.input(board, true, SHIPS), battle.input(board, false, SHIPS));

        CombatOddsService.OddsOutcome shown;
        CombatOddsResponse.Result baselineResult = null;
        Board shownBoard = board;
        if (switches.anyApplied()) {
            shownBoard = board.with(switches);
            OddsRequest whatIf = new OddsRequest(
                    shownBoard.game(),
                    shownBoard.tile(),
                    battle.input(shownBoard, true, SHIPS, switches.unitChanges(true))
                            .withHypotheticals(switches.attacker().hypotheticals()),
                    battle.input(shownBoard, false, SHIPS, switches.unitChanges(false))
                            .withHypotheticals(switches.defender().hypotheticals()));
            CombatOddsService.WhatIfOutcome pair = CombatOddsService.computeWhatIf(baseline, whatIf);
            shown = pair.whatIf();
            baselineResult = spaceResult(pair.baseline().result());
        } else {
            shown = CombatOddsService.compute(baseline);
        }
        return response(
                battle,
                switches,
                spaceResult(shown.result()),
                baselineResult,
                List.of(shown.spec()),
                autoUnitLabels(shownBoard, false));
    }

    private static CombatOddsResponse ground(Battle battle) {
        Switches switches = battle.switches();
        Board board = battle.baseline();
        GroundOddsRequest baseline = new GroundOddsRequest(
                board.game(),
                board.tile(),
                board.planet(),
                battle.input(board, true, GROUND_FORCES),
                battle.input(board, false, GROUND_FORCES));

        CombatOddsService.GroundOddsOutcome shown;
        CombatOddsResponse.Result baselineResult = null;
        Board shownBoard = board;
        if (switches.anyApplied()) {
            shownBoard = board.with(switches);
            GroundOddsRequest whatIf = new GroundOddsRequest(
                    shownBoard.game(),
                    shownBoard.tile(),
                    shownBoard.planet(),
                    battle.input(shownBoard, true, GROUND_FORCES, switches.unitChanges(true))
                            .withHypotheticals(switches.attacker().hypotheticals()),
                    battle.input(shownBoard, false, GROUND_FORCES, switches.unitChanges(false))
                            .withHypotheticals(switches.defender().hypotheticals()),
                    switches.attacker().invasionOptions());
            CombatOddsService.GroundWhatIfOutcome pair = CombatOddsService.computeWhatIfInvasion(baseline, whatIf);
            shown = pair.whatIf();
            baselineResult = groundResult(pair.baseline().figures());
        } else {
            shown = CombatOddsService.computeInvasion(baseline);
        }
        return response(
                battle,
                switches,
                groundResult(shown.figures()),
                baselineResult,
                List.of(shown.spec()),
                autoUnitLabels(shownBoard, true));
    }

    private static CombatOddsResponse campaign(Battle battle) {
        Switches switches = battle.switches();
        Board board = battle.baseline();
        CampaignOddsRequest baseline = campaignRequest(battle, board, Switches.NONE);

        CombatOddsService.CampaignOddsOutcome shown;
        CombatOddsResponse.Result baselineResult = null;
        Board shownBoard = board;
        if (switches.anyApplied()) {
            shownBoard = board.with(switches);
            CampaignOddsRequest whatIf = campaignRequest(battle, shownBoard, switches);
            CombatOddsService.CampaignWhatIfOutcome pair = CombatOddsService.computeWhatIfCampaign(baseline, whatIf);
            shown = pair.whatIf();
            baselineResult = campaignResult(pair.baseline().result());
        } else {
            shown = CombatOddsService.computeCampaign(baseline);
        }
        List<CombatSimStateMapper.SimBattleSpec> specs = new ArrayList<>();
        if (shown.spec().spaceSpec() != null) specs.add(shown.spec().spaceSpec());
        specs.add(shown.spec().invasionSpec());
        return response(
                battle,
                switches,
                campaignResult(shown.result()),
                baselineResult,
                specs,
                autoUnitLabels(shownBoard, true));
    }

    private static CampaignOddsRequest campaignRequest(Battle battle, Board board, Switches switches) {
        SimSideInput spaceAttacker = battle.input(board, true, SHIPS);
        SimSideInput spaceDefender = spaceAttacker.unitCounts().isEmpty()
                ? new SimSideInput(board.defender(), Map.of(), Map.of(), SimHypotheticals.NONE, true)
                : battle.input(board, false, SHIPS);
        return new CampaignOddsRequest(
                board.game(),
                board.tile(),
                board.planet(),
                spaceAttacker,
                spaceDefender,
                battle.input(board, true, GROUND_FORCES, switches.unitChanges(true))
                        .withHypotheticals(switches.attacker().hypotheticals()),
                battle.input(board, false, GROUND_FORCES, switches.unitChanges(false))
                        .withHypotheticals(switches.defender().hypotheticals()),
                switches.attacker().invasionOptions());
    }

    private static CombatOddsResponse response(
            Battle battle,
            Switches switches,
            CombatOddsResponse.Result result,
            CombatOddsResponse.Result baseline,
            List<CombatSimStateMapper.SimBattleSpec> specs,
            PerSide<List<String>> unitLabels) {
        PerSide<List<String>> dropped = new PerSide<>(
                droppedTokens(battle.request().attacker().switches(), switches.attacker()),
                droppedTokens(battle.request().defender().switches(), switches.defender()));
        return new CombatOddsResponse(result, baseline, dropped, modelled(specs, unitLabels));
    }

    private static PerSide<List<String>> autoUnitLabels(Board board, boolean ground) {
        return new PerSide<>(autoUnitLabels(board, true, ground), autoUnitLabels(board, false, ground));
    }

    private static List<String> autoUnitLabels(Board board, boolean attackerSide, boolean ground) {
        return board.autoUnitChanges(attackerSide, ground).stream()
                .map(WhatIfToggles.NamedUnitChange::name)
                .toList();
    }

    private static List<String> droppedTokens(Collection<String> requested, WhatIfToggles.Resolution resolution) {
        Set<String> applied = new HashSet<>();
        resolution.applied().forEach(option -> applied.add(option.token()));
        return requested.stream().filter(token -> !applied.contains(token)).toList();
    }

    private static PerSide<List<String>> modelled(
            List<CombatSimStateMapper.SimBattleSpec> specs, PerSide<List<String>> unitLabels) {
        return new PerSide<>(
                modelledLabels(specs, true, unitLabels.attacker()),
                modelledLabels(specs, false, unitLabels.defender()));
    }

    private static List<String> modelledLabels(
            List<CombatSimStateMapper.SimBattleSpec> specs, boolean attackerSide, List<String> unitLabels) {
        Set<String> labels = new LinkedHashSet<>(unitLabels);
        for (CombatSimStateMapper.SimBattleSpec spec : specs) {
            labels.addAll(SimEffectLabels.sideLabels(
                    (attackerSide ? spec.attackerEffects() : spec.defenderEffects()).effects(),
                    spec.volleySpecs().stream()
                            .anyMatch(volley -> volley.phase() == SimPhase.START_OF_COMBAT
                                    && volley.targetsAttacker() != attackerSide),
                    spec.volleySpecs().stream()
                            .anyMatch(volley -> volley.rerollMisses() && volley.targetsAttacker() != attackerSide)));
        }
        return List.copyOf(labels);
    }

    private static CombatOddsResponse.Result spaceResult(CombatSimResult result) {
        return new CombatOddsResponse.Result(
                result.attackerWinProbability(),
                result.defenderWinProbability(),
                result.drawProbability(),
                result.expectedAttackerSurvivors(),
                result.expectedDefenderSurvivors(),
                null,
                result.iterations());
    }

    private static CombatOddsResponse.Result groundResult(CombatOddsService.GroundOddsFigures figures) {
        CombatSimResult result = figures.result();
        return new CombatOddsResponse.Result(
                result.attackerWinProbability(),
                result.defenderWinProbability(),
                result.drawProbability(),
                figures.expectedAttackerGroundForces(),
                figures.expectedDefenderGroundForces(),
                result.attackerWinProbability(),
                result.iterations());
    }

    private static CombatOddsResponse.Result campaignResult(CombatSimCampaignResult result) {
        double iterations = Math.max(1, result.iterations());
        double taken = result.planetsTaken() / iterations;
        double annihilated = result.groundMutualAnnihilations() / iterations;
        return new CombatOddsResponse.Result(
                taken,
                Math.max(0, 1 - taken - annihilated),
                annihilated,
                result.expectedGroundAttackerSurvivors(),
                result.expectedGroundDefenderSurvivors(),
                taken,
                result.iterations());
    }
}
