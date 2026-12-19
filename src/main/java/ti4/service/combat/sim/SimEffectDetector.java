package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.ButtonHelper;
import ti4.helpers.FoWHelper;
import ti4.helpers.Units.UnitType;
import ti4.model.UnitModel;
import ti4.service.combat.CombatRollType;

/**
 * Read-only detection of the sim effects a side carries <b>automatically</b> — abilities the real
 * bot resolves without the player declaring anything at odds time (milestone 7 of
 * docs/combat-odds/DESIGN.md; the AUTO column of its per-effect matrix). Everything here reads
 * public state only — techs, faction abilities, unlocked leaders, the tile, and the side's mapped
 * composition — never a player's hand or hand size, so a mapped spec can leak nothing an opponent
 * could not already see on the board.
 *
 * <p>Duration effects (Duranium Armor, Non-Euclidean Shielding) are detected on every surface.
 * The start-of-combat family (Assault Cannon, Dimensional Splicer, Mentak Ambush) is detected
 * only for opener-aware mappings ({@code openersIncluded}): the combat-start surface reads sides
 * from a board on which those abilities have already fired, so mapping them again would
 * double-count — exactly the reason that surface excludes Space Cannon Offense and Anti-Fighter
 * Barrage.
 *
 * <p>Composition-dependent gates (Assault Cannon's ship count, Ambush's cruisers/destroyers) are
 * evaluated against the <b>sim composition</b>, not the tile: for a hypothetical planner fleet,
 * the composition is what would be in the tile if the battle happened.
 *
 * <p>Detection splits by combat kind (milestone 8, plan decision 13): {@link #detectAutoEffects}
 * is the space family, {@link #detectGroundAutoEffects} the ground family, and neither ever
 * emits the other's effects — test-pinned in both directions.
 */
public final class SimEffectDetector {

    private SimEffectDetector() {}

    /**
     * The side's auto-applied {@link SimEffect}s. Detection gates, mirrored from the real bot:
     *
     * <ul>
     *   <li>{@link SimEffect.DuraniumArmor}: {@code hasTech("da")} (the repair path's gate,
     *       {@code ButtonHelperModifyUnits.java:329}).
     *   <li>{@link SimEffect.NonEuclidean}: {@code hasTech("nes")} (the cancellation path's gate,
     *       {@code ButtonHelperModifyUnits.java:311}).
     *   <li>{@link SimEffect.AssaultCannon} (openered only): {@code hasTech("asc")} and the
     *       composition holds at least 3 non-fighter ships or a Nekro flagship — mirroring the
     *       start-of-combat button gate at {@code StartCombatService.java:1350-1357}, with
     *       {@code ButtonHelper.checkNumberNonFighterShips}'s counting rule applied to the
     *       composition (see {@link #countsAsNonFighterShip}).
     *   <li>{@link SimEffect.StartOfCombatHits}{@code (1, false)} for Dimensional Splicer
     *       (openered only): {@code hasTech("ds")} and the battle tile has a wormhole — mirroring
     *       {@code StartCombatService.java:1369} ({@code FoWHelper.doesTileHaveWHs}).
     * </ul>
     *
     * @param game the game (read-only)
     * @param tile the battle tile (read-only; wormhole gate)
     * @param player the side's player
     * @param composition the side's mapped composition ({@code SimSideInput#unitCounts()})
     * @param openersIncluded whether the mapping includes the pre-combat openers; the
     *     start-of-combat family is only detected when it does
     */
    public static List<SimEffect> detectAutoEffects(
            Game game, Tile tile, Player player, Map<UnitModel, Integer> composition, boolean openersIncluded) {
        List<SimEffect> effects = new ArrayList<>();
        if (player.hasTech("da")) {
            effects.add(new SimEffect.DuraniumArmor());
        }
        if (player.hasTech("nes")) {
            effects.add(new SimEffect.NonEuclidean());
        }
        if (openersIncluded) {
            if (player.hasTech("asc") && assaultCannonCompositionGate(game, player, composition)) {
                effects.add(new SimEffect.AssaultCannon());
            }
            if (player.hasTech("ds") && FoWHelper.doesTileHaveWHs(game, tile.getPosition())) {
                effects.add(new SimEffect.StartOfCombatHits(1, false));
            }
        }
        return effects;
    }

