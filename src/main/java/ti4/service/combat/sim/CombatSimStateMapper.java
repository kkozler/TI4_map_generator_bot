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

/**
 * State mapping for the combat simulator — milestone 2 of docs/combat-odds/DESIGN.md. Maps a
 * side's participants ({@link SimSideInput}) to effective roll groups ({@link SimUnitGroup}) by
 * composing the <b>same methods the real dice roller calls</b>, in the same way
 * {@code CombatRollService.rollForUnitsWithResult} does:
 *
 * <ul>
 *   <li>per-unit profile: {@code CombatStatsService.getCombatRoundProfile(..., false)}
 *   <li>flat hit modifiers: {@code CombatModHelper.getModifiers(COMBAT_MODIFIERS)} plus declared
 *       temporary modifiers from both players (read-only; see {@link #readDeclaredTempMods})
 *   <li>bonus dice: {@code CombatModHelper.getModifiers(COMBAT_EXTRA_ROLLS)}, with the same
 *       one-consumer bookkeeping for {@code _best_}-scoped modifiers
 * </ul>
 *
 * On top of that spec the mapper seeds sim-only state the roll path does not need: damaged-unit
 * counts (from {@link SimSideInput}) and mapping-time Sustain Damage strips mirroring the hit
 * assignment rules in {@code ButtonHelperModifyUnits.getNumberOfSustainableUnits} (Mentak
 * flagship denial, Quietus, smothered tiles, Entropic Scar, and the <i>Publicize Weapon
 * Schematics</i> war-sun strip).
 *
 * <p>Nothing here writes to the real {@code Game}/{@code Player} state: the sim may run at any
 * time (including for purely hypothetical battles) and must leave no footprint. Opener volleys
 * are collected by the production collectors in {@code CombatRollService} and composed on a
 * {@link SimBoard} — a {@code GameSnapshots} copy of the game with the attacker as its active
 * player and any staged fleets placed in the battle tile's space area — because those collectors
 * read the board and write to it (the IIHQ Custodia Vigilia override rewrites planet stats, the
 * Kalora commander pull writes a stored value).
 *
 * <p>Known modeling limits (see the design doc's disclaimer mechanism): bespoke roll-time
 * effects that live inside the roll loop itself (Supercharge/Gravleash unit splits, Thalnos
 * rerolls, Jol-Nar flagship bonus hits, Power Word: Wish; for openers: the Zephyrion commander's
 * nat-10 bonus hit, SWA II's AFB infantry kill, post-total additive hits such as
 * {@code tf-shardsaturation} and the Xytheris commander) are not part of the group spec;
 * ad-hoc modifier injections the real path adds outside the {@code CombatModHelper} pipeline
 * (the Netrunners Control Network pending Space Cannon mods, Iron's Advanced Targeting Systems
 * extra rolls) are not mirrored; and {@code _best_}-scoped extra-roll modifiers are consumed in
 * this mapper's deterministic group order (cost ascending, then unit id) — for combat groups and
 * volley groups alike — while the real roller consumes them in unspecified map-iteration order.
 *
 * <p>Opener-volley divergences (milestone 3): socially-enforced opener blocks (Solar Flare, the Argent
 * flagship's Space Cannon block, the Firmament agent's Space Cannon block, the Naalu-codex AFB
 * block, the non-active Starfall pick-one reminder) are decline-button conventions, not
 * roll-path mechanics, and are not modeled; every opener shooter is composed against the space
 * unit holder, where the real roller passes each unit's actual holder to the modifier pipeline
 * (holder-scoped modifiers on planet-based cannons may differ); volley hits are assigned by the
 * engine's documented heuristic (sustain-first on the costliest ship sustainers, then kill
 * cheapest, fighters last under Graviton) where the bot's auto-assign spends sustains
 * mid-sequence along its fixed unit-type order, and Argent's {@code raid_formation}
 * excess-AFB-to-sustainer conversion is not modeled; Space Cannon volleys only ever hit ships —
 * non-ship composition members (mechs, Nekro-carried ground forces) are never auto-assigned a
 * Space Cannon hit, which matches the real bot's auto-assign and is listed for completeness; and
 * a Graviton Laser System that is merely owned but not declared (no {@code <faction>graviton}
 * stored value) is not assumed, per the declaration principle — a what-if toggle arrives with
 * milestone 6.
 */
public final class CombatSimStateMapper {

    private CombatSimStateMapper() {}

