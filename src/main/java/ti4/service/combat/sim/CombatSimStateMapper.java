package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.ButtonHelper;
import ti4.helpers.CombatModHelper;
import ti4.helpers.Constants;
import ti4.helpers.FoWHelper;
import ti4.helpers.Helper;
import ti4.helpers.Units.UnitType;
import ti4.helpers.thundersedge.TeHelperUnits;
import ti4.model.Mapper;
import ti4.model.NamedCombatModifierModel;
import ti4.model.TemporaryCombatModifierModel;
import ti4.model.TileHelper;
import ti4.model.TileModel;
import ti4.model.UnitModel;
import ti4.service.actioncard.DisableService;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.CombatStatsService;

public final class CombatSimStateMapper {
    private CombatSimStateMapper() {}

    public record SimBattleSpec(
            SimCombatKind kind,
            List<SimUnitGroup> attackerGroups,
            List<SimUnitGroup> defenderGroups,
            List<SimVolleySpec> volleySpecs,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects,
            SimBombardmentBlock bombardmentBlock) {
        public SimBattleSpec(
                SimCombatKind kind,
                List<SimUnitGroup> attackerGroups,
                List<SimUnitGroup> defenderGroups,
                List<SimVolleySpec> volleySpecs,
                SimSideEffects attackerEffects,
                SimSideEffects defenderEffects) {
            this(
                    kind,
                    attackerGroups,
                    defenderGroups,
                    volleySpecs,
                    attackerEffects,
                    defenderEffects,
                    SimBombardmentBlock.NONE);
        }

        public SimBattleSpec(
                List<SimUnitGroup> attackerGroups,
                List<SimUnitGroup> defenderGroups,
                List<SimVolleySpec> volleySpecs,
                SimSideEffects attackerEffects,
                SimSideEffects defenderEffects) {
            this(SimCombatKind.SPACE, attackerGroups, defenderGroups, volleySpecs, attackerEffects, defenderEffects);
        }

        public SimBattleSpec(
                List<SimUnitGroup> attackerGroups, List<SimUnitGroup> defenderGroups, List<SimVolleySpec> volleySpecs) {
            this(attackerGroups, defenderGroups, volleySpecs, SimSideEffects.NONE, SimSideEffects.NONE);
        }

        public SimBattleSpec(List<SimUnitGroup> attackerGroups, List<SimUnitGroup> defenderGroups) {
            this(attackerGroups, defenderGroups, List.of());
        }

        public List<SimUnit> attackerUnits() {
            return expand(attackerGroups);
        }

        public List<SimUnit> defenderUnits() {
            return expand(defenderGroups);
        }

        public List<SimVolley> volleys() {
            List<SimVolley> volleys = new ArrayList<>();
            for (SimVolleySpec spec : volleySpecs) {
                List<SimUnitGroup> shooterSideGroups = spec.targetsAttacker() ? defenderGroups : attackerGroups;
                List<SimVolleyUnit> shooters = new ArrayList<>();
                for (SimVolleyGroup group : spec.groups()) {
                    int[] dice = SimUnitGroup.distributeDice(group.quantity(), group.dicePerUnit(), group.extraDice());
                    int boundStart = -1;
                    int boundCount = 0;
                    if (group.boundToCombatUnits()) {
                        int offset = 0;
                        for (SimUnitGroup combatGroup : shooterSideGroups) {
                            if (combatGroup.unitId().equals(group.unitId())) {
                                boundStart = offset;
                                boundCount = Math.min(group.quantity(), combatGroup.quantity());
                                break;
                            }
                            offset += combatGroup.quantity();
                        }
                    }
                    for (int i = 0; i < group.quantity(); i++) {
                        int boundUnitIndex = i < boundCount ? boundStart + i : -1;
                        shooters.add(new SimVolleyUnit(dice[i], group.hitsOn(), boundUnitIndex));
                    }
                }
                if (!shooters.isEmpty()) {
                    volleys.add(new SimVolley(
                            spec.phase(), spec.targetsAttacker(), spec.policy(), shooters, spec.rerollMisses()));
                }
            }
            return volleys;
        }

        private static List<SimUnit> expand(List<SimUnitGroup> groups) {
            List<SimUnit> units = new ArrayList<>();
            for (SimUnitGroup group : groups) {
                units.addAll(group.expand());
            }
            return units;
        }
    }

