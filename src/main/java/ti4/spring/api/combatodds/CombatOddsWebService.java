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
import ti4.model.UnitModel;
import ti4.service.combat.odds.CampaignOddsRequest;
import ti4.service.combat.odds.CombatOddsService;
import ti4.service.combat.odds.GroundOddsRequest;
import ti4.service.combat.odds.OddsRequest;
import ti4.service.combat.odds.OddsResultRenderer;
import ti4.service.combat.odds.planner.BattlePlannerService;
import ti4.service.combat.odds.whatif.CombatScope;
import ti4.service.combat.odds.whatif.OpponentAssumptions;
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

    public CombatOddsResponse simulate(Game game, Player requester, CombatOddsRequest request) {
        if (game.isFowMode()) {
            throw CombatOddsRefusedException.unprocessable("Combat odds are not available in Fog of War games.");
        }
        Battle battle = battle(game, requester, request);
        return switch (request.scope()) {
            case SPACE -> space(battle, request);
            case GROUND -> ground(battle, request);
            case CAMPAIGN -> campaign(battle, request);
        };
    }

    private record Battle(
            Game game,
            Tile tile,
            Planet planet,
            Player requester,
            Player attacker,
            Player defender,
            CombatOddsRequest.Side attackerSide,
            CombatOddsRequest.Side defenderSide) {

        boolean requesterAttacks() {
            return requester == attacker;
        }

        Player opponent() {
            return requesterAttacks() ? defender : attacker;
        }

        SimSideInput attackerInput(Predicate<UnitModel> kind) {
            return sideInput(attacker, attackerSide, kind);
        }

        SimSideInput defenderInput(Predicate<UnitModel> kind) {
            return sideInput(defender, defenderSide, kind);
        }
    }

    private record Switches(WhatIfToggles.Resolution own, WhatIfToggles.Resolution assumed) {

        boolean anyApplied() {
            return !own.applied().isEmpty() || !assumed.applied().isEmpty();
        }

        SimHypotheticals forAttacker(boolean requesterAttacks) {
            return requesterAttacks ? own.hypotheticals() : assumed.hypotheticals();
        }

        SimHypotheticals forDefender(boolean requesterAttacks) {
            return requesterAttacks ? assumed.hypotheticals() : own.hypotheticals();
        }

        CombatSimStateMapper.InvasionOptions invasionOptions(boolean requesterAttacks) {
            return requesterAttacks ? own.invasionOptions() : CombatSimStateMapper.InvasionOptions.NONE;
        }
    }

    private static Battle battle(Game game, Player requester, CombatOddsRequest request) {
        if (request.scope() == null) throw CombatOddsRefusedException.badRequest("A combat scope is required.");
        if (request.attacker() == null || request.defender() == null) {
            throw CombatOddsRefusedException.badRequest("Both an attacker and a defender are required.");
        }
        Tile tile = request.position() == null ? null : game.getTileByPosition(request.position());
        if (tile == null) throw CombatOddsRefusedException.badRequest("The system is not on the map.");
        Planet planet = planet(tile, request);
        Player attacker = player(game, request.attacker().faction());
        Player defender = player(game, request.defender().faction());
        if (attacker == defender) {
            throw CombatOddsRefusedException.badRequest("The attacker and the defender must be different players.");
        }
        if (requester != attacker && requester != defender) {
            throw CombatOddsRefusedException.unprocessable("You can only run combat odds for a combat you fight in.");
        }
        return new Battle(game, tile, planet, requester, attacker, defender, request.attacker(), request.defender());
    }

    private static Planet planet(Tile tile, CombatOddsRequest request) {
        if (request.scope() == CombatOddsScope.SPACE) return null;
        Planet planet = request.planet() == null ? null : tile.getUnitHolderFromPlanet(request.planet());
        if (planet == null) throw CombatOddsRefusedException.badRequest("The planet is not in that system.");
        return planet;
    }

    private static Player player(Game game, String faction) {
        Player player = faction == null ? null : game.getPlayerFromColorOrFaction(faction);
        if (player == null || !player.isRealPlayer()) {
            throw CombatOddsRefusedException.badRequest("No player plays " + faction + " in this game.");
        }
        return player;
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
            if (count < 0 || count > BattlePlannerService.MAX_UNITS_PER_TYPE) {
                throw CombatOddsRefusedException.badRequest(
                        "Unit counts must be between 0 and " + BattlePlannerService.MAX_UNITS_PER_TYPE + ".");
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

    private static CombatOddsResponse space(Battle battle, CombatOddsRequest request) {
        CombatScope scope = new CombatScope(SimCombatKind.SPACE, true, battle.requesterAttacks(), null);
        Switches switches = resolve(battle, scope, request);
        SimSideInput attacker = battle.attackerInput(SHIPS);
        SimSideInput defender = battle.defenderInput(SHIPS);
        OddsRequest baseline = new OddsRequest(battle.game(), battle.tile(), attacker, defender);

        CombatOddsService.OddsOutcome shown;
        CombatOddsResponse.Result baselineResult = null;
        if (switches.anyApplied()) {
            OddsRequest whatIf = new OddsRequest(
                    battle.game(),
                    battle.tile(),
                    attacker.withHypotheticals(switches.forAttacker(battle.requesterAttacks())),
                    defender.withHypotheticals(switches.forDefender(battle.requesterAttacks())));
            CombatOddsService.WhatIfOutcome pair = CombatOddsService.computeWhatIf(baseline, whatIf);
            shown = pair.whatIf();
            baselineResult = spaceResult(pair.baseline().result());
        } else {
            shown = CombatOddsService.compute(baseline);
        }
        return response(
                battle,
                scope,
                request,
                switches,
                spaceResult(shown.result()),
                baselineResult,
                modelled(List.of(shown.spec())));
    }

    private static CombatOddsResponse ground(Battle battle, CombatOddsRequest request) {
        CombatScope scope = groundScope(battle);
        Switches switches = resolve(battle, scope, request);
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
                    attacker.withHypotheticals(switches.forAttacker(battle.requesterAttacks())),
                    defender.withHypotheticals(switches.forDefender(battle.requesterAttacks())),
                    switches.invasionOptions(battle.requesterAttacks()));
            CombatOddsService.GroundWhatIfOutcome pair = CombatOddsService.computeWhatIfInvasion(baseline, whatIf);
            shown = pair.whatIf();
            baselineResult = groundResult(pair.baseline().figures());
        } else {
            shown = CombatOddsService.computeInvasion(baseline);
        }
        return response(
                battle,
                scope,
                request,
                switches,
                groundResult(shown.figures()),
                baselineResult,
                modelled(List.of(shown.spec())));
    }

    private static CombatOddsResponse campaign(Battle battle, CombatOddsRequest request) {
        CombatScope scope = groundScope(battle);
        Switches switches = resolve(battle, scope, request);
        SimSideInput spaceAttacker = battle.attackerInput(SHIPS);
        SimSideInput spaceDefender = spaceAttacker.unitCounts().isEmpty()
                ? new SimSideInput(battle.defender(), Map.of(), Map.of(), SimHypotheticals.NONE, true)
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
                    groundAttacker.withHypotheticals(switches.forAttacker(battle.requesterAttacks())),
                    groundDefender.withHypotheticals(switches.forDefender(battle.requesterAttacks())),
                    switches.invasionOptions(battle.requesterAttacks()));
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
                battle, scope, request, switches, campaignResult(shown.result()), baselineResult, modelled(specs));
    }

    private static CombatScope groundScope(Battle battle) {
        return battle.requesterAttacks()
                ? CombatScope.groundAttacker(true, battle.planet())
                : CombatScope.groundDefender(true, battle.planet());
    }

    private static Switches resolve(Battle battle, CombatScope scope, CombatOddsRequest request) {
        WhatIfToggles.Resolution own =
                WhatIfToggles.resolve(battle.game(), battle.tile(), battle.requester(), scope, request.toggles());
        WhatIfToggles.Resolution assumed = OpponentAssumptions.resolve(
                battle.game(), battle.tile(), battle.requester(), battle.opponent(), scope, request.assumptions());
        return new Switches(own, assumed);
    }

    private static CombatOddsResponse response(
            Battle battle,
            CombatScope scope,
            CombatOddsRequest request,
            Switches switches,
            CombatOddsResponse.Result result,
            CombatOddsResponse.Result baseline,
            CombatOddsResponse.Modelled modelled) {
        List<CombatOddsResponse.Toggle> toggles = toggles(
                WhatIfToggles.availableToggles(battle.game(), battle.tile(), battle.requester(), scope),
                request.toggles());
        List<CombatOddsResponse.Toggle> assumptions = toggles(
                OpponentAssumptions.availableAssumptions(
                        battle.game(), battle.tile(), battle.requester(), battle.opponent(), scope),
                request.assumptions());
        List<String> dropped = new ArrayList<>(droppedTokens(request.toggles(), switches.own()));
        dropped.addAll(droppedTokens(request.assumptions(), switches.assumed()));
        return new CombatOddsResponse(result, baseline, toggles, assumptions, dropped, modelled);
    }

    private static List<CombatOddsResponse.Toggle> toggles(
            List<WhatIfToggles.ToggleOption> options, Collection<String> onTokens) {
        Set<String> on = new HashSet<>(onTokens);
        return options.stream()
                .map(option -> new CombatOddsResponse.Toggle(
                        option.token(), option.label(), option.description(), on.contains(option.token())))
                .toList();
    }

    private static List<String> droppedTokens(Collection<String> requested, WhatIfToggles.Resolution resolution) {
        Set<String> applied = new HashSet<>();
        resolution.applied().forEach(option -> applied.add(option.token()));
        return requested.stream().filter(token -> !applied.contains(token)).toList();
    }

    private static CombatOddsResponse.Modelled modelled(List<CombatSimStateMapper.SimBattleSpec> specs) {
        return new CombatOddsResponse.Modelled(modelledLabels(specs, true), modelledLabels(specs, false));
    }

    private static List<String> modelledLabels(List<CombatSimStateMapper.SimBattleSpec> specs, boolean attackerSide) {
        Set<String> labels = new LinkedHashSet<>();
        for (CombatSimStateMapper.SimBattleSpec spec : specs) {
            labels.addAll(OddsResultRenderer.autoModeledSideLabels(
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

    private static CombatOddsResponse.Result groundResult(OddsResultRenderer.GroundOddsFigures figures) {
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