    /**
     * Both sides of a simulated combat, mapped to engine-ready roll groups, plus the pre-combat
     * opener volleys at the group-spec level ({@link #mapSpaceCombat} and {@link #mapGroundCombat}
     * leave the volley list empty; {@link #mapSpaceCombatWithOpeners} and {@link #mapInvasion}
     * fill it) and each side's sim-effect hooks — the auto-detected effects
     * ({@link SimEffectDetector}, split by combat kind) merged with the side's hypothetical
     * effects, under the side's hypothetical sustain policy. {@code kind} names the engine mode
     * the spec was mapped for — pass it to the kind-taking {@code CombatSimulator.simulate}
     * overload. {@code bombardmentBlock} is {@link #mapInvasion}'s shield/Conventions outcome for
     * the odds surfaces ({@link SimBombardmentBlock#NONE} everywhere else).
     */
    public record SimBattleSpec(
            SimCombatKind kind,
            List<SimUnitGroup> attackerGroups,
            List<SimUnitGroup> defenderGroups,
            List<SimVolleySpec> volleySpecs,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects,
            SimBombardmentBlock bombardmentBlock) {

        /** Spec with bombardment unblocked ({@link SimBombardmentBlock#NONE}); see the canonical constructor. */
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

        /** Space-combat spec ({@link SimCombatKind#SPACE}); see the canonical constructor. */
        public SimBattleSpec(
                List<SimUnitGroup> attackerGroups,
                List<SimUnitGroup> defenderGroups,
                List<SimVolleySpec> volleySpecs,
                SimSideEffects attackerEffects,
                SimSideEffects defenderEffects) {
            this(SimCombatKind.SPACE, attackerGroups, defenderGroups, volleySpecs, attackerEffects, defenderEffects);
        }

        /** Spec without sim-effect hooks on either side; see the canonical constructor. */
        public SimBattleSpec(
                List<SimUnitGroup> attackerGroups, List<SimUnitGroup> defenderGroups, List<SimVolleySpec> volleySpecs) {
            this(attackerGroups, defenderGroups, volleySpecs, SimSideEffects.NONE, SimSideEffects.NONE);
        }

        /** Combat-rounds-only spec without opener volleys or sim-effect hooks. */
        public SimBattleSpec(List<SimUnitGroup> attackerGroups, List<SimUnitGroup> defenderGroups) {
            this(attackerGroups, defenderGroups, List.of());
        }

        public List<SimUnit> attackerUnits() {
            return expand(attackerGroups);
        }

        public List<SimUnit> defenderUnits() {
            return expand(defenderGroups);
        }

        /**
         * Expands the volley specs into engine volleys. Bound groups are resolved against the
         * shooting side's combat groups (the opposing-of-target side): matching by unit id and
         * accumulating each combat group's expansion offset, the first
         * {@code min(volley quantity, combat quantity)} shooters bind to that group's expanded
         * unit indices in input order — which, per {@link SimUnitGroup#expand()}, covers the
         * group's damaged units first — and the remainder fire unbound. Group extra dice attach
         * to the last shooter ({@link SimUnitGroup#expand()}'s extra-dice-on-last convention).
         */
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

    /**
     * Maps a full space combat in {@code tile} between the two sides, without opener volleys —
     * the combat-start surface's mapping. Each side carries its duration sim effects (Duranium
     * Armor, Non-Euclidean Shielding) merged with its hypothetical effects; the start-of-combat
     * family (Assault Cannon, Dimensional Splicer, Mentak Ambush) is deliberately <b>not</b>
     * detected here — when odds are requested from inside a live combat those abilities have
     * already fired and their effects are on the board both sides are read from, so mapping them
     * again would double-count (the same reason this surface excludes the opener volleys).
     */
    public static SimBattleSpec mapSpaceCombat(Game game, Tile tile, SimSideInput attacker, SimSideInput defender) {
        return new SimBattleSpec(
                mapSide(game, tile, attacker, defender),
                mapSide(game, tile, defender, attacker),
                List.of(),
                sideEffects(game, tile, attacker, false),
                sideEffects(game, tile, defender, false));
    }

    /**
     * Maps a full space combat in {@code tile} including the pre-combat opener volleys: Space
     * Cannon Offense from the attacker, defender, and every third party with shooters, then
     * Anti-Fighter Barrage from both sides. Who may fire Space Cannon is
     * {@code ButtonHelper.getPlayersWithPds2Cover} against the attacker; what each participant
     * fires is {@code CombatRollService.getRollingUnits}, both run on a {@link SimBoard} where
     * the attacker is the active player (Starfall-class synthetics and the active-player-gated
     * Antimass Deflectors follow from that) and staged sides stand in the space area, so a
     * hypothetical attacker composition equal to the real tile contents maps identically to the
     * real state. A shooter is bound to its combat unit when it stands on the space holder and its
     * model is in the side's composition. Volley order: attacker Space Cannon,
     * defender Space Cannon, third-party Space Cannon in player order, attacker AFB, defender
     * AFB; empty volleys are omitted and groups within a volley are ordered cost ascending then
     * unit id.
     *
     * <p>Graviton Laser System is applied merged per target, mirroring
     * {@code ButtonHelperModifyUnits}'s assignment reorder: if any real player other than side
     * X's player has a non-empty {@code <faction>graviton} stored value — or hypothetically
     * declares Graviton via its side's {@link SimHypotheticals}, or any Space Cannon shooter
     * firing this window owns {@code tf-justicerrail}, which the real roll path auto-sets the
     * stored value for — every Space Cannon volley targeting X gets the fighters-last assignment
     * policy. The mapping never writes or clears the stored value (the real path clears it on
     * assignment; the sim must leave no footprint).
     */
    public static SimBattleSpec mapSpaceCombatWithOpeners(
            Game game, Tile tile, SimSideInput attacker, SimSideInput defender) {
        return new SimBattleSpec(
                mapSide(game, tile, attacker, defender),
                mapSide(game, tile, defender, attacker),
                buildVolleySpecs(game, tile, attacker, defender),
                sideEffects(game, tile, attacker, true),
                sideEffects(game, tile, defender, true));
    }

    /**
     * Maps a ground combat on {@code planet} in {@code tile} to a rounds-only
     * {@link SimCombatKind#GROUND} battle spec: combat groups for both sides, no volleys — the
     * ground-combat-start surface's mapping. Each side carries its ground duration effects
     * ({@link SimEffectDetector#detectGroundAutoEffects}: Duranium Armor, Non-Euclidean
     * Shielding, X-89 ΩΩ, Valkyrie Particle Weave, the Sardakk mech) merged with its
     * hypothetical effects; the start-of-ground-combat family (Magen Ω, Ruthless) is
     * deliberately <b>not</b> detected here — when odds are requested from inside a live ground
     * combat those hits have already fired on the board both sides are read from (the same
     * reason this surface excludes the Bombardment and Space Cannon Defence volleys; those are
     * {@link #mapInvasion}'s job).
     *
     * <p>Both sides are composed against the planet's unit holder — exactly where the real
     * ground roll differs from a space roll ({@code CombatRollService.secondHalfOfCombatRoll}
     * threads the combat holder through the whole modifier pipeline): declared temporary
     * modifiers bound to one combat bind by holder name ({@link #applicableDeclaredTempMods}
     * mirroring {@code CombatTempModHelper}'s persistence binding), holder-dependent modifier
     * conditions (galvanized counts, {@code space_dock_on_holder}) and scaling values
     * ({@code mechs_on_planet}, {@code combat_round}'s per-holder round-tracker key) read this
     * planet, and the mapping-time sustain strips run the ground branch of the
     * {@code getNumberOfSustainableUnits} replica ({@link #isSideSustainDenied}). Selection is
     * {@link SimSideInput#fromPlanet}'s job (or {@link SimSideInput#hypotheticalGround} for
     * hypothetical parties); unit tags ({@link #unitTags}) are wired unconditionally, so mech
     * groups carry {@link SimUnitTags#MECH} for the ground effect families.
     *
     * <p><b>Structures.</b> No structure fodder is appended, because the real bot's ground
     * auto-assign cannot destroy a structure that is not already a participant: the kill map in
     * {@code ButtonHelperModifyUnits.autoAssignGroundCombatHits} (:379-382) holds exactly
     * infantry → fighter → pds (then mechs, :411-438), and its per-type gate
     * ({@code shouldProcessUnit}, :522-540) destroys pds only when the owner has
     * {@code titans_pds}/{@code titans_pds2} — Hel Titans, whose unit models are ground forces
     * ({@code isGroundForce: true}) that already enter through {@code fromPlanet}'s selection
     * filter and map here as real dice-rolling, sustaining groups. Structures the bot's
     * auto-assign never kills (plain PDS, space docks) stay out of the sim entirely, which also
     * matches the bot's victory check ({@code doesPlayerHaveGfOnPlanet}, :542-547: plain PDS
     * does not keep its side alive; a Hel Titan does). {@link SimUnitTags#STRUCTURE_FODDER} is
     * therefore never emitted by this mapping — it remains engine vocabulary for hand-built
     * specs and future content with a killable non-participant structure.
     *
     * <p>Documented divergences from the bot's ground hit assignment: the engine kills within
     * its first ground tier cheapest-first, so a 0-cost Hel Titan dies before 0.5-cost infantry
     * where the bot's fixed order kills infantry first and pds after committed fighters; the
     * Hel-Titan-class homebrew variants ({@code tf-heltitan}, {@code absol_titans_pds2}) are
     * killable participants here per the printed rule, while the bot's hardcoded id gate never
     * auto-kills them; and a side reduced to committed fighters only still fights in the sim,
     * while {@code doesPlayerHaveGfOnPlanet} does not count fighters.
     */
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

    /**
     * Attacker-side declared invasion options for {@link #mapInvasion} — cards whose real
     * lifecycle is invisible at map time, so a surface (or its what-if toggle) declares them
     * explicitly. {@link #NONE} is the plain mapping.
     *
     * @param disableDeclared the <i>Disable</i> action card ("Your opponents' PDS units lose
     *     PLANETARY SHIELD and SPACE CANNON during this invasion", action_cards.json:203-210):
     *     PDS units — Hel Titans included — stop shielding the planet and firing Space Cannon
     *     Defence; non-PDS sources (the Xxcha mech's cannon, the synthetic planet cannons, a
     *     mech's shield) are untouched
     * @param blitzDeclared the <i>Blitz</i> action card ("Each of your non-fighter ships in the
     *     active system that do not have BOMBARDMENT gain BOMBARDMENT 6 until the end of the
     *     invasion", action_cards.json:1092-1100): synthetic bombardment shooters join the
     *     bombardment volley and — lasting the whole invasion — the Harrow volley; the real
     *     card's {@code BlitzFaction} stored value is transient around the roll, so declared
     *     state is never auto-detectable; the mapping sets it on its {@link SimBoard} only
     */
    public record InvasionOptions(boolean disableDeclared, boolean blitzDeclared) {

        /** No invasion options declared. */
        public static final InvasionOptions NONE = new InvasionOptions(false, false);
    }

    /**
     * Maps a full invasion of {@code planet} in {@code tile}: the attacker's Bombardment volley,
     * the defender's Space Cannon Defence volley, the recurring Harrow volley for an L1Z1X-class
     * attacker, and the ground combat rounds — one {@link SimCombatKind#GROUND} battle spec, in
     * printed-rules phase order (the live bot leaves invasion-step ordering social; the sim
     * encodes it). Each side's effects are the ground auto-detected family <i>including</i> the
     * start-of-ground-combat hits (Magen Ω, Ruthless) merged with its hypotheticals — this is
     * the openered ground mapping, the invasion twin of {@link #mapSpaceCombatWithOpeners}.
     *
     * <ul>
     *   <li><b>Bombardment</b> ({@link SimPhase#BOMBARDMENT}, hits the defender under
     *       {@link SimAssignmentPolicy#GROUND_ALL}): shooters from the production bombardment
     *       collector on the mapping's {@link SimBoard} (all unbound — ships
     *       are not ground participants), profiled through the {@code bombardment} roll-type
     *       pipeline against the space holder, exactly where the real roller composes them —
     *       bombardment-scoped modifiers (Plasma Scoring's extra die, the Argent commander)
     *       apply automatically. The sim assumes optimal assignment of every bombarder and
     *       extra die to this planet, where the real bot rolls only what the assignment UI
     *       allotted (documented divergence).
     *   <li><b>Space Cannon Defence</b> ({@link SimPhase#SPACE_CANNON_DEFENSE}, hits the
     *       attacker's landing party under {@code GROUND_ALL}): shooters from the production
     *       Space Cannon Defence collector (a declared Disable goes through
     *       {@code DisableService} on the board), profiled against the planet
     *       holder (the real roller's {@code combatOnHolder} for this roll type). Shooters in
     *       the defender's ground composition bind to it — an Xxcha mech or Hel Titan killed by
     *       Bombardment rolls nothing. Suppressed entirely by the attacker's L4 Disruptors or a
     *       protecting Netrunners flagship.
     *   <li><b>Harrow</b> ({@link SimPhase#END_OF_GROUND_ROUND}, re-rolled at each round's end):
     *       the same bombardment shooters, for an attacker with the L1Z1X <i>Harrow</i> ability
     *       (abilities/base.json:87-93) or its identical twilights-fall twin ({@code tf-harrow},
     *       twilights_fall.json:279-288) — "may" is always-used under the sim's standing
     *       optimal-play assumption, and the bot automates nothing here (printed-rule modeling,
     *       the Magen Ω precedent). A defending L1Z1X with coexisting ships is not modeled.
     *   <li><b>Planetary Shield / Conventions of War</b> (plan decision 10): a blocked
     *       bombardment ({@link SimBombardmentBlock#blocked()}) maps no Bombardment volley, no
     *       Harrow volley and no Blitz shooters; the outcome rides the returned spec's
     *       {@link SimBattleSpec#bombardmentBlock()} so the surfaces can render the note. The
     *       live bot enforces neither rule.
     * </ul>
     */
    public static SimBattleSpec mapInvasion(
            Game game,
            Tile tile,
            Planet planet,
            SimSideInput attacker,
            SimSideInput defender,
            InvasionOptions options) {
        return mapInvasion(game, tile, planet, attacker, defender, options, null);
    }

    /**
     * The campaign-internal shape of {@link #mapInvasion(Game, Tile, Planet, SimSideInput,
     * SimSideInput, InvasionOptions)}: {@code bombardmentSource} names the campaign's
     * space-attacker input as the source of the bombardment-class shooters (milestone-8
     * decision 4 — staged bombard-capable ships bombard). A <b>staged</b> source
     * ({@link SimSideInput#staged()}) replaces the attacker's ships in the board copy's space
     * area, so the bombardment collector and the war-sun shield bypass see the staged fleet; with
     * a board-read source or {@code null} (every standalone invasion) the board's own ships are
     * used. The landing party is never placed: it is in transit during Bombardment and Space
     * Cannon Defence, and the planet's defenders are read from the board.
     */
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

    /**
     * Maps a full campaign against {@code planet} in {@code tile} — the space battle, then the
     * invasion — by composing the two existing mappings:
     * {@link #mapSpaceCombatWithOpeners} for the space leg (Space Cannon Offense, Anti-Fighter
     * Barrage, space combat rounds) and {@link #mapInvasion} for the ground leg (Bombardment,
     * Space Cannon Defence, Harrow, ground rounds), plus the derived cross-binding table that
     * lets {@code CombatSimulator.simulateCampaign} silence bombardment-class shooters whose
     * space-leg carrier died (see {@link SimCampaignSpec}).
     *
     * <p><b>Bombardment source</b> (milestone-8 decision 4): the invasion's bombardment-class
     * shooters derive from the SPACE-ATTACKER input. A staged input
     * ({@link SimSideInput#staged()} — the planner's hypothetical fleet) contributes its own
     * bombard-capable ships (and declared-Blitz synthetics) even though nothing stands on the
     * board, and its war sun bypasses the Planetary Shield; a board-read input keeps the
     * existing real-board tile scan byte-identically. An empty staged fleet therefore bombards
     * with nothing — the pure-invasion-without-bombardment degenerate the planner's
     * zero-staged-ships card renders.
     *
     * <p>The space spec is always mapped, never null: an uncontested space leg (the defender
     * has no ships) is still the Space Cannon gauntlet the staged fleet must survive before it
     * bombards, and a leg with neither units nor volleys consumes no dice at all, so it is
     * harmless. Whether the leg's outcome gates the invasion is the runner's contract, keyed on
     * {@link SimCampaignSpec#spaceContested()}.
     *
     * <p><b>Cross-binding derivation.</b> For every attacker-shot bombardment-class volley spec
     * of the invasion ({@link SimPhase#BOMBARDMENT} and the recurring
     * {@link SimPhase#END_OF_GROUND_ROUND} Harrow re-roll — Space Cannon Defence is the
     * defender's and is never cross-bound), each shooter group is matched by unit id against
     * the space spec's attacker groups, exactly the convention
     * {@link SimBattleSpec#volleys()} uses for its own bound groups: the first
     * {@code min(volley quantity, space quantity)} shooters bind to that space group's expanded
     * unit indices in order (damaged carriers first, which the space kill order also removes
     * first), the remainder — and every shooter of an unmatched group — stay {@code -1} and
     * fire unconditionally. Unmatched shooters are semantically correct, not merely tolerated:
     * a bombarder without a space-leg carrier (an adjacent-tile Kalora bombarder, the hive-echo
     * synthetic, or a live-board bombarder type absent from a staged space fleet) does not
     * fight in this system's space battle, so nothing in it can kill the shooter. From one
     * staged fleet — where every bombarding ship IS a space participant of the same unit id —
     * every tile-scanned bombarder matches.
     *
     * @param spaceAttacker the attacking side of the space leg (typically the staged fleet)
     * @param spaceDefender the defending side of the space leg (typically
     *     {@link SimSideInput#fromTile}; an empty composition maps the uncontested gauntlet)
     * @param groundAttacker the landing party ({@link SimSideInput#hypotheticalGround} or
     *     {@link SimSideInput#fromPlanet})
     * @param groundDefender the planet's defenders (typically {@link SimSideInput#fromPlanet})
     * @param options the declared invasion options, passed through to {@link #mapInvasion}
     */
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

    /**
     * Derives {@link SimCampaignSpec}'s cross-binding table (see {@link #mapCampaign}). The
     * iteration mirrors {@link SimBattleSpec#volleys()} exactly — including its skip of specs
     * without shooters — so the table stays parallel to the expanded volley list by
     * construction.
     */
    private static List<int[]> deriveCrossBindings(SimBattleSpec spaceSpec, SimBattleSpec invasionSpec) {
        List<int[]> bindings = new ArrayList<>();
        for (SimVolleySpec volleySpec : invasionSpec.volleySpecs()) {
            int shooterCount = 0;
            for (SimVolleyGroup group : volleySpec.groups()) {
                shooterCount += group.quantity();
            }
            if (shooterCount == 0) {
                continue; // volleys() emits no volley for a spec without shooters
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

    /**
     * One ground side's mapped {@link SimSideEffects}: the ground auto-detected effects
     * ({@link SimEffectDetector#detectGroundAutoEffects}) followed by the side's hypothetical
     * effects, with exact duplicates collapsed (order-preserving) under the side's hypothetical
     * sustain policy — the ground twin of {@link #sideEffects}.
     */
    private static SimSideEffects groundSideEffects(
            Game game, Planet planet, SimSideInput side, SimSideInput other, boolean openersIncluded) {
        Set<SimEffect> effects = new LinkedHashSet<>(SimEffectDetector.detectGroundAutoEffects(
                game, planet, side.player(), other.player(), side.unitCounts(), openersIncluded));
        effects.addAll(side.hypotheticals().effects());
        return new SimSideEffects(new ArrayList<>(effects), side.hypotheticals().sustainPolicy());
    }

    /**
     * One side's mapped {@link SimSideEffects}: the auto-detected effects
     * ({@link SimEffectDetector#detectAutoEffects}) followed by the side's hypothetical effects,
     * with exact duplicates collapsed (order-preserving) — a hypothetical copy of an effect the
     * side already carries automatically must not double-apply — under the side's hypothetical
     * sustain policy.
     */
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
        // A hypothetically declared Graviton Laser System counts like the stored-value
        // declaration it simulates — membership only, the stored value is never written.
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
        // Mentak Ambush: a START_OF_COMBAT volley per ambushing side, attacker's first (the
        // start-of-combat block resolves the attacker's abilities first). Openered mappings only
        // — this method is only called by mapSpaceCombatWithOpeners; the combat-start surface
        // must not re-fire an already-resolved Ambush (see mapSpaceCombat).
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

    /**
     * Composes one shooter collection into a volley spec through the same
     * roll-type-parameterized pipeline the combat groups use, with the actors the real roller
     * would use for this roll: self = the shooting player with the (bound + unbound merged)
     * shooter map as its units — carrying the shooting side's what-if state, so hypothetical
     * modifiers face exactly the {@code forCombatAbility} filter declared ones do — opponent =
     * the target side's player and composition. {@code holder} is the real roller's
     * {@code combatOnHolder} for this roll type: the space holder for every space opener and for
     * Bombardment, the invaded planet for Space Cannon Defence. Groups that cannot roll a die
     * are dropped; a collection with no rollable groups yields no volley.
     */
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
                    // A volley rolls exactly once, so its one roll IS its first round: a declared
                    // ONE_ROUND mod scoped to this opener ability applies to it (the real roller
                    // folds such mods into the volley's threshold). Combat-round-scoped temp mods
                    // never reach here — the forCombatAbility == rollType filter excludes them —
                    // and no data-driven ONE_ROUND mod targets an opener, so this equals the
                    // steady threshold for all real content.
                    group.firstRoundHitsOn(),
                    boundUnitIds.contains(group.unitId())));
        }
        if (volleyGroups.isEmpty()) {
            return null;
        }
        // Jol-Nar commander family: the real roll path rerolls every non-combat-round roll's
        // misses for a gated shooter (CombatRollService.java:1555-1638) — and every volley built
        // here is a non-combat-round roll, third-party Space Cannon included.
        boolean rerollMisses = SimEffectDetector.rerollsVolleyMisses(board.game(), shooter);
        return new SimVolleySpec(phase, targetsAttacker, policy, volleyGroups, rerollMisses);
    }