    public static SimBattleSpec mapSpaceCombat(Game game, Tile tile, SimSideInput attacker, SimSideInput defender) {
        return new SimBattleSpec(
                mapSide(game, tile, attacker, defender),
                mapSide(game, tile, defender, attacker),
                List.of(),
                sideEffects(game, tile, attacker, false),
                sideEffects(game, tile, defender, false));
    }

    public static SimBattleSpec mapSpaceCombatWithOpeners(
            Game game, Tile tile, SimSideInput attacker, SimSideInput defender) {
        return new SimBattleSpec(
                mapSide(game, tile, attacker, defender),
                mapSide(game, tile, defender, attacker),
                buildVolleySpecs(game, tile, attacker, defender),
                sideEffects(game, tile, attacker, true),
                sideEffects(game, tile, defender, true));
    }

    public static SimBattleSpec mapGroundCombat(
            Game game, Tile tile, Planet planet, SimSideInput attacker, SimSideInput defender) {
        return new SimBattleSpec(
                SimCombatKind.GROUND,
                mapSide(game, tile, planet, attacker, defender, CombatRollType.combatround),
                mapSide(game, tile, planet, defender, attacker, CombatRollType.combatround),
                List.of(),
                groundSideEffects(game, planet, attacker, defender, false),
                groundSideEffects(game, planet, defender, attacker, false));
    }

    public record InvasionOptions(boolean disableDeclared, boolean blitzDeclared) {
        public static final InvasionOptions NONE = new InvasionOptions(false, false);
    }

    public static SimBattleSpec mapInvasion(
            Game game,
            Tile tile,
            Planet planet,
            SimSideInput attacker,
            SimSideInput defender,
            InvasionOptions options) {
        return mapInvasion(game, tile, planet, attacker, defender, options, null);
    }

    static SimBattleSpec mapInvasion(
            Game game,
            Tile tile,
            Planet planet,
            SimSideInput attacker,
            SimSideInput defender,
            InvasionOptions options,
            SimSideInput bombardmentSource) {
        SimBoard board = SimBoard.copyOf(game, tile, attacker.player());
        if (bombardmentSource != null) {
            board.placeShips(bombardmentSource);
        }
        Planet boardPlanet = board.planet(planet);
        SimSideInput boardAttacker = board.side(attacker);
        SimSideInput boardDefender = board.side(defender);
        if (options.disableDeclared()) {
            DisableService.activate(board.game(), board.tile(), boardAttacker.player());
        }
        if (options.blitzDeclared()) {
            board.game().setStoredValue("BlitzFaction", boardAttacker.player().getFaction());
        }
        SimBombardmentBlock bombardmentBlock =
                SimInvasionSelectionHelper.bombardmentBlock(board, boardPlanet, boardAttacker, boardDefender);

        List<SimVolleySpec> volleys = new ArrayList<>();
        SimOpenerSelectionHelper.ShooterCollection bombardmentShooters =
                SimOpenerSelectionHelper.ShooterCollection.EMPTY;
        if (!bombardmentBlock.blocked()) {
            bombardmentShooters = SimInvasionSelectionHelper.collectBombardmentShooters(board, boardAttacker.player());
            addVolleySpec(
                    volleys,
                    buildVolleySpec(
                            board,
                            board.space(),
                            CombatRollType.bombardment,
                            SimPhase.BOMBARDMENT,
                            false,
                            SimAssignmentPolicy.GROUND_ALL,
                            boardAttacker,
                            bombardmentShooters,
                            boardDefender));
        }
        if (!SimInvasionSelectionHelper.isScdBlocked(board.game(), board.tile(), boardAttacker.player())) {
            addVolleySpec(
                    volleys,
                    buildVolleySpec(
                            board,
                            boardPlanet,
                            CombatRollType.SpaceCannonDefence,
                            SimPhase.SPACE_CANNON_DEFENSE,
                            true,
                            SimAssignmentPolicy.GROUND_ALL,
                            boardDefender,
                            SimInvasionSelectionHelper.collectScdShooters(board, boardPlanet, boardDefender),
                            boardAttacker));
        }
        boolean attackerHarrows =
                attacker.player().hasAbility("harrow") || attacker.player().hasTech("tf-harrow");
        if (attackerHarrows && !bombardmentShooters.isEmpty()) {
            addVolleySpec(
                    volleys,
                    buildVolleySpec(
                            board,
                            board.space(),
                            CombatRollType.bombardment,
                            SimPhase.END_OF_GROUND_ROUND,
                            false,
                            SimAssignmentPolicy.GROUND_ALL,
                            boardAttacker,
                            bombardmentShooters,
                            boardDefender));
        }

        return new SimBattleSpec(
                SimCombatKind.GROUND,
                mapSide(game, tile, planet, attacker, defender, CombatRollType.combatround),
                mapSide(game, tile, planet, defender, attacker, CombatRollType.combatround),
                volleys,
                groundSideEffects(game, planet, attacker, defender, true),
                groundSideEffects(game, planet, defender, attacker, true),
                bombardmentBlock);
    }