    /**
     * The side's auto-applied {@link SimEffect}s for a {@link SimCombatKind#GROUND} battle on
     * {@code planet} — the milestone-8 detector split (plan decision 13). Space detection
     * ({@link #detectAutoEffects}) is untouched, and the two families are leak-proofed in both
     * directions: GROUND never emits the space family (Assault Cannon, Dimensional Splicer;
     * Mentak Ambush and the other space volleys live in the space-only volley builder and cannot
     * leak by construction), and SPACE never emits anything below. Detection gates, mirrored
     * from the real bot:
     *
     * <ul>
     *   <li>{@link SimEffect.DuraniumArmor}: {@code hasTech("da")} — the ground auto-assign's own
     *       repair gate ({@code ButtonHelperModifyUnits.autoAssignGroundCombatHits}:329,
     *       :439-457).
     *   <li>{@link SimEffect.NonEuclidean}: {@code hasTech("nes")} — the ground auto-assign's
     *       2-for-1 sustain spend ({@code calculateMinHits}:311, :359).
     *   <li>{@link SimEffect.HitMultiplier}{@code (2, GROUND_COMBAT_ROUNDS | BOMBARDMENT)} for
     *       X-89 Bacterial Weapon ΩΩ: {@code hasTech("x89c4")}, either side — the bot's
     *       automation gate ({@code CombatRollService}:1076-1078, doubling at :1926-1928: ground
     *       combat rounds and bombardment, never space). The base/Ω infantry-wipe variants
     *       ({@code x89_base}/{@code x89}) are action- or decision-scoped and are not modeled;
     *       ΩΩ's planet-exhaust side effect (:933-946) is board state, not combat math.
     *   <li>{@link SimEffect.HitReprisal}{@code (1)} for Valkyrie Particle Weave:
     *       {@code hasTech("vpw")} (Sardakk public tech, either side) — the bot's automated +1
     *       ({@code CombatRollService}:645-660 offered, :684-688 automated;
     *       {@code ButtonHelperModifyUnits.automateGroundCombat}:234-238).
     *   <li>{@link SimEffect.SustainRetaliation}{@code (1, MAX_VALUE, MECH, true)} for the
     *       Sardakk mech: {@code hasUnit("sardakk_mech")}, no Articles of War, and a mech in the
     *       sim composition (the milestone-7 composition-gate precedent) — mirroring the bonus-hit
     *       branch of the ground auto-assign ({@code ButtonHelperModifyUnits}:366-375), which the
     *       bot also grants on bombardment sustains (bombardment hits reuse the same assign).
     *   <li>{@link SimEffect.StartOfCombatHits}{@code (1, false, MAGEN_OMEGA)} (openered only):
     *       {@code hasTech("md")} <b>or</b> {@code hasTech("md_c1")} and an own PDS or space dock
     *       on the real planet — the bot's offer gate ({@code StartCombatService}:2379-2387).
     *       {@code md_c1} is the Ω printing and {@code md} the ΩΩ printing; both carry the
     *       identical start-of-ground-combat hit clause (technologies/pok.json:201-224 — ΩΩ's
     *       extra infantry-placement clause is activation-time board state). The bot offers the
     *       same hit for the homebrew {@code tk-blacktrenchbulwark} unit (:2393-2398); that unit
     *       is not modeled.
     *   <li>{@link SimEffect.StartOfCombatHits}{@code (1, false, RUTHLESS)} (openered only) for
     *       the DS Kortali ability: {@code hasAbility("ruthless")} and the planet exhausted on
     *       the opposing player — the bot's offer gate ({@code StartCombatService}:2399-2404,
     *       mirroring the printed window "At the start of a ground combat on an exhausted planet
     *       you do not control", abilities/ds.json:436-442). The printed hit is attacker-assigned
     *       to one ground force; the engine assigns it under the target's normal policy — a
     *       documented heuristic divergence, same as every volley assignment.
     * </ul>
     *
     * Verified non-emissions: Stealth Corps ({@code tf-stealthcorps}, "destroy up to 1 ground
     * force" after placing units — targeted outright destruction bypassing the hit pipeline,
     * disclaim per the Yin-Indoctrination precedent; twilights_ds.json:612-619, offer
     * {@code StartCombatService}:2388-2392); the base Magen Defense Grid ({@code md_base},
     * an exhaust-to-skip-the-opponent's-combat-round decision, technologies/pok.json:187-199);
     * the Conventions-of-War-abandoned ×3 and Raze ×2 bombardment post-multipliers (see
     * {@link SimInvasionSelectionHelper}'s divergence list).
     *
     * @param game the game (read-only)
     * @param planet the invaded planet (read-only; Magen structure gate, Ruthless exhaust gate)
     * @param player the side's player
     * @param opponent the opposing side's player (Ruthless reads its exhausted planets)
     * @param composition the side's mapped composition ({@code SimSideInput#unitCounts()})
     * @param openersIncluded whether the mapping includes the invasion openers; the
     *     start-of-ground-combat family (Magen, Ruthless) is only detected when it does — the
     *     ground-combat-start surface reads sides from a board those hits already shaped
     */
    public static List<SimEffect> detectGroundAutoEffects(
            Game game,
            Planet planet,
            Player player,
            Player opponent,
            Map<UnitModel, Integer> composition,
            boolean openersIncluded) {
        List<SimEffect> effects = new ArrayList<>();
        if (player.hasTech("da")) {
            effects.add(new SimEffect.DuraniumArmor());
        }
        if (player.hasTech("nes")) {
            effects.add(new SimEffect.NonEuclidean());
        }
        if (player.hasTech("x89c4")) {
            effects.add(new SimEffect.HitMultiplier(
                    2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS | SimEffect.HitMultiplier.BOMBARDMENT));
        }
        if (player.hasTech("vpw")) {
            effects.add(new SimEffect.HitReprisal(1));
        }
        if (player.hasUnit("sardakk_mech")
                && !ButtonHelper.isLawInPlay(game, "articles_war")
                && compositionHasMech(composition)) {
            effects.add(new SimEffect.SustainRetaliation(1, Integer.MAX_VALUE, SimUnitTags.MECH, true));
        }
        if (openersIncluded) {
            if ((player.hasTech("md") || player.hasTech("md_c1"))
                    && (planet.getUnitCount(UnitType.Spacedock, player.getColor()) > 0
                            || planet.getUnitCount(UnitType.Pds, player.getColor()) > 0)) {
                effects.add(new SimEffect.StartOfCombatHits(1, false, SimEffect.StartOfCombatHits.Origin.MAGEN_OMEGA));
            }
            if (player.hasAbility("ruthless") && opponent.getExhaustedPlanets().contains(planet.getName())) {
                effects.add(new SimEffect.StartOfCombatHits(1, false, SimEffect.StartOfCombatHits.Origin.RUTHLESS));
            }
        }
        return effects;
    }