    /**
     * Maps one side's participants to roll groups, using {@code other}'s units and player for the
     * opponent-dependent parts of the modifier pipeline. Groups are ordered deterministically:
     * cost ascending, then unit id — the same tie-breaking order the engine's cheapest-first kill
     * heuristic sees.
     */
    public static List<SimUnitGroup> mapSide(Game game, Tile tile, SimSideInput self, SimSideInput other) {
        return mapSide(game, tile, self, other, CombatRollType.combatround);
    }

    /**
     * Roll-type-parameterized pipeline behind {@link #mapSide(Game, Tile, SimSideInput,
     * SimSideInput)}: the modifier collection and per-unit group composition work identically for
     * combat rounds and opener abilities (Space Cannon Offense, AFB), differing only where the
     * real roller differs — see {@link #composeGroupSpec}. Delegates against the space unit
     * holder; every pre-milestone-8 mapping ran exactly this shape, so space mappings are
     * byte-identical to the pre-holder-parameterization pipeline by construction.
     */
    static List<SimUnitGroup> mapSide(
            Game game, Tile tile, SimSideInput self, SimSideInput other, CombatRollType rollType) {
        return mapSide(game, tile, tile.getUnitHolders().get(Constants.SPACE), self, other, rollType);
    }

    /**
     * Holder-parameterized pipeline behind every mapping entry point, mirroring how
     * {@code CombatRollService.secondHalfOfCombatRoll} threads its {@code combatOnHolder}
     * (:408-427, :466-472): space mappings pass the space holder, ground mappings the planet.
     * The holder reaches {@code CombatModHelper.getModifiers}/{@code getCombinedModifierForUnit}
     * (holder-scoped conditions and scaling values) and the declared-temp-mod persistence
     * binding, which is what makes a modifier declared for a ground combat on one planet apply
     * to that planet's mapping and no other.
     */
    static List<SimUnitGroup> mapSide(
            Game game, Tile tile, UnitHolder holder, SimSideInput self, SimSideInput other, CombatRollType rollType) {
        TileModel tileModel = TileHelper.getTileById(tile.getTileID());
        SideMods sideMods = collectMods(game, tileModel, holder, self, other, rollType);
        return composeGroupSpec(game, tile, holder, self, other, rollType, sideMods);
    }

