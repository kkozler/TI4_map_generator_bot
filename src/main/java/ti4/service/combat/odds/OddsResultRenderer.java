package ti4.service.combat.odds;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import ti4.game.Player;
import ti4.model.UnitModel;
import ti4.service.combat.sim.CombatSimResult;
import ti4.service.combat.sim.SimEffect;
import ti4.service.combat.sim.SimSideInput;

/**
 * Turns odds computations into user-facing text, JDA-free: every method returns a plain string
 * the Discord adapters compose into a planner card (and the milestone-5/6 surfaces will reuse
 * for their replies). The numbers-only odds block is deliberately separate from planner chrome
 * — target labels, fleet-editing notices, and component rows are the callers' concern.
 *
 * <p>All numbers render with {@link Locale#US} so output is byte-identical regardless of the
 * host JVM's locale (the anchor-line contract of {@code FleetLineCodec} demands deterministic
 * message text, and these lines sit in the same message).
 */
public final class OddsResultRenderer {

    /**
     * Fixed small-text disclaimer for every odds reply — the short form of the full model-scope
     * enumeration in docs/combat-odds/DESIGN.md. Two {@code -#} lines (Discord reminder-text
     * styling per BOT_MESSAGE_STYLING.md).
     */
    public static final String SHORT_DISCLAIMER = "-# Hypothetical odds from "
            + String.format(Locale.US, "%,d", CombatOddsService.DEFAULT_ITERATIONS)
            + " simulated battles; movement legality is not checked, and unplayed cards or table-agreed abilities are not modeled.\n"
            + "-# The defender is re-read from the live board each time the simulation runs.";

    /**
     * Shared reminder-text note the milestone-6 surfaces attach beside their what-if select row:
     * toggling simulates, it never plays.
     */
    public static final String WHAT_IF_SELECT_NOTE =
            "-# What-if toggles simulate cards you have not played; nothing is spent, revealed, or changed on the board.";

    /**
     * Shared reminder-text note the milestone-7 surfaces attach beside their opponent-assumption
     * select row: the catalog is speculation, never intelligence.
     */
    public static final String ASSUME_SELECT_NOTE =
            "-# Assumptions are yours alone; the bot never reads the other player's hand.";

    /**
     * Reminder-text framing of a landing computation's scope: the landing leg simulates the full
     * invasion pipeline — bombardment, then Space Cannon fire, then the ground combat rounds.
     * Rendered only by the planner invasion card (and only when no blocked-bombardment note
     * displaces it — the two are budget-exclusive there). The landing preview deliberately omits
     * it: {@link #LANDING_DOUBLE_COUNT_NOTE} carries the same scope information within that
     * card's 2,000-char budget. The rounds-only ground-combat-start card renders an exclusion
     * note instead.
     */
    public static final String LANDING_LEG_NOTE =
            "-# Landing includes your bombardment and their Space Cannon fire, then the ground combat rounds.";

    /**
     * Reminder-text warning on the landing preview: the bot stores no reliable record of a
     * bombardment or Space Cannon roll already made this activation, so the simulation always
     * rolls its own — a player who already rolled for real is told about the double count
     * instead of the bot guessing (milestone-8 decision 18: disclosure, not detection).
     */
    public static final String LANDING_DOUBLE_COUNT_NOTE =
            "-# Bombardment and Space Cannon fire are simulated; if you already rolled them for real,"
                    + " their casualties are on the board and would be counted twice.";

    /**
     * Reminder-text line when the simulation withheld bombardment because the printed PLANETARY
     * SHIELD rule blocks it. Loudly names the divergence: the live bot does not enforce the
     * shield (its bombardment picker checks only ownership and the Conventions-of-War cultural
     * exclusion), while the simulation plays the printed rule.
     */
    public static final String PLANETARY_SHIELD_BLOCKED_NOTE =
            "-# PLANETARY SHIELD blocks your bombardment in this simulation (the printed rule);"
                    + " note that the bot does not enforce the shield when you actually roll.";

    /**
     * Reminder-text line when the simulation withheld bombardment because the _Conventions of
     * War_ law protects the cultural planet being invaded.
     */
    public static final String CONVENTIONS_BLOCKED_NOTE =
            "-# The _Conventions of War_ law is in play, so this cultural planet cannot be bombarded;"
                    + " no bombardment is simulated.";

