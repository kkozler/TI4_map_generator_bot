package ti4.service.combat.odds.whatif;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import ti4.game.Game;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Constants;
import ti4.model.Mapper;
import ti4.model.ActionCardModel;
import ti4.model.CombatModifierModel;
import ti4.model.CombatModifierRelatedModel;
import ti4.model.LeaderModel;
import ti4.model.NamedCombatModifierModel;
import ti4.model.PromissoryNoteModel;
import ti4.model.TechnologyModel;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimEffect;
import ti4.service.combat.sim.SimHypotheticals;
import ti4.service.combat.sim.SimPhase;
import ti4.service.combat.sim.SustainPolicy;

/**
 * Enumerates a requester's what-if toggle universe (milestones 6-8 of docs/combat-odds/DESIGN.md):
 * the unplayed combat options they could legally declare for the combat a {@link CombatScope}
 * names, each mapped to the {@link SimHypotheticals} the odds sim would run with if they did.
 * JDA-free — the Discord adapters turn {@link ToggleOption}s into select-menu entries and hand
 * the selected tokens back to {@link #resolve}.
 *
 * <p>The universe has two parts. <b>Modifier-derived options</b> are the declarable temp-mod gate
 * ({@code CombatTempModHelper.getPossibleTempModifier}'s persistence types) narrowed to combat
 * rounds: {@code forCombatAbility == combatround}, flat {@code DIE_MOD}s only, no
 * opponent-targeted mods, and only the scope's admissible modifier scopes — SPACE rejects the
 * ground-combat scopes, GROUND admits exactly the universal scope plus
 * {@code _groundforce_}/{@code gf}/{@code mf} (see {@link #isToggleable}). Options are keyed
 * per held source — Supercharge and a Morale Boost action card are two options that stack, like
 * the real declarations, even when one of the two is already declared — except same-named action
 * cards, which collapse to the first held copy and are excluded entirely once one is declared
 * (playing two Morale Boosts in one window is illegal; the declared one is in the baseline).
 * Tech, leader, and promissory sources need no declared-set exclusion: declaring consumes or
 * exhausts them, which the holdings gates already reflect. Offering is
 * composition-independent — a fighter-scoped toggle is offered with no fighters in the fleet; the
 * paired compute's common random numbers then show an exactly-equal arrow, which is the honest
 * answer.
 *
 * <p><b>Bespoke options</b> come from the {@link BespokeToggleProvider} registry: the Graviton
 * Laser System toggle plus the milestone-7 own-effect toggles, each carrying a {@link SimEffect}
 * (or, for {@code e.norisk}, a {@link SustainPolicy} flip) instead of a flat modifier. Their
 * holdings gates mirror the real bot's availability checks, and none of them ever covers an
 * auto-detected effect ({@code SimEffectDetector}) — Duranium Armor and friends are in the
 * baseline, not the menu. Count-carrying options (Direct Hit, Shields Holding, Fire Team) use one
 * count-free token; the count is re-derived live at {@link #resolve}, so a count change alone
 * never drops the token.
 *
 * <p><b>Ground</b> ({@link CombatScope#isGround()}, milestone 8): the shared providers
 * ({@code e.er}, {@code e.ta}) stay, joined by the ground-only providers — {@code e.ft} (Fire
 * Team), and on opener-including invader surfaces {@code e.blitz}, {@code e.disable} (both
 * {@link Contribution.InvasionFlag}s for the mapper's {@code InvasionOptions} rather than sim
 * effects) and {@code e.mjets}; a defending requester gets {@code e.proxima} instead. Absent on
 * ground by design: {@code g} (Space Cannon Offense only), {@code e.dh}/{@code e.sh}/
 * {@code e.norisk} (Direct Hit and Shields Holding are space-combat cards, so neither the cards
 * nor the counter-policy exist there), and {@code e.rs}/{@code e.cte}/{@code e.wf}/{@code e.mr}/
 * {@code e.ic}/{@code e.dev} (space-combat mechanics). One known modeling edge: the
 * declared-same-name AC exclusion reads {@code declaredActionCardNames}, whose ONE_COMBAT
 * persistence binding is checked against the space holder — a same-named AC already declared and
 * bound to <i>this planet's</i> ground combat (Shock Troops mid-combat) is not excluded; its
 * toggle then merely dedups against the declared baseline copy in the mapper, showing an
 * exactly-equal arrow instead of disappearing.
 *
 * <p>Ordering: modifier-derived options sorted by label then token, then the bespoke options
 * sorted by token — which lands Graviton Laser System last, exactly where milestone 6 put it.
 * Modifier-derived options are capped at {@link #MAX_OPTIONS} minus the bespoke count
 * <b>before</b> the bespoke options append, so a bespoke option can never be the one dropped.
 * Ground cap arithmetic: at most 8 modifier-derived options exist in the shipped data (the
 * universal-scope Morale Boost family/Supercharge/Exhort/Vaylerian hero/Shock Troops plus the
 * three {@code _groundforce_} Tekklar notes) and at most 6 bespoke options gate on together
 * (invader: {@code e.blitz}, {@code e.disable}, {@code e.er}, {@code e.ft}, {@code e.mjets},
 * {@code e.ta}; defender: {@code e.er}, {@code e.ft}, {@code e.proxima}, {@code e.ta}) — far
 * under {@link #MAX_OPTIONS}, and the cap reservation holds for synthetic universes regardless.
 *
 * <p>Token codec: {@code a.<acAlias>} | {@code t.<techAlias>} | {@code l.<leaderId>} |
 * {@code p.<pnId>} | {@code g} (Graviton) | {@code e.<effectId>} (own-effect toggles, including
 * {@code e.norisk}). Canonical selection form is the selected tokens sorted lexicographically —
 * the milestone-6 cards embed that in a message line.
 */
public final class WhatIfToggles {

    /** Graviton Laser System's tech alias — the declaring flow in {@code PlayerTechService}. */
    static final String GRAVITON_TECH_ALIAS = "gls";