    public static SimCampaignSpec mapCampaign(
            Game game,
            Tile tile,
            Planet planet,
            SimSideInput spaceAttacker,
            SimSideInput spaceDefender,
            SimSideInput groundAttacker,
            SimSideInput groundDefender,
            InvasionOptions options) {
        SimBattleSpec spaceSpec = mapSpaceCombatWithOpeners(game, tile, spaceAttacker, spaceDefender);
        SimBattleSpec invasionSpec =
                mapInvasion(game, tile, planet, groundAttacker, groundDefender, options, spaceAttacker);
        return new SimCampaignSpec(spaceSpec, invasionSpec, deriveCrossBindings(spaceSpec, invasionSpec));
    }

    private static List<int[]> deriveCrossBindings(SimBattleSpec spaceSpec, SimBattleSpec invasionSpec) {
        List<int[]> bindings = new ArrayList<>();
        for (SimVolleySpec volleySpec : invasionSpec.volleySpecs()) {
            int shooterCount = 0;
            for (SimVolleyGroup group : volleySpec.groups()) {
                shooterCount += group.quantity();
            }
            if (shooterCount == 0) {
                continue;
            }
            boolean attackerShotBombardmentClass = !volleySpec.targetsAttacker()
                    && (volleySpec.phase() == SimPhase.BOMBARDMENT
                            || volleySpec.phase() == SimPhase.END_OF_GROUND_ROUND);
            if (!attackerShotBombardmentClass) {
                bindings.add(new int[0]);
                continue;
            }
            int[] binding = new int[shooterCount];
            int cursor = 0;
            for (SimVolleyGroup group : volleySpec.groups()) {
                int boundStart = -1;
                int boundCount = 0;
                int offset = 0;
                for (SimUnitGroup spaceGroup : spaceSpec.attackerGroups()) {
                    if (spaceGroup.unitId().equals(group.unitId())) {
                        boundStart = offset;
                        boundCount = Math.min(group.quantity(), spaceGroup.quantity());
                        break;
                    }
                    offset += spaceGroup.quantity();
                }
                for (int i = 0; i < group.quantity(); i++) {
                    binding[cursor++] = i < boundCount ? boundStart + i : -1;
                }
            }
            bindings.add(binding);
        }
        return bindings;
    }

    private static SimSideEffects groundSideEffects(
            Game game, Planet planet, SimSideInput side, SimSideInput other, boolean openersIncluded) {
        Set<SimEffect> effects = new LinkedHashSet<>(SimEffectDetector.detectGroundAutoEffects(
                game, planet, side.player(), other.player(), side.unitCounts(), openersIncluded));
        effects.addAll(side.hypotheticals().effects());
        return new SimSideEffects(new ArrayList<>(effects), side.hypotheticals().sustainPolicy());
    }

    private static SimSideEffects sideEffects(Game game, Tile tile, SimSideInput side, boolean openersIncluded) {
        Set<SimEffect> effects = new LinkedHashSet<>(
                SimEffectDetector.detectAutoEffects(game, tile, side.player(), side.unitCounts(), openersIncluded));
        effects.addAll(side.hypotheticals().effects());
        return new SimSideEffects(new ArrayList<>(effects), side.hypotheticals().sustainPolicy());
    }