    /**
     * Reminder-text line rendered only when **Harrow** is auto-modeled into a ground simulation
     * (the L1Z1X side of the battle): the simulation applies the printed end-of-round
     * bombardment rule, while the live bot leaves Harrow entirely to manual play.
     */
    public static final String HARROW_NOTE =
            "-# **Harrow** is simulated by its printed rule; the bot does not automate **Harrow** rolls.";

    /**
     * Reminder-text notice when another player's ground forces share the invaded planet and were
     * left out: the simulation models exactly two sides. The ground twin of the in-flow
     * movement card's allied-units notice.
     */
    public static final String ALLIED_GROUND_FORCES_SKIPPED_NOTE =
            "-# Allied ground forces on the planet are not included in the simulation.";

    /**
     * How many labels a disclosure line (applied / assumed / auto-modeled / dropped) shows
     * before eliding the rest into a {@code …, +k more} count — the milestone-8 fix for the
     * milestone-7 overflow seam where a fully loaded toggle selection pushed the planner card
     * past Discord's 2000-character message cap. Lines with at most this many labels render
     * byte-identically to the pre-elision milestone-7 output.
     */
    public static final int MAX_DISCLOSURE_LABELS = 3;

    private OddsResultRenderer() {}

    /**
     * Reminder-text line naming the opponent assumptions a simulation ran with (applied labels of
     * an {@code OpponentAssumptions} resolution), stamped with their provenance. Callers render
     * it under the what-if odds block, only when assumptions applied. Past
     * {@link #MAX_DISCLOSURE_LABELS} labels the list elides into a {@code +k more} count.
     */
    public static String renderAssumedLine(String opponentFactionName, List<String> assumedLabels) {
        return "-# Assumed for " + opponentFactionName + ": " + elideLabels(assumedLabels)
                + " — your assumptions, not information from their hand.";
    }

    /**
     * At most {@link #MAX_DISCLOSURE_LABELS} labels joined with {@code ", "}; longer lists show
     * the first three and elide the rest into {@code …, +k more}. Short lists render exactly as
     * {@code String.join(", ", labels)} did before milestone 8, keeping every pre-elision line
     * byte-identical.
     */
    private static String elideLabels(List<String> labels) {
        if (labels.size() <= MAX_DISCLOSURE_LABELS) {
            return String.join(", ", labels);
        }
        return String.join(", ", labels.subList(0, MAX_DISCLOSURE_LABELS)) + ", …, +"
                + (labels.size() - MAX_DISCLOSURE_LABELS) + " more";
    }

    /**
     * Reminder-text notice naming assumption selections that could not be applied to a simulation
     * (gated off since the menu was built — agent exhausted, trade goods spent, Morale Boost
     * declared for real — or forged). The assumption twin of {@link #renderWhatIfDroppedLine};
     * callers only render it when the list is non-empty.
     */
    public static String renderAssumptionsDroppedLine(List<String> droppedLabels) {
        return "-# Left out of the assumptions (no longer applicable): " + elideLabels(droppedLabels) + ".";
    }

    /**
     * Reminder-text line naming the effects the simulation modeled automatically on each side —
     * every card whose battle has auto-detected effects renders it, because the baseline numbers
     * are inexplicable without it. Sides with no labels are omitted; with both sides empty this
     * returns the empty string and callers render nothing.
     */
    public static String renderAutoModeledLine(List<String> youLabels, List<String> themLabels) {
        List<String> parts = new ArrayList<>();
        if (!youLabels.isEmpty()) {
            parts.add(elideLabels(youLabels) + " (you)");
        }
        if (!themLabels.isEmpty()) {
            parts.add(elideLabels(themLabels) + " (them)");
        }
        if (parts.isEmpty()) {
            return "";
        }
        return "-# Modeled automatically: " + String.join("; ", parts) + ".";
    }