    /** The Graviton toggle's token — mapper-level volley policy rather than a modifier or effect. */
    public static final String GRAVITON_TOKEN = "g";

    /** Token prefix of the own-effect toggles ({@code e.dh}, {@code e.sh}, ...). */
    public static final String EFFECT_TOKEN_PREFIX = "e.";

    /** The always-offered sustain-policy toggle's token. */
    public static final String NO_RISK_TOKEN = "e.norisk";

    /** Defensive ceiling on offered options (a Discord select menu holds at most 25). */
    static final int MAX_OPTIONS = 25;

    /** Discord's label/description cap for select-menu entries. */
    private static final int MAX_TEXT_LENGTH = 100;

    /**
     * Display names of the combat action-card families the effect toggles count. Gating on the
     * card <b>name</b> across {@code getPlayableActionCards()} mirrors the real bot (any held
     * copy is playable) and covers every deck variant's copies (dh1-dh4, miltymod_dh*, pi_dh*,
     * ...) with one gate.
     */
    private static final String DIRECT_HIT_NAME = "Direct Hit";

    private static final String SHIELDS_HOLDING_NAME = "Shields Holding";
    private static final String EMERGENCY_REPAIRS_NAME = "Emergency Repairs";
    private static final String REFLECTIVE_SHIELDING_NAME = "Reflective Shielding";
    private static final String COURAGEOUS_NAME = "Courageous to the End";
    private static final String FIRE_TEAM_NAME = "Fire Team";
    private static final String BLITZ_NAME = "Blitz";
    private static final String DISABLE_NAME = "Disable";
    private static final String MANEUVERING_JETS_NAME = "Maneuvering Jets";

    /** War Funding's promissory-note id — {@code hasPlayablePromissoryInHand}'s gate. */
    private static final String WAR_FUNDING_PN = "war_funding";

    /** The Titans agent's leader id — the real combat-start button's gate. */
    private static final String TITANS_AGENT_ID = "titansagent";

    /**
     * Proxima Targeting VI's tech aliases: the TE Bastion base tech and its twilights-fall
     * variant, gated exactly where the real cancellation fires
     * ({@code CombatRollService.java:534-549} — a passive {@code hasTech}, never an exhaust).
     */
    private static final String PROXIMA_TECH_ALIAS = "proxima";

    private static final String TF_PROXIMA_TECH_ALIAS = "tf-proxima";

    private WhatIfToggles() {}

    /**
     * What selecting a {@link ToggleOption} injects into the simulation — exactly one per option:
     * a flat combat modifier, a {@link SimEffect}, the Graviton Laser System volley-assignment
     * flag, or a {@link SustainPolicy} flip.
     */
    public sealed interface Contribution {

        /** A flat hit modifier, joining the side's declared temporary modifiers. */
        record Mod(NamedCombatModifierModel mod) implements Contribution {}

        /** A sim-effect hook, joining the side's hypothetical effects. */
        record Effect(SimEffect effect) implements Contribution {}

        /** Sets {@link SimHypotheticals#gravitonDeclared()}. */
        record Graviton() implements Contribution {}

        /** Sets the side's {@link SimHypotheticals#sustainPolicy()}. */
        record Policy(SustainPolicy policy) implements Contribution {}

        /** Which {@link CombatSimStateMapper.InvasionOptions} flag an {@link InvasionFlag} sets. */
        enum InvasionOption {
            DISABLE,
            BLITZ
        }

        /**
         * Sets one attacker-side flag of the mapper's
         * {@link CombatSimStateMapper.InvasionOptions} (milestone 8): Blitz and Disable are
         * mapper-level invasion options — they shape which volleys get built — not sim effects,
         * so a selection contributes nothing to the side's {@link SimHypotheticals} and the
         * surface instead reads {@link Resolution#invasionOptions()} into its
         * {@code mapInvasion} call.
         */
        record InvasionFlag(InvasionOption option) implements Contribution {}
    }

    /**
     * One offerable what-if: a stable {@code token} (see the class doc's codec), a short display
     * {@code label} and effect {@code description} (both within Discord's 100-char select caps),
     * and the {@link Contribution} a selection injects.
     */
    public record ToggleOption(String token, String label, String description, Contribution contribution) {

        /**
         * The flat modifier this option injects, or {@code null} for every non-modifier option —
         * the milestone-6 accessor, kept for its callers and tests.
         */
        public NamedCombatModifierModel mod() {
            return contribution instanceof Contribution.Mod(NamedCombatModifierModel value) ? value : null;
        }
    }

    /**
     * A live re-resolution of selected tokens: the {@link SimHypotheticals} to simulate with, the
     * options that applied, and display labels for every token that did not (no longer held,
     * already declared, duplicate, or malformed) — dropped tokens are reported for notice
     * rendering, never simulated. {@code OpponentAssumptions} resolves to the same shape for the
     * opponent's side.
     */
    public record Resolution(SimHypotheticals hypotheticals, List<ToggleOption> applied, List<String> droppedLabels) {

        public Resolution {
            applied = List.copyOf(applied);
            droppedLabels = List.copyOf(droppedLabels);
        }

        /**
         * The mapper invasion options the applied {@link Contribution.InvasionFlag} selections
         * declare — {@link CombatSimStateMapper.InvasionOptions#NONE} for every space resolution
         * and every ground resolution without them. Ground surfaces pass this to
         * {@code CombatSimStateMapper.mapInvasion}; the flags never enter
         * {@link #hypotheticals()}.
         */
        public CombatSimStateMapper.InvasionOptions invasionOptions() {
            boolean disable = false;
            boolean blitz = false;
            for (ToggleOption option : applied) {
                if (option.contribution() instanceof Contribution.InvasionFlag(Contribution.InvasionOption flag)) {
                    disable |= flag == Contribution.InvasionOption.DISABLE;
                    blitz |= flag == Contribution.InvasionOption.BLITZ;
                }
            }
            return new CombatSimStateMapper.InvasionOptions(disable, blitz);
        }
    }