    /**
     * A side's applicable flat hit modifiers and bonus-dice modifiers for one roll type.
     * {@code mods} apply to every simulated combat round; {@code firstRoundOnlyMods} are the
     * declared ONE_ROUND temporary modifiers (Morale Boost, Fighter Prototype), which the real
     * roll path consumes after one combat round and therefore shape only the sim's first-round
     * hit threshold.
     */
    private record SideMods(
            List<NamedCombatModifierModel> mods,
            List<NamedCombatModifierModel> firstRoundOnlyMods,
            List<NamedCombatModifierModel> extraRolls) {}

    /**
     * Collects the side's modifiers the same way {@code CombatRollService.rollForUnitsWithResult}
     * does for {@code rollType}: the always-on modifier pipeline (scoped by each modifier's
     * {@code forCombatAbility}) plus both players' declared temporary modifiers, deduplicated
     * preserving order. Both sides' {@link SimHypotheticals what-if modifiers} join right after
     * the declared ones, mirroring the declared reads' opponent-targeting and roll-type filters —
     * so a hypothetical modifier composes exactly as declaring it would. Declared and
     * hypothetical mods with ONE_ROUND persistence are partitioned into the first-round-only
     * list; everything else — including the always-on pipeline output, which never carries a temp
     * persistence type — stays in the all-rounds list.
     */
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