    /**
     * One side's display labels for {@link #renderAutoModeledLine}, from prepared JDA-free
     * inputs: the side's auto-detected {@link SimEffect}s ({@code SimEffectDetector}), whether
     * the mapping gave the side a start-of-combat volley (Mentak Ambush is volley content, not a
     * {@code SimEffect}), and whether the side's opener volleys reroll misses (the Jol-Nar
     * commander family). Order-preserving and de-duplicated.
     */
    public static List<String> autoModeledSideLabels(
            List<SimEffect> autoEffects, boolean startOfCombatVolley, boolean volleyMissRerolls) {
        LinkedHashSet<String> labels = new LinkedHashSet<>();
        for (SimEffect effect : autoEffects) {
            labels.add(effectDisplayName(effect));
        }
        if (startOfCombatVolley) {
            labels.add("Mentak Ambush");
        }
        if (volleyMissRerolls) {
            labels.add("Ta-Zern rerolls");
        }
        return List.copyOf(labels);
    }

    /**
     * Short display name of a sim effect for the auto-modeled line. Total over the sealed
     * vocabulary for safety, but the auto-detected family is what renders today —
     * {@code StartOfCombatHits} reads as its {@code Origin} ability's name (both switches are
     * exhaustive, so a new origin or effect forces a display decision here at compile time).
     */
    private static String effectDisplayName(SimEffect effect) {
        return switch (effect) {
            case SimEffect.DuraniumArmor ignored -> "Duranium Armor";
            case SimEffect.NonEuclidean ignored -> "Non-Euclidean Shielding";
            case SimEffect.AssaultCannon ignored -> "Assault Cannon";
            case SimEffect.StartOfCombatHits hits ->
                switch (hits.origin()) {
                    case SPLICER -> "Dimensional Splicer";
                    case MAGEN_OMEGA -> "Magen Defense Grid Ω";
                    case RUTHLESS -> "Ruthless";
                };
            case SimEffect.DirectHit hit -> "Direct Hit ×" + hit.count();
            case SimEffect.ShieldsHolding holding -> "Shields Holding ×" + holding.count();
            case SimEffect.EmergencyRepairs ignored -> "Emergency Repairs";
            // The ground form (triggersOnGroundVolleys) is the Sardakk mech's bonus-hit ability;
            // the space form is Reflective Shielding (the milestone-7 wording, unchanged).
            case SimEffect.SustainRetaliation retaliation ->
                retaliation.triggersOnGroundVolleys() ? "Valkyrie Exoskeleton" : "Reflective Shielding";
            case SimEffect.HitReprisal ignored -> "Valkyrie Particle Weave";
            case SimEffect.CourageousToTheEnd ignored -> "Courageous to the End";
            case SimEffect.ImpulseCore ignored -> "Impulse Core";
            case SimEffect.Devotion ignored -> "Devotion";
            case SimEffect.SelfReroll ignored -> "Munitions Reserves";
            case SimEffect.HitCancel ignored -> "hit cancellation";
            case SimEffect.WarFunding ignored -> "War Funding";
            // Milestone-8 ground families (compile-forced by the sealed vocabulary; the ground
            // mapper stage that detects these owns the final display wording): the multiplier's
            // sole auto-detected source is X-89 ΩΩ, volley cancels are toggle-sourced.
            case SimEffect.HitMultiplier ignored -> "X-89 Bacterial Weapon ΩΩ";
            case SimEffect.VolleyHitCancel ignored -> "volley hit cancellation";
        };
    }

    /**
     * Reminder-text notice naming what-if selections that could not be applied to a simulation
     * (the {@code droppedLabels} of a {@code WhatIfToggles.Resolution} — sources played, lost, or
     * forged since the menu was built). Shared across the milestone-6 surfaces so the wording
     * cannot drift; callers only render it when the list is non-empty.
     */
    public static String renderWhatIfDroppedLine(List<String> droppedLabels) {
        return "-# Left out of the what-if (no longer available to you): " + elideLabels(droppedLabels) + ".";
    }