    /** A bespoke option's holdings-and-scope gate, over exactly the enumeration's inputs. */
    @FunctionalInterface
    interface ToggleAvailability {
        boolean offered(Game game, Tile tile, Player requester, CombatScope scope);
    }

    /** Builds a bespoke option against live state (counts and trade goods are read fresh). */
    @FunctionalInterface
    interface ToggleFactory {
        ToggleOption create(Game game, Tile tile, Player requester, CombatScope scope);
    }

    /**
     * One registry entry for a non-modifier toggle: its stable token, a count-free display label
     * for dropped-token notices, its availability gate, and its option factory. The registry
     * replaces the milestone-6 Graviton special cases — Graviton is provider #1.
     */
    record BespokeToggleProvider(
            String token, Supplier<String> droppedLabel, ToggleAvailability availability, ToggleFactory factory) {}

    private static final List<BespokeToggleProvider> BESPOKE_PROVIDERS = List.of(
            gravitonProvider(),
            directHitProvider(),
            shieldsHoldingProvider(),
            emergencyRepairsProvider(),
            heldCardEffectProvider(
                    "e.rs",
                    REFLECTIVE_SHIELDING_NAME,
                    "Your first sustain this combat returns 2 hits at your opponent (Action Card)",
                    new SimEffect.SustainRetaliation(2, 1, 0)),
            heldCardEffectProvider(
                    "e.cte",
                    COURAGEOUS_NAME,
                    "Your first ship lost rolls 2 dice at its combat value; each hit destroys a ship (Action Card)",
                    new SimEffect.CourageousToTheEnd()),
            warFundingProvider(),
            munitionsProvider(),
            impulseCoreProvider(),
            devotionProvider(),
            titansAgentProvider(),
            noRiskProvider(),
            fireTeamProvider(),
            invasionFlagProvider(
                    "e.blitz",
                    BLITZ_NAME,
                    "Your non-fighter ships without Bombardment bombard at 6 for this invasion (Action Card)",
                    Contribution.InvasionOption.BLITZ),
            invasionFlagProvider(
                    "e.disable",
                    DISABLE_NAME,
                    "Their PDS lose Planetary Shield and Space Cannon for this invasion (Action Card)",
                    Contribution.InvasionOption.DISABLE),
            maneuveringJetsProvider(),
            proximaProvider());

    /**
     * The requester's current toggle universe for a space combat in {@code tile} —
     * {@link #availableToggles(Game, Tile, Player, CombatScope)} with the
     * {@link CombatScope#space} scope, the milestone-6/7 signature every space caller keeps.
     */
    public static List<ToggleOption> availableToggles(Game game, Tile tile, Player requester, boolean openersIncluded) {
        return availableToggles(game, tile, requester, CombatScope.space(openersIncluded));
    }

    /**
     * The requester's current toggle universe for the combat {@code scope} names: the
     * modifier-derived options (sorted by label then token, capped so the bespoke options always
     * fit under {@link #MAX_OPTIONS}) followed by the bespoke options sorted by token.
     * {@link CombatScope#openersIncluded()} says whether the surface simulates the pre-combat
     * volleys — without them a Graviton or Impulse Core what-if (space) or a Blitz, Disable,
     * Proxima, or Maneuvering Jets what-if (ground) could never matter, so they are not offered.
     * Read-only with respect to all game state.
     */
    public static List<ToggleOption> availableToggles(Game game, Tile tile, Player requester, CombatScope scope) {
        return availableTogglesWithBespoke(
                game, tile, requester, scope, Mapper.getCombatModifiers().values());
    }

    /** The space-scope shape of {@link #availableTogglesWithBespoke} — the milestone-7 test seam. */
    static List<ToggleOption> availableTogglesWithBespoke(
            Game game, Tile tile, Player requester, boolean openersIncluded, Collection<CombatModifierModel> universe) {
        return availableTogglesWithBespoke(game, tile, requester, CombatScope.space(openersIncluded), universe);
    }

    /**
     * The full assembly against an explicit modifier universe — package-private so tests can pin
     * the cap arithmetic (bespoke options are never the ones a Discord-cap truncation drops).
     * One path for both combat kinds: the providers and the modifier gate read {@code scope},
     * the cap reservation and dedup do not fork.
     */
    static List<ToggleOption> availableTogglesWithBespoke(
            Game game, Tile tile, Player requester, CombatScope scope, Collection<CombatModifierModel> universe) {
        List<ToggleOption> bespoke = new ArrayList<>();
        for (BespokeToggleProvider provider : BESPOKE_PROVIDERS) {
            if (provider.availability().offered(game, tile, requester, scope)) {
                bespoke.add(provider.factory().create(game, tile, requester, scope));
            }
        }
        bespoke.sort(Comparator.comparing(ToggleOption::token));
        List<ToggleOption> options = modifierOptions(tile, requester, scope, universe, MAX_OPTIONS - bespoke.size());
        options.addAll(bespoke);
        return List.copyOf(options);
    }

    /**
     * Modifier-derived enumeration only, against an explicit universe — package-private so tests
     * can pin the declarable-and-simulatable gate against synthetic modifier shapes future
     * homebrew might add. Bespoke provider options are the full assembly's concern
     * ({@link #availableTogglesWithBespoke}); {@code openersIncluded} is kept for signature
     * stability but only gates bespoke options.
     */
    static List<ToggleOption> availableToggles(
            Game game, Tile tile, Player requester, boolean openersIncluded, Collection<CombatModifierModel> universe) {
        return List.copyOf(modifierOptions(tile, requester, CombatScope.space(openersIncluded), universe, MAX_OPTIONS));
    }

    /** The scope-taking shape of the modifier-only enumeration, for the ground gate tests. */
    static List<ToggleOption> availableToggles(
            Game game, Tile tile, Player requester, CombatScope scope, Collection<CombatModifierModel> universe) {
        return List.copyOf(modifierOptions(tile, requester, scope, universe, MAX_OPTIONS));
    }