    private static boolean compositionHasMech(Map<UnitModel, Integer> composition) {
        return composition.keySet().stream().anyMatch(unit -> "mech".equalsIgnoreCase(unit.getBaseType()));
    }

    /**
     * The Assault Cannon composition gate, mirroring {@code StartCombatService.java:1350-1357}:
     * at least 3 units counting as non-fighter ships, or a Nekro flagship
     * ({@code nekro_flagship}/{@code sigma_nekro_flagship_2}) — where the real gate counts the
     * tile ({@code checkNumberNonFighterShips} / {@code doesPlayerHaveFSHere}), this counts the
     * sim composition, so planner hypothetical fleets gate on what the battle would contain.
     */
    private static boolean assaultCannonCompositionGate(Game game, Player player, Map<UnitModel, Integer> composition) {
        int nonFighterShips = 0;
        for (Map.Entry<UnitModel, Integer> entry : composition.entrySet()) {
            UnitModel unit = entry.getKey();
            if ("nekro_flagship".equals(unit.getId()) || "sigma_nekro_flagship_2".equals(unit.getId())) {
                return true;
            }
            if (countsAsNonFighterShip(game, player, unit)) {
                nonFighterShips += entry.getValue();
            }
        }
        return nonFighterShips >= 3;
    }

    /**
     * One unit's membership in the non-fighter-ship count, mirroring
     * {@code ButtonHelper.checkNumberNonFighterShips} (ButtonHelper.java:2632-2651): a ship whose
     * async id is not fighter-like, or — the Naaz space-mech branch — a mech while the player
     * owns {@code naaz_mech_space} without {@code naaz_voltron} during the action phase.
     */
    private static boolean countsAsNonFighterShip(Game game, Player player, UnitModel unit) {
        if (unit.getIsShip() && !unit.getAsyncId().contains("ff")) {
            return true;
        }
        return "mech".equalsIgnoreCase(unit.getBaseType())
                && player.hasUnit("naaz_mech_space")
                && !player.hasUnit("naaz_voltron")
                && "action".equalsIgnoreCase(game.getPhaseOfGame());
    }