    private static List<SimVolleySpec> buildVolleySpecs(
            Game game, Tile tile, SimSideInput attacker, SimSideInput defender) {
        SimBoard board = SimBoard.copyOf(game, tile, attacker.player());
        board.placeShips(attacker);
        board.placeShips(defender);
        SimSideInput boardAttacker = board.side(attacker);
        SimSideInput boardDefender = board.side(defender);
        List<Player> scoParticipants =
                SimOpenerSelectionHelper.spaceCannonOffenceParticipants(board, boardAttacker.player());
        SimOpenerSelectionHelper.ShooterCollection attackerSco =
                SimOpenerSelectionHelper.collectScoShooters(board, boardAttacker, scoParticipants);
        SimOpenerSelectionHelper.ShooterCollection defenderSco =
                SimOpenerSelectionHelper.collectScoShooters(board, boardDefender, scoParticipants);
        List<SimOpenerSelectionHelper.ThirdPartyScoShooters> thirdParties =
                SimOpenerSelectionHelper.collectThirdPartyScoShooters(
                        board, boardAttacker.player(), boardDefender.player(), scoParticipants);
        SimOpenerSelectionHelper.ShooterCollection attackerAfb =
                SimOpenerSelectionHelper.collectAfbShooters(board, boardAttacker);
        SimOpenerSelectionHelper.ShooterCollection defenderAfb =
                SimOpenerSelectionHelper.collectAfbShooters(board, boardDefender);

        Set<Player> gravitonHolders = new LinkedHashSet<>();
        for (Player player : board.game().getRealPlayers()) {
            if (!board.game().getStoredValue(player.getFaction() + "graviton").isEmpty()) {
                gravitonHolders.add(player);
            }
        }

        if (attacker.hypotheticals().gravitonDeclared()) {
            gravitonHolders.add(boardAttacker.player());
        }
        if (defender.hypotheticals().gravitonDeclared()) {
            gravitonHolders.add(boardDefender.player());
        }
        if (!attackerSco.isEmpty() && boardAttacker.player().ownsUnit("tf-justicerrail")) {
            gravitonHolders.add(boardAttacker.player());
        }
        if (!defenderSco.isEmpty() && boardDefender.player().ownsUnit("tf-justicerrail")) {
            gravitonHolders.add(boardDefender.player());
        }
        for (SimOpenerSelectionHelper.ThirdPartyScoShooters thirdParty : thirdParties) {
            if (thirdParty.shooter().ownsUnit("tf-justicerrail")) {
                gravitonHolders.add(thirdParty.shooter());
            }
        }
        SimAssignmentPolicy scoVsAttacker = scoPolicyAgainst(boardAttacker.player(), gravitonHolders);
        SimAssignmentPolicy scoVsDefender = scoPolicyAgainst(boardDefender.player(), gravitonHolders);

        List<SimVolleySpec> volleys = new ArrayList<>();
        addVolleySpec(
                volleys,
                buildVolleySpec(
                        board,
                        board.space(),
                        CombatRollType.SpaceCannonOffence,
                        SimPhase.SPACE_CANNON_OFFENSE,
                        false,
                        scoVsDefender,
                        boardAttacker,
                        attackerSco,
                        boardDefender));
        addVolleySpec(
                volleys,
                buildVolleySpec(
                        board,
                        board.space(),
                        CombatRollType.SpaceCannonOffence,
                        SimPhase.SPACE_CANNON_OFFENSE,
                        true,
                        scoVsAttacker,
                        boardDefender,
                        defenderSco,
                        boardAttacker));
        for (SimOpenerSelectionHelper.ThirdPartyScoShooters thirdParty : thirdParties) {
            addVolleySpec(
                    volleys,
                    buildVolleySpec(
                            board,
                            board.space(),
                            CombatRollType.SpaceCannonOffence,
                            SimPhase.SPACE_CANNON_OFFENSE,
                            thirdParty.targetsAttacker(),
                            thirdParty.targetsAttacker() ? scoVsAttacker : scoVsDefender,
                            new SimSideInput(thirdParty.shooter(), Map.of(), Map.of()),
                            thirdParty.shooters(),
                            thirdParty.targetsAttacker() ? boardAttacker : boardDefender));
        }
        addVolleySpec(
                volleys,
                buildVolleySpec(
                        board,
                        board.space(),
                        CombatRollType.AFB,
                        SimPhase.ANTI_FIGHTER_BARRAGE,
                        false,
                        SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                        boardAttacker,
                        attackerAfb,
                        boardDefender));
        addVolleySpec(
                volleys,
                buildVolleySpec(
                        board,
                        board.space(),
                        CombatRollType.AFB,
                        SimPhase.ANTI_FIGHTER_BARRAGE,
                        true,
                        SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                        boardDefender,
                        defenderAfb,
                        boardAttacker));

        addVolleySpec(volleys, SimEffectDetector.ambushVolleySpec(attacker.player(), attacker.unitCounts(), false));
        addVolleySpec(volleys, SimEffectDetector.ambushVolleySpec(defender.player(), defender.unitCounts(), true));
        return volleys;
    }

