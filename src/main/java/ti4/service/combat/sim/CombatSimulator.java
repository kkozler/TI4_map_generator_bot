package ti4.service.combat.sim;

import java.util.List;
import java.util.Objects;
import java.util.random.RandomGenerator;

public final class CombatSimulator {
    private static final SimPhase[] OPENER_PHASES = {SimPhase.SPACE_CANNON_OFFENSE, SimPhase.ANTI_FIGHTER_BARRAGE};

    private static final SimPhase[] HOOKED_OPENER_PHASES = {
        SimPhase.SPACE_CANNON_OFFENSE,
        SimPhase.ANTI_FIGHTER_BARRAGE,
        SimPhase.BOMBARDMENT,
        SimPhase.SPACE_CANNON_DEFENSE
    };

    static final int REPAIR_ROUND_CAP = 200;

    private CombatSimulator() {}

    public static CombatSimResult simulate(
            List<SimUnit> attackerUnits, List<SimUnit> defenderUnits, int iterations, RandomGenerator rng) {
        return simulate(attackerUnits, defenderUnits, List.of(), iterations, rng);
    }

    public static CombatSimResult simulate(
            List<SimUnit> attackerUnits,
            List<SimUnit> defenderUnits,
            List<SimVolley> openerVolleys,
            int iterations,
            RandomGenerator rng) {
        return simulate(
                attackerUnits, defenderUnits, openerVolleys, SimSideEffects.NONE, SimSideEffects.NONE, iterations, rng);
    }

    public static CombatSimResult simulate(
            List<SimUnit> attackerUnits,
            List<SimUnit> defenderUnits,
            List<SimVolley> openerVolleys,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects,
            int iterations,
            RandomGenerator rng) {
        return simulate(
                SimCombatKind.SPACE,
                attackerUnits,
                defenderUnits,
                openerVolleys,
                attackerEffects,
                defenderEffects,
                iterations,
                rng);
    }

    public static CombatSimResult simulate(
            SimCombatKind kind,
            List<SimUnit> attackerUnits,
            List<SimUnit> defenderUnits,
            List<SimVolley> openerVolleys,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects,
            int iterations,
            RandomGenerator rng) {
        if (iterations <= 0) {
            throw new IllegalArgumentException("iterations must be > 0, got " + iterations);
        }
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(openerVolleys, "openerVolleys");
        Objects.requireNonNull(attackerEffects, "attackerEffects");
        Objects.requireNonNull(defenderEffects, "defenderEffects");
        Objects.requireNonNull(rng, "rng");

        if (hasHookContent(kind, attackerUnits, defenderUnits, openerVolleys, attackerEffects, defenderEffects)) {
            return simulateHooked(
                    kind,
                    attackerUnits,
                    defenderUnits,
                    openerVolleys,
                    attackerEffects,
                    defenderEffects,
                    iterations,
                    rng);
        }
        return simulateLegacy(attackerUnits, defenderUnits, openerVolleys, iterations, rng);
    }

    private static boolean hasHookContent(
            SimCombatKind kind,
            List<SimUnit> attackerUnits,
            List<SimUnit> defenderUnits,
            List<SimVolley> openerVolleys,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects) {
        return kind == SimCombatKind.GROUND
                || sideHasHookContent(attackerEffects)
                || sideHasHookContent(defenderEffects)
                || unitsHaveHookContent(attackerUnits)
                || unitsHaveHookContent(defenderUnits)
                || volleysHaveHookContent(openerVolleys);
    }

    private static boolean sideHasHookContent(SimSideEffects sideEffects) {
        return !sideEffects.effects().isEmpty() || sideEffects.sustainPolicy() != SustainPolicy.RISK_DIRECT_HIT;
    }

