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
import ti4.service.combat.sim.SimCombatKind;
import ti4.service.combat.sim.SimHypotheticals;
import ti4.service.combat.sim.SimPhase;
import ti4.service.combat.sim.SimSideInput;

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

        Game game() {
            return scenario.game();
        }

        Tile tile() {
            return scenario.tile();
        }

        Planet planet() {
            return scenario.planet();
        }

        SimSideInput attackerInput(Predicate<UnitModel> kind) {
            return sideInput(scenario.attacker(), request.attacker(), kind);
        }

        SimSideInput defenderInput(Predicate<UnitModel> kind) {
            return sideInput(scenario.defender(), request.defender(), kind);
        }

        Switches switches() {
            return new Switches(
                    resolve(scenario, request.scope(), true, request.attacker().switches()),
                    resolve(scenario, request.scope(), false, request.defender().switches()));
        }
    }

    private record Switches(WhatIfToggles.Resolution attacker, WhatIfToggles.Resolution defender) {

        boolean anyApplied() {
            return !attacker.applied().isEmpty() || !defender.applied().isEmpty();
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
        SimSideInput attacker = battle.attackerInput(SHIPS);
        SimSideInput defender = battle.defenderInput(SHIPS);
        OddsRequest baseline = new OddsRequest(battle.game(), battle.tile(), attacker, defender);

        CombatOddsService.OddsOutcome shown;
        CombatOddsResponse.Result baselineResult = null;
        if (switches.anyApplied()) {
            OddsRequest whatIf = new OddsRequest(
                    battle.game(),
                    battle.tile(),
                    attacker.withHypotheticals(switches.attacker().hypotheticals()),
                    defender.withHypotheticals(switches.defender().hypotheticals()));
            CombatOddsService.WhatIfOutcome pair = CombatOddsService.computeWhatIf(baseline, whatIf);
            shown = pair.whatIf();
            baselineResult = spaceResult(pair.baseline().result());
        } else {
            shown = CombatOddsService.compute(baseline);
        }
        return response(battle, switches, spaceResult(shown.result()), baselineResult, List.of(shown.spec()));
    }

    private static CombatOddsResponse ground(Battle battle) {
        Switches switches = battle.switches();
        SimSideInput attacker = battle.attackerInput(GROUND_FORCES);
        SimSideInput defender = battle.defenderInput(GROUND_FORCES);
        GroundOddsRequest baseline =
                new GroundOddsRequest(battle.game(), battle.tile(), battle.planet(), attacker, defender);

        CombatOddsService.GroundOddsOutcome shown;
        CombatOddsResponse.Result baselineResult = null;
        if (switches.anyApplied()) {
            GroundOddsRequest whatIf = new GroundOddsRequest(
                    battle.game(),
                    battle.tile(),
                    battle.planet(),
                    attacker.withHypotheticals(switches.attacker().hypotheticals()),
                    defender.withHypotheticals(switches.defender().hypotheticals()),
                    switches.attacker().invasionOptions());
            CombatOddsService.GroundWhatIfOutcome pair = CombatOddsService.computeWhatIfInvasion(baseline, whatIf);
            shown = pair.whatIf();
            baselineResult = groundResult(pair.baseline().figures());
        } else {
            shown = CombatOddsService.computeInvasion(baseline);
        }
        return response(battle, switches, groundResult(shown.figures()), baselineResult, List.of(shown.spec()));
    }

    private static CombatOddsResponse campaign(Battle battle) {
        Switches switches = battle.switches();
        SimSideInput spaceAttacker = battle.attackerInput(SHIPS);
        SimSideInput spaceDefender = spaceAttacker.unitCounts().isEmpty()
                ? new SimSideInput(battle.scenario().defender(), Map.of(), Map.of(), SimHypotheticals.NONE, true)
                : battle.defenderInput(SHIPS);
        SimSideInput groundAttacker = battle.attackerInput(GROUND_FORCES);
        SimSideInput groundDefender = battle.defenderInput(GROUND_FORCES);
        CampaignOddsRequest baseline = new CampaignOddsRequest(
                battle.game(),
                battle.tile(),
                battle.planet(),
                spaceAttacker,
                spaceDefender,
                groundAttacker,
                groundDefender);

        CombatOddsService.CampaignOddsOutcome shown;
        CombatOddsResponse.Result baselineResult = null;
        if (switches.anyApplied()) {
            CampaignOddsRequest whatIf = new CampaignOddsRequest(
                    battle.game(),
                    battle.tile(),
                    battle.planet(),
                    spaceAttacker,
                    spaceDefender,
                    groundAttacker.withHypotheticals(switches.attacker().hypotheticals()),
                    groundDefender.withHypotheticals(switches.defender().hypotheticals()),
                    switches.attacker().invasionOptions());
            CombatOddsService.CampaignWhatIfOutcome pair = CombatOddsService.computeWhatIfCampaign(baseline, whatIf);
            shown = pair.whatIf();
            baselineResult = campaignResult(pair.baseline().result());
        } else {
            shown = CombatOddsService.computeCampaign(baseline);
        }
        List<CombatSimStateMapper.SimBattleSpec> specs = new ArrayList<>();
        if (shown.spec().spaceSpec() != null) specs.add(shown.spec().spaceSpec());
        specs.add(shown.spec().invasionSpec());
        return response(battle, switches, campaignResult(shown.result()), baselineResult, specs);
    }

    private static CombatOddsResponse response(
            Battle battle,
            Switches switches,
            CombatOddsResponse.Result result,
            CombatOddsResponse.Result baseline,
            List<CombatSimStateMapper.SimBattleSpec> specs) {
        PerSide<List<String>> dropped = new PerSide<>(
                droppedTokens(battle.request().attacker().switches(), switches.attacker()),
                droppedTokens(battle.request().defender().switches(), switches.defender()));
        return new CombatOddsResponse(result, baseline, dropped, modelled(specs));
    }

    private static List<String> droppedTokens(Collection<String> requested, WhatIfToggles.Resolution resolution) {
        Set<String> applied = new HashSet<>();
        resolution.applied().forEach(option -> applied.add(option.token()));
        return requested.stream().filter(token -> !applied.contains(token)).toList();
    }

    private static PerSide<List<String>> modelled(List<CombatSimStateMapper.SimBattleSpec> specs) {
        return new PerSide<>(modelledLabels(specs, true), modelledLabels(specs, false));
    }

    private static List<String> modelledLabels(List<CombatSimStateMapper.SimBattleSpec> specs, boolean attackerSide) {
        Set<String> labels = new LinkedHashSet<>();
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