    private static SimAssignmentPolicy scoPolicyAgainst(Player target, Set<Player> gravitonHolders) {
        boolean fightersLast = gravitonHolders.stream().anyMatch(holder -> holder != target);
        return fightersLast
                ? SimAssignmentPolicy.SPACE_CANNON_SHIPS_FIGHTERS_LAST
                : SimAssignmentPolicy.SPACE_CANNON_SHIPS;
    }

    private static void addVolleySpec(List<SimVolleySpec> volleys, SimVolleySpec spec) {
        if (spec != null) {
            volleys.add(spec);
        }
    }

    private static SimVolleySpec buildVolleySpec(
            SimBoard board,
            UnitHolder holder,
            CombatRollType rollType,
            SimPhase phase,
            boolean targetsAttacker,
            SimAssignmentPolicy policy,
            SimSideInput shooterSide,
            SimOpenerSelectionHelper.ShooterCollection shooters,
            SimSideInput target) {
        Player shooter = shooterSide.player();
        if (shooters.isEmpty()) {
            return null;
        }
        Map<UnitModel, Integer> combined = new LinkedHashMap<>(shooters.bound());
        shooters.unbound().forEach((model, count) -> combined.merge(model, count, Integer::sum));
        SimSideInput shooterInput = new SimSideInput(shooter, combined, Map.of(), shooterSide.hypotheticals());
        List<SimUnitGroup> groups = mapSide(board.game(), board.tile(), holder, shooterInput, target, rollType);

        Set<String> boundUnitIds = new HashSet<>();
        for (UnitModel boundUnit : shooters.bound().keySet()) {
            boundUnitIds.add(boundUnit.getId());
        }
        List<SimVolleyGroup> volleyGroups = new ArrayList<>();
        for (SimUnitGroup group : groups) {
            if (group.totalDice() <= 0) {
                continue;
            }
            volleyGroups.add(new SimVolleyGroup(
                    group.unitId(),
                    group.asyncId(),
                    shooter.getFaction(),
                    group.quantity(),
                    group.dicePerUnit(),
                    group.extraDice(),
                    group.firstRoundHitsOn(),
                    boundUnitIds.contains(group.unitId())));
        }
        if (volleyGroups.isEmpty()) {
            return null;
        }

        boolean rerollMisses = SimEffectDetector.rerollsVolleyMisses(board.game(), shooter);
        return new SimVolleySpec(phase, targetsAttacker, policy, volleyGroups, rerollMisses);
    }

    public static List<SimUnitGroup> mapSide(Game game, Tile tile, SimSideInput self, SimSideInput other) {
        return mapSide(game, tile, self, other, CombatRollType.combatround);
    }

    static List<SimUnitGroup> mapSide(
            Game game, Tile tile, SimSideInput self, SimSideInput other, CombatRollType rollType) {
        return mapSide(game, tile, tile.getUnitHolders().get(Constants.SPACE), self, other, rollType);
    }

    static List<SimUnitGroup> mapSide(
            Game game, Tile tile, UnitHolder holder, SimSideInput self, SimSideInput other, CombatRollType rollType) {
        TileModel tileModel = TileHelper.getTileById(tile.getTileID());
        SideMods sideMods = collectMods(game, tileModel, holder, self, other, rollType);
        return composeGroupSpec(game, tile, holder, self, other, rollType, sideMods);
    }