    /**
     * Space-scope {@link #resolve(Game, Tile, Player, CombatScope, Collection)} — the
     * milestone-6/7 signature every space caller keeps.
     */
    public static Resolution resolve(
            Game game, Tile tile, Player requester, boolean openersIncluded, Collection<String> selectedTokens) {
        return resolve(game, tile, requester, CombatScope.space(openersIncluded), selectedTokens);
    }

    /**
     * Re-enumerates the universe live and intersects {@code selectedTokens} with it: tokens that
     * no longer resolve to an offerable option — plus duplicates and malformed strings — are
     * dropped and reported, so a stale selection can never smuggle a modifier or effect into the
     * sim. Count-carrying effect options resolve at their <b>live</b> counts (Munitions Reserves
     * at the live trade-good snapshot, Proxima at the live galvanized count — dropping outright
     * when that count reaches zero, since the option is then no longer offered); the built
     * {@link SimHypotheticals} collects the applied contributions — mods, effects, the Graviton
     * flag, and the sustain policy — while applied {@link Contribution.InvasionFlag}s surface
     * only through {@link Resolution#invasionOptions()}.
     */
    public static Resolution resolve(
            Game game, Tile tile, Player requester, CombatScope scope, Collection<String> selectedTokens) {
        Map<String, ToggleOption> byToken = new LinkedHashMap<>();
        for (ToggleOption option : availableToggles(game, tile, requester, scope)) {
            byToken.putIfAbsent(option.token(), option);
        }
        List<ToggleOption> applied = new ArrayList<>();
        Set<String> appliedTokens = new HashSet<>();
        List<String> droppedLabels = new ArrayList<>();
        for (String token : selectedTokens) {
            ToggleOption option = token == null ? null : byToken.get(token);
            if (option == null || !appliedTokens.add(token)) {
                droppedLabels.add(droppedLabel(token));
                continue;
            }
            applied.add(option);
        }
        return new Resolution(hypotheticalsOf(applied), applied, droppedLabels);
    }

    /** Folds applied options' contributions into one side's {@link SimHypotheticals}. */
    static SimHypotheticals hypotheticalsOf(List<ToggleOption> applied) {
        List<NamedCombatModifierModel> mods = new ArrayList<>();
        List<SimEffect> effects = new ArrayList<>();
        SustainPolicy policy = SustainPolicy.RISK_DIRECT_HIT;
        boolean graviton = false;
        for (ToggleOption option : applied) {
            switch (option.contribution()) {
                case Contribution.Mod(NamedCombatModifierModel mod) -> mods.add(mod);
                case Contribution.Effect(SimEffect effect) -> effects.add(effect);
                case Contribution.Graviton() -> graviton = true;
                case Contribution.Policy(SustainPolicy flipped) -> policy = flipped;
                case Contribution.InvasionFlag ignored -> {
                    // Mapper invasion options, not side hypotheticals: Resolution.invasionOptions.
                }
            }
        }
        return new SimHypotheticals(mods, effects, policy, graviton);
    }

    /** The sorted modifier-derived options, truncated to {@code cap} (mutable, for appending). */
    private static List<ToggleOption> modifierOptions(
            Tile tile, Player requester, CombatScope scope, Collection<CombatModifierModel> universe, int cap) {
        Set<String> declaredCardNames = CombatSimStateMapper.declaredActionCardNames(requester, tile);
        List<ToggleOption> options = new ArrayList<>();
        for (CombatModifierModel modifier : universe) {
            if (!isToggleable(modifier, scope)) {
                continue;
            }
            options.addAll(optionsForModifier(modifier, requester, declaredCardNames));
        }
        options.sort(Comparator.comparing(ToggleOption::label).thenComparing(ToggleOption::token));
        return options.size() <= cap ? options : new ArrayList<>(options.subList(0, cap));
    }

    /**
     * The declarable-and-simulatable gate: temp persistence (the exact
     * {@code getPossibleTempModifier} set), combat-round ability, flat die modifier, own-side
     * only, and the combat scope's admissible modifier scopes. The {@code DIE_MOD} and
     * opponent-targeting guards protect against future homebrew shapes the sim injection does not
     * model as a toggle.
     */
    private static boolean isToggleable(CombatModifierModel modifier, CombatScope scope) {
        String persistence = modifier.getPersistenceType();
        boolean tempPersistence = Constants.MOD_TEMP_ONE_ROUND.equals(persistence)
                || Constants.MOD_TEMP_ONE_COMBAT.equals(persistence)
                || Constants.MOD_TEMP_ONE_TACTICAL_ACTION.equals(persistence);
        return tempPersistence
                && modifier.getForCombatAbility() == CombatRollType.combatround
                && "DIE_MOD".equals(modifier.getType())
                && !Boolean.TRUE.equals(modifier.getApplyToOpponent())
                && scopeAdmitted(modifier.getScope(), scope);
    }

    /**
     * Modifier-scope admission per combat kind. SPACE keeps the milestone-6 rule — everything but
     * the ground-combat scopes. GROUND admits exactly the scopes that can touch a ground roll:
     * the universal scope (blank or {@code "all"}, which {@code isInScopeForUnit} applies to any
     * participating unit — Morale Boost, Supercharge, Exhort, the Vaylerian hero, Shock Troops)
     * and the ground unit scopes {@code _groundforce_} (Tekklar and twins), {@code gf}, and
     * {@code mf} (asyncId scopes; no declarable one exists in the shipped data — future homebrew).
     * Everything else — {@code ff} and any other space unit scope — is rejected: fighters
     * committed to a ground combat by Naalu-flagship-class abilities do roll there, so an
     * {@code ff}-scoped mod could technically matter, but its declarable sources (Fighter
     * Prototype, the Kjalengard note) are space-combat plays; excluding them is the documented
     * divergence (see the design doc's milestone-8 ledger).
     */
    private static boolean scopeAdmitted(String modifierScope, CombatScope scope) {
        if (!scope.isGround()) {
            return !isGroundScope(modifierScope);
        }
        boolean universal = modifierScope == null || modifierScope.isBlank() || "all".equals(modifierScope);
        return universal || isGroundScope(modifierScope);
    }