    /**
     * The side's what-if modifiers that would apply to {@code rollType}, filtered exactly like
     * the declared reads in {@link #collectMods}: the side's own mods when {@code
     * isApplyToOpponent} is false, the mods it inflicts on its opponent when true. The caller
     * routes them through the same ONE_ROUND partition and dedup as declared mods.
     */
    private static List<NamedCombatModifierModel> hypotheticalMods(
            SimSideInput side, boolean isApplyToOpponent, CombatRollType rollType) {
        return side.hypotheticals().mods().stream()
                .filter(mod -> Boolean.TRUE.equals(mod.getModifier().getApplyToOpponent()) == isApplyToOpponent)
                .filter(mod -> mod.getModifier().getForCombatAbility() == rollType)
                .toList();
    }

    /**
     * Composes the side's per-unit roll groups (dice, effective thresholds — the steady-state one
     * from the all-rounds mods and the first-round one additionally including the declared
     * ONE_ROUND mods — and extra dice with the
     * {@code _best_} one-consumer bookkeeping), sourcing each unit's base profile exactly as the
     * real roller does for {@code rollType}: combat rounds go through
     * {@code CombatStatsService.getCombatRoundProfile}, opener abilities read
     * {@code UnitModel.getCombatDieCountForAbility}/{@code getCombatDieHitsOnForAbility}. The EBS
     * space-dock cap is mirrored for Space Cannon Offense (3 dice on a space dock caps the group
     * at one unit) — without clearing the {@code EBSFaction} stored value the real roller
     * consumes. Sustain Damage and damaged-unit seeding are combat-round concerns only: opener
     * shooter groups get neither.
     */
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
            // The combined modifier is a plain sum over in-scope mods, so a second pass over just
            // the first-round-only partition composes exactly with the all-rounds pass. Skipped
            // entirely when the partition is empty, keeping the no-temp-mod path untouched.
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
                // Experimental Battlestation: one dock fires, however many stand. The real roller
                // caps after the modifier computation (CombatRollService.java:1241-1246), so the
                // cap must not feed back into modifierToHit/extraDice above.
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