    /**
     * The paired before/after numbers block for a what-if computation: every figure of
     * {@link #renderOddsBlock} rendered as {@code baseline → what-if}, closed by a reminder-text
     * line naming what was hypothetically applied. Keeps the {@code **Odds:** } block start and
     * the empty-defender "survive the Space Cannon fire" reframe (decided from the baseline leg's
     * mapped spec — the what-if toggles never change compositions), so message-as-state slicing
     * that keys on the block start keeps working.
     */
    public static String renderWhatIfOddsBlock(
            CombatOddsService.OddsOutcome baseline, CombatOddsService.OddsOutcome whatIf, List<String> appliedLabels) {
        boolean attackerEmpty = baseline.spec().attackerUnits().isEmpty();
        boolean defenderEmpty = baseline.spec().defenderUnits().isEmpty();
        boolean spaceCannonGauntlet = defenderEmpty
                && !attackerEmpty
                && !baseline.spec().volleySpecs().isEmpty();
        var base = baseline.result();
        var alt = whatIf.result();
        String appliedLine = whatIfAppliedLine(appliedLabels);
        if (spaceCannonGauntlet) {
            return "**Odds:** " + arrow(percent(base.attackerWinProbability()), percent(alt.attackerWinProbability()))
                    + " chance at least one of your ships survives the Space Cannon fire.\n"
                    + "**Expected survivors:** "
                    + arrow(oneDecimal(base.expectedAttackerSurvivors()), oneDecimal(alt.expectedAttackerSurvivors()))
                    + " of your ships.\n"
                    + appliedLine;
        }
        return "**Odds:** attacker wins "
                + arrow(percent(base.attackerWinProbability()), percent(alt.attackerWinProbability()))
                + ", defender wins "
                + arrow(percent(base.defenderWinProbability()), percent(alt.defenderWinProbability()))
                + ", draw " + arrow(percent(base.drawProbability()), percent(alt.drawProbability())) + ".\n"
                + "**Expected survivors:** attacker "
                + arrow(oneDecimal(base.expectedAttackerSurvivors()), oneDecimal(alt.expectedAttackerSurvivors()))
                + ", defender "
                + arrow(oneDecimal(base.expectedDefenderSurvivors()), oneDecimal(alt.expectedDefenderSurvivors()))
                + ".\n"
                + appliedLine;
    }

    /** {@code baseline → what-if}. */
    private static String arrow(String baseline, String whatIf) {
        return baseline + " → " + whatIf;
    }

    /**
     * The closing what-if applied line as a standalone string, for surfaces that compose their
     * own arrow blocks (the planner's campaign card, whose joint landing numbers come from
     * {@code CombatSimCampaignResult} rather than a {@code CombatSimResult}). Byte-identical to
     * the line the space and ground what-if blocks embed, so the wording cannot drift. Purely
     * additive (milestone-8 stage 9).
     */
    public static String renderWhatIfAppliedLine(List<String> appliedLabels) {
        return whatIfAppliedLine(appliedLabels);
    }

    /**
     * The closing reminder-text line of every what-if block, naming what was hypothetically
     * applied (elided past {@link #MAX_DISCLOSURE_LABELS} labels; {@code none} when nothing
     * applied). Shared by the space and ground what-if blocks so the wording cannot drift.
     */
    private static String whatIfAppliedLine(List<String> appliedLabels) {
        return "-# What-if applied: "
                + (appliedLabels.isEmpty() ? "none" : elideLabels(appliedLabels))
                + " (nothing is actually played).";
    }

    /**
     * The numbers block for one computation: win/draw/loss percentages and expected survivors on
     * both sides, one decimal place each.
     *
     * <p>When the defender fielded no combat units but opener volleys exist (a planet-PDS-only
     * target — the mapped spec, not the live game, is consulted), the block is reframed as the
     * chance that at least one attacking ship survives the Space Cannon fire: with no defending
     * units, "attacker wins" is exactly "some attacker ship survived". Both sides empty renders
     * the plain block without special framing.
     */
    public static String renderOddsBlock(CombatOddsService.OddsOutcome outcome) {
        boolean attackerEmpty = outcome.spec().attackerUnits().isEmpty();
        boolean defenderEmpty = outcome.spec().defenderUnits().isEmpty();
        boolean spaceCannonGauntlet =
                defenderEmpty && !attackerEmpty && !outcome.spec().volleySpecs().isEmpty();
        var result = outcome.result();
        if (spaceCannonGauntlet) {
            return "**Odds:** " + percent(result.attackerWinProbability())
                    + " chance at least one of your ships survives the Space Cannon fire (the defender has no ships to fight).\n"
                    + "**Expected survivors:** " + oneDecimal(result.expectedAttackerSurvivors()) + " of your ships.";
        }
        return "**Odds:** attacker wins " + percent(result.attackerWinProbability())
                + ", defender wins " + percent(result.defenderWinProbability())
                + ", draw " + percent(result.drawProbability()) + ".\n"
                + "**Expected survivors:** attacker " + oneDecimal(result.expectedAttackerSurvivors())
                + ", defender " + oneDecimal(result.expectedDefenderSurvivors()) + ".";
    }