    private static boolean unitsHaveHookContent(List<SimUnit> units) {
        for (SimUnit unit : units) {
            if ((unit.tags() & SimUnitTags.WIPES_SIDES_ON_DEATH) != 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean volleysHaveHookContent(List<SimVolley> openerVolleys) {
        for (SimVolley volley : openerVolleys) {
            if (volley.phase() == SimPhase.START_OF_COMBAT
                    || volley.phase() == SimPhase.BOMBARDMENT
                    || volley.phase() == SimPhase.SPACE_CANNON_DEFENSE
                    || volley.phase() == SimPhase.END_OF_GROUND_ROUND
                    || volley.policy() == SimAssignmentPolicy.COMBAT_ALL
                    || volley.policy() == SimAssignmentPolicy.GROUND_ALL
                    || volley.rerollMisses()) {
                return true;
            }
        }
        return false;
    }

    private static CombatSimResult simulateLegacy(
            List<SimUnit> attackerUnits,
            List<SimUnit> defenderUnits,
            List<SimVolley> openerVolleys,
            int iterations,
            RandomGenerator rng) {
        SideState attacker = new SideState(attackerUnits);
        SideState defender = new SideState(defenderUnits);
        VolleyState[] volleys = new VolleyState[openerVolleys.size()];
        for (int v = 0; v < volleys.length; v++) {
            volleys[v] = new VolleyState(openerVolleys.get(v), attacker, defender);
        }
        int[] volleyHits = new int[volleys.length];

        int attackerWins = 0;
        int defenderWins = 0;
        int draws = 0;
        int[] attackerSurvivorCounts = new int[attacker.unitCount() + 1];
        int[] defenderSurvivorCounts = new int[defender.unitCount() + 1];

        for (int i = 0; i < iterations; i++) {
            attacker.reset();
            defender.reset();

            for (SimPhase phase : OPENER_PHASES) {
                for (int v = 0; v < volleys.length; v++) {
                    if (volleys[v].phase == phase) {
                        volleyHits[v] = volleys[v].rollHits(rng);
                    }
                }
                for (int v = 0; v < volleys.length; v++) {
                    if (volleys[v].phase == phase) {
                        volleys[v].targetSide.assignVolleyHits(volleyHits[v], volleys[v].policy);
                    }
                }
            }

            boolean firstRound = true;
            while (attacker.alive() > 0
                    && defender.alive() > 0
                    && (attacker.hitters() > 0
                            || defender.hitters() > 0
                            || (firstRound
                                    && (attacker.firstRoundHitters() > 0 || defender.firstRoundHitters() > 0)))) {
                int attackerHits = attacker.rollHits(rng, firstRound);
                int defenderHits = defender.rollHits(rng, firstRound);
                attacker.assignHits(defenderHits);
                defender.assignHits(attackerHits);
                firstRound = false;
            }

            if (attacker.alive() == 0 && defender.alive() == 0) {
                draws++;
            } else if (defender.alive() == 0) {
                attackerWins++;
            } else if (attacker.alive() == 0) {
                defenderWins++;
            } else {
                draws++;
            }
            attackerSurvivorCounts[attacker.alive()]++;
            defenderSurvivorCounts[defender.alive()]++;
        }

        return new CombatSimResult(
                iterations, attackerWins, defenderWins, draws, attackerSurvivorCounts, defenderSurvivorCounts);
    }

    static CombatSimResult simulateHooked(
            List<SimUnit> attackerUnits,
            List<SimUnit> defenderUnits,
            List<SimVolley> openerVolleys,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects,
            int iterations,
            RandomGenerator rng) {
        return simulateHooked(
                SimCombatKind.SPACE,
                attackerUnits,
                defenderUnits,
                openerVolleys,
                attackerEffects,
                defenderEffects,
                iterations,
                rng);
    }

    static CombatSimResult simulateHooked(
            SimCombatKind kind,
            List<SimUnit> attackerUnits,
            List<SimUnit> defenderUnits,
            List<SimVolley> openerVolleys,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects,
            int iterations,
            RandomGenerator rng) {
        SideState attacker = new SideState(attackerUnits, attackerEffects, kind);
        SideState defender = new SideState(defenderUnits, defenderEffects, kind);
        attacker.bindOpposing(defender);
        defender.bindOpposing(attacker);
        VolleyState[] volleys = new VolleyState[openerVolleys.size()];
        for (int v = 0; v < volleys.length; v++) {
            volleys[v] = new VolleyState(openerVolleys.get(v), attacker, defender);
        }
        int[] volleyHits = new int[volleys.length];

        int attackerWins = 0;
        int defenderWins = 0;
        int draws = 0;
        int[] attackerSurvivorCounts = new int[attacker.unitCount() + 1];
        int[] defenderSurvivorCounts = new int[defender.unitCount() + 1];

        PassCounter passes = new PassCounter();
        boolean startOfCombatContent = attacker.effects.hasStartOfCombatContent()
                || defender.effects.hasStartOfCombatContent()
                || hasStartOfCombatVolleys(volleys);
        int[] endOfRoundVolleyOrder = buildEndOfRoundVolleyOrder(openerVolleys);

        for (int i = 0; i < iterations; i++) {
            runIteration(
                    kind,
                    attacker,
                    defender,
                    volleys,
                    volleyHits,
                    startOfCombatContent,
                    endOfRoundVolleyOrder,
                    rng,
                    passes);

            if (attacker.combatAlive() == 0 && defender.combatAlive() == 0) {
                draws++;
            } else if (defender.combatAlive() == 0) {
                attackerWins++;
            } else if (attacker.combatAlive() == 0) {
                defenderWins++;
            } else {
                draws++;
            }
            attackerSurvivorCounts[attacker.combatAlive()]++;
            defenderSurvivorCounts[defender.combatAlive()]++;
        }

        return new CombatSimResult(
                iterations, attackerWins, defenderWins, draws, attackerSurvivorCounts, defenderSurvivorCounts);
    }

    private static void runIteration(
            SimCombatKind kind,
            SideState attacker,
            SideState defender,
            VolleyState[] volleys,
            int[] volleyHits,
            boolean startOfCombatContent,
            int[] endOfRoundVolleyOrder,
            RandomGenerator rng,
            PassCounter passes) {
        attacker.resetHooked();
        defender.resetHooked();

        for (SimPhase phase : HOOKED_OPENER_PHASES) {
            for (int v = 0; v < volleys.length; v++) {
                if (volleys[v].phase == phase) {
                    volleyHits[v] = volleys[v].rollHitsHooked(rng);
                }
            }
            for (int v = 0; v < volleys.length; v++) {
                if (volleys[v].phase == phase) {
                    assignHookedVolley(attacker, defender, volleys[v], volleyHits[v], 0, rng, passes);
                }
            }
        }

        if (startOfCombatContent && bothAlive(attacker, defender)) {
            resolveStartOfCombat(attacker, defender, volleys, volleyHits, rng, passes);
        }

        if (bothAlive(attacker, defender)) {
            attacker.checkEmergencyRepairs();
            defender.checkEmergencyRepairs();
        }

        boolean firstRound = true;
        int round = 1;
        while (attacker.combatAlive() > 0
                && defender.combatAlive() > 0
                && round <= REPAIR_ROUND_CAP
                && (attacker.hitters() > 0
                        || defender.hitters() > 0
                        || (firstRound && (attacker.firstRoundHitters() > 0 || defender.firstRoundHitters() > 0)))) {
            int attackerHits = attacker.rollHitsHooked(rng, firstRound);
            int defenderHits = defender.rollHitsHooked(rng, firstRound);

            if (firstRound) {
                if (attacker.effects.warFunding && 10 * defenderHits > defender.rollExpectationTimesTen(true)) {
                    defenderHits = defender.rollHitsHooked(rng, true);
                }
                if (defender.effects.warFunding && 10 * attackerHits > attacker.rollExpectationTimesTen(true)) {
                    attackerHits = attacker.rollHitsHooked(rng, true);
                }
            }

            if ((firstRound && attacker.effects.warFunding) || round <= attacker.effects.selfRerollRounds) {
                attackerHits += attacker.rerollMissesPass(rng, firstRound);
            }
            if ((firstRound && defender.effects.warFunding) || round <= defender.effects.selfRerollRounds) {
                defenderHits += defender.rerollMissesPass(rng, firstRound);
            }

            int attackerRealized = attackerHits;
            int defenderRealized = defenderHits;
            if (kind == SimCombatKind.GROUND) {
                attackerRealized *= attacker.effects.roundHitMultiplier;
                defenderRealized *= defender.effects.roundHitMultiplier;
            }

            int attackerOutgoing = attackerRealized + (defenderHits > 0 ? attacker.effects.reprisalHits : 0);
            int defenderOutgoing = defenderRealized + (attackerHits > 0 ? defender.effects.reprisalHits : 0);
            attacker.assignHitsHooked(defenderOutgoing, round, passes.next());
            defender.assignHitsHooked(attackerOutgoing, round, passes.next());
            resolveDeathTriggers(attacker, defender, round, rng, passes);
            if (bothAlive(attacker, defender)) {
                resolveDevotion(attacker, defender, round, rng, passes);
            }
            if (endOfRoundVolleyOrder.length > 0 && bothAlive(attacker, defender)) {
                resolveEndOfRoundVolleys(
                        attacker, defender, volleys, volleyHits, endOfRoundVolleyOrder, round, rng, passes);
            }
            if (bothAlive(attacker, defender)) {
                attacker.endOfRoundRepairs(round);
                defender.endOfRoundRepairs(round);
            }
            firstRound = false;
            round++;
        }
    }

    public static CombatSimCampaignResult simulateCampaign(SimCampaignSpec spec, int iterations, RandomGenerator rng) {
        if (iterations <= 0) {
            throw new IllegalArgumentException("iterations must be > 0, got " + iterations);
        }
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(rng, "rng");

        boolean hasSpaceLeg = spec.spaceSpec() != null;
        boolean spaceContested = spec.spaceContested();
        BattleContext space = hasSpaceLeg ? BattleContext.of(spec.spaceSpec(), null, null) : null;
        BattleContext invasion = BattleContext.of(
                spec.invasionSpec(),
                hasSpaceLeg ? space.attacker : null,
                hasSpaceLeg ? spec.invasionVolleyCrossBindings() : null);

        int spaceAttackerWins = 0;
        int spaceDefenderWins = 0;
        int spaceDraws = 0;
        int planetsTaken = 0;
        int spaceNotWon = 0;
        int groundLosses = 0;
        int groundMutualAnnihilations = 0;
        int[] spaceAttackerSurvivorCounts = new int[hasSpaceLeg ? space.attacker.unitCount() + 1 : 1];
        int[] spaceDefenderSurvivorCounts = new int[hasSpaceLeg ? space.defender.unitCount() + 1 : 1];
        int[] groundAttackerSurvivorCounts = new int[invasion.attacker.unitCount() + 1];
        int[] groundDefenderSurvivorCounts = new int[invasion.defender.unitCount() + 1];

        for (int i = 0; i < iterations; i++) {
            boolean invade = true;
            if (hasSpaceLeg) {
                space.runIteration(rng);
                int attackerAlive = space.attacker.combatAlive();
                int defenderAlive = space.defender.combatAlive();
                if (attackerAlive == 0 && defenderAlive == 0) {
                    spaceDraws++;
                } else if (defenderAlive == 0) {
                    spaceAttackerWins++;
                } else if (attackerAlive == 0) {
                    spaceDefenderWins++;
                } else {
                    spaceDraws++;
                }
                spaceAttackerSurvivorCounts[attackerAlive]++;
                spaceDefenderSurvivorCounts[defenderAlive]++;
                if (spaceContested) {
                    invade = defenderAlive == 0 && attackerAlive > 0;
                }
            }
            if (!invade) {
                spaceNotWon++;
                continue;
            }
            invasion.runIteration(rng);
            int groundAttackerAlive = invasion.attacker.combatAlive();
            int groundDefenderAlive = invasion.defender.combatAlive();
            if (groundDefenderAlive == 0 && groundAttackerAlive > 0) {
                planetsTaken++;
            } else if (groundAttackerAlive == 0 && groundDefenderAlive > 0) {
                groundLosses++;
            } else {
                groundMutualAnnihilations++;
            }
            groundAttackerSurvivorCounts[groundAttackerAlive]++;
            groundDefenderSurvivorCounts[groundDefenderAlive]++;
        }

        return new CombatSimCampaignResult(
                iterations,
                spaceContested,
                spaceAttackerWins,
                spaceDefenderWins,
                spaceDraws,
                planetsTaken,
                spaceNotWon,
                groundLosses,
                groundMutualAnnihilations,
                spaceAttackerSurvivorCounts,
                spaceDefenderSurvivorCounts,
                groundAttackerSurvivorCounts,
                groundDefenderSurvivorCounts);
    }

    private static final class BattleContext {
        final SimCombatKind kind;
        final SideState attacker;
        final SideState defender;
        final VolleyState[] volleys;
        final int[] volleyHits;
        final boolean startOfCombatContent;
        final int[] endOfRoundVolleyOrder;
        final PassCounter passes = new PassCounter();

        private BattleContext(
                SimCombatKind kind,
                SideState attacker,
                SideState defender,
                VolleyState[] volleys,
                List<SimVolley> volleyList) {
            this.kind = kind;
            this.attacker = attacker;
            this.defender = defender;
            this.volleys = volleys;
            volleyHits = new int[volleys.length];
            startOfCombatContent = attacker.effects.hasStartOfCombatContent()
                    || defender.effects.hasStartOfCombatContent()
                    || hasStartOfCombatVolleys(volleys);
            endOfRoundVolleyOrder = buildEndOfRoundVolleyOrder(volleyList);
        }

        static BattleContext of(
                CombatSimStateMapper.SimBattleSpec spec, SideState crossSide, List<int[]> crossBindings) {
            SideState attacker = new SideState(spec.attackerUnits(), spec.attackerEffects(), spec.kind());
            SideState defender = new SideState(spec.defenderUnits(), spec.defenderEffects(), spec.kind());
            attacker.bindOpposing(defender);
            defender.bindOpposing(attacker);
            List<SimVolley> volleyList = spec.volleys();
            VolleyState[] volleys = new VolleyState[volleyList.size()];
            for (int v = 0; v < volleys.length; v++) {
                int[] binding = crossSide != null && crossBindings != null && v < crossBindings.size()
                        ? crossBindings.get(v)
                        : null;
                volleys[v] = binding != null && binding.length > 0
                        ? new VolleyState(volleyList.get(v), attacker, defender, crossSide, binding)
                        : new VolleyState(volleyList.get(v), attacker, defender);
            }
            return new BattleContext(spec.kind(), attacker, defender, volleys, volleyList);
        }

        void runIteration(RandomGenerator rng) {
            CombatSimulator.runIteration(
                    kind,
                    attacker,
                    defender,
                    volleys,
                    volleyHits,
                    startOfCombatContent,
                    endOfRoundVolleyOrder,
                    rng,
                    passes);
        }
    }

    private static void resolveStartOfCombat(
            SideState attacker,
            SideState defender,
            VolleyState[] volleys,
            int[] volleyHits,
            RandomGenerator rng,
            PassCounter passes) {
        for (int c = 0; c < attacker.effects.assaultCannons && bothAlive(attacker, defender); c++) {
            defender.killCheapestNonFighterShip();
        }
        for (int c = 0; c < defender.effects.assaultCannons && bothAlive(attacker, defender); c++) {
            attacker.killCheapestNonFighterShip();
        }
        for (int c = 0; c < attacker.effects.impulseCores && bothAlive(attacker, defender); c++) {
            if (attacker.sacrificeCheapestSustainer()) {
                defender.assignEffectHits(1, true, 0, passes.next());
            }
        }
        for (int c = 0; c < defender.effects.impulseCores && bothAlive(attacker, defender); c++) {
            if (defender.sacrificeCheapestSustainer()) {
                attacker.assignEffectHits(1, true, 0, passes.next());
            }
        }
        int[] attackerSocHits = attacker.effects.startOfCombatHitCounts;
        for (int s = 0; s < attackerSocHits.length && bothAlive(attacker, defender); s++) {
            defender.assignEffectHits(
                    attackerSocHits[s], attacker.effects.startOfCombatNonFighterFirst[s], 0, passes.next());
        }
        int[] defenderSocHits = defender.effects.startOfCombatHitCounts;
        for (int s = 0; s < defenderSocHits.length && bothAlive(attacker, defender); s++) {
            attacker.assignEffectHits(
                    defenderSocHits[s], defender.effects.startOfCombatNonFighterFirst[s], 0, passes.next());
        }
        if (!bothAlive(attacker, defender)) {
            return;
        }
        for (int v = 0; v < volleys.length; v++) {
            if (volleys[v].phase == SimPhase.START_OF_COMBAT) {
                volleyHits[v] = volleys[v].rollHitsHooked(rng);
            }
        }
        for (int v = 0; v < volleys.length; v++) {
            if (volleys[v].phase == SimPhase.START_OF_COMBAT) {
                assignHookedVolley(attacker, defender, volleys[v], volleyHits[v], 0, rng, passes);
            }
        }
    }

    private static boolean isBombardmentClass(SimPhase phase) {
        return phase == SimPhase.BOMBARDMENT || phase == SimPhase.END_OF_GROUND_ROUND;
    }

    private static void assignHookedVolley(
            SideState attacker,
            SideState defender,
            VolleyState volley,
            int rolledHits,
            int round,
            RandomGenerator rng,
            PassCounter passes) {
        int hits = rolledHits;
        if (isBombardmentClass(volley.phase)) {
            hits *= volley.shooterSide.effects.bombardmentHitMultiplier;
        }
        hits = volley.targetSide.effects.consumeVolleyCancels(hits, volley.phase);
        volley.targetSide.assignVolleyHitsHooked(hits, volley.policy, round, passes.next());
        if (volley.targetSide.hasPendingRetaliation()) {
            resolveDeathTriggers(attacker, defender, round, rng, passes);
        }
    }

    private static int[] buildEndOfRoundVolleyOrder(List<SimVolley> openerVolleys) {
        java.util.List<Integer> order = new java.util.ArrayList<>();
        for (int v = 0; v < openerVolleys.size(); v++) {
            SimVolley volley = openerVolleys.get(v);
            if (volley.phase() == SimPhase.END_OF_GROUND_ROUND && !volley.targetsAttacker()) {
                order.add(v);
            }
        }
        for (int v = 0; v < openerVolleys.size(); v++) {
            SimVolley volley = openerVolleys.get(v);
            if (volley.phase() == SimPhase.END_OF_GROUND_ROUND && volley.targetsAttacker()) {
                order.add(v);
            }
        }
        int[] result = new int[order.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = order.get(i);
        }
        return result;
    }

    private static void resolveEndOfRoundVolleys(
            SideState attacker,
            SideState defender,
            VolleyState[] volleys,
            int[] volleyHits,
            int[] order,
            int round,
            RandomGenerator rng,
            PassCounter passes) {
        for (int idx : order) {
            volleyHits[idx] = volleys[idx].rollHitsHooked(rng);
        }
        for (int idx : order) {
            assignHookedVolley(attacker, defender, volleys[idx], volleyHits[idx], round, rng, passes);
        }
    }

    private static boolean bothAlive(SideState attacker, SideState defender) {
        return attacker.combatAlive() > 0 && defender.combatAlive() > 0;
    }

    private static void resolveDeathTriggers(
            SideState attacker, SideState defender, int round, RandomGenerator rng, PassCounter passes) {
        boolean progress = true;
        while (progress) {
            progress = resolveSideTriggers(attacker, round, rng, passes);
            progress |= resolveSideTriggers(defender, round, rng, passes);
        }
    }

    private static boolean resolveSideTriggers(SideState side, int round, RandomGenerator rng, PassCounter passes) {
        boolean progress = false;
        if (side.hasPendingCourageous()) {
            side.resolveCourageous(rng, round);
            progress = true;
        }
        int retaliationHits = side.takePendingRetaliationHits();
        if (retaliationHits > 0) {
            side.opposingSide().assignEffectHits(retaliationHits, false, round, passes.next());
            progress = true;
        }
        return progress;
    }

    private static void resolveDevotion(
            SideState attacker, SideState defender, int round, RandomGenerator rng, PassCounter passes) {
        if (attacker.effects.devotion && bothAlive(attacker, defender) && attacker.sacrificeCheapestDevotionFodder()) {
            defender.assignEffectHits(1, false, round, passes.next());
            resolveDeathTriggers(attacker, defender, round, rng, passes);
        }
        if (defender.effects.devotion && bothAlive(attacker, defender) && defender.sacrificeCheapestDevotionFodder()) {
            attacker.assignEffectHits(1, false, round, passes.next());
            resolveDeathTriggers(attacker, defender, round, rng, passes);
        }
    }

    private static boolean hasStartOfCombatVolleys(VolleyState[] volleys) {
        for (VolleyState volley : volleys) {
            if (volley.phase == SimPhase.START_OF_COMBAT) {
                return true;
            }
        }
        return false;
    }

    private static final class PassCounter {
        private int value;

        int next() {
            return ++value;
        }
    }

    static final class VolleyState {
        private final SimPhase phase;
        private final SimAssignmentPolicy policy;
        private final boolean rerollMisses;
        private final SideState shooterSide;
        private final SideState targetSide;
        private final int[] diceCount;
        private final int[] hitThreshold;
        private final int[] boundIndex;

        private final SideState crossSide;
        private final int[] crossBoundIndex;

        VolleyState(SimVolley volley, SideState attacker, SideState defender) {
            this(volley, attacker, defender, null, null);
        }

        VolleyState(SimVolley volley, SideState attacker, SideState defender, SideState crossSide, int[] crossBinding) {
            phase = volley.phase();
            policy = volley.policy();
            rerollMisses = volley.rerollMisses();
            targetSide = volley.targetsAttacker() ? attacker : defender;
            shooterSide = volley.targetsAttacker() ? defender : attacker;
            List<SimVolleyUnit> shooters = volley.shooters();
            int n = shooters.size();
            diceCount = new int[n];
            hitThreshold = new int[n];
            boundIndex = new int[n];
            for (int i = 0; i < n; i++) {
                SimVolleyUnit shooter = shooters.get(i);
                if (shooter.boundUnitIndex() >= shooterSide.unitCount()) {
                    throw new IllegalArgumentException("boundUnitIndex " + shooter.boundUnitIndex()
                            + " out of range for a shooting side of " + shooterSide.unitCount() + " units");
                }
                diceCount[i] = shooter.diceCount();
                hitThreshold[i] = shooter.hitsOn() - 1;
                boundIndex[i] = shooter.boundUnitIndex();
            }
            if (crossBinding == null) {
                this.crossSide = null;
                this.crossBoundIndex = null;
            } else {
                Objects.requireNonNull(crossSide, "crossSide");
                if (crossBinding.length != n) {
                    throw new IllegalArgumentException(
                            "crossBinding length " + crossBinding.length + " does not match " + n + " shooters");
                }
                for (int index : crossBinding) {
                    if (index < -1 || index >= crossSide.unitCount()) {
                        throw new IllegalArgumentException("crossBinding index " + index
                                + " out of range for a cross side of " + crossSide.unitCount() + " units");
                    }
                }
                this.crossSide = crossSide;
                this.crossBoundIndex = crossBinding.clone();
            }
        }

        int rollHits(RandomGenerator rng) {
            int hits = 0;
            for (int i = 0; i < diceCount.length; i++) {
                if (boundIndex[i] >= 0 && shooterSide.hp(boundIndex[i]) <= 0) {
                    continue;
                }
                int dice = diceCount[i];
                int threshold = hitThreshold[i];
                for (int d = 0; d < dice; d++) {
                    if (rng.nextInt(10) >= threshold) {
                        hits++;
                    }
                }
            }
            return hits;
        }

        int rollHitsHooked(RandomGenerator rng) {
            int hits = 0;
            for (int i = 0; i < diceCount.length; i++) {
                if (boundIndex[i] >= 0 && shooterSide.hp(boundIndex[i]) <= 0) {
                    continue;
                }
                if (crossBoundIndex != null && crossBoundIndex[i] >= 0 && crossSide.hp(crossBoundIndex[i]) <= 0) {
                    continue;
                }
                int dice = diceCount[i];
                int threshold = hitThreshold[i];
                int misses = 0;
                for (int d = 0; d < dice; d++) {
                    if (rng.nextInt(10) >= threshold) {
                        hits++;
                    } else {
                        misses++;
                    }
                }
                if (rerollMisses) {
                    for (int d = 0; d < misses; d++) {
                        if (rng.nextInt(10) >= threshold) {
                            hits++;
                        }
                    }
                }
            }
            return hits;
        }
    }

    static final class EffectState {
        private final SustainPolicy sustainPolicy;
        private final boolean nonEuclidean;

        private final int[] cancelPlayCapacities;

        private final int baseDirectHitCharges;

        private final int assaultCannons;
        private final int impulseCores;
        private final int[] startOfCombatHitCounts;
        private final boolean[] startOfCombatNonFighterFirst;

        private final boolean duraniumArmor;
        private final boolean emergencyRepairs;

        private final boolean courageous;
        private final int reprisalHits;
        private final boolean devotion;
        private final int[] retaliationHitsPerTrigger;
        private final int[] retaliationMaxUses;
        private final int[] retaliationTagMasks;
        private final boolean[] retaliationTriggersOnGroundVolleys;

        private final int selfRerollRounds;
        private final boolean warFunding;

        private final int roundHitMultiplier;
        private final int bombardmentHitMultiplier;
        private final int[] volleyCancelCapacities;
        private final SimPhase[] volleyCancelPhases;

        private int nextCancelPlay;
        private int directHitCharges;
        private boolean emergencyRepairsAvailable;
        private boolean courageousAvailable;
        private final int[] retaliationUsesRemaining;
        private final int[] volleyCancelRemaining;

        EffectState(SimSideEffects sideEffects) {
            sustainPolicy = sideEffects.sustainPolicy();
            boolean nes = false;
            int dhCharges = 0;
            int acCount = 0;
            int icCount = 0;
            boolean duranium = false;
            boolean emergency = false;
            boolean cte = false;
            int reprisal = 0;
            boolean dev = false;
            int rerollRounds = 0;
            boolean wf = false;
            int roundMultiplier = 1;
            int bombardmentMultiplier = 1;
            List<Integer> cancelPlays = new java.util.ArrayList<>();
            List<SimEffect.StartOfCombatHits> socHits = new java.util.ArrayList<>();
            List<SimEffect.SustainRetaliation> retaliations = new java.util.ArrayList<>();
            List<SimEffect.VolleyHitCancel> volleyCancels = new java.util.ArrayList<>();
            for (SimEffect effect : sideEffects.effects()) {
                switch (effect) {
                    case SimEffect.ShieldsHolding shieldsHolding -> {
                        for (int copy = 0; copy < shieldsHolding.count(); copy++) {
                            cancelPlays.add(2);
                        }
                    }
                    case SimEffect.HitCancel hitCancel -> cancelPlays.add(hitCancel.hits());
                    case SimEffect.NonEuclidean ignored -> nes = true;
                    case SimEffect.DirectHit directHit -> dhCharges += directHit.count();
                    case SimEffect.AssaultCannon ignored -> acCount++;
                    case SimEffect.ImpulseCore ignored -> icCount++;
                    case SimEffect.StartOfCombatHits startOfCombatHits -> socHits.add(startOfCombatHits);
                    case SimEffect.DuraniumArmor ignored -> duranium = true;
                    case SimEffect.EmergencyRepairs ignored -> emergency = true;
                    case SimEffect.CourageousToTheEnd ignored -> cte = true;
                    case SimEffect.HitReprisal hitReprisal -> reprisal += hitReprisal.hits();
                    case SimEffect.Devotion ignored -> dev = true;
                    case SimEffect.SustainRetaliation sustainRetaliation -> retaliations.add(sustainRetaliation);
                    case SimEffect.SelfReroll selfReroll -> rerollRounds += selfReroll.rounds();
                    case SimEffect.WarFunding ignored -> wf = true;
                    case SimEffect.HitMultiplier hitMultiplier -> {
                        if ((hitMultiplier.scopeMask() & SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS) != 0) {
                            roundMultiplier *= hitMultiplier.factor();
                        }
                        if ((hitMultiplier.scopeMask() & SimEffect.HitMultiplier.BOMBARDMENT) != 0) {
                            bombardmentMultiplier *= hitMultiplier.factor();
                        }
                    }
                    case SimEffect.VolleyHitCancel volleyHitCancel -> volleyCancels.add(volleyHitCancel);
                }
            }
            nonEuclidean = nes;
            baseDirectHitCharges = dhCharges;
            assaultCannons = acCount;
            impulseCores = icCount;
            duraniumArmor = duranium;
            emergencyRepairs = emergency;
            courageous = cte;
            reprisalHits = reprisal;
            devotion = dev;
            selfRerollRounds = rerollRounds;
            warFunding = wf;
            roundHitMultiplier = roundMultiplier;
            bombardmentHitMultiplier = bombardmentMultiplier;
            retaliationHitsPerTrigger = new int[retaliations.size()];
            retaliationMaxUses = new int[retaliations.size()];
            retaliationTagMasks = new int[retaliations.size()];
            retaliationTriggersOnGroundVolleys = new boolean[retaliations.size()];
            retaliationUsesRemaining = new int[retaliations.size()];
            for (int i = 0; i < retaliations.size(); i++) {
                retaliationHitsPerTrigger[i] = retaliations.get(i).hitsPerTrigger();
                retaliationMaxUses[i] = retaliations.get(i).maxUses();
                retaliationTagMasks[i] = retaliations.get(i).triggerTagMask();
                retaliationTriggersOnGroundVolleys[i] = retaliations.get(i).triggersOnGroundVolleys();
            }
            volleyCancelCapacities = new int[volleyCancels.size()];
            volleyCancelPhases = new SimPhase[volleyCancels.size()];
            volleyCancelRemaining = new int[volleyCancels.size()];
            for (int i = 0; i < volleyCancels.size(); i++) {
                volleyCancelCapacities[i] = volleyCancels.get(i).hits();
                volleyCancelPhases[i] = volleyCancels.get(i).phase();
            }
            cancelPlayCapacities = new int[cancelPlays.size()];
            for (int i = 0; i < cancelPlayCapacities.length; i++) {
                cancelPlayCapacities[i] = cancelPlays.get(i);
            }
            startOfCombatHitCounts = new int[socHits.size()];
            startOfCombatNonFighterFirst = new boolean[socHits.size()];
            for (int i = 0; i < socHits.size(); i++) {
                startOfCombatHitCounts[i] = socHits.get(i).hits();
                startOfCombatNonFighterFirst[i] = socHits.get(i).nonFighterFirst();
            }
            reset();
        }

        void reset() {
            nextCancelPlay = 0;
            directHitCharges = baseDirectHitCharges;
            emergencyRepairsAvailable = emergencyRepairs;
            courageousAvailable = courageous;
            System.arraycopy(retaliationMaxUses, 0, retaliationUsesRemaining, 0, retaliationMaxUses.length);
            System.arraycopy(volleyCancelCapacities, 0, volleyCancelRemaining, 0, volleyCancelCapacities.length);
        }

        boolean hasRetaliations() {
            return retaliationHitsPerTrigger.length > 0;
        }

        int retaliationHitsFor(int unitTags, boolean groundVolleyTrigger) {
            int hits = 0;
            for (int i = 0; i < retaliationHitsPerTrigger.length; i++) {
                if (retaliationUsesRemaining[i] > 0
                        && (!groundVolleyTrigger || retaliationTriggersOnGroundVolleys[i])
                        && (retaliationTagMasks[i] == 0 || (unitTags & retaliationTagMasks[i]) != 0)) {
                    retaliationUsesRemaining[i]--;
                    hits += retaliationHitsPerTrigger[i];
                }
            }
            return hits;
        }

        int consumeVolleyCancels(int hits, SimPhase phase) {
            for (int i = 0; i < volleyCancelPhases.length && hits > 0; i++) {
                if (volleyCancelPhases[i] == phase && volleyCancelRemaining[i] > 0) {
                    int spent = Math.min(volleyCancelRemaining[i], hits);
                    volleyCancelRemaining[i] -= spent;
                    hits -= spent;
                }
            }
            return hits;
        }

        boolean hasStartOfCombatContent() {
            return assaultCannons > 0 || impulseCores > 0 || startOfCombatHitCounts.length > 0;
        }

        int consumeCancels(int hits) {
            while (hits > 0 && nextCancelPlay < cancelPlayCapacities.length) {
                hits -= Math.min(cancelPlayCapacities[nextCancelPlay++], hits);
            }
            return hits;
        }

        boolean hasDirectHitCharges() {
            return directHitCharges > 0;
        }

        void spendDirectHitCharge() {
            directHitCharges--;
        }
    }

    static final class SideState {
        private static final int[] NO_SUSTAIN = new int[0];

        private final int[] diceCount;
        private final int[] hitThreshold;
        private final int[] firstRoundHitThreshold;
        private final boolean[] canEverHit;
        private final boolean[] canHitFirstRound;
        private final int[] baseHp;
        private final int[] sustainOrder;
        private final int[] killOrder;
        private final int[] afbKillOrder;
        private final int[] scoSustainOrder;
        private final int[] scoKillOrder;
        private final int[] scoKillOrderFightersLast;
        private final int baseHitters;
        private final int baseFirstRoundHitters;

        private final int[] hp;
        private int alive;
        private int hitters;
        private int firstRoundHitters;

        private final int[] tags;
        private final boolean[] isShip;
        private final boolean[] isSustainer;
        private final int[] lastSustainRound;
        private final int[] lastSustainPass;
        private final int[] sustainOrderImmune;
        private final int[] sustainOrderVulnerable;
        private final int[] scoSustainOrderImmune;
        private final int[] scoSustainOrderVulnerable;
        private final int[] nonFighterShipKillOrder;
        private final int[] killOrderNonFightersFirst;
        private final int[] sustainerKillOrder;

        private final int[] groundKillOrder;
        private final int[] roundKillOrder;
        private final int[] roundKillOrderNonFightersFirst;
        private final int baseNonFodderCount;
        private int nonFodderAlive;

        private final int[] rollMisses;
        private final EffectState effects;
        private final SimCombatKind kind;
        private SideState opposing;

        private int pendingCourageousThreshold;
        private int pendingRetaliationHits;

        private int courageousContextRound;

        private boolean groundVolleyRetaliationContext;

        SideState(List<SimUnit> units) {
            this(units, null);
        }

        SideState(List<SimUnit> units, SimSideEffects sideEffects) {
            this(units, sideEffects, SimCombatKind.SPACE);
        }

        SideState(List<SimUnit> units, SimSideEffects sideEffects, SimCombatKind kind) {
            this.kind = kind;
            int n = units.size();
            diceCount = new int[n];
            hitThreshold = new int[n];
            firstRoundHitThreshold = new int[n];
            canEverHit = new boolean[n];
            canHitFirstRound = new boolean[n];
            baseHp = new int[n];
            int hitterCount = 0;
            int firstRoundHitterCount = 0;
            Integer[] indices = new Integer[n];
            for (int i = 0; i < n; i++) {
                SimUnit unit = units.get(i);
                diceCount[i] = unit.diceCount();
                hitThreshold[i] = unit.hitsOn() - 1;
                firstRoundHitThreshold[i] = unit.firstRoundHitsOn() - 1;
                canEverHit[i] = unit.canEverHit();
                canHitFirstRound[i] = unit.canHitOnFirstRound();
                baseHp[i] = unit.sustainDamage() && !unit.startsDamaged() ? 2 : 1;
                if (canEverHit[i]) {
                    hitterCount++;
                }
                if (canHitFirstRound[i]) {
                    firstRoundHitterCount++;
                }
                indices[i] = i;
            }
            baseHitters = hitterCount;
            baseFirstRoundHitters = firstRoundHitterCount;

            Integer[] byCostAscending = indices.clone();
            java.util.Arrays.sort(
                    byCostAscending,
                    (a, b) -> Double.compare(units.get(a).cost(), units.get(b).cost()));
            killOrder = new int[n];
            for (int i = 0; i < n; i++) {
                killOrder[i] = byCostAscending[i];
            }

            Integer[] byCostDescending = indices.clone();
            java.util.Arrays.sort(
                    byCostDescending,
                    (a, b) -> Double.compare(units.get(b).cost(), units.get(a).cost()));
            sustainOrder = java.util.Arrays.stream(byCostDescending)
                    .filter(i -> units.get(i).sustainDamage())
                    .mapToInt(Integer::intValue)
                    .toArray();

            afbKillOrder = java.util.Arrays.stream(byCostAscending)
                    .filter(i -> units.get(i).fighter())
                    .mapToInt(Integer::intValue)
                    .toArray();
            scoSustainOrder = java.util.Arrays.stream(byCostDescending)
                    .filter(i -> units.get(i).sustainDamage() && units.get(i).ship())
                    .mapToInt(Integer::intValue)
                    .toArray();
            scoKillOrder = java.util.Arrays.stream(byCostAscending)
                    .filter(i -> units.get(i).ship())
                    .mapToInt(Integer::intValue)
                    .toArray();
            scoKillOrderFightersLast = java.util.stream.IntStream.concat(
                            java.util.Arrays.stream(byCostAscending)
                                    .filter(i ->
                                            units.get(i).ship() && !units.get(i).fighter())
                                    .mapToInt(Integer::intValue),
                            java.util.Arrays.stream(byCostAscending)
                                    .filter(i -> units.get(i).fighter())
                                    .mapToInt(Integer::intValue))
                    .toArray();

            if (sideEffects != null) {
                tags = new int[n];
                isShip = new boolean[n];
                isSustainer = new boolean[n];
                lastSustainRound = new int[n];
                lastSustainPass = new int[n];
                for (int i = 0; i < n; i++) {
                    tags[i] = units.get(i).tags();
                    isShip[i] = units.get(i).ship();
                    isSustainer[i] = units.get(i).sustainDamage();
                }
                sustainOrderImmune = filterByDirectHitImmunity(sustainOrder, true);
                sustainOrderVulnerable = filterByDirectHitImmunity(sustainOrder, false);
                scoSustainOrderImmune = filterByDirectHitImmunity(scoSustainOrder, true);
                scoSustainOrderVulnerable = filterByDirectHitImmunity(scoSustainOrder, false);
                nonFighterShipKillOrder = java.util.Arrays.stream(byCostAscending)
                        .filter(i -> units.get(i).ship() && !units.get(i).fighter())
                        .mapToInt(Integer::intValue)
                        .toArray();
                killOrderNonFightersFirst = java.util.stream.IntStream.concat(
                                java.util.Arrays.stream(byCostAscending)
                                        .filter(i -> !units.get(i).fighter())
                                        .mapToInt(Integer::intValue),
                                java.util.Arrays.stream(byCostAscending)
                                        .filter(i -> units.get(i).fighter())
                                        .mapToInt(Integer::intValue))
                        .toArray();
                sustainerKillOrder = java.util.Arrays.stream(byCostAscending)
                        .filter(i -> units.get(i).sustainDamage())
                        .mapToInt(Integer::intValue)
                        .toArray();
                groundKillOrder = buildGroundKillOrder(units, byCostAscending);
                roundKillOrder = kind == SimCombatKind.GROUND ? groundKillOrder : killOrder;
                roundKillOrderNonFightersFirst =
                        kind == SimCombatKind.GROUND ? groundKillOrder : killOrderNonFightersFirst;
                int fodderCount = 0;
                for (int i = 0; i < n; i++) {
                    if ((tags[i] & SimUnitTags.STRUCTURE_FODDER) != 0) {
                        fodderCount++;
                    }
                }
                baseNonFodderCount = n - fodderCount;
                rollMisses = new int[n];
                pendingCourageousThreshold = -1;
                effects = new EffectState(sideEffects);
            } else {
                tags = null;
                isShip = null;
                isSustainer = null;
                lastSustainRound = null;
                lastSustainPass = null;
                sustainOrderImmune = null;
                sustainOrderVulnerable = null;
                scoSustainOrderImmune = null;
                scoSustainOrderVulnerable = null;
                nonFighterShipKillOrder = null;
                killOrderNonFightersFirst = null;
                sustainerKillOrder = null;
                groundKillOrder = null;
                roundKillOrder = null;
                roundKillOrderNonFightersFirst = null;
                baseNonFodderCount = 0;
                rollMisses = null;
                effects = null;
            }

            hp = new int[n];
            reset();
        }

        private int[] filterByDirectHitImmunity(int[] order, boolean immune) {
            return java.util.Arrays.stream(order)
                    .filter(idx -> ((tags[idx] & SimUnitTags.DIRECT_HIT_IMMUNE) != 0) == immune)
                    .toArray();
        }

        private static int[] buildGroundKillOrder(List<SimUnit> units, Integer[] byCostAscending) {
            int[] order = new int[units.size()];
            int next = 0;
            for (int tier = 1; tier <= 4; tier++) {
                for (Integer idx : byCostAscending) {
                    if (groundKillTier(units.get(idx)) == tier) {
                        order[next++] = idx;
                    }
                }
            }
            return order;
        }

        private static int groundKillTier(SimUnit unit) {
            if ((unit.tags() & SimUnitTags.MECH) != 0) {
                return 4;
            }
            if ((unit.tags() & SimUnitTags.STRUCTURE_FODDER) != 0) {
                return 3;
            }
            return unit.fighter() ? 2 : 1;
        }

        void bindOpposing(SideState opposing) {
            this.opposing = opposing;
        }

        void reset() {
            System.arraycopy(baseHp, 0, hp, 0, hp.length);
            alive = hp.length;
            hitters = baseHitters;
            firstRoundHitters = baseFirstRoundHitters;
        }

        void resetHooked() {
            reset();
            java.util.Arrays.fill(lastSustainRound, -1);
            nonFodderAlive = baseNonFodderCount;
            pendingCourageousThreshold = -1;
            pendingRetaliationHits = 0;
            courageousContextRound = 0;
            groundVolleyRetaliationContext = false;
            effects.reset();
        }

        int rollHits(RandomGenerator rng, boolean firstRound) {
            int[] thresholds = firstRound ? firstRoundHitThreshold : hitThreshold;
            int hits = 0;
            for (int i = 0; i < hp.length; i++) {
                if (hp[i] <= 0) {
                    continue;
                }
                int dice = diceCount[i];
                int threshold = thresholds[i];
                for (int d = 0; d < dice; d++) {
                    if (rng.nextInt(10) >= threshold) {
                        hits++;
                    }
                }
            }
            return hits;
        }

        int rollHitsHooked(RandomGenerator rng, boolean firstRound) {
            int[] thresholds = firstRound ? firstRoundHitThreshold : hitThreshold;
            int hits = 0;
            for (int i = 0; i < hp.length; i++) {
                rollMisses[i] = 0;
                if (hp[i] <= 0) {
                    continue;
                }
                int dice = diceCount[i];
                int threshold = thresholds[i];
                for (int d = 0; d < dice; d++) {
                    if (rng.nextInt(10) >= threshold) {
                        hits++;
                    } else {
                        rollMisses[i]++;
                    }
                }
            }
            return hits;
        }

        int rerollMissesPass(RandomGenerator rng, boolean firstRound) {
            int[] thresholds = firstRound ? firstRoundHitThreshold : hitThreshold;
            int hits = 0;
            for (int i = 0; i < hp.length; i++) {
                if (hp[i] <= 0) {
                    continue;
                }
                int misses = rollMisses[i];
                rollMisses[i] = 0;
                int threshold = thresholds[i];
                for (int d = 0; d < misses; d++) {
                    if (rng.nextInt(10) >= threshold) {
                        hits++;
                    }
                }
            }
            return hits;
        }

        int rollExpectationTimesTen(boolean firstRound) {
            int[] thresholds = firstRound ? firstRoundHitThreshold : hitThreshold;
            int sum = 0;
            for (int i = 0; i < hp.length; i++) {
                if (hp[i] <= 0) {
                    continue;
                }
                sum += diceCount[i] * (10 - thresholds[i]);
            }
            return sum;
        }

        void assignHits(int hits) {
            assignHits(hits, sustainOrder, killOrder);
        }

        void assignVolleyHits(int hits, SimAssignmentPolicy policy) {
            switch (policy) {
                case AFB_FIGHTERS_ONLY -> assignHits(hits, NO_SUSTAIN, afbKillOrder);
                case SPACE_CANNON_SHIPS -> assignHits(hits, scoSustainOrder, scoKillOrder);
                case SPACE_CANNON_SHIPS_FIGHTERS_LAST -> assignHits(hits, scoSustainOrder, scoKillOrderFightersLast);
            }
        }

        private void assignHits(int hits, int[] sustainOrder, int[] killOrder) {
            if (hits <= 0) {
                return;
            }
            for (int i = 0; i < sustainOrder.length && hits > 0; i++) {
                int idx = sustainOrder[i];
                if (hp[idx] == 2) {
                    hp[idx] = 1;
                    hits--;
                }
            }
            for (int i = 0; i < killOrder.length && hits > 0; i++) {
                int idx = killOrder[i];
                if (hp[idx] > 0) {
                    hp[idx] = 0;
                    hits--;
                    alive--;
                    if (canEverHit[idx]) {
                        hitters--;
                    }
                    if (canHitFirstRound[idx]) {
                        firstRoundHitters--;
                    }
                }
            }
        }

        void assignHitsHooked(int hits, int round, int passId) {
            courageousContextRound = round;
            hits = effects.consumeCancels(hits);
            hits = sustainHooked(hits, round, passId, sustainOrderImmune, sustainOrderVulnerable, sustainOrder);
            directHitHooked(passId, sustainOrderVulnerable);
            killHooked(hits, roundKillOrder);
            courageousContextRound = 0;
        }

        void assignVolleyHitsHooked(int hits, SimAssignmentPolicy policy, int round, int passId) {
            switch (policy) {
                case AFB_FIGHTERS_ONLY -> killHooked(hits, afbKillOrder);
                case SPACE_CANNON_SHIPS -> {
                    hits = sustainHooked(
                            hits, round, passId, scoSustainOrderImmune, scoSustainOrderVulnerable, scoSustainOrder);
                    directHitHooked(passId, scoSustainOrderVulnerable);
                    killHooked(hits, scoKillOrder);
                }
                case SPACE_CANNON_SHIPS_FIGHTERS_LAST -> {
                    hits = sustainHooked(
                            hits, round, passId, scoSustainOrderImmune, scoSustainOrderVulnerable, scoSustainOrder);
                    directHitHooked(passId, scoSustainOrderVulnerable);
                    killHooked(hits, scoKillOrderFightersLast);
                }
                case COMBAT_ALL -> assignEffectHits(hits, false, round, passId);
                case GROUND_ALL -> {
                    groundVolleyRetaliationContext = true;
                    hits = sustainHooked(hits, round, passId, sustainOrderImmune, sustainOrderVulnerable, sustainOrder);
                    groundVolleyRetaliationContext = false;
                    directHitHooked(passId, sustainOrderVulnerable);
                    killHooked(hits, groundKillOrder);
                }
            }
        }

        void assignEffectHits(int hits, boolean nonFighterFirst, int round, int passId) {
            courageousContextRound = round;
            hits = sustainHooked(hits, round, passId, sustainOrderImmune, sustainOrderVulnerable, sustainOrder);
            directHitHooked(passId, sustainOrderVulnerable);
            killHooked(hits, nonFighterFirst ? roundKillOrderNonFightersFirst : roundKillOrder);
            courageousContextRound = 0;
        }

        void killCheapestNonFighterShip() {
            for (int idx : nonFighterShipKillOrder) {
                if (hp[idx] > 0) {
                    killUnit(idx);
                    return;
                }
            }
        }

        boolean sacrificeCheapestSustainer() {
            for (int idx : sustainerKillOrder) {
                if (hp[idx] == 1) {
                    killUnit(idx);
                    return true;
                }
            }
            for (int idx : sustainerKillOrder) {
                if (hp[idx] == 2) {
                    killUnit(idx);
                    return true;
                }
            }
            return false;
        }

        boolean sacrificeCheapestDevotionFodder() {
            for (int idx : killOrder) {
                if (hp[idx] > 0 && (tags[idx] & SimUnitTags.DEVOTION_FODDER) != 0) {
                    killUnit(idx);
                    return true;
                }
            }
            return false;
        }

        boolean hasPendingCourageous() {
            return pendingCourageousThreshold >= 0;
        }

        SideState opposingSide() {
            return opposing;
        }

        boolean hasPendingRetaliation() {
            return pendingRetaliationHits > 0;
        }

        int takePendingRetaliationHits() {
            int hits = pendingRetaliationHits;
            pendingRetaliationHits = 0;
            return hits;
        }

        void resolveCourageous(RandomGenerator rng, int round) {
            int threshold = pendingCourageousThreshold;
            pendingCourageousThreshold = -1;
            if (opposing.alive() == 0) {
                return;
            }
            for (int die = 0; die < 2; die++) {
                if (rng.nextInt(10) >= threshold) {
                    opposing.forceDestroyCheapestShip(round);
                }
            }
        }

        private void forceDestroyCheapestShip(int round) {
            int savedContext = courageousContextRound;
            courageousContextRound = round;
            for (int idx : scoKillOrder) {
                if (hp[idx] > 0) {
                    killUnit(idx);
                    break;
                }
            }
            courageousContextRound = savedContext;
        }

        void checkEmergencyRepairs() {
            if (!effects.emergencyRepairsAvailable) {
                return;
            }
            boolean anyDamaged = false;
            for (int i = 0; i < hp.length && !anyDamaged; i++) {
                anyDamaged = isSustainer[i] && hp[i] == 1;
            }
            if (!anyDamaged) {
                return;
            }
            effects.emergencyRepairsAvailable = false;
            for (int i = 0; i < hp.length; i++) {
                if (isSustainer[i] && hp[i] == 1) {
                    hp[i] = 2;
                }
            }
        }

        void endOfRoundRepairs(int round) {
            if (effects.duraniumArmor) {
                for (int idx : sustainOrder) {
                    if (hp[idx] == 1 && lastSustainRound[idx] < round) {
                        hp[idx] = 2;
                        break;
                    }
                }
            }
            checkEmergencyRepairs();
        }

        private int sustainHooked(
                int hits, int round, int passId, int[] immuneOrder, int[] vulnerableOrder, int[] plainOrder) {
            if (hits <= 0) {
                return 0;
            }
            int cancelPerSustain = effects.nonEuclidean ? 2 : 1;
            if (!opposing.effects.hasDirectHitCharges()) {
                return sustainAlong(plainOrder, hits, cancelPerSustain, round, passId);
            }
            hits = sustainAlong(immuneOrder, hits, cancelPerSustain, round, passId);
            if (effects.sustainPolicy == SustainPolicy.RISK_DIRECT_HIT) {
                hits = sustainAlong(vulnerableOrder, hits, cancelPerSustain, round, passId);
            }
            return hits;
        }

        private int sustainAlong(int[] order, int hits, int cancelPerSustain, int round, int passId) {
            for (int i = 0; i < order.length && hits > 0; i++) {
                int idx = order[i];
                if (hp[idx] == 2) {
                    hp[idx] = 1;
                    lastSustainRound[idx] = round;
                    lastSustainPass[idx] = passId;
                    hits = Math.max(0, hits - cancelPerSustain);

                    if (effects.hasRetaliations() && (round >= 1 || groundVolleyRetaliationContext)) {
                        pendingRetaliationHits += effects.retaliationHitsFor(tags[idx], round < 1);
                    }
                }
            }
            return hits;
        }

        private void directHitHooked(int passId, int[] vulnerableOrder) {
            EffectState opposingEffects = opposing.effects;
            for (int i = 0; i < vulnerableOrder.length && opposingEffects.hasDirectHitCharges(); i++) {
                int idx = vulnerableOrder[i];
                if (hp[idx] > 0 && lastSustainPass[idx] == passId) {
                    opposingEffects.spendDirectHitCharge();
                    killUnit(idx);
                }
            }
        }

        private void killHooked(int hits, int[] killOrder) {
            for (int i = 0; i < killOrder.length && hits > 0; i++) {
                int idx = killOrder[i];
                if (hp[idx] > 0) {
                    killUnit(idx);
                    hits--;
                }
            }
        }

        void killUnit(int idx) {
            hp[idx] = 0;
            alive--;
            if ((tags[idx] & SimUnitTags.STRUCTURE_FODDER) == 0) {
                nonFodderAlive--;
            }
            if (canEverHit[idx]) {
                hitters--;
            }
            if (canHitFirstRound[idx]) {
                firstRoundHitters--;
            }
            if (courageousContextRound > 0 && isShip[idx] && effects.courageousAvailable) {
                effects.courageousAvailable = false;
                pendingCourageousThreshold = hitThreshold[idx];
            }
            if ((tags[idx] & SimUnitTags.WIPES_SIDES_ON_DEATH) != 0) {
                int savedContext = courageousContextRound;
                int savedOpposingContext = opposing.courageousContextRound;
                courageousContextRound = 0;
                opposing.courageousContextRound = 0;
                killAllAlive();
                opposing.killAllAlive();
                courageousContextRound = savedContext;
                opposing.courageousContextRound = savedOpposingContext;
            }
        }

        private void killAllAlive() {
            for (int i = 0; i < hp.length; i++) {
                if (hp[i] > 0) {
                    killUnit(i);
                }
            }
        }

        int unitCount() {
            return hp.length;
        }

        int alive() {
            return alive;
        }

        int combatAlive() {
            return kind == SimCombatKind.GROUND ? nonFodderAlive : alive;
        }

        int hitters() {
            return hitters;
        }

        int firstRoundHitters() {
            return firstRoundHitters;
        }

        int hp(int unitIndex) {
            return hp[unitIndex];
        }
    }
}