    /** The ground-combat modifier scopes; today's declarable ones use _groundforce_. */
    private static boolean isGroundScope(String scope) {
        return "_groundforce_".equals(scope) || "gf".equals(scope) || "mf".equals(scope);
    }

    /**
     * One option per source of {@code modifier} the requester holds unplayed, in the data's
     * related-entry order. Same-named action cards collapse onto the first held alias, and an
     * action card whose name is in {@code declaredCardNames} is not offered at all — a second
     * same-named copy cannot legally join the declared one. No other source kind consults the
     * declared set: those are gated by their holdings checks alone.
     */
    private static List<ToggleOption> optionsForModifier(
            CombatModifierModel modifier, Player requester, Set<String> declaredCardNames) {
        List<ToggleOption> options = new ArrayList<>();
        Set<String> offeredCardNames = new HashSet<>();
        for (CombatModifierRelatedModel related : modifier.getRelated()) {
            String alias = related.getAlias();
            switch (related.getType()) {
                case Constants.AC -> {
                    if (!requester.getPlayableActionCards().contains(alias)) break;
                    ActionCardModel card = Mapper.getActionCard(alias);
                    if (card == null || declaredCardNames.contains(card.getName())) break;
                    if (!offeredCardNames.add(card.getName())) break;
                    options.add(option("a." + alias, card.getName(), related.getType(), alias, modifier));
                }
                case Constants.TECH -> {
                    if (!requester.hasTechReady(alias)) break;
                    TechnologyModel tech = Mapper.getTech(alias);
                    if (tech == null) break;
                    options.add(option("t." + alias, tech.getName(), related.getType(), alias, modifier));
                }
                case Constants.LEADER -> {
                    if (!requester.hasLeaderUnlocked(alias) || !requester.hasUnexhaustedLeader(alias)) break;
                    LeaderModel leader = Mapper.getLeader(alias);
                    if (leader == null) break;
                    options.add(option("l." + alias, leader.getName(), related.getType(), alias, modifier));
                }
                case Constants.PROMISSORY_NOTES -> {
                    if (!requester.hasPlayablePromissoryInHand(alias)) break;
                    PromissoryNoteModel note = Mapper.getPromissoryNote(alias);
                    if (note == null) break;
                    options.add(option("p." + alias, note.getName(), related.getType(), alias, modifier));
                }
                default -> {
                    // Unknown source kinds cannot be checked for being held: never offered.
                }
            }
        }
        return options;
    }

    private static ToggleOption option(
            String token, String name, String relatedType, String relatedAlias, CombatModifierModel modifier) {
        // The mod carries the same Mapper.getRelatedName the declared path would attach, so a
        // toggled hypothetical is field-equal to its declared twin through the mapper's dedup.
        NamedCombatModifierModel named =
                new NamedCombatModifierModel(modifier, Mapper.getRelatedName(relatedAlias, relatedType));
        return new ToggleOption(token, clamp(name), describe(modifier, relatedType), new Contribution.Mod(named));
    }

    /**
     * The named modifier a hypothetical play of the {@code cardName} action-card family injects —
     * the same modifier-and-name pair the declared path and the {@code a.<alias>} toggle carry,
     * resolved from the toggleable modifier universe. {@code null} if the data carries no such
     * modifier (the caller then simply does not offer the option). Package-private for
     * {@code OpponentAssumptions}' assumed Morale Boost.
     */
    static NamedCombatModifierModel namedModifierForActionCard(String acAlias) {
        // The SPACE gate — the milestone-6 lookup exactly. The one caller family (Morale Boost)
        // carries the universal scope, which both combat kinds admit.
        for (CombatModifierModel modifier : Mapper.getCombatModifiers().values()) {
            if (!isToggleable(modifier, CombatScope.space(true))) {
                continue;
            }
            for (CombatModifierRelatedModel related : modifier.getRelated()) {
                if (Constants.AC.equals(related.getType()) && acAlias.equals(related.getAlias())) {
                    return new NamedCombatModifierModel(modifier, Mapper.getRelatedName(acAlias, Constants.AC));
                }
            }
        }
        return null;
    }

    private static String describe(CombatModifierModel modifier, String relatedType) {
        String value = (modifier.getValue() >= 0 ? "+" : "") + modifier.getValue();
        String duration = Constants.MOD_TEMP_ONE_ROUND.equals(modifier.getPersistenceType())
                ? "first round only"
                : "whole combat";
        return clamp(
                value + " to " + scopePhrase(modifier.getScope()) + ", " + duration + " (" + kind(relatedType) + ")");
    }

    private static String scopePhrase(String scope) {
        if (scope == null || scope.isBlank() || "all".equals(scope)) {
            return "all your combat rolls";
        }
        if ("ff".equals(scope)) {
            return "your fighters' rolls";
        }
        if ("_groundforce_".equals(scope)) {
            return "your ground forces' rolls";
        }
        if ("gf".equals(scope)) {
            return "your infantry's rolls";
        }
        if ("mf".equals(scope)) {
            return "your mechs' rolls";
        }
        return "your " + scope + " rolls";
    }

    private static String kind(String relatedType) {
        return switch (relatedType) {
            case Constants.AC -> "Action Card";
            case Constants.TECH -> "Technology";
            case Constants.LEADER -> "Leader";
            case Constants.PROMISSORY_NOTES -> "Promissory Note";
            default -> "Card";
        };
    }

