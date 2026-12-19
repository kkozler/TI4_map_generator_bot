package ti4.service.combat;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.commons.lang3.tuple.ImmutablePair;
import org.apache.commons.lang3.tuple.Pair;
import org.mockito.MockedStatic;
import ti4.contest.replay.core.CombatRollPayload;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.ButtonHelper;
import ti4.helpers.CombatModHelper;
import ti4.helpers.CombatTempModHelper;
import ti4.helpers.Constants;
import ti4.helpers.DiceHelper;
import ti4.helpers.FoWHelper;
import ti4.helpers.Units.UnitType;
import ti4.model.NamedCombatModifierModel;
import ti4.model.TileModel;
import ti4.model.UnitModel;

/**
 * Test driver for the consistency oracles: runs the production roll path the same way
 * {@code CombatRollService.secondHalfOfCombatRoll} does for a roll of any {@link CombatRollType}
 * on any unit holder — selection (including the synthetic AFB injections and the Articles-of-War
 * strips), modifiers, temp-mod initialization, then {@code rollForUnitsWithResult} with spoofed
 * all-miss dice — and returns the structured per-group specs it rolled with. The real path is
 * allowed to mutate game/player state (temp mods, stored values, Planet stats), which is why
 * oracle tests always run the simulator's read-only mapping first.
 *
 * <p><b>Holder parameterization</b> (milestone 8): the real path threads a {@code combatOnHolder}
 * through selection and the whole modifier pipeline — the space holder for space rolls and
 * Bombardment, a {@link Planet} for ground combat rounds and Space Cannon Defence (which the real
 * path refuses without a planet, {@code secondHalfOfCombatRoll}:209 — mirrored here). The
 * space-holder overload keeps every pre-milestone-8 caller byte-identical.
 *
 * <p><b>Bombardment</b>: the real path's per-planet assignment filter
 * ({@code secondHalfOfCombatRoll}:267-305) engages only when the {@code
 * bombardmentTarget<faction>} stored value is set; the driver leaves it unset, so every collected
 * bombarder rolls — byte-equivalent to assigning all bombarders to the (sole) target planet,
 * which is exactly the sim's optimal-assignment assumption. Bombardment corpora additionally use
 * single-bombardable-planet tiles so the equivalence is moot. The X-89 ΩΩ planet-exhaust side
 * effect (:933-946) lives in {@code secondHalfOfCombatRoll} ABOVE the layer this driver calls, so
 * no spoofed roll can ever exhaust a planet.
 *
 * <p>Public so the sim-package oracle tests can drive it too: this class must live in
 * {@code ti4.service.combat} for package access to the {@code CombatRollService} internals, while
 * the collector-equality oracles live in {@code ti4.service.combat.sim} for package access to
 * {@code SimOpenerSelectionHelper}/{@code SimInvasionSelectionHelper}.
 */
public final class SpoofedRealRollDriver {

    private SpoofedRealRollDriver() {}

    /** Space-holder roll — the pre-milestone-8 signature; see the holder-taking overload. */
    public static List<CombatRollPayload.UnitRoll> runRealRoll(
            Game game, Tile tile, Player player, Player opponent, CombatRollType rollType) {
        return runRealRoll(game, tile, tile.getUnitHolders().get(Constants.SPACE), player, opponent, rollType);
    }

    /**
     * Runs the production roll path for {@code player}'s {@code rollType} roll on
     * {@code combatOnHolder} against {@code opponent}, with spoofed all-miss dice (no hit
     * side-effect branch ever fires), and returns the structured per-group roll specs.
     */
    public static List<CombatRollPayload.UnitRoll> runRealRoll(
            Game game, Tile tile, UnitHolder combatOnHolder, Player player, Player opponent, CombatRollType rollType) {
        try (MockedStatic<DiceHelper> ignored = mockAllMissDice()) {
            return roll(game, tile, combatOnHolder, player, opponent, rollType)
                    .payload()
                    .unitRolls();
        }
    }

    /**
     * The outcome of a scripted-dice real roll: the path's final hit total — after every
     * post-roll transform the real path applies ({@code totalHits *= 2} for X-89 ΩΩ included) —
     * plus the per-group payload.
     */
    public record ScriptedRollOutcome(int totalHits, List<CombatRollPayload.UnitRoll> unitRolls) {}