    /**
     * The unit's {@link SimUnitTags} bits, set unconditionally: tags are inert without an effect
     * that reads them, except {@link SimUnitTags#WIPES_SIDES_ON_DEATH}, which is engine behavior
     * by itself — wiring it here makes every Yin-flagship battle run the hooked loop and model
     * the wipe automatically, which is intended (the real wipe fires on any flagship death,
     * {@code DestroyUnitService.java:282-296}). Direct Hit immunity comes from unit data
     * ({@code UnitModel#getCanBeDirectHit}, absent → immune) for sustain-capable units; Devotion
     * fodder is the cruiser/destroyer base types; the wipe ids are the Yin flagship and its
     * flagshipping variant with the same detonation text ({@code sigma_yin_flagship_2}).
     */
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

    /**
     * Display names of the action cards behind {@code player}'s declared temporary combat-round
     * modifiers that currently apply to a space combat in {@code tile}. The milestone-6 what-if
     * enumeration excludes AC options carrying these names: playing a second copy of a same-named
     * action card in one timing window is illegal, so its what-if is never offerable. Only action
     * cards need this — declaring a tech, leader, or promissory note consumes or exhausts the
     * source, which the enumeration's holdings gates already reflect — and different sources of
     * the same modifier (Supercharge beside a declared Morale Boost) legally stack and stay
     * offerable. Read-only, sharing {@link #readDeclaredTempMods}'s applicability filtering.
     */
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