    /**
     * The Graviton Laser System provider — provider #1, carrying milestone 6's exact token,
     * gates, label, and description: offered only where the opener volleys are simulated and the
     * requester could still declare it for real — tech ready, the {@code <faction>graviton}
     * stored value not already set, and no {@code tf-justicerrail} (whose Space Cannon shots
     * apply the reorder automatically).
     */
    private static BespokeToggleProvider gravitonProvider() {
        return new BespokeToggleProvider(
                GRAVITON_TOKEN,
                WhatIfToggles::gravitonName,
                (game, tile, requester, scope) -> !scope.isGround()
                        && scope.openersIncluded()
                        && requester.hasTechReady(GRAVITON_TECH_ALIAS)
                        && game.getStoredValue(requester.getFaction() + "graviton")
                                .isEmpty()
                        && !requester.ownsUnit("tf-justicerrail"),
                (game, tile, requester, scope) -> new ToggleOption(
                        GRAVITON_TOKEN,
                        clamp(gravitonName()),
                        "Your Space Cannon hits must be assigned to non-fighter ships first (Technology)",
                        new Contribution.Graviton()));
    }

    /**
     * Own Direct Hit copies as <b>one</b> count-carrying option: {@code DirectHit(n)} for the
     * {@code n} playable copies held right now (two options would sum at the engine). The sim
     * spends a charge on each enemy sustain — the real card's window — which is the greedy
     * heuristic named in the description.
     */
    private static BespokeToggleProvider directHitProvider() {
        return new BespokeToggleProvider(
                "e.dh",
                () -> DIRECT_HIT_NAME,
                (game, tile, requester, scope) ->
                        !scope.isGround() && heldCombatCardCount(requester, DIRECT_HIT_NAME) > 0,
                (game, tile, requester, scope) -> {
                    int count = heldCombatCardCount(requester, DIRECT_HIT_NAME);
                    return new ToggleOption(
                            "e.dh",
                            clamp(DIRECT_HIT_NAME + " ×" + count),
                            "Destroys an enemy ship each time one sustains, while copies last (Action Card)",
                            new Contribution.Effect(new SimEffect.DirectHit(count)));
                });
    }

    /** Own Shields Holding copies as one count-carrying option, like {@link #directHitProvider}. */
    private static BespokeToggleProvider shieldsHoldingProvider() {
        return new BespokeToggleProvider(
                "e.sh",
                () -> SHIELDS_HOLDING_NAME,
                (game, tile, requester, scope) ->
                        !scope.isGround() && heldCombatCardCount(requester, SHIELDS_HOLDING_NAME) > 0,
                (game, tile, requester, scope) -> {
                    int count = heldCombatCardCount(requester, SHIELDS_HOLDING_NAME);
                    return new ToggleOption(
                            "e.sh",
                            clamp(SHIELDS_HOLDING_NAME + " ×" + count),
                            "Cancels up to 2 hits against you per copy, spent on the first hits taken (Action Card)",
                            new Contribution.Effect(new SimEffect.ShieldsHolding(count)));
                });
    }

    /**
     * A space-only held-action-card effect toggle: offered while any playable copy of
     * {@code cardName} is held (Reflective Shielding and Courageous to the End are space-combat
     * cards — sustains and ship deaths — so the ground scope never offers them).
     */
    private static BespokeToggleProvider heldCardEffectProvider(
            String token, String cardName, String description, SimEffect effect) {
        return new BespokeToggleProvider(
                token,
                () -> cardName,
                (game, tile, requester, scope) -> !scope.isGround() && heldCombatCardCount(requester, cardName) > 0,
                (game, tile, requester, scope) ->
                        new ToggleOption(token, clamp(cardName), clamp(description), new Contribution.Effect(effect)));
    }

    /**
     * Emergency Repairs, offered on both combat kinds: the card repairs "units that have SUSTAIN
     * DAMAGE" — damaged mechs qualify in a ground combat exactly like damaged ships in a space
     * one (card text verified), so only the wording changes with the scope.
     */
    private static BespokeToggleProvider emergencyRepairsProvider() {
        return new BespokeToggleProvider(
                "e.er",
                () -> EMERGENCY_REPAIRS_NAME,
                (game, tile, requester, scope) -> heldCombatCardCount(requester, EMERGENCY_REPAIRS_NAME) > 0,
                (game, tile, requester, scope) -> new ToggleOption(
                        "e.er",
                        clamp(EMERGENCY_REPAIRS_NAME),
                        scope.isGround()
                                ? "Repairs all your damaged units at the first moment any are damaged (Action Card)"
                                : "Repairs all your damaged ships at the first moment any are damaged (Action Card)",
                        new Contribution.Effect(new SimEffect.EmergencyRepairs())));
    }

    /** War Funding: gated exactly like the real play — the note in hand and not the requester's own. */
    private static BespokeToggleProvider warFundingProvider() {
        return new BespokeToggleProvider(
                "e.wf",
                () -> promissoryName(WAR_FUNDING_PN, "War Funding"),
                (game, tile, requester, scope) ->
                        !scope.isGround() && requester.hasPlayablePromissoryInHand(WAR_FUNDING_PN),
                (game, tile, requester, scope) -> new ToggleOption(
                        "e.wf",
                        clamp(promissoryName(WAR_FUNDING_PN, "War Funding")),
                        "Round 1: rerolls all their dice if they beat the odds, plus your misses (Promissory Note)",
                        new Contribution.Effect(new SimEffect.WarFunding())));
    }

    /**
     * Munitions Reserves: the real gates — the {@code munitions} faction ability
     * ({@code StartCombatService}'s combat-start button) and 2+ trade goods
     * ({@code ButtonHelperAbilities.munitionsReserves}'s refusal) — mapped to
     * {@code SelfReroll(⌊TG/2⌋)}, front-loaded from round 1. The trade-good snapshot is taken
     * live at enumeration and again at resolve.
     */
    private static BespokeToggleProvider munitionsProvider() {
        return new BespokeToggleProvider(
                "e.mr",
                () -> "Munitions Reserves",
                (game, tile, requester, scope) ->
                        !scope.isGround() && requester.hasAbility("munitions") && requester.getTg() >= 2,
                (game, tile, requester, scope) -> new ToggleOption(
                        "e.mr",
                        "Munitions Reserves",
                        "Spends 2 trade goods per round to reroll your missed dice, starting round 1 (Faction Ability)",
                        new Contribution.Effect(new SimEffect.SelfReroll(requester.getTg() / 2))));
    }