    /**
     * The inputs of a ground odds block: the raw Monte Carlo tallies plus the expected number of
     * surviving <b>ground forces</b> on each side. The expectations are explicit rather than
     * read from {@link CombatSimResult#expectedAttackerSurvivors()} because ground survivor
     * histograms may include structure-fodder units (PDS mapped as zero-dice hit absorbers) —
     * survivor lines count ground forces only, never structures, so the caller supplies
     * fodder-excluded figures.
     *
     * @param result the simulation tallies (win/hold/draw splits are read from here)
     * @param expectedAttackerGroundForces expected surviving attacker ground forces (no structures)
     * @param expectedDefenderGroundForces expected surviving defender ground forces (no structures)
     */
    public record GroundOddsFigures(
            CombatSimResult result, double expectedAttackerGroundForces, double expectedDefenderGroundForces) {}

    /**
     * The numbers block for one ground computation (an invasion or a rounds-only ground combat):
     * the chance you take the planet, the chance the defenders hold it, and the
     * mutual-annihilation split, plus expected surviving ground forces per side.
     *
     * <p>Capture probability counts attacker wins only. A draw — both sides' ground forces
     * destroyed, including the repair-cap stalemate — renders as the mutual-annihilation split
     * and is explicitly not a capture: under the LRR control rules a player retains control of a
     * planet until an opponent gains it, so annihilating both sides leaves the planet in the
     * defender's hands. The split's parenthetical spells that out on the card.
     *
     * <p>Survivor figures count ground forces only — structures are never counted in survivor
     * lines, which is why {@link GroundOddsFigures} carries explicit expectations (structure
     * fodder may appear in the result's survivor histograms).
     *
     * <p>With {@code structuresOnlyDefender} — a planet defended by structures alone, so there
     * is no ground combat to win, only Space Cannon fire to survive — the block is reframed as
     * the chance at least one of your ground forces survives the Space Cannon fire: the ground
     * twin of {@link #renderOddsBlock}'s empty-defender reframe. The caller decides the flag
     * from the mapped defender (no ground forces, Space Cannon volleys present).
     */
    public static String renderGroundOddsBlock(
            GroundOddsFigures figures, String planetDisplayName, boolean structuresOnlyDefender) {
        CombatSimResult result = figures.result();
        if (structuresOnlyDefender) {
            return "**Odds:** " + percent(result.attackerWinProbability())
                    + " chance at least one of your ground forces survives the Space Cannon fire"
                    + " (no ground forces defend the planet).\n"
                    + "**Expected survivors:** " + oneDecimal(figures.expectedAttackerGroundForces())
                    + " of your ground forces.";
        }
        return "**Odds:** you take " + planetDisplayName + " " + percent(result.attackerWinProbability())
                + ", the defenders hold " + percent(result.defenderWinProbability())
                + ", mutual annihilation " + percent(result.drawProbability())
                + " (the planet is not taken — control stays with the defender).\n"
                + "**Expected ground survivors:** you " + oneDecimal(figures.expectedAttackerGroundForces())
                + ", the defenders " + oneDecimal(figures.expectedDefenderGroundForces()) + ".";
    }