    private record SideMods(
            List<NamedCombatModifierModel> mods,
            List<NamedCombatModifierModel> firstRoundOnlyMods,
            List<NamedCombatModifierModel> extraRolls) {}

    private static SideMods collectMods(
            Game game,
            TileModel tileModel,
            UnitHolder holder,
            SimSideInput self,
            SimSideInput other,
            CombatRollType rollType) {
        Player player = self.player();
        Player opponent = other.player();
        Map<UnitModel, Integer> playerUnits = self.unitCounts();
        Map<UnitModel, Integer> opponentUnits = other.unitCounts();

        List<NamedCombatModifierModel> mods = new ArrayList<>(CombatModHelper.getModifiers(
                player,
                opponent,
                playerUnits,
                opponentUnits,
                tileModel,
                game,
                rollType,
                holder,
                Constants.COMBAT_MODIFIERS));
        List<NamedCombatModifierModel> declared =
                new ArrayList<>(readDeclaredTempMods(player, tileModel, holder, false, rollType));
        declared.addAll(readDeclaredTempMods(opponent, tileModel, holder, true, rollType));
        declared.addAll(hypotheticalMods(self, false, rollType));
        declared.addAll(hypotheticalMods(other, true, rollType));
        List<NamedCombatModifierModel> firstRoundOnlyMods = new ArrayList<>();
        for (NamedCombatModifierModel declaredMod : declared) {
            if (Constants.MOD_TEMP_ONE_ROUND.equals(declaredMod.getModifier().getPersistenceType())) {
                firstRoundOnlyMods.add(declaredMod);
            } else {
                mods.add(declaredMod);
            }
        }
        mods = new ArrayList<>(new LinkedHashSet<>(mods));
        firstRoundOnlyMods = new ArrayList<>(new LinkedHashSet<>(firstRoundOnlyMods));

        List<NamedCombatModifierModel> extraRolls = CombatModHelper.getModifiers(
                player,
                opponent,
                playerUnits,
                opponentUnits,
                tileModel,
                game,
                rollType,
                holder,
                Constants.COMBAT_EXTRA_ROLLS);
        return new SideMods(mods, firstRoundOnlyMods, extraRolls);
    }

    private static List<NamedCombatModifierModel> hypotheticalMods(
            SimSideInput side, boolean isApplyToOpponent, CombatRollType rollType) {
        return side.hypotheticals().mods().stream()
                .filter(mod -> Boolean.TRUE.equals(mod.getModifier().getApplyToOpponent()) == isApplyToOpponent)
                .filter(mod -> mod.getModifier().getForCombatAbility() == rollType)
                .toList();
    }