    /**
     * Impulse Core: {@code hasTech("ic")}, start-of-combat family — meaningless on the
     * combat-start (rounds-only) surface, so gated on {@code openersIncluded} like Graviton.
     */
    private static BespokeToggleProvider impulseCoreProvider() {
        return new BespokeToggleProvider(
                "e.ic",
                () -> techName("ic", "Impulse Core"),
                (game, tile, requester, scope) ->
                        !scope.isGround() && scope.openersIncluded() && requester.hasTech("ic"),
                (game, tile, requester, scope) -> new ToggleOption(
                        "e.ic",
                        clamp(techName("ic", "Impulse Core")),
                        "Sacrifices your cheapest Sustain Damage ship at combat start for 1 hit (Technology)",
                        new Contribution.Effect(new SimEffect.ImpulseCore())));
    }

    /**
     * Devotion: the {@code devotion} faction ability (the real combat-start button's gate;
     * its cruiser/destroyer-present check is left to the engine, where a fodderless Devotion is a
     * no-op — offering stays composition-independent like every other toggle).
     */
    private static BespokeToggleProvider devotionProvider() {
        return new BespokeToggleProvider(
                "e.dev",
                () -> "Devotion",
                (game, tile, requester, scope) -> !scope.isGround() && requester.hasAbility("devotion"),
                (game, tile, requester, scope) -> new ToggleOption(
                        "e.dev",
                        "Devotion",
                        "Ends each round by sacrificing your cheapest cruiser or destroyer for 1 hit (Faction Ability)",
                        new Contribution.Effect(new SimEffect.Devotion())));
    }

    /**
     * The Titans agent: unlocked and unexhausted, like the milestone-6 leader-source gates.
     * Offered on both combat kinds — the real bot offers the agent in space and ground combats
     * alike.
     */
    private static BespokeToggleProvider titansAgentProvider() {
        return new BespokeToggleProvider(
                "e.ta",
                () -> leaderName(TITANS_AGENT_ID, "Titans Agent"),
                (game, tile, requester, scope) ->
                        requester.hasLeaderUnlocked(TITANS_AGENT_ID) && requester.hasUnexhaustedLeader(TITANS_AGENT_ID),
                (game, tile, requester, scope) -> new ToggleOption(
                        "e.ta",
                        clamp(leaderName(TITANS_AGENT_ID, "Titans Agent")),
                        "Exhausts your agent to cancel 1 hit produced against you (Leader)",
                        new Contribution.Effect(new SimEffect.HitCancel(1))));
    }

    /**
     * The space-only always-offered sustain-policy flip: no card behind it, no effect injected —
     * resolving it sets {@link SustainPolicy#AVOID_DIRECT_HIT} on the requester's side. Absent on
     * ground: Direct Hit does not exist there, so neither does the policy dilemma.
     */
    private static BespokeToggleProvider noRiskProvider() {
        return new BespokeToggleProvider(
                NO_RISK_TOKEN,
                () -> "Don't risk Direct Hit",
                (game, tile, requester, scope) -> !scope.isGround(),
                (game, tile, requester, scope) -> new ToggleOption(
                        NO_RISK_TOKEN,
                        "Don't risk Direct Hit",
                        "Ships that Direct Hit could destroy stop sustaining while your opponent might hold a copy",
                        new Contribution.Policy(SustainPolicy.AVOID_DIRECT_HIT)));
    }

    /**
     * Fire Team, ground-only: any held copy offers one reroll of the requester's missed ground
     * combat dice ({@code SelfReroll(1)} — the same effect record Munitions Reserves front-loads,
     * at one round). The label carries the live copy count in the Direct Hit pattern, but the
     * effect never scales with it: one Fire Team play covers one round's rerolls, and a second
     * copy re-played in a later round is not modeled (documented modeling margin — with only one
     * {@code fire_team} alias in the shipped decks a double hold cannot occur today anyway).
     * Combat-round card, so the rounds-only ground surface offers it too (no opener gate).
     */
    private static BespokeToggleProvider fireTeamProvider() {
        return new BespokeToggleProvider(
                "e.ft",
                () -> FIRE_TEAM_NAME,
                (game, tile, requester, scope) ->
                        scope.isGround() && heldCombatCardCount(requester, FIRE_TEAM_NAME) > 0,
                (game, tile, requester, scope) -> {
                    int count = heldCombatCardCount(requester, FIRE_TEAM_NAME);
                    return new ToggleOption(
                            "e.ft",
                            clamp(FIRE_TEAM_NAME + " ×" + count),
                            "Rerolls your missed ground combat dice once (Action Card)",
                            new Contribution.Effect(new SimEffect.SelfReroll(1)));
                });
    }

    /**
     * An invasion-option toggle (Blitz, Disable): a held copy on an opener-including surface
     * where the requester is the invader. The contribution is a {@link Contribution.InvasionFlag}
     * — a mapper option ({@code CombatSimStateMapper.InvasionOptions}) rather than a sim effect,
     * read back through {@link Resolution#invasionOptions()}. The flag is idempotent, so the
     * label never carries a copy count (a second Disable adds nothing).
     */
    private static BespokeToggleProvider invasionFlagProvider(
            String token, String cardName, String description, Contribution.InvasionOption flag) {
        return new BespokeToggleProvider(
                token,
                () -> cardName,
                (game, tile, requester, scope) -> scope.isGround()
                        && scope.openersIncluded()
                        && scope.requesterAttacks()
                        && heldCombatCardCount(requester, cardName) > 0,
                (game, tile, requester, scope) -> new ToggleOption(
                        token, clamp(cardName), clamp(description), new Contribution.InvasionFlag(flag)));
    }