    /**
     * Runs the production roll path with a predetermined sequence of d10 faces instead of the
     * all-miss spoof, for oracle checks that need realized hits (the X-89 ΩΩ doubling). Every die
     * the real path rolls consumes the next face in order; the script must be consumed exactly
     * (too few or leftover faces throw), which pins the path's total dice count. Fixtures must
     * keep all shooters at one hit threshold (or use order-insensitive face sets): the real path
     * rolls unit groups in map-iteration order, so face-to-die matching is otherwise undefined.
     */
    public static ScriptedRollOutcome runRealRollScripted(
            Game game,
            Tile tile,
            UnitHolder combatOnHolder,
            Player player,
            Player opponent,
            CombatRollType rollType,
            int... faces) {
        for (int face : faces) {
            if (face < 1 || face > 10) {
                throw new IllegalArgumentException("d10 faces must be within [1, 10], got " + face);
            }
        }
        int[] cursor = {0};
        try (MockedStatic<DiceHelper> ignored = mockScriptedDice(faces, cursor)) {
            CombatRollService.CombatRollResult result = roll(game, tile, combatOnHolder, player, opponent, rollType);
            if (cursor[0] != faces.length) {
                throw new IllegalStateException("Dice script had " + (faces.length - cursor[0])
                        + " unrolled faces (rolled " + cursor[0] + " of " + faces.length + ")");
            }
            return new ScriptedRollOutcome(result.totalHits(), result.payload().unitRolls());
        }
    }

    /**
     * The shared selection + roll body, replicating {@code secondHalfOfCombatRoll} for the given
     * holder and roll type: holder-parameterized unit collection, the synthetic AFB injections
     * (on top of the selection, before rolling; the projection_of_power ability injection is not
     * rollType-gated there — replicated faithfully), the Articles-of-War strips (:307-342,
     * message sends skipped), then modifiers, temp-mod initialization and
     * {@code rollForUnitsWithResult} — all against {@code combatOnHolder}, exactly as the real
     * path threads it.
     */
    private static CombatRollService.CombatRollResult roll(
            Game game, Tile tile, UnitHolder combatOnHolder, Player player, Player opponent, CombatRollType rollType) {
        if (rollType == CombatRollType.SpaceCannonDefence && !(combatOnHolder instanceof Planet)) {
            // Mirrors the real path's refusal (secondHalfOfCombatRoll:209): SPACE CANNON against
            // ships needs a planet.
            throw new IllegalArgumentException("Space Cannon Defence requires a Planet holder, got "
                    + (combatOnHolder == null ? null : combatOnHolder.getName()));
        }
        Map<Pair<UnitModel, UnitHolder>, Integer> playerUnits =
                CombatRollService.getUnitsInCombatByHolder(tile, combatOnHolder, player, null, rollType, game);
        if (rollType == CombatRollType.AFB && player.hasRelic("metalivoidarmaments")) {
            playerUnits.put(new ImmutablePair<>(CombatRollService.getMetaliAFBUnit(player), combatOnHolder), 1);
        }
        if (rollType == CombatRollType.AFB && player.hasTech("tf-projectionofpow")) {
            playerUnits.put(new ImmutablePair<>(CombatRollService.getProjectionUnit(player, true), combatOnHolder), 1);
        }
        if (player.hasAbility("projection_of_power")) {
            boolean adjacentDock =
                    ButtonHelper.getTilesOfPlayersSpecificUnits(game, player, UnitType.Spacedock).stream()
                            .anyMatch(dockTile -> FoWHelper.getAdjacentTiles(
                                            game, dockTile.getPosition(), player, false, true)
                                    .contains(tile.getPosition()));
            if (adjacentDock) {
                playerUnits.put(
                        new ImmutablePair<>(CombatRollService.getProjectionUnit(player, false), combatOnHolder), 1);
            }
        }
        // Articles of War strips, replicated from secondHalfOfCombatRoll:307-342 (the real code
        // additionally sends an informational message per strip; display only, skipped here).
        if (ButtonHelper.isLawInPlay(game, "articles_war")) {
            playerUnits
                    .keySet()
                    .removeIf(pair -> "naaz_mech_space".equals(pair.getLeft().getAlias()));
            if (rollType == CombatRollType.SpaceCannonDefence || rollType == CombatRollType.SpaceCannonOffence) {
                playerUnits
                        .keySet()
                        .removeIf(pair -> "xxcha_mech".equals(pair.getLeft().getAlias()));
            }
            if (rollType == CombatRollType.bombardment) {
                playerUnits
                        .keySet()
                        .removeIf(pair -> "l1z1x_mech".equals(pair.getLeft().getAlias()));
            }
        }
        Map<UnitModel, Integer> playerUnitsFlat = CombatRollService.flattenUnitMap(playerUnits);
        Map<UnitModel, Integer> opponentUnits =
                CombatRollService.getUnitsInCombat(tile, combatOnHolder, opponent, null, rollType, game);
        TileModel tileModel = tile.getTileModel();
        List<NamedCombatModifierModel> modifiers = CombatModHelper.getModifiers(
                player,
                opponent,
                playerUnitsFlat,
                opponentUnits,
                tileModel,
                game,
                rollType,
                combatOnHolder,
                Constants.COMBAT_MODIFIERS);
        List<NamedCombatModifierModel> extraRolls = CombatModHelper.getModifiers(
                player,
                opponent,
                playerUnitsFlat,
                opponentUnits,
                tileModel,
                game,
                rollType,
                combatOnHolder,
                Constants.COMBAT_EXTRA_ROLLS);
        CombatTempModHelper.ensureValidTempMods(player, tileModel, combatOnHolder);
        CombatTempModHelper.initializeNewTempMods(player, tileModel, combatOnHolder);
        List<NamedCombatModifierModel> tempMods =
                new ArrayList<>(CombatTempModHelper.buildCurrentRoundTempNamedModifiers(
                        player, tileModel, combatOnHolder, false, rollType));
        tempMods.addAll(CombatTempModHelper.buildCurrentRoundTempNamedModifiers(
                opponent, tileModel, combatOnHolder, true, rollType));

        return CombatRollService.rollForUnitsWithResult(
                playerUnits,
                extraRolls,
                modifiers,
                tempMods,
                player,
                opponent,
                game,
                rollType,
                null,
                tile,
                combatOnHolder);
    }