    /**
     * Read-only equivalent of {@code CombatTempModHelper.ensureValidTempMods} +
     * {@code buildCurrentRoundTempNamedModifiers}: collects the player's declared temporary
     * combat modifiers that would apply to a combat round in this system right now, including
     * newly declared ones not yet bound to a system (the real roll binds those to the combat when
     * it fires). Unlike the real helper this never removes anything from the player — the sim
     * must not consume ONE_ROUND modifiers or prune declarations scoped to other combats.
     */
    static List<NamedCombatModifierModel> readDeclaredTempMods(
            Player player, TileModel tile, UnitHolder holder, boolean isApplyToOpponent, CombatRollType rollType) {
        return applicableDeclaredTempMods(player, tile, holder).stream()
                .filter(mod -> mod.getModifier().getApplyToOpponent().equals(isApplyToOpponent))
                .filter(mod -> mod.getModifier().getForCombatAbility() == rollType)
                .map(mod -> new NamedCombatModifierModel(
                        mod.getModifier(), Mapper.getRelatedName(mod.getRelatedID(), mod.getRelatedType())))
                .toList();
    }

    /**
     * The applicability filtering shared by {@link #readDeclaredTempMods} and
     * {@link #declaredActionCardNames}: the player's declared temp mods usable this turn whose
     * persistence binding matches this system and unit holder, plus the not-yet-bound new
     * declarations. Never mutates the player's lists.
     */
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