    private static List<SimUnitGroup> composeGroupSpec(
            Game game,
            Tile tile,
            UnitHolder holder,
            SimSideInput self,
            SimSideInput other,
            CombatRollType rollType,
            SideMods sideMods) {
        Player player = self.player();
        Player opponent = other.player();
        Map<UnitModel, Integer> playerUnits = self.unitCounts();
        List<UnitModel> playerUnitsList = new ArrayList<>(playerUnits.keySet());
        boolean combatRound = rollType == CombatRollType.combatround;
        boolean sideSustainDenied = combatRound && isSideSustainDenied(game, tile, holder, player);

        List<Map.Entry<UnitModel, Integer>> orderedEntries = new ArrayList<>(playerUnits.entrySet());
        orderedEntries.sort(Comparator.<Map.Entry<UnitModel, Integer>>comparingDouble(
                        entry -> entry.getKey().getCost())
                .thenComparing(entry -> entry.getKey().getId()));

        List<SimUnitGroup> groups = new ArrayList<>();
        Set<String> consumedBestMods = new HashSet<>();
        for (Map.Entry<UnitModel, Integer> entry : orderedEntries) {
            UnitModel unit = entry.getKey();
            int quantity = entry.getValue();

            int dicePerUnit;
            int baseHitsOn;
            if (combatRound) {
                CombatStatsService.CombatRoundProfile profile =
                        CombatStatsService.getCombatRoundProfile(true, unit, player, tile, opponent, false);
                dicePerUnit = profile.diceCount();
                baseHitsOn = profile.hitsOn();
            } else {
                dicePerUnit = unit.getCombatDieCountForAbility(rollType, player);
                baseHitsOn = unit.getCombatDieHitsOnForAbility(rollType, player);
            }
            int modifierToHit = CombatModHelper.getCombinedModifierForUnit(
                    unit, quantity, sideMods.mods(), player, opponent, game, playerUnitsList, rollType, tile, holder);

            int firstRoundModifierToHit = modifierToHit;
            if (!sideMods.firstRoundOnlyMods().isEmpty()) {
                firstRoundModifierToHit += CombatModHelper.getCombinedModifierForUnit(
                        unit,
                        quantity,
                        sideMods.firstRoundOnlyMods(),
                        player,
                        opponent,
                        game,
                        playerUnitsList,
                        rollType,
                        tile,
                        holder);
            }
            List<NamedCombatModifierModel> availableExtraRolls = sideMods.extraRolls().stream()
                    .filter(mod -> !consumedBestMods.contains(mod.getModifier().getAlias()))
                    .toList();
            int extraDice = CombatModHelper.getCombinedModifierForUnit(
                    unit,
                    quantity,
                    availableExtraRolls,
                    player,
                    opponent,
                    game,
                    playerUnitsList,
                    rollType,
                    tile,
                    holder);
            if (extraDice > 0) {
                for (NamedCombatModifierModel mod : availableExtraRolls) {
                    String scope = mod.getModifier().getScope();
                    boolean singleConsumer = "_best_".equals(scope)
                            || "_bestCap_".equals(scope)
                            || (scope != null && scope.contains("_mostdice_"));
                    if (singleConsumer
                            && Boolean.TRUE.equals(mod.getModifier()
                                    .isInScopeForUnit(unit, playerUnitsList, rollType, game, player))) {
                        consumedBestMods.add(mod.getModifier().getAlias());
                    }
                }
            }

            if (rollType == CombatRollType.SpaceCannonOffence
                    && dicePerUnit == 3
                    && "spacedock".equalsIgnoreCase(unit.getBaseType())) {
                quantity = 1;
            }
            int hitsOn = Math.clamp(baseHitsOn - modifierToHit, 1, 11);
            int firstRoundHitsOn = Math.clamp(baseHitsOn - firstRoundModifierToHit, 1, 11);
            boolean sustains =
                    combatRound && unit.getSustainDamage() && !sideSustainDenied && !isUnitSustainStripped(unit, game);
            int startsDamaged =
                    sustains ? Math.min(quantity, self.damagedCounts().getOrDefault(unit, 0)) : 0;
            groups.add(new SimUnitGroup(
                    unit.getId(),
                    unit.getAsyncId(),
                    quantity,
                    dicePerUnit,
                    extraDice,
                    hitsOn,
                    firstRoundHitsOn,
                    sustains,
                    startsDamaged,
                    unit.getUnitType() == UnitType.Fighter,
                    unit.getIsShip(),
                    unit.getCost(),
                    unitTags(unit)));
        }
        return groups;
    }

    private static int unitTags(UnitModel unit) {
        int tags = 0;
        if (unit.getSustainDamage() && !unit.getCanBeDirectHit()) {
            tags |= SimUnitTags.DIRECT_HIT_IMMUNE;
        }
        String baseType = unit.getBaseType();
        if ("cruiser".equalsIgnoreCase(baseType) || "destroyer".equalsIgnoreCase(baseType)) {
            tags |= SimUnitTags.DEVOTION_FODDER;
        }
        if ("yin_flagship".equals(unit.getId()) || "sigma_yin_flagship_2".equals(unit.getId())) {
            tags |= SimUnitTags.WIPES_SIDES_ON_DEATH;
        }
        if ("mech".equalsIgnoreCase(baseType)) {
            tags |= SimUnitTags.MECH;
        }
        return tags;
    }

    public static Set<String> declaredActionCardNames(Player player, Tile tile) {
        UnitHolder space = tile.getUnitHolders().get(Constants.SPACE);
        TileModel tileModel = TileHelper.getTileById(tile.getTileID());
        Set<String> names = new LinkedHashSet<>();
        for (TemporaryCombatModifierModel mod : applicableDeclaredTempMods(player, tileModel, space)) {
            if (!Constants.AC.equals(mod.getRelatedType())) continue;
            if (Boolean.TRUE.equals(mod.getModifier().getApplyToOpponent())) continue;
            if (mod.getModifier().getForCombatAbility() != CombatRollType.combatround) continue;
            if (!Mapper.isValidActionCard(mod.getRelatedID())) continue;
            String name = Mapper.getActionCard(mod.getRelatedID()).getName();
            if (name != null) {
                names.add(name);
            }
        }
        return names;
    }