    /**
     * The production Space Cannon Offense unit collection
     * ({@code CombatRollService.getUnitsInSpaceCannonOffense}), flattened per unit model — the
     * real half of the collector-equality oracle. The real collector may mutate harness state
     * (it rewrites {@code Planet} Space Cannon stats for Mecatol/IIHQ) and NPEs on the null event
     * when a non-active player has Starfall Gunnery, so oracle corpora must run the sim mirror
     * first and stay clear of those branches.
     */
    public static Map<UnitModel, Integer> flattenedRealScoUnits(Game game, Tile tile, Player player) {
        return CombatRollService.flattenUnitMap(
                CombatRollService.getUnitsInSpaceCannonOffense(tile, player, null, game));
    }

    /**
     * The production bombardment unit collection ({@code CombatRollService.getUnitsInBombardment}
     * — tile-wide scan, hive-echo synthetic, Kalora-commander adjacent pull), flattened per unit
     * model — the real half of the milestone-8 collector-equality oracle. Note the real
     * collector does NOT apply the Articles-of-War L1Z1X-mech strip (that lives in
     * {@code secondHalfOfCombatRoll}:330-339, mirrored by {@link #runRealRoll}); collector
     * corpora therefore compare law-free, and the strip is pinned at the roll level. The Kalora
     * pull writes a re-entrancy-guard stored value — mirror first, as always.
     */
    public static Map<UnitModel, Integer> flattenedRealBombardmentUnits(Game game, Tile tile, Player player) {
        return CombatRollService.flattenUnitMap(CombatRollService.getUnitsInBombardment(tile, player, null));
    }

    /**
     * The production Space Cannon Defence unit collection for {@code planet}
     * ({@code CombatRollService.getUnitsInSpaceCannonDefence}, reached through the public
     * holder-keyed selector), flattened per unit model — the real half of the milestone-8
     * collector-equality oracle. Like bombardment, the Articles-of-War Xxcha-mech strip is a
     * roll-path concern, not the collector's; and the IIHQ Custodia override MUTATES the
     * {@code Planet}'s Space Cannon stats on the real path, so corpora exclude it (the sim
     * mirror's deterministic unit tests cover it read-only).
     */
    public static Map<UnitModel, Integer> flattenedRealScdUnits(Game game, Tile tile, Planet planet, Player player) {
        return CombatRollService.flattenUnitMap(CombatRollService.getUnitsInCombatByHolder(
                tile, planet, player, null, CombatRollType.SpaceCannonDefence, game));
    }

    /** Spoofs every die at 1 so the real path rolls without hitting (no hit side effects fire). */
    static MockedStatic<DiceHelper> mockAllMissDice() {
        MockedStatic<DiceHelper> dice = mockStatic(DiceHelper.class, CALLS_REAL_METHODS);
        dice.when(() -> DiceHelper.rollDice(anyInt(), anyInt())).thenAnswer(invocation -> {
            int threshold = invocation.getArgument(0);
            int count = invocation.getArgument(1);
            List<DiceHelper.Die> rolledDice = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                rolledDice.add(DiceHelper.spoof(threshold, 1));
            }
            return rolledDice;
        });
        return dice;
    }

    /**
     * Spoofs the dice at the scripted faces, consumed in roll order; running past the script's
     * end throws, so an unexpected extra roll segment cannot silently misalign the comparison.
     */
    private static MockedStatic<DiceHelper> mockScriptedDice(int[] faces, int[] cursor) {
        MockedStatic<DiceHelper> dice = mockStatic(DiceHelper.class, CALLS_REAL_METHODS);
        dice.when(() -> DiceHelper.rollDice(anyInt(), anyInt())).thenAnswer(invocation -> {
            int threshold = invocation.getArgument(0);
            int count = invocation.getArgument(1);
            List<DiceHelper.Die> rolledDice = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                if (cursor[0] >= faces.length) {
                    throw new IllegalStateException("Dice script exhausted after " + faces.length + " faces");
                }
                rolledDice.add(DiceHelper.spoof(threshold, faces[cursor[0]++]));
            }
            return rolledDice;
        });
        return dice;
    }
}