    /**
     * Side-wide Sustain Damage denial for a combat on {@code holder} in {@code tile}, mirroring
     * the side-wide zeroing gates of {@code ButtonHelperModifyUnits.getNumberOfSustainableUnits}
     * for the combat-round call shape ({@code space} = whether the holder is the space area,
     * {@code spacecannonoffence} = false). Where that code checks the game's active system, this
     * checks the tile being simulated — for a hypothetical battle, the simulated tile is what
     * the active system would be. Every gate reads the holder exactly as the bot does, so the
     * ground branch inherits the bot's holder-locality: the base Mentak flagship gate counts
     * flagships on the combat holder itself (:84-89), which on a planet is always zero, and the
     * sigma-variant gate (:105-120) checks the combat holder plus <i>adjacent</i> tiles' space
     * areas — never this tile's own space area when the combat holder is a planet. The Metal
     * Void Armaments branch of the bot's count (:143-149) is not a denial at all — it grants one
     * extra ship-gated sustainable unit — and is deliberately not modeled here, on space or
     * ground.
     */
    static boolean isSideSustainDenied(Game game, Tile tile, UnitHolder holder, Player player) {
        // Mentak mech: ground combats only — an opposing Mentak mech on this planet denies the
        // side's sustains unless the Articles of War law is in play
        // (ButtonHelperModifyUnits.java:76-83; the bot reads game.getLaws() directly there, not
        // isLawInPlay, mirrored exactly).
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
        // Quietus takes the combat holder like the bot (:90-92); the helper itself resolves a
        // planet holder to its tile's space area, read-only.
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

    /**
     * Per-unit Sustain Damage strips: war suns under the <i>Publicize Weapon Schematics</i> law
     * — the only per-unit strip in the bot's combat-round sustain count, for space and ground
     * alike ({@code ButtonHelperModifyUnits.getNumberOfSustainableUnits}'s per-unit loop applies
     * :128-130 regardless of holder). The bot's one other per-unit strip there — mechs never
     * sustain Space Cannon Offence hits (:131-133) — is gated on the roll type, not the holder,
     * and belongs to the invasion volley assignment (milestone 8 stage 5), not to combat rounds.
     */
    static boolean isUnitSustainStripped(UnitModel unit, Game game) {
        return "warsun".equalsIgnoreCase(unit.getBaseType()) && ButtonHelper.isLawInPlay(game, "schematics");
    }
}