    /**
     * Maneuvering Jets: cancels one Space Cannon Defense hit against the requester's landing
     * force, so it belongs to the invader on an opener-including surface. Fixed at one cancel —
     * the settled milestone-8 semantics — even when several copies are held (documented modeling
     * margin; the real card is one cancel per play).
     */
    private static BespokeToggleProvider maneuveringJetsProvider() {
        return new BespokeToggleProvider(
                "e.mjets",
                () -> MANEUVERING_JETS_NAME,
                (game, tile, requester, scope) -> scope.isGround()
                        && scope.openersIncluded()
                        && scope.requesterAttacks()
                        && heldCombatCardCount(requester, MANEUVERING_JETS_NAME) > 0,
                (game, tile, requester, scope) -> new ToggleOption(
                        "e.mjets",
                        clamp(MANEUVERING_JETS_NAME),
                        "Cancels 1 Space Cannon Defense hit against your landing force (Action Card)",
                        new Contribution.Effect(new SimEffect.VolleyHitCancel(1, SimPhase.SPACE_CANNON_DEFENSE))));
    }

    /**
     * Proxima Targeting VI, the defender's bombardment cancel — modeling the PRINTED rule, with
     * the settled milestone-8 semantics: a {@code tf-proxima} holder cancels a flat 1; a base
     * {@code proxima} (TE Bastion tech) holder cancels one hit per <b>defending</b> galvanized
     * unit on the invaded planet, live-derived at enumeration and again at {@link #resolve} (zero
     * galvanized units ⇒ the option is not offered, and a stale selection drops). The tf branch
     * wins when both techs are held, matching {@code CombatRollService.java:534-549} — whose
     * documented divergence is counting the <i>attacker's</i> galvanized units for the base tech
     * (:541-543); the sim reads the defender's, per the printed rule.
     */
    private static BespokeToggleProvider proximaProvider() {
        return new BespokeToggleProvider(
                "e.proxima",
                WhatIfToggles::proximaName,
                (game, tile, requester, scope) -> proximaCancelBudget(requester, scope) > 0,
                (game, tile, requester, scope) -> {
                    int budget = proximaCancelBudget(requester, scope);
                    String cancels =
                            budget == 1 ? "Cancels 1 Bombardment hit" : "Cancels " + budget + " Bombardment hits";
                    return new ToggleOption(
                            "e.proxima",
                            clamp(proximaName()),
                            clamp(cancels + " against your ground forces (Technology)"),
                            new Contribution.Effect(new SimEffect.VolleyHitCancel(budget, SimPhase.BOMBARDMENT)));
                });
    }

    /** Proxima's live cancel budget for {@code scope}; zero means the option is not offered. */
    private static int proximaCancelBudget(Player requester, CombatScope scope) {
        if (!scope.isGround() || !scope.openersIncluded() || scope.requesterAttacks()) {
            return 0;
        }
        if (requester.hasTech(TF_PROXIMA_TECH_ALIAS)) {
            return 1;
        }
        if (requester.hasTech(PROXIMA_TECH_ALIAS)) {
            return scope.planet().getGalvanizedUnitCount(requester.getColorID());
        }
        return 0;
    }

    /** Playable copies of the {@code cardName} action-card family the requester holds. */
    private static int heldCombatCardCount(Player requester, String cardName) {
        int count = 0;
        for (String alias : requester.getPlayableActionCards()) {
            if (!Mapper.isValidActionCard(alias)) continue;
            ActionCardModel card = Mapper.getActionCard(alias);
            if (card != null && cardName.equals(card.getName())) {
                count++;
            }
        }
        return count;
    }

    private static String gravitonName() {
        TechnologyModel graviton = Mapper.getTech(GRAVITON_TECH_ALIAS);
        return graviton == null ? GRAVITON_TOKEN : graviton.getName();
    }

    /** The base tech's display name for both variants — the real path's naming (:2375). */
    private static String proximaName() {
        return techName(PROXIMA_TECH_ALIAS, "Proxima Targeting VI");
    }

    private static String techName(String alias, String fallback) {
        TechnologyModel tech = Mapper.getTech(alias);
        return tech == null ? fallback : tech.getName();
    }

    private static String leaderName(String leaderId, String fallback) {
        LeaderModel leader = Mapper.getLeader(leaderId);
        return leader == null ? fallback : leader.getName();
    }

    private static String promissoryName(String pnId, String fallback) {
        PromissoryNoteModel note = Mapper.getPromissoryNote(pnId);
        return note == null ? fallback : note.getName();
    }

    /** Best-effort display label for a token that did not resolve; the raw token as last resort. */
    private static String droppedLabel(String token) {
        if (token == null || token.isBlank()) {
            return "(unknown)";
        }
        for (BespokeToggleProvider provider : BESPOKE_PROVIDERS) {
            if (provider.token().equals(token)) {
                return clamp(provider.droppedLabel().get());
            }
        }
        if (token.length() > 2 && token.charAt(1) == '.') {
            String alias = token.substring(2);
            String name = switch (token.charAt(0)) {
                case 'a' -> {
                    // isValidActionCard first: getActionCard logs a critical on unknown ids.
                    ActionCardModel card = Mapper.isValidActionCard(alias) ? Mapper.getActionCard(alias) : null;
                    yield card == null ? null : card.getName();
                }
                case 't' -> {
                    TechnologyModel tech = Mapper.getTech(alias);
                    yield tech == null ? null : tech.getName();
                }
                case 'l' -> {
                    LeaderModel leader = Mapper.getLeader(alias);
                    yield leader == null ? null : leader.getName();
                }
                case 'p' -> {
                    PromissoryNoteModel note = Mapper.getPromissoryNote(alias);
                    yield note == null ? null : note.getName();
                }
                default -> null;
            };
            if (name != null) {
                return clamp(name);
            }
        }
        return token;
    }

    static String clamp(String text) {
        return text.length() <= MAX_TEXT_LENGTH ? text : text.substring(0, MAX_TEXT_LENGTH);
    }
}