    static List<NamedCombatModifierModel> readDeclaredTempMods(
            Player player, TileModel tile, UnitHolder holder, boolean isApplyToOpponent, CombatRollType rollType) {
        return applicableDeclaredTempMods(player, tile, holder).stream()
                .filter(mod -> mod.getModifier().getApplyToOpponent().equals(isApplyToOpponent))
                .filter(mod -> mod.getModifier().getForCombatAbility() == rollType)
                .map(mod -> new NamedCombatModifierModel(
                        mod.getModifier(), Mapper.getRelatedName(mod.getRelatedID(), mod.getRelatedType())))
                .toList();
    }

    private static List<TemporaryCombatModifierModel> applicableDeclaredTempMods(
            Player player, TileModel tile, UnitHolder holder) {
        List<TemporaryCombatModifierModel> declared = new ArrayList<>();
        for (TemporaryCombatModifierModel mod : player.getTempCombatModifiers()) {
            if (mod.getModifier() == null || mod.getUseInTurn() != player.getNumberOfTurns()) continue;
            String persistence = mod.getModifier().getPersistenceType();
            if (Constants.MOD_TEMP_ONE_COMBAT.equals(persistence)
                    && (!holder.getName().equals(mod.getUseInUnitHolder())
                            || !tile.getId().equals(mod.getUseInSystem()))) {
                continue;
            }
            if (Constants.MOD_TEMP_ONE_TACTICAL_ACTION.equals(persistence)
                    && !tile.getId().equals(mod.getUseInSystem())) {
                continue;
            }
            declared.add(mod);
        }
        for (TemporaryCombatModifierModel mod : player.getNewTempCombatModifiers()) {
            if (mod.getModifier() != null && mod.getUseInTurn() == player.getNumberOfTurns()) {
                declared.add(mod);
            }
        }
        return declared;
    }

    static boolean isSideSustainDenied(Game game, Tile tile, UnitHolder holder, Player player) {
        if (!Constants.SPACE.equals(holder.getName())) {
            Player mentakMech = Helper.getPlayerFromUnit(game, "mentak_mech");
            if (mentakMech != null
                    && mentakMech != player
                    && holder.getUnitCount(UnitType.Mech, mentakMech.getColor()) > 0
                    && !game.getLaws().containsKey("articles_war")) {
                return true;
            }
        }
        Player mentakFS = Helper.getPlayerFromUnit(game, "mentak_flagship");
        if (mentakFS != null && mentakFS != player && holder.getUnitCount(UnitType.Flagship, mentakFS.getColor()) > 0) {
            return true;
        }
        Player sigmaFS = Helper.getPlayerFromUnit(game, "sigma_mentak_flagship_2");
        if (sigmaFS != null && sigmaFS != player) {
            if (holder.getUnitCount(UnitType.Flagship, sigmaFS.getColor()) > 0) {
                return true;
            }
            for (String adjacentPosition :
                    FoWHelper.getAdjacentTilesAndNotThisTile(game, tile.getPosition(), player, false)) {
                Tile adjacent = game.getTileByPosition(adjacentPosition);
                if (adjacent != null
                        && adjacent.getUnitHolders()
                                        .get(Constants.SPACE)
                                        .getUnitCount(UnitType.Flagship, sigmaFS.getColor())
                                > 0) {
                    return true;
                }
            }
        }

        if (TeHelperUnits.affectedByQuietus(game, player, holder)) {
            return true;
        }
        if (ButtonHelper.isTileSmothered(game, tile, player)) {
            return true;
        }
        return tile.isScar(game)
                && !player.hasUnlockedBreakthrough("nivynbt")
                && !player.hasTech("tf-singularitypoint");
    }

    static boolean isUnitSustainStripped(UnitModel unit, Game game) {
        return "warsun".equalsIgnoreCase(unit.getBaseType()) && ButtonHelper.isLawInPlay(game, "schematics");
    }
}