    /**
     * The paired before/after ground numbers block: every figure of
     * {@link #renderGroundOddsBlock} rendered as {@code baseline → what-if}, closed by the
     * shared what-if applied line. Framing (plain vs the structures-only Space-Cannon-gauntlet
     * reframe) follows the caller-supplied flag, decided from the baseline leg's mapped defender
     * — the what-if toggles never change compositions. Keeps the {@code **Odds:** } block start
     * so message-as-state slicing that keys on the block start keeps working.
     *
     * <p>Draw semantics and the survivor-figure contract are exactly those of
     * {@link #renderGroundOddsBlock}: mutual annihilation is not a capture (control stays with
     * the defender), and expectations count ground forces only.
     */
    public static String renderGroundWhatIfOddsBlock(
            GroundOddsFigures baseline,
            GroundOddsFigures whatIf,
            String planetDisplayName,
            boolean structuresOnlyDefender,
            List<String> appliedLabels) {
        CombatSimResult base = baseline.result();
        CombatSimResult alt = whatIf.result();
        String appliedLine = whatIfAppliedLine(appliedLabels);
        if (structuresOnlyDefender) {
            return "**Odds:** " + arrow(percent(base.attackerWinProbability()), percent(alt.attackerWinProbability()))
                    + " chance at least one of your ground forces survives the Space Cannon fire"
                    + " (no ground forces defend the planet).\n"
                    + "**Expected survivors:** "
                    + arrow(
                            oneDecimal(baseline.expectedAttackerGroundForces()),
                            oneDecimal(whatIf.expectedAttackerGroundForces()))
                    + " of your ground forces.\n"
                    + appliedLine;
        }
        return "**Odds:** you take " + planetDisplayName + " "
                + arrow(percent(base.attackerWinProbability()), percent(alt.attackerWinProbability()))
                + ", the defenders hold "
                + arrow(percent(base.defenderWinProbability()), percent(alt.defenderWinProbability()))
                + ", mutual annihilation " + arrow(percent(base.drawProbability()), percent(alt.drawProbability()))
                + " (the planet is not taken — control stays with the defender).\n"
                + "**Expected ground survivors:** you "
                + arrow(
                        oneDecimal(baseline.expectedAttackerGroundForces()),
                        oneDecimal(whatIf.expectedAttackerGroundForces()))
                + ", the defenders "
                + arrow(
                        oneDecimal(baseline.expectedDefenderGroundForces()),
                        oneDecimal(whatIf.expectedDefenderGroundForces()))
                + ".\n"
                + appliedLine;
    }

    /**
     * Human-readable composition of the auto-seeded defender: unit display names with counts,
     * damaged counts flagged, e.g. {@code "2 Dreadnought I [1 damaged], 3 Fighter I"}. Sorted by
     * async id (then model id) for deterministic output; an empty side renders as {@code
     * "(none)"}. Label chrome (who is defending, where) is the caller's concern.
     */
    public static String renderDefenderLine(SimSideInput defender) {
        if (defender.unitCounts().isEmpty()) {
            return "(none)";
        }
        return defender.unitCounts().entrySet().stream()
                .sorted(Comparator.comparing((Map.Entry<UnitModel, Integer> entry) ->
                                entry.getKey().getAsyncId())
                        .thenComparing(entry -> entry.getKey().getId()))
                .map(entry -> {
                    int damaged = defender.damagedCounts().getOrDefault(entry.getKey(), 0);
                    String flag = damaged > 0 ? " [" + damaged + " damaged]" : "";
                    return entry.getValue() + " " + displayName(entry.getKey()) + flag;
                })
                .collect(Collectors.joining(", "));
    }

    /**
     * Display-name rendering of an attacker fleet, sorted by async id to line up with the
     * canonical anchor line {@code FleetLineCodec.render} emits for the same map — e.g. {@code
     * "2 Dreadnought I, 3 Fighter I"} beside {@code "2 dn, 3 ff"}. Async ids the player cannot
     * resolve to an owned unit fall back to the raw id; zero and negative counts are omitted; an
     * effectively empty fleet renders as {@code "(none)"}.
     */
    public static String renderAttackerFleetPretty(Player player, Map<String, Integer> countsByAsyncId) {
        Map<String, Integer> sorted = new TreeMap<>();
        for (Map.Entry<String, Integer> entry : countsByAsyncId.entrySet()) {
            if (entry.getValue() != null && entry.getValue() > 0) {
                sorted.put(entry.getKey(), entry.getValue());
            }
        }
        if (sorted.isEmpty()) {
            return "(none)";
        }
        return sorted.entrySet().stream()
                .map(entry -> {
                    UnitModel model = player.getPriorityUnitByAsyncID(entry.getKey(), null);
                    String name = model != null ? displayName(model) : entry.getKey();
                    return entry.getValue() + " " + name;
                })
                .collect(Collectors.joining(", "));
    }

    /** Percentage with one decimal place, e.g. {@code "72.4%"}. */
    private static String percent(double probability) {
        return String.format(Locale.US, "%.1f%%", probability * 100);
    }

    /** One-decimal fixed-point rendering, e.g. {@code "2.3"}. */
    private static String oneDecimal(double value) {
        return String.format(Locale.US, "%.1f", value);
    }

    /** The model's display name, stripped (some data entries carry trailing whitespace). */
    private static String displayName(UnitModel model) {
        return model.getName() == null ? model.getAsyncId() : model.getName().strip();
    }
}