    /**
     * The side's Mentak Ambush volley, or {@code null} when it has none — an
     * {@code hasAbility("ambush")} side's start-of-combat roll, mirroring
     * {@code ButtonHelperFactionSpecific.rollAmbush} (ButtonHelperFactionSpecific.java:1515-1563)
     * on the sim composition:
     *
     * <ul>
     *   <li>up to 2 shooters, cruisers before destroyers ({@code numCruisers = min(2, cruisers)},
     *       destroyers fill the remainder);
     *   <li>1 die each at the unit's <b>unmodified</b> printed combat value —
     *       {@code getCombatDieHitsOnForAbility(combatround)} with {@code modifierToHit = 0}, so
     *       declared or hypothetical modifiers (e.g. Morale Boost) never shift it;
     *   <li>shooters bound to the side's combat units by unit id, so a cruiser or destroyer
     *       killed by Space Cannon Offense or Anti-Fighter Barrage rolls nothing;
     *   <li>{@link SimAssignmentPolicy#COMBAT_ALL} assignment, so the target may Sustain Damage
     *       against the hits (with Non-Euclidean Shielding and friends applying), as in a real
     *       assignment window.
     * </ul>
     *
     * The volley never carries the Jol-Nar miss-reroll flag: the real Ambush roller is bespoke
     * and has no Jol-Nar commander branch (its roll type is a combat roll, which the commander's
     * gate excludes). Only opener-aware mappings call this — on the combat-start surface Ambush
     * has already fired (see the class javadoc).
     *
     * @param player the ambushing side's player
     * @param composition the side's mapped composition ({@code SimSideInput#unitCounts()})
     * @param targetsAttacker whether the volley's hits land on the battle's attacker (the
     *     ambusher is the defender)
     */
    public static SimVolleySpec ambushVolleySpec(
            Player player, Map<UnitModel, Integer> composition, boolean targetsAttacker) {
        if (!player.hasAbility("ambush")) {
            return null;
        }
        List<SimVolleyGroup> groups = new ArrayList<>();
        int remaining = 2;
        for (String baseType : List.of("cruiser", "destroyer")) {
            remaining = addAmbushShooters(player, composition, baseType, remaining, groups);
        }
        if (groups.isEmpty()) {
            return null;
        }
        return new SimVolleySpec(SimPhase.START_OF_COMBAT, targetsAttacker, SimAssignmentPolicy.COMBAT_ALL, groups);
    }

    /**
     * Fills Ambush shooter slots from the composition's units of {@code baseType}, in the
     * mapper's deterministic order (cost ascending, then unit id — matching the combat-group
     * order the bound shooters resolve against), returning the slots still open.
     */
    private static int addAmbushShooters(
            Player player,
            Map<UnitModel, Integer> composition,
            String baseType,
            int remaining,
            List<SimVolleyGroup> groups) {
        List<Map.Entry<UnitModel, Integer>> matches = composition.entrySet().stream()
                .filter(entry -> baseType.equalsIgnoreCase(entry.getKey().getBaseType()))
                .sorted(Comparator.<Map.Entry<UnitModel, Integer>>comparingDouble(
                                entry -> entry.getKey().getCost())
                        .thenComparing(entry -> entry.getKey().getId()))
                .toList();
        for (Map.Entry<UnitModel, Integer> entry : matches) {
            if (remaining == 0) {
                break;
            }
            int quantity = Math.min(remaining, entry.getValue());
            if (quantity <= 0) {
                continue;
            }
            UnitModel unit = entry.getKey();
            int hitsOn = Math.clamp(unit.getCombatDieHitsOnForAbility(CombatRollType.combatround, player), 1, 11);
            groups.add(new SimVolleyGroup(
                    unit.getId(), unit.getAsyncId(), player.getFaction(), quantity, 1, 0, hitsOn, true));
            remaining -= quantity;
        }
        return remaining;
    }

    /**
     * Whether the player's opener volleys reroll their missed dice, mirroring the real roll
     * path's gate at {@code CombatRollService.java:1555-1557}:
     * {@code playerHasLeaderUnlockedOrAlliance("jolnarcommander") || hasTech("tf-tacticalbrilliance")},
     * applied to every non-combat-round roll (Space Cannon Offense and Anti-Fighter Barrage here;
     * combat rounds are excluded by the same gate).
     */
    public static boolean rerollsVolleyMisses(Game game, Player player) {
        return game.playerHasLeaderUnlockedOrAlliance(player, "jolnarcommander")
                || player.hasTech("tf-tacticalbrilliance");
    }
}
