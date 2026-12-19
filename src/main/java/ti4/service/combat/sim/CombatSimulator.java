package ti4.service.combat.sim;

import java.util.List;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * Monte Carlo engine for TI4 space-combat rounds — Milestone 1 of docs/combat-odds/DESIGN.md,
 * extended with pre-combat opener volleys (Space Cannon Offense, Anti-Fighter Barrage) in
 * Milestone 3.
 *
 * <p>Pure Java over primitive arrays: no Game/Player/JDA references, and the only source of
 * randomness is the injected {@link RandomGenerator} (production callers should use a seeded or
 * per-request generator such as {@link java.util.SplittableRandom}; never a shared
 * {@code java.util.Random}).
 *
 * <p><b>Opener volleys:</b> when volleys are supplied ({@link #simulate(List, List, List, int,
 * RandomGenerator)}), each iteration resolves them after the per-iteration reset and before the
 * first combat round, one phase at a time in {@link SimPhase} order (Space Cannon Offense, then
 * Anti-Fighter Barrage). Within a phase, every volley of that phase first rolls from the current
 * state — so all Space Cannon volleys see the pre-opener fleets, while AFB volleys see the
 * post-Space-Cannon fleets (a destroyer killed by Space Cannon fires no AFB dice) — and only then
 * is each volley's hit total assigned to its target side, in the same order, under the volley's
 * {@link SimAssignmentPolicy} (AFB: fighters only, no sustain, kills outright; Space Cannon:
 * ships only, sustain allowed, optionally fighters-last). Excess hits are discarded. Terminal
 * scoring is unchanged: a side wiped by openers never rolls a combat die, and both sides wiped is
 * a draw.
 *
 * <p><b>Round loop:</b> each round, both sides roll all dice for their surviving units, hits are
 * counted, then hits are assigned to the opposing side (simultaneous fire: both sides' hits are
 * computed from the pre-round state before any are assigned). Assignment heuristic: Sustain
 * Damage on the highest-cost sustainers first, then destroy the cheapest units first (ties broken
 * by input order); excess hits are discarded. Destroyed units are removed and the next round
 * begins. The battle ends when at least one side has no units left; both sides eliminated in the
 * same round is a draw.
 *
 * <p><b>Dice order contract</b> (relied on by scripted-dice tests): before round 1, opener
 * volleys roll phase by phase in {@link SimPhase} order; within a phase, volleys roll in
 * input-list order, each volley's shooters in list order, each shooter rolling
 * {@link SimVolleyUnit#diceCount()} dice consecutively — except that a shooter bound to a dead
 * unit on its shooting side rolls nothing. Then, each round, the attacker's surviving units roll
 * first, in input order, each unit rolling {@link SimUnit#diceCount()} dice consecutively; then
 * the defender's units the same way. Every die is one {@code rng.nextInt(10)} call whose result
 * {@code v} represents the d10 face {@code v + 1}. Hit thresholds may vary by round — round 1
 * scores against {@link SimUnit#firstRoundHitsOn()} and later rounds against
 * {@link SimUnit#hitsOn()} — but dice counts and roll order never do. On the hooked path further
 * consumers exist, each only when its content is declared: BOMBARDMENT and SPACE_CANNON_DEFENSE
 * volley dice — the hooked opener loop resolves four phases in {@link SimPhase} order (Space
 * Cannon Offense, Anti-Fighter Barrage, Bombardment, Space Cannon Defense), so a BOMBARDMENT
 * volley's dice are consumed directly after the ANTI_FIGHTER_BARRAGE phase's assignment and a
 * SPACE_CANNON_DEFENSE volley's directly after the BOMBARDMENT phase's assignment, each phase
 * under the standard volley rules (volleys in input-list order, shooters in list order, dice
 * consecutive, inline miss-rerolls, and a shooter bound to a dead unit — e.g. an Xxcha mech
 * killed by Bombardment — rolling nothing at all); START_OF_COMBAT volley dice (rolled
 * in the start-of-combat block, after the opener phases); volley miss-rerolls
 * ({@link SimVolley#rerollMisses()}) — one die per miss, consumed inline immediately after that
 * shooter's primary dice at the shooter's own threshold, in whichever phase the volley rolls;
 * War Funding forced re-passes — in round 1, directly after the two primary rolls, the
 * attacker's War Funding re-rolling the defender's entire surviving pool (alive units in input
 * order, all dice, at the round's active thresholds) before the defender's re-rolls the
 * attacker's, each pass rolled only when the strict decision rule fires; self-miss-reroll
 * passes (SelfReroll rounds and a War Funding owner's round-1 misses) — the attacker's pass
 * before the defender's, alive units in input order, one die per current miss at the round's
 * active threshold; and Courageous to the End resolutions — exactly 2 dice each, rolled after
 * the round's assignment, attacker-side triggers before defender-side, and skipped entirely
 * (0 dice) when the resolving side's opponent is already empty. Finally, END_OF_GROUND_ROUND
 * volley dice re-consume at the end of EVERY combat round while both sides still stand: after
 * the round's assignment, its trigger drains and any Devotion resolutions, and before the
 * round's repairs, all of the phase's volleys roll from the current state — attacker-shot
 * volleys in input-list order, then defender-shot volleys in input-list order, each under the
 * standard volley rules (shooters in list order, dice consecutive, inline miss-rerolls, a
 * shooter bound to a dead unit rolling nothing) — and are then assigned in that same order, so
 * the exact dice positions repeat at every round's end for as long as the battle lasts.
 *
 * <p><b>Stalemate guard:</b> if neither side's surviving units can ever score a hit at their
 * steady-state threshold (all zero dice or hit-on 11), the battle can never end; it is scored as
 * a draw with both sides' survivors intact. This cannot occur with real TI4 units. A synthetic
 * fleet capable of hitting only in round 1 still rolls that one round before the stalemate draw
 * is declared.
 *
 * <p><b>Sim-effect hooks and the dispatch guarantee</b> (Milestone 7): {@link #simulate(List,
 * List, List, SimSideEffects, SimSideEffects, int, RandomGenerator)} accepts per-side
 * {@link SimSideEffects}. A request with no hook content — the {@link SimCombatKind#SPACE}
 * kind, both effect lists empty, both sustain
 * policies {@link SustainPolicy#RISK_DIRECT_HIT}, no unit carrying
 * {@link SimUnitTags#WIPES_SIDES_ON_DEATH}, and no hook-only volley content (the
 * START_OF_COMBAT, BOMBARDMENT, SPACE_CANNON_DEFENSE and END_OF_GROUND_ROUND phases, the
 * COMBAT_ALL and GROUND_ALL policies, or {@link SimVolley#rerollMisses()
 * miss-rerolling} shooters) — runs the legacy loop, whose dice stream and results are
 * byte-for-byte those of Milestones 1–6. Any hook
 * content dispatches to a parallel hooked loop, in which every death funnels through a single
 * {@code killUnit} (openers included; death triggers such as the Yin flagship wipe hang there)
 * and which, given no effects, produces results identical to the legacy loop for the same seed —
 * pinned by an equivalence test so the dispatch can never mask a hooked-path divergence.
 * Declared effects never consume extra randomness: the engine still only ever calls
 * {@code rng.nextInt(10)}, for the combat and volley dice alone.
 *
 * <p><b>Ground mode</b> (Milestone 8): {@link #simulate(SimCombatKind, List, List, List,
 * SimSideEffects, SimSideEffects, int, RandomGenerator)} takes a {@link SimCombatKind}; every
 * kind-less overload delegates with SPACE, and GROUND is hook content by itself, so a ground
 * battle always runs the hooked loop even with no other hook content. On GROUND, combat-round
 * and effect-hit assignment kills in the ground kill-tier order instead of plain cheapest-first
 * — everything else (the infantry class) first, then committed fighters, then
 * {@link SimUnitTags#STRUCTURE_FODDER}-tagged units, then {@link SimUnitTags#MECH}-tagged units
 * last, cheapest first (input-order ties) within each tier, with multi-tagged units resolving
 * mech before fodder before fighter — while sustain ordering, cancellation plays and the Direct
 * Hit machinery are the unchanged hooked families. Termination, victory and the survivor
 * histograms count non-fodder units only: a side whose remaining units are all
 * STRUCTURE_FODDER has lost immediately (its fodder does not keep the battle alive, and the
 * opponent need not kill it — an all-fodder side from the start loses without a die being
 * rolled), a draw is both sides' non-fodder units gone simultaneously, and the
 * {@link CombatSimResult} survivor histograms record only non-fodder survivors on either side.
 * Bombardment and Space Cannon Defense volleys carry {@link SimAssignmentPolicy#GROUND_ALL},
 * whose assignment always uses the ground tiers regardless of the battle's kind. On SPACE,
 * every order, count and die is byte-identical to Milestone 7 (the fodder tag is inert there).
 *
 * <p><b>Ground effect families</b> (Milestone 8): four hooks extend the ground mode; none
 * consumes randomness beyond the volley dice above. (1) {@link SimEffect.HitMultiplier} is a
 * post-multiply of its owner's REALIZED totals — mirroring the real bot's {@code totalHits *= 2}
 * — at two scopes. In GROUND combat rounds ({@code GROUND_COMBAT_ROUNDS} scope; inert in SPACE
 * battles), the side's realized total (primary roll, War Funding forced re-passes and
 * self-miss-reroll additions included) is multiplied AFTER the reroll pipeline and BEFORE the
 * opponent's HitReprisal add: reprisal hits are never multiplied, and reprisal triggers read the
 * pre-multiplier raw totals. On volleys ({@code BOMBARDMENT} scope), the rolled total of every
 * bombardment-class volley — the BOMBARDMENT phase and the END_OF_GROUND_ROUND phase (a Harrow
 * volley is a bombardment roll; Space Cannon Defense is not) — SHOT BY the owning side is
 * multiplied after the volley's inline rerolls, before any VolleyHitCancel spend and before
 * assignment. Multipliers in scope compose multiplicatively. (2)
 * {@link SimEffect.VolleyHitCancel}, owned by a volley's TARGET side, cancels up to its budget
 * from volleys of EXACTLY its phase before the volley's sustain/kill assignment — a per-battle
 * total spent greedy-earliest across the phase's volleys in resolution order (recurring
 * END_OF_GROUND_ROUND rounds included; the budget does not refresh). (3) Volleys in the
 * {@link SimPhase#END_OF_GROUND_ROUND} phase resolve at the end of EVERY combat round while both
 * sides still stand — after the round's trigger drains and Devotion, before the round's repairs
 * — under the ordinary phase machinery (roll all, then assign all; attacker-shot volleys before
 * defender-shot, input order within each side; dead-bound shooters silent), assigned with the
 * CURRENT round number: their sustains stamp the round, so they block that round's Duranium
 * repair and trigger SustainRetaliation like any combat-round sustain. (4)
 * {@link SimEffect.SustainRetaliation} may declare {@code triggersOnGroundVolleys}: round-0
 * sustains spent against GROUND_ALL opener volleys (Bombardment / Space Cannon Defense) then
 * also trigger it — other round-0 sustains stay silent — with the queued hits delivered through
 * the standard trigger drain immediately after that volley's assignment completes, before the
 * next volley or phase rolls. Retaliation hits delivered at round 0 are standard round-0 effect
 * hits: sustains they cause never re-trigger retaliation and their kills queue no Courageous.
 *
 * <p><b>Campaign dice order</b> (Milestone 8, {@link #simulateCampaign}): each campaign
 * iteration consumes its space leg's dice first — under exactly the contract above — and then,
 * only when the invasion gate opens (see the method javadoc), its invasion leg's dice, again
 * under the same contract. An iteration whose gate stays shut consumes ZERO invasion dice, so
 * per-iteration dice positions are fully determined by the space leg's outcome; a campaign
 * without a space leg consumes exactly a standalone invasion's stream, and a campaign whose
 * space leg has no volleys and no combat (an empty defender side) consumes no space dice at
 * all. A cross-bound bombardment-class shooter whose space-leg carrier died rolls nothing —
 * no primary dice, no rerolls — exactly like a dead bound shooter.
 *
 * <p><b>Hooked assignment families:</b> on the hooked loop, an assignment pass runs in fixed
 * order. (1) The target side's own hit-cancellation plays spend first — each Shields Holding
 * copy cancels up to 2 hits, each HitCancel play its size, greedy-earliest in effect-list order,
 * combat rounds only (never opener volleys). (2) Sustain Damage: with Non-Euclidean Shielding
 * each sustain cancels 2 hits, ceil semantics; while the opposing side has unspent Direct Hit
 * charges, immune sustainers ({@link SimUnitTags#DIRECT_HIT_IMMUNE}) spend first and
 * {@link SustainPolicy#AVOID_DIRECT_HIT} skips vulnerable sustains entirely. (3) The opposing
 * side's Direct Hit charges destroy units that sustained in this pass — non-immune only, highest
 * cost first, through the death funnel. (4) Remaining hits kill cheapest-first. The same
 * sustain/Direct-Hit core runs for Space Cannon volley assignment; Anti-Fighter Barrage targets
 * fighters, which never sustain.
 *
 * <p><b>Hooked start-of-combat block:</b> after the opener phases — and only while both sides
 * still have units, re-checked before every item because combat ends the moment a side empties —
 * the hooked loop resolves the start-of-combat family in fixed order, the attacker's effects
 * before the defender's at each step: (1) each {@link SimEffect.AssaultCannon} destroys the
 * opposing side's cheapest surviving non-fighter ship outright (no roll, no sustain, no
 * cancellation; a no-op without such a ship — composition gating is the state mapper's concern,
 * the engine effect is unconditional); (2) each {@link SimEffect.ImpulseCore} sacrifices the
 * owner's cheapest surviving sustainer, damaged ones first, and assigns 1 hit to the opponent
 * non-fighter-first through the standard sustain-capable assignment (a no-op without a
 * sustainer); (3) each {@link SimEffect.StartOfCombatHits} assigns its hits through the same
 * standard assignment; (4) volleys in the {@link SimPhase#START_OF_COMBAT} phase resolve under
 * the ordinary phase machinery (roll all, then assign all) with
 * {@link SimAssignmentPolicy#COMBAT_ALL} — the only dice the block consumes. Throughout the
 * block Sustain Damage, Non-Euclidean Shielding and Direct Hit are fully live, hit-cancellation
 * plays are never spent, and deaths funnel through {@code killUnit} (the wipe applies) but are
 * round-0 deaths that no round-scoped trigger (a later step's Courageous to the End) ever
 * counts.
 *
 * <p><b>Repair family:</b> Emergency Repairs fires once per battle at the first firing moment
 * with at least one damaged own unit — checked at combat start, after the start-of-combat block
 * (the real card's first window is the start of round 1, which also catches fleets that start
 * damaged), and at each round's end — repairing ALL damaged own units. Duranium Armor repairs
 * exactly one damaged unit that did not sustain in the current round, highest cost first,
 * unconditionally at each round's end (even a round with no incoming hits); it resolves before
 * that round end's Emergency Repairs check, so a lone damaged unit Duranium repairs does not
 * spend Emergency Repairs. Round-end effects only run while both sides still have units.
 * Because a Duranium fleet under Non-Euclidean Shielding can be genuinely unkillable, the hooked
 * while-loop additionally stops after {@link #REPAIR_ROUND_CAP} rounds and scores through the
 * ordinary terminal logic — both sides still standing is the existing stalemate draw.
 *
 * <p><b>On-death, on-sustain and end-of-round families:</b> {@link SimEffect.HitReprisal}
 * (Valkyrie Particle Weave) adds its hits to the owner's outgoing pool in any combat round whose
 * opposing RAW roll produced at least one hit — before the opponent's cancellation and
 * assignment. {@link SimEffect.SustainRetaliation} queues hits at the opponent whenever a
 * tag-matching own unit sustains in a combat round — opener and start-of-combat sustains
 * (round 0) never trigger it (a deliberate simplification of Reflective Shielding's timing),
 * unless the effect declares {@code triggersOnGroundVolleys} and the sustain was spent against
 * a GROUND_ALL opener volley (see the ground effect families above) — up to its use budget per
 * battle.
 * {@link SimEffect.CourageousToTheEnd} triggers on the FIRST own ship death caused by
 * enemy-produced kills in a combat round (assignment kills, Direct Hit, retaliation and
 * Courageous force-kills; never opener or start-of-combat deaths, self-sacrifices, or wipe
 * cascades), once per battle, recording the dead ship's steady hit threshold. Queued triggers
 * resolve after the round's assignment in waves — the attacker's side first, its Courageous
 * before its accumulated retaliation hits, then the defender's — repeating until quiet, so
 * chains (a retaliation hit causing a sustain that feeds Direct Hit, a force-kill hitting a wipe
 * unit) stay iterative and bounded by the once/use budgets. A Courageous resolution rolls
 * exactly 2 dice at the recorded threshold — or none when the opponent is already empty, keeping
 * dice consumption deterministic — and each hit force-destroys the opponent's cheapest alive
 * ship through the funnel: no sustain, no cancellation ("must destroy"). Retaliation hits
 * resolve through the standard sustain-capable assignment with no cancellation spend (real
 * Shields Holding could cancel them — an accepted divergence). Then, while both sides still
 * stand, {@link SimEffect.Devotion} sacrifices the owner's cheapest alive
 * {@link SimUnitTags#DEVOTION_FODDER} unit (a self-sacrifice: it never triggers the owner's own
 * Courageous, though a wipe tag still applies) for one standard-assignment hit at the opponent —
 * attacker's Devotion before defender's, each followed by a trigger drain — and repairs close
 * the round.
 *
 * <p><b>Reroll family:</b> {@link SimEffect.SelfReroll} gives its side a miss-reroll pass in
 * combat rounds 1..n (front-loaded, keyed on the round number — no carryover; multiple effects'
 * round counts add): after both sides' primary rolls, and after any War Funding forced
 * re-passes, the side rerolls one die per current miss — alive units in input order, at the
 * round's active threshold per unit (round 1 rerolls at the first-round thresholds) — the
 * attacker's pass before the defender's. {@link SimEffect.WarFunding} resolves in round 1 only,
 * once per battle, the attacker's before the defender's: iff the opponent's realized primary
 * hit total STRICTLY exceeded its pool expectation — the exact integer rule
 * {@code 10 * realizedHits > sum over alive units of dice_i * (11 - hitsOn_i)}, evaluated at
 * the round's active thresholds — the opponent's entire surviving pool is re-rolled as a
 * complete second primary pass (all dice, not just hits or misses), REPLACING the realized
 * total; equality means no re-pass. The owner's own round-1 misses are rerolled either way,
 * riding the self-reroll pass slot, so a side holding both War Funding and SelfReroll still
 * rerolls its round-1 misses exactly once. Per-die reroll cap: a side's effects never reroll
 * the same die twice in one round — the miss-reroll pass consumes exactly the misses of that
 * side's most recent full-pool roll this round, so after a forced re-pass the re-passed dice's
 * fresh misses are the eligible ones (the discarded first pass's dice no longer exist). On
 * volleys, {@link SimVolley#rerollMisses()} rerolls each shooter's missed dice once, inline
 * immediately after that shooter's primary dice at the shooter's threshold (the Jol-Nar
 * commander family); dead-bound-shooter rules are unchanged — a silenced shooter rolls neither
 * primary dice nor rerolls.
 *
 * <p><b>Performance:</b> per-iteration state is a pair of small {@code int[]} hit-point arrays
 * reset with {@link System#arraycopy}, plus one preallocated per-volley hit buffer; nothing
 * heavyweight is cloned per iteration (see the Performance section of the design doc).
 */
public final class CombatSimulator {

    /**
     * The phases the legacy opener loop resolves, in order — frozen at the two Milestone-3
     * phases. {@link SimPhase#START_OF_COMBAT}, {@link SimPhase#BOMBARDMENT},
     * {@link SimPhase#SPACE_CANNON_DEFENSE} and {@link SimPhase#END_OF_GROUND_ROUND} are
     * deliberately absent: their volleys are hook content, and {@code volleysHaveHookContent}
     * guarantees they can never reach the legacy loop (which would silently drop them). The
     * hooked loop iterates {@link #HOOKED_OPENER_PHASES} instead.
     */
    private static final SimPhase[] OPENER_PHASES = {SimPhase.SPACE_CANNON_OFFENSE, SimPhase.ANTI_FIGHTER_BARRAGE};

    /**
     * The phases the hooked opener loop resolves, in order: the legacy two plus the Milestone-8
     * invasion phases. {@link SimPhase#START_OF_COMBAT} stays separately resolved by the
     * start-of-combat block, exactly as before, and {@link SimPhase#END_OF_GROUND_ROUND} is not
     * an opener at all — the hooked round loop resolves its volleys at the end of every combat
     * round (see {@code resolveEndOfRoundVolleys}). For a request without BOMBARDMENT or
     * SPACE_CANNON_DEFENSE volleys the two extra phases are no-ops that touch no state and
     * consume no dice, keeping the hooked loop byte-identical to the legacy loop for space
     * requests (the equivalence pin).
     */
    private static final SimPhase[] HOOKED_OPENER_PHASES = {
        SimPhase.SPACE_CANNON_OFFENSE,
        SimPhase.ANTI_FIGHTER_BARRAGE,
        SimPhase.BOMBARDMENT,
        SimPhase.SPACE_CANNON_DEFENSE
    };

    /**
     * Hooked-loop-only bound on combat rounds: a repair-family fleet can be genuinely unkillable
     * (Duranium Armor under Non-Euclidean Shielding out-repairs an opponent capped at 2 hits per
     * round), so the hooked while-loop also stops once this many rounds have been fought and
     * scores the battle through the ordinary terminal logic — both sides still standing is the
     * existing stalemate draw. Unreachable in practice for fleets without repair effects; the
     * legacy loop (which can carry no repair effects by construction) stays uncapped and
     * byte-identical to Milestones 1-6.
     */
    static final int REPAIR_ROUND_CAP = 200;

    private CombatSimulator() {}

    /** Simulates a battle with no opener volleys; see the 5-argument overload. */
    public static CombatSimResult simulate(
            List<SimUnit> attackerUnits, List<SimUnit> defenderUnits, int iterations, RandomGenerator rng) {
        return simulate(attackerUnits, defenderUnits, List.of(), iterations, rng);
    }

    /** Simulates a battle with no sim-effect hooks; see the 7-argument overload. */
    public static CombatSimResult simulate(
            List<SimUnit> attackerUnits,
            List<SimUnit> defenderUnits,
            List<SimVolley> openerVolleys,
            int iterations,
            RandomGenerator rng) {
        return simulate(
                attackerUnits, defenderUnits, openerVolleys, SimSideEffects.NONE, SimSideEffects.NONE, iterations, rng);
    }

    /**
     * Simulates a space combat ({@link SimCombatKind#SPACE}); see the kind-taking overload for
     * the full contract. Every pre-Milestone-8 call site lands here (or on a smaller delegate),
     * so all existing callers are signature- and behavior-stable.
     */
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

    /**
     * Simulates {@code iterations} independent battles between the two fleets, resolving
     * {@code openerVolleys} before the combat rounds of every iteration (see the class javadoc
     * for phase ordering and the dice-order contract) and applying each side's sim-effect hooks.
     *
     * <p>A request with no hook content runs the legacy loop, otherwise the hooked loop — see
     * the class javadoc's dispatch guarantee for what counts as hook content. A
     * {@link SimCombatKind#GROUND} request is hook content by itself and always runs hooked
     * (see the class javadoc's ground-mode contract).
     *
     * @param kind the combat arena; GROUND enables the ground kill tiers and non-fodder
     *     termination, SPACE is the Milestones 1–7 engine exactly
     * @param attackerUnits attacking units (may be empty; the defender then wins outright)
     * @param defenderUnits defending units (may be empty; the attacker then wins outright)
     * @param openerVolleys pre-combat volleys; bound shooter indices must fit the shooting side's
     *     unit list
     * @param attackerEffects the attacker's sim-effect hooks ({@link SimSideEffects#NONE} for
     *     none)
     * @param defenderEffects the defender's sim-effect hooks ({@link SimSideEffects#NONE} for
     *     none)
     * @param iterations number of Monte Carlo iterations (> 0)
     * @param rng injected randomness; the engine only ever calls {@code rng.nextInt(10)}
     */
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

    /**
     * Whether the request carries any content only the hooked loop can honor. The predicate must
     * name every hook trigger exhaustively — a miss here would silently drop an effect, which the
     * hooked-with-no-effects equivalence test cannot catch. Current terms: the
     * {@link SimCombatKind#GROUND} kind (ground kill tiers and non-fodder termination exist only
     * on the hooked loop), a non-empty effect list or non-default {@link SustainPolicy} on
     * either side, a unit tag that is behavior by itself, or hook-only volley content
     * ({@link #volleysHaveHookContent(List)}: the START_OF_COMBAT, BOMBARDMENT and
     * SPACE_CANNON_DEFENSE phases, the COMBAT_ALL and GROUND_ALL policies, and miss-rerolling
     * shooters).
     */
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

    /**
     * Tags that are engine behavior on their own, with no declared effect: only
     * {@link SimUnitTags#WIPES_SIDES_ON_DEATH}. The other tags (Direct Hit immunity, Devotion
     * fodder, mech) are inert metadata read by effects, so they never force the hooked loop by
     * themselves.
     */
    private static boolean unitsHaveHookContent(List<SimUnit> units) {
        for (SimUnit unit : units) {
            if ((unit.tags() & SimUnitTags.WIPES_SIDES_ON_DEATH) != 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Volley content only the hooked loop can honor: a volley in the
     * {@link SimPhase#START_OF_COMBAT}, {@link SimPhase#BOMBARDMENT},
     * {@link SimPhase#SPACE_CANNON_DEFENSE} or {@link SimPhase#END_OF_GROUND_ROUND} phase (the
     * legacy opener loop resolves only the two {@link #OPENER_PHASES} and the legacy round loop
     * knows nothing of end-of-round volleys — either would silently drop the volley), one
     * carrying the {@link SimAssignmentPolicy#COMBAT_ALL} or
     * {@link SimAssignmentPolicy#GROUND_ALL} policy in any phase (the legacy assignment switch
     * cannot map either), or one whose shooters reroll their misses
     * ({@link SimVolley#rerollMisses()} — the legacy volley roller never rerolls, so it would
     * silently drop the reroll dice).
     */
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

    /**
     * The pre-Milestone-7 engine loop, textually untouched: for a given seed, its dice stream and
     * results are the byte-for-byte compatibility baseline for every request without hook
     * content. Never extend it — hook behavior belongs in
     * {@link #simulateHooked(List, List, List, SimSideEffects, SimSideEffects, int,
     * RandomGenerator)}.
     */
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

            // Round 1 rolls against the first-round thresholds, later rounds against the steady
            // ones. The continuation check stays keyed on the steady-threshold hitters (stalemate
            // detection), except that round 1 is also rolled when only first-round-capable dice
            // exist — such a battle rolls its one round and then ends as a stalemate draw.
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
                draws++; // stalemate: neither side can ever hit
            }
            attackerSurvivorCounts[attacker.alive()]++;
            defenderSurvivorCounts[defender.alive()]++;
        }

        return new CombatSimResult(
                iterations, attackerWins, defenderWins, draws, attackerSurvivorCounts, defenderSurvivorCounts);
    }

    /**
     * {@link SimCombatKind#SPACE} entry to the hooked loop, kept package-private so the
     * hooked-equivalence test can force the hooked loop directly: with
     * {@link SimSideEffects#NONE} on both sides it must produce results identical to the legacy
     * loop for the same seed. Without that reachability, the {@code hasHookContent} dispatch
     * could mask a hooked-path divergence (no-effects requests would simply never reach it).
     */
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

    /**
     * The hooked engine loop: a structural copy of {@link #simulateLegacy(List, List, List, int,
     * RandomGenerator)} whose every death goes through the {@link SideState#killUnit(int)}
     * funnel (openers included) so death-triggered effects have a single hang point, whose hit
     * assignment carries each side's effect state, and whose opener loop resolves the full
     * {@link #HOOKED_OPENER_PHASES}. The {@code kind} keys the ground machinery (see the class
     * javadoc's ground-mode contract): on GROUND, continuation, terminal scoring and the
     * survivor histograms read {@link SideState#combatAlive()} — non-fodder units only — and
     * combat-round assignment kills in the ground tiers. On SPACE, {@code combatAlive()} is the
     * plain alive count and every order matches the legacy loop, so with
     * {@link SimSideEffects#NONE} on both sides this loop produces results identical to the
     * legacy loop for the same seed — pinned by the hooked-equivalence test.
     */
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

        // Opener volleys and the start-of-combat block assign at round 0; combat rounds count
        // from 1 (lastSustainRound's basis). Assignment-pass ids increase monotonically across
        // the whole call and never repeat, so a stale lastSustainPass stamp from an earlier
        // iteration can never match a current pass.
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

            // Terminal scoring and the survivor histograms read combatAlive(): on SPACE the
            // plain alive count (legacy-identical), on GROUND non-fodder units only — a side
            // whose remaining units are all fodder has lost, both sides' non-fodder gone is a
            // draw, and surviving fodder is never counted as a survivor.
            if (attacker.combatAlive() == 0 && defender.combatAlive() == 0) {
                draws++;
            } else if (defender.combatAlive() == 0) {
                attackerWins++;
            } else if (attacker.combatAlive() == 0) {
                defenderWins++;
            } else {
                draws++; // stalemate (or the repair-family round cap): neither side will ever fall
            }
            attackerSurvivorCounts[attacker.combatAlive()]++;
            defenderSurvivorCounts[defender.combatAlive()]++;
        }

        return new CombatSimResult(
                iterations, attackerWins, defenderWins, draws, attackerSurvivorCounts, defenderSurvivorCounts);
    }

    /**
     * One hooked battle iteration, extracted verbatim from the {@link #simulateHooked} loop so
     * the campaign runner ({@link #simulateCampaign}) can chain two battles inside a single
     * iteration: per-iteration reset, the {@link #HOOKED_OPENER_PHASES} opener loop, the
     * start-of-combat block, the Emergency Repairs combat-start check, and the combat rounds.
     * Terminal classification is the caller's job — the outcome is read from the two
     * {@link SideState}s' {@code combatAlive()} counts, which this method leaves at their
     * end-of-battle values (and which stay readable until the next {@code runIteration} on the
     * same states resets them — the campaign runner's cross-battle binding relies on exactly
     * that). Dice consumption and resolution order are byte-identical to the pre-extraction
     * loop body, pinned by the hooked-equivalence test and every scripted suite.
     */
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
        // The Emergency Repairs combat-start check: the real card's first window is the
        // start of round 1, after every start-of-combat ability has resolved.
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
            // War Funding (round 1 only, the attacker's before the defender's): iff the
            // opponent's realized primary total STRICTLY beat its pool expectation — the
            // exact integer rule, at the round's active thresholds — the opponent's entire
            // surviving pool is re-rolled as a second primary pass, REPLACING the realized
            // total (and re-recording the misses, which that side's own reroll pass below
            // may then reroll: the first pass's dice no longer exist).
            if (firstRound) {
                if (attacker.effects.warFunding && 10 * defenderHits > defender.rollExpectationTimesTen(true)) {
                    defenderHits = defender.rollHitsHooked(rng, true);
                }
                if (defender.effects.warFunding && 10 * attackerHits > attacker.rollExpectationTimesTen(true)) {
                    attackerHits = attacker.rollHitsHooked(rng, true);
                }
            }
            // Self-miss-reroll passes (SelfReroll's front-loaded rounds 1..n; a War Funding
            // owner's round-1 misses ride the same pass, so a side holding both still
            // rerolls each die at most once): the attacker's pass before the defender's,
            // alive units in input order, one die per current miss at the round's active
            // threshold.
            if ((firstRound && attacker.effects.warFunding) || round <= attacker.effects.selfRerollRounds) {
                attackerHits += attacker.rerollMissesPass(rng, firstRound);
            }
            if ((firstRound && defender.effects.warFunding) || round <= defender.effects.selfRerollRounds) {
                defenderHits += defender.rerollMissesPass(rng, firstRound);
            }
            // HitMultiplier (GROUND_COMBAT_ROUNDS scope; GROUND battles only): the realized
            // round total — primary + forced re-passes + self-miss-reroll additions — is
            // post-multiplied here, at the end of the reroll pipeline and before the
            // opponent's reprisal add.
            int attackerRealized = attackerHits;
            int defenderRealized = defenderHits;
            if (kind == SimCombatKind.GROUND) {
                attackerRealized *= attacker.effects.roundHitMultiplier;
                defenderRealized *= defender.effects.roundHitMultiplier;
            }
            // HitReprisal (Valkyrie): a side whose opponent's RAW roll produced any hits
            // adds its reprisal hits to its own outgoing pool, before the opponent's
            // cancellation and assignment. The trigger reads the PRE-multiplier raw totals,
            // and the reprisal hits themselves are never multiplied.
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

    /**
     * Simulates a full space-then-ground campaign (Milestone 8, decision 6): {@code iterations}
     * independent runs in which each iteration first fights the campaign's space leg and then —
     * when the invasion gate opens — the invasion leg, from ONE consistent sample, so the
     * planet-taken probability is the joint probability over both battles.
     *
     * <p><b>The invasion gate.</b> Per iteration the invasion runs iff:
     *
     * <ul>
     *   <li>the campaign has no space leg ({@link SimCampaignSpec#spaceSpec()} is null — the
     *       pure-invasion degenerate form, exactly equivalent to simulating the invasion spec
     *       alone), or
     *   <li>the space leg is uncontested ({@link SimCampaignSpec#spaceContested()} false: the
     *       space defender side has no units). The leg still resolves — its volleys (a Space
     *       Cannon gauntlet) roll real dice and their casualties silence cross-bound bombarders
     *       — but with no enemy ships there is no space battle to lose, so the landing always
     *       proceeds (the staged ground forces land even if every transport died: the planner's
     *       standing no-legality doctrine), or
     *   <li>the contested space leg ended in an attacker win: the defender's ships all destroyed
     *       with at least one attacker unit surviving. A space loss, mutual annihilation or
     *       stalemate draw leaves the space area denied — the planet is not taken and the
     *       invasion consumes <b>zero</b> dice that iteration (the dice-order contract above).
     * </ul>
     *
     * <p><b>Cross-battle binding.</b> The invasion's bombardment-class volleys may carry a
     * cross-binding ({@link SimCampaignSpec#invasionVolleyCrossBindings()}): each bound shooter
     * references one unit of the SPACE leg's attacker side and rolls nothing — no primary dice,
     * no rerolls — in any iteration where that unit did not survive the space leg, so surviving
     * ships scale the bombardment (and Harrow) dice organically. This is a separate construct
     * from {@link SimVolleyUnit#boundUnitIndex()}, which keeps binding shooters within the
     * invasion's own sides (the Space Cannon Defence rule) exactly as in a standalone invasion.
     * Without a space leg every cross-binding is inert (shooters fire at full strength).
     *
     * <p><b>Classification.</b> Space-leg outcomes tally exactly like a standalone battle
     * (attacker win / defender win / draw, with the stalemate fold). Jointly, an iteration is
     * {@code planetsTaken} iff the gate opened AND the invasion's ground battle was an attacker
     * win; otherwise it is one of the honest not-taken splits: {@code spaceNotWon} (the gate
     * never opened), {@code groundLosses} (the defenders' ground forces prevailed), or
     * {@code groundMutualAnnihilations} (the ground battle's draw — mutual annihilation or the
     * repair-cap stalemate — which leaves the planet with the defender under the LRR control
     * rules). Survivor histograms are recorded per leg; the ground histograms count only
     * iterations whose invasion ran (see {@link CombatSimCampaignResult}).
     *
     * @param spec the campaign: space spec (nullable), invasion spec, cross-binding table
     * @param iterations number of Monte Carlo iterations (> 0)
     * @param rng injected randomness; the engine only ever calls {@code rng.nextInt(10)}
     */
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
                    spaceDraws++; // stalemate: neither side will ever fall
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
                groundMutualAnnihilations++; // both fell together, or the repair-cap stalemate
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

    /**
     * One campaign leg's engine state, built once per {@link #simulateCampaign} call: the two
     * {@link SideState}s, the leg's {@link VolleyState}s (with the invasion leg's cross-battle
     * bindings threaded into the bombardment-class volleys), and the precomputed loop inputs
     * {@link #runIteration} needs. Its own {@link PassCounter} spans every iteration of the
     * leg, preserving the never-repeating pass-id guarantee for its side states.
     */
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

        /**
         * Builds one leg from a mapped battle spec. {@code crossSide}/{@code crossBindings}
         * thread the campaign's cross-battle binding into the leg's volleys ({@code null} for
         * the space leg and for a campaign without a space leg, where every binding is inert):
         * a volley whose binding entry is non-empty gets the cross-binding {@link VolleyState}
         * constructor, everything else the ordinary one.
         */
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

    /**
     * The hooked loop's start-of-combat block, in fixed order — Assault Cannon, then Impulse
     * Core, then injected StartOfCombatHits, then the START_OF_COMBAT volley phase — with the
     * attacker's effects resolving before the defender's at each step, and every item resolving
     * only while both sides still have units (combat ends the moment a side empties; in
     * particular an Impulse Core never sacrifices into an already-won battle). All assignments
     * here are round-0 passes: fully sustain-capable (Non-Euclidean and Direct Hit live), no
     * hit-cancellation plays, deaths through the funnel — round-0 deaths that no round-scoped
     * trigger ever counts. Only the START_OF_COMBAT volleys consume dice.
     */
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

    /**
     * The bombardment-class volley phases — the real bombardment roll windows: the opener
     * {@link SimPhase#BOMBARDMENT} phase and the recurring {@link SimPhase#END_OF_GROUND_ROUND}
     * phase (a Harrow volley IS a bombardment roll re-made at each round's end, so
     * bombardment-scoped hit multipliers apply to it too). Space Cannon Defense is space-cannon
     * fire, not bombardment, and is never in the class.
     */
    private static boolean isBombardmentClass(SimPhase phase) {
        return phase == SimPhase.BOMBARDMENT || phase == SimPhase.END_OF_GROUND_ROUND;
    }

    /**
     * Assigns one hooked volley's rolled hits, applying the volley-scoped effect slots between
     * the roll and the assignment, in fixed order: (1) the shooting side's bombardment-scoped
     * {@link SimEffect.HitMultiplier}s multiply the rolled total when the volley's phase is
     * bombardment-class ({@link #isBombardmentClass(SimPhase)}); (2) the target side's
     * {@link SimEffect.VolleyHitCancel} budgets for EXACTLY this phase spend greedy-earliest;
     * (3) the remainder assigns under the volley's policy at {@code round} ({@code 0} for
     * opener and start-of-combat volleys, the current round for END_OF_GROUND_ROUND volleys).
     * (4) If the assignment queued retaliation on the target side — a round-0 GROUND_ALL
     * sustain under a {@code triggersOnGroundVolleys} SustainRetaliation, or an
     * END_OF_GROUND_ROUND sustain under the ordinary combat-round rule — the standard trigger
     * drain delivers it immediately, before the next volley or phase resolves. For every
     * pre-Milestone-8 request all four slots are no-ops and this is exactly the plain
     * {@code assignVolleyHitsHooked} call.
     */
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

    /**
     * Precomputed resolution order of the {@link SimPhase#END_OF_GROUND_ROUND} volleys:
     * attacker-shot volleys (those targeting the defender) in input-list order, then
     * defender-shot volleys in input-list order. Empty for requests without the phase, which
     * keeps the round loop's end-of-round step a length-0 no-op.
     */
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

    /**
     * Resolves the {@link SimPhase#END_OF_GROUND_ROUND} volleys (Harrow) at the end of one
     * combat round — called after the round's assignment, trigger drains and Devotion, and
     * before the round's repairs, only while both sides still stand. Ordinary phase machinery:
     * every volley of the phase first rolls from the current state in {@code order}
     * (attacker-shot before defender-shot, input order within each side; a shooter bound to a
     * dead unit rolls nothing), then each assigns in the same order through
     * {@link #assignHookedVolley}, with the CURRENT round number — so its sustains stamp
     * {@code lastSustainRound}, blocking that round's Duranium repair and triggering
     * SustainRetaliation like any combat-round sustain. Volley kills are volley kills: they
     * never queue Courageous to the End.
     */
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

    /**
     * Whether the battle is still live — keyed on {@link SideState#combatAlive()}, so on GROUND
     * a side reduced to fodder-only counts as fallen (combat ends without its fodder being
     * killed); on SPACE this is the plain alive check, unchanged.
     */
    private static boolean bothAlive(SideState attacker, SideState defender) {
        return attacker.combatAlive() > 0 && defender.combatAlive() > 0;
    }

    /**
     * Drains the queued post-assignment triggers in waves — the attacker's side first, its
     * Courageous resolution before its accumulated retaliation hits, then the defender's —
     * repeating while any wave made progress, so chains (a retaliation hit causing a sustain
     * that queues more retaliation, a Courageous force-kill queueing the victim's Courageous)
     * resolve iteratively. Termination is guaranteed: every queueing consumes a once-per-battle
     * flag or a retaliation use. Retaliation hits queued by one side between waves accumulate
     * and resolve as a single standard-assignment pass. Triggers resolve even when their owner
     * has since died (the sustain or death that queued them did happen); a Courageous whose
     * opponent is empty skips its dice entirely.
     */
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

    /**
     * End-of-round Devotion, before repairs: each side with the effect — the attacker first —
     * sacrifices its cheapest alive {@link SimUnitTags#DEVOTION_FODDER} unit (a self-sacrifice
     * through the funnel: the wipe tag applies, the owner's own Courageous never triggers) and
     * assigns one standard sustain-capable hit at the opponent, followed by a trigger drain so
     * the hit's consequences (a sustain queueing retaliation, a kill queueing the opponent's
     * Courageous) chain normally. A side without an alive fodder unit does nothing, and combat
     * ending mid-sequence stops it.
     */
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

    /**
     * Monotonic assignment-pass id source for one hooked {@link #simulate} call: ids start at 1
     * and never repeat or reset across iterations, so a stale {@code lastSustainPass} stamp can
     * never match a current pass.
     */
    private static final class PassCounter {
        private int value;

        int next() {
            return ++value;
        }
    }

    /**
     * Immutable per-battle state for one opener volley, backed by primitive arrays and built once
     * per {@link #simulate} call — the per-iteration variation (dead bound shooters skipping
     * their rolls) is read live from the shooting {@link SideState}. Package-private so
     * same-package tests can exercise it directly.
     */
    static final class VolleyState {
        private final SimPhase phase;
        private final SimAssignmentPolicy policy;
        private final boolean rerollMisses; // hook content: only the hooked roller honors it
        private final SideState shooterSide; // the side opposing the target, owning bound shooters
        private final SideState targetSide;
        private final int[] diceCount;
        private final int[] hitThreshold; // rng.nextInt(10) >= hitThreshold scores a hit
        private final int[] boundIndex; // index into shooterSide's units, or -1 for unbound
        // Campaign cross-battle binding (see simulateCampaign): shooter i is silenced when
        // crossSide's unit crossBoundIndex[i] is dead. Both null outside a campaign's invasion
        // leg — the ordinary constructor never sets them, so every pre-campaign volley behaves
        // byte-identically.
        private final SideState crossSide;
        private final int[] crossBoundIndex;

        VolleyState(SimVolley volley, SideState attacker, SideState defender) {
            this(volley, attacker, defender, null, null);
        }

        /**
         * Campaign-leg constructor: additionally binds each shooter across battles to a unit of
         * {@code crossSide} (the space leg's attacker side; {@code crossBoundIndex[i] = -1} for
         * an uncross-bound shooter). Only the hooked roller reads the cross-binding — a campaign
         * leg always rolls hooked.
         */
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

        /**
         * Rolls the volley's dice from the current state, shooters in list order; a shooter
         * bound to a dead unit rolls nothing. Returns the number of hits.
         */
        int rollHits(RandomGenerator rng) {
            int hits = 0;
            for (int i = 0; i < diceCount.length; i++) {
                if (boundIndex[i] >= 0 && shooterSide.hp(boundIndex[i]) <= 0) {
                    continue; // the unit carrying this shooter's ability died earlier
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

        /**
         * Hooked-path variant of {@link #rollHits(RandomGenerator)}: byte-identical dice
         * consumption for a volley without miss-rerolls, and with
         * {@link SimVolley#rerollMisses()} each shooter's missed dice are rerolled once — one
         * die per miss, consumed inline immediately after that shooter's primary dice, at the
         * shooter's own threshold — before the next shooter rolls (mirroring the real Jol-Nar
         * reroll, which rerolls each unit group's misses before the next group rolls). A
         * shooter bound to a dead unit rolls nothing at all: no primary dice, no rerolls — and
         * neither does a campaign cross-bound shooter whose space-leg carrier did not survive
         * the space battle.
         */
        int rollHitsHooked(RandomGenerator rng) {
            int hits = 0;
            for (int i = 0; i < diceCount.length; i++) {
                if (boundIndex[i] >= 0 && shooterSide.hp(boundIndex[i]) <= 0) {
                    continue; // the unit carrying this shooter's ability died earlier
                }
                if (crossBoundIndex != null && crossBoundIndex[i] >= 0 && crossSide.hp(crossBoundIndex[i]) <= 0) {
                    continue; // the cross-bound space-leg carrier died in the space battle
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

    /**
     * The engine-facing view of one side's {@link SimSideEffects} on the hooked path: every
     * effect family's parameters parsed once per {@link #simulate} call (the parse switch is
     * exhaustive over the sealed {@link SimEffect} vocabulary), plus their per-iteration
     * mutable counters ({@link #reset()} restores those between iterations).
     */
    static final class EffectState {
        private final SustainPolicy sustainPolicy;
        private final boolean nonEuclidean;

        /**
         * Hit-cancellation plays in effect-list order: each {@link SimEffect.ShieldsHolding}
         * copy is one play of capacity 2, each {@link SimEffect.HitCancel} one play of its size.
         * Spent greedy-earliest — a play is consumed in the first combat-round assignment pass
         * with at least one hit still incoming, cancels up to its capacity, and any unused
         * capacity is wasted. Never spent on opener volleys (combat-round cards).
         */
        private final int[] cancelPlayCapacities;

        private final int baseDirectHitCharges;

        // Start-of-combat family: each entry fires once per iteration, at combat start, in the
        // block's fixed order (Assault Cannon, Impulse Core, then the injected hits in
        // declaration order) — no per-iteration counters needed.
        private final int assaultCannons;
        private final int impulseCores;
        private final int[] startOfCombatHitCounts;
        private final boolean[] startOfCombatNonFighterFirst;

        // Repair family.
        private final boolean duraniumArmor;
        private final boolean emergencyRepairs;

        // On-death / on-sustain / end-of-round families.
        private final boolean courageous;
        private final int reprisalHits; // summed over HitReprisal effects
        private final boolean devotion;
        private final int[] retaliationHitsPerTrigger; // SustainRetaliation effects, declaration order
        private final int[] retaliationMaxUses;
        private final int[] retaliationTagMasks;
        private final boolean[] retaliationTriggersOnGroundVolleys;

        // Reroll family. Both are keyed on the round number alone (SelfReroll's budget is the
        // front-loaded rounds 1..n, War Funding is round-1-only), so neither needs a
        // per-iteration counter.
        private final int selfRerollRounds; // summed over SelfReroll effects
        private final boolean warFunding;

        // Ground family (Milestone 8). The multipliers are the products of this side's
        // HitMultiplier factors per scope (1 = none): roundHitMultiplier post-multiplies the
        // side's realized combat-round totals in GROUND battles, bombardmentHitMultiplier the
        // rolled totals of bombardment-class volleys this side shoots. The volley-cancel arrays
        // hold this side's VolleyHitCancel budgets in declaration order, each matched exactly
        // against a targeting volley's phase and spent greedy-earliest across that phase's
        // volleys, once per battle in total.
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

        /**
         * Restores the per-iteration counters (cancellation plays, Direct Hit charges, the
         * Emergency Repairs and Courageous once-per-battle plays, retaliation use budgets,
         * volley-cancel budgets).
         */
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

        /**
         * Hits this side's SustainRetaliation effects queue for one triggering sustain by a
         * unit carrying {@code unitTags}: every effect with budget left whose tag mask matches
         * (mask 0 matches any unit) triggers, spending one use each. For a round-0 sustain
         * against a GROUND_ALL volley ({@code groundVolleyTrigger}), only effects declaring
         * {@code triggersOnGroundVolleys} participate; combat-round sustains trigger every
         * matching effect as always.
         */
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

        /**
         * Spends this side's {@link SimEffect.VolleyHitCancel} budgets against one volley of
         * {@code phase} targeting this side: effects whose phase matches EXACTLY cancel in
         * declaration order, each draining its per-battle budget greedy-earliest (partial
         * spends carry the remainder to later volleys of the phase; nothing ever refreshes
         * within a battle). Returns the hits remaining.
         */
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

        /** Whether the start-of-combat block has anything of this side's to resolve. */
        boolean hasStartOfCombatContent() {
            return assaultCannons > 0 || impulseCores > 0 || startOfCombatHitCounts.length > 0;
        }

        /** Consumes cancellation plays against {@code hits}; returns the hits remaining. */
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

    /**
     * Mutable per-battle state for one side, backed by primitive arrays. Built once per
     * {@link #simulate} call; {@link #reset()} restores full strength between iterations with a
     * single array copy. Package-private so same-package tests can exercise the hit-assignment
     * heuristic directly.
     */
    static final class SideState {
        private static final int[] NO_SUSTAIN = new int[0];

        private final int[] diceCount; // dice per unit, input order
        private final int[] hitThreshold; // steady state (rounds >= 2): rng.nextInt(10) >= hitThreshold scores a hit
        private final int[] firstRoundHitThreshold; // same encoding, rolled in round 1 only
        private final boolean[] canEverHit; // at the steady threshold — the stalemate-detection basis
        private final boolean[] canHitFirstRound;
        private final int[] baseHp; // 2 for undamaged sustainers, 1 otherwise (pre-damaged sustain is spent)
        private final int[] sustainOrder; // sustainer indices, highest cost first
        private final int[] killOrder; // all indices, cheapest first
        private final int[] afbKillOrder; // fighters only, cheapest first
        private final int[] scoSustainOrder; // ship sustainers only, highest cost first (mechs never sustain vs SCO)
        private final int[] scoKillOrder; // ships only, cheapest first
        private final int[] scoKillOrderFightersLast; // non-fighter ships cheapest-first, then fighters cheapest-first
        private final int baseHitters;
        private final int baseFirstRoundHitters;

        private final int[] hp;
        private int alive;
        private int hitters;
        private int firstRoundHitters;

        // Hooked-loop-only state (see simulateHooked); all null on the legacy path.
        private final int[] tags; // SimUnitTags bits, input order
        private final boolean[] isShip; // Courageous triggers on ship deaths only
        private final boolean[] isSustainer; // damaged <=> isSustainer[i] && hp[i] == 1, given startsDamaged seeding
        private final int[] lastSustainRound; // sim round of the unit's most recent sustain; -1 = never
        private final int[] lastSustainPass; // assignment-pass id of the most recent sustain; pass ids never repeat
        private final int[] sustainOrderImmune; // Direct-Hit-immune sustainers, highest cost first
        private final int[] sustainOrderVulnerable; // Direct-Hit-vulnerable sustainers, highest cost first
        private final int[] scoSustainOrderImmune; // ship subsets of the same partitions, for Space Cannon
        private final int[] scoSustainOrderVulnerable;
        private final int[] nonFighterShipKillOrder; // non-fighter ships, cheapest first (Assault Cannon victims)
        private final int[] killOrderNonFightersFirst; // all units: non-fighters cheapest-first, then fighters
        private final int[] sustainerKillOrder; // sustainers only, cheapest first (Impulse Core sacrifices)
        // Ground machinery (Milestone 8). groundKillOrder is the bot's ground kill tiers —
        // infantry class, then fighters, then structure fodder, then mechs, cheapest first
        // within each tier — and GROUND_ALL volley assignment always uses it, whatever the
        // battle's kind. The round* orders key combat-round and effect-hit kills on the kind:
        // on GROUND both are the ground tiers (nonFighterFirst is a space concept the tiers
        // subsume), on SPACE they alias killOrder / killOrderNonFightersFirst byte-identically.
        private final int[] groundKillOrder;
        private final int[] roundKillOrder;
        private final int[] roundKillOrderNonFightersFirst;
        private final int baseNonFodderCount; // units without the STRUCTURE_FODDER tag
        private int nonFodderAlive; // maintained by killUnit/resetHooked; combatAlive()'s GROUND basis
        // Reroll scratch: per-unit miss count of this side's most recent full-pool roll this
        // round, written by rollHitsHooked and consumed (and cleared) by rerollMissesPass.
        private final int[] rollMisses;
        private final EffectState effects;
        private final SimCombatKind kind; // SPACE on the legacy path (which never reads it)
        private SideState opposing;

        // Hooked-loop per-iteration trigger state.
        private int pendingCourageousThreshold; // encoded steady threshold of the dead ship; -1 = none queued
        private int pendingRetaliationHits; // accumulated SustainRetaliation hits awaiting the drain
        // While > 0: kills on this side right now are enemy-produced combat-round kills of that
        // round, and may queue this side's Courageous. 0 during openers, the start-of-combat
        // block, self-sacrifices and wipe cascades.
        private int courageousContextRound;
        // While true: sustains this side spends right now are against a GROUND_ALL volley, so a
        // round-0 sustain may trigger a triggersOnGroundVolleys SustainRetaliation (round >= 1
        // sustains trigger retaliation regardless). Set only around the GROUND_ALL sustain pass.
        private boolean groundVolleyRetaliationContext;

        SideState(List<SimUnit> units) {
            this(units, null);
        }

        /** {@link SimCombatKind#SPACE} delegate of the full constructor. */
        SideState(List<SimUnit> units, SimSideEffects sideEffects) {
            this(units, sideEffects, SimCombatKind.SPACE);
        }

        /**
         * Hooked-path constructor: a non-null {@code sideEffects} additionally allocates the
         * hooked-loop state (unit tags, sustain metadata, the ground orders and fodder counts).
         * The legacy loop always uses the one-argument form and allocates none of it. The
         * {@code kind} keys the combat-round kill orders and {@link #combatAlive()} (see the
         * class javadoc's ground-mode contract).
         */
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

            // Kill order: cheapest first; stable, so ties break by input order.
            Integer[] byCostAscending = indices.clone();
            java.util.Arrays.sort(
                    byCostAscending,
                    (a, b) -> Double.compare(units.get(a).cost(), units.get(b).cost()));
            killOrder = new int[n];
            for (int i = 0; i < n; i++) {
                killOrder[i] = byCostAscending[i];
            }

            // Sustain order: sustainers only, highest cost first; stable ties by input order.
            Integer[] byCostDescending = indices.clone();
            java.util.Arrays.sort(
                    byCostDescending,
                    (a, b) -> Double.compare(units.get(b).cost(), units.get(a).cost()));
            sustainOrder = java.util.Arrays.stream(byCostDescending)
                    .filter(i -> units.get(i).sustainDamage())
                    .mapToInt(Integer::intValue)
                    .toArray();

            // Opener orders, filtered from the same stable cost sorts. Excluding non-ships from
            // the Space Cannon orders encodes that mechs neither sustain nor die to Space Cannon.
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

        /** Partitions a cost-ordered sustain order by Direct Hit immunity, order preserved. */
        private int[] filterByDirectHitImmunity(int[] order, boolean immune) {
            return java.util.Arrays.stream(order)
                    .filter(idx -> ((tags[idx] & SimUnitTags.DIRECT_HIT_IMMUNE) != 0) == immune)
                    .toArray();
        }

        /**
         * The ground kill tiers, mirroring the real bot's {@code autoAssignGroundCombatHits}
         * order: tier 1 everything else (the infantry class), tier 2 committed fighters, tier 3
         * {@link SimUnitTags#STRUCTURE_FODDER}, tier 4 {@link SimUnitTags#MECH} — cheapest first
         * within each tier (stable, so cost ties break by input order, like every other order).
         */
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

        /**
         * A unit's ground kill tier; multi-tagged units resolve mech before fodder before
         * fighter, so a unit dies as late as any of its classifications allows.
         */
        private static int groundKillTier(SimUnit unit) {
            if ((unit.tags() & SimUnitTags.MECH) != 0) {
                return 4;
            }
            if ((unit.tags() & SimUnitTags.STRUCTURE_FODDER) != 0) {
                return 3;
            }
            return unit.fighter() ? 2 : 1;
        }

        /** Binds the opposing side (hooked path only; needed by cross-side death triggers). */
        void bindOpposing(SideState opposing) {
            this.opposing = opposing;
        }

        /** Restores this side to full strength (cheap primitive array copy, done per iteration). */
        void reset() {
            System.arraycopy(baseHp, 0, hp, 0, hp.length);
            alive = hp.length;
            hitters = baseHitters;
            firstRoundHitters = baseFirstRoundHitters;
        }

        /** Hooked-loop variant of {@link #reset()}: also clears the per-iteration effect state. */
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

        /**
         * Rolls all dice for surviving units in input order, scoring against the first-round or
         * steady-state thresholds; returns the number of hits. Dice counts and roll order are
         * identical either way (the dice-order contract).
         */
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

        /**
         * Hooked-path variant of {@link #rollHits(RandomGenerator, boolean)}: identical dice
         * consumption and hit count, additionally recording each unit's miss count into the
         * per-unit reroll scratch, which {@link #rerollMissesPass(RandomGenerator, boolean)}
         * consumes. A full-pool roll: a War Funding forced re-pass also lands here, replacing
         * both the hit total and the recorded misses (the discarded pass's dice no longer
         * exist, so the fresh misses are the reroll-eligible ones).
         */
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

        /**
         * This side's miss-reroll pass (SelfReroll's rounds 1..n and a War Funding owner's
         * round-1 misses): alive units in input order, one die per miss recorded by this
         * side's most recent {@link #rollHitsHooked(RandomGenerator, boolean)} this round, at
         * the round's active threshold per unit. Clears the scratch as it goes, so no die is
         * ever rerolled twice in one round. Returns the extra hits scored.
         */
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

        /**
         * Ten times the expected hits of this side's current full pool at the round's active
         * thresholds — the exact integer sum of {@code dice_i * (11 - hitsOn_i)} over alive
         * units ({@code 11 - hitsOn} is {@code 10 - encodedThreshold}) — the War Funding
         * decision basis: a realized total with {@code 10 * realized} strictly above this sum
         * beat expectation.
         */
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

        /**
         * Assigns incoming combat-round hits: Sustain Damage on the highest-cost sustainers
         * first, then destroy the cheapest units first. Excess hits are discarded.
         */
        void assignHits(int hits) {
            assignHits(hits, sustainOrder, killOrder);
        }

        /**
         * Assigns one opener volley's hits under {@code policy}: Anti-Fighter Barrage hits kill
         * fighters cheapest-first with no sustain (a sustaining fighter dies outright to one
         * hit); Space Cannon hits use Sustain Damage on the highest-cost ship sustainers first,
         * then destroy the cheapest ships first — with the Graviton reorder destroying fighters
         * only after every other ship. Excess hits are discarded.
         */
        void assignVolleyHits(int hits, SimAssignmentPolicy policy) {
            switch (policy) {
                case AFB_FIGHTERS_ONLY -> assignHits(hits, NO_SUSTAIN, afbKillOrder);
                case SPACE_CANNON_SHIPS -> assignHits(hits, scoSustainOrder, scoKillOrder);
                case SPACE_CANNON_SHIPS_FIGHTERS_LAST -> assignHits(hits, scoSustainOrder, scoKillOrderFightersLast);
            }
        }

        /**
         * Shared assignment core: one hit per undamaged unit in {@code sustainOrder}, then one
         * kill per surviving unit in {@code killOrder} (a still-sustaining unit in the kill order
         * dies outright), until hits run out or both orders are exhausted.
         */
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

        /**
         * Hooked-loop combat-round assignment: the side's own hit-cancellation plays spend first
         * (Shields Holding / HitCancel — combat rounds only), then Sustain Damage under the
         * Direct Hit ordering rules, then the opposing side's Direct Hit charges destroy units
         * that sustained in this pass, then remaining hits kill along {@link #roundKillOrder} —
         * cheapest-first on SPACE, the ground kill tiers on GROUND — every death through the
         * {@link #killUnit(int)} funnel.
         */
        void assignHitsHooked(int hits, int round, int passId) {
            courageousContextRound = round;
            hits = effects.consumeCancels(hits);
            hits = sustainHooked(hits, round, passId, sustainOrderImmune, sustainOrderVulnerable, sustainOrder);
            directHitHooked(passId, sustainOrderVulnerable);
            killHooked(hits, roundKillOrder);
            courageousContextRound = 0;
        }

        /**
         * Hooked-loop opener-volley assignment: same target classes as
         * {@link #assignVolleyHits(int, SimAssignmentPolicy)}, with every death — opener kills
         * included — through the {@link #killUnit(int)} funnel. Space Cannon sustains take part
         * in the Non-Euclidean and Direct Hit families (a ship sustaining Space Cannon fire can
         * be Direct Hit), but hit-cancellation plays are combat-round cards and are never spent
         * here; Anti-Fighter Barrage hits nothing that can sustain, so its path is kills only.
         * GROUND_ALL (Bombardment / Space Cannon Defense) runs the full main-order sustain
         * machinery — mirroring the real bot reusing its ground auto-assign for bombardment
         * hits: mech sustain, Non-Euclidean ceil, sustains stamped for Direct Hit and the repair
         * family — then kills along the ground tiers of {@link #groundKillOrder}, whatever the
         * battle's kind. The Courageous context stays 0 for every volley pass (volley kills
         * never queue Courageous). Opener volleys assign at round 0, where SustainRetaliation
         * stays silent except for {@code triggersOnGroundVolleys} effects on the GROUND_ALL
         * path; END_OF_GROUND_ROUND volleys assign with the current round number, where
         * sustains stamp the round and trigger retaliation like any combat-round sustain.
         */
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
                    // Sustains in this pass are ground-volley sustains: at round 0 they may
                    // trigger a triggersOnGroundVolleys SustainRetaliation (see sustainAlong);
                    // Harrow passes arrive with round >= 1 and trigger retaliation regardless.
                    groundVolleyRetaliationContext = true;
                    hits = sustainHooked(hits, round, passId, sustainOrderImmune, sustainOrderVulnerable, sustainOrder);
                    groundVolleyRetaliationContext = false;
                    directHitHooked(passId, sustainOrderVulnerable);
                    killHooked(hits, groundKillOrder);
                }
            }
        }

        /**
         * Standard sustain-capable effect-hit assignment — Impulse Core and StartOfCombatHits
         * injections, {@link SimAssignmentPolicy#COMBAT_ALL} volleys, and later-step effect
         * hits: identical to a combat round's assignment minus the hit-cancellation spend.
         * Sustain Damage runs under the Direct Hit ordering rules (Non-Euclidean live, sustains
         * stamped so opposing Direct Hit charges fire on them), then remaining hits kill
         * cheapest-first — all non-fighters before any fighter when {@code nonFighterFirst}. On
         * GROUND both kill orders are the ground tiers ({@code nonFighterFirst} is a space
         * concept the tiers subsume), so effect hits — retaliation, Magen-style injections —
         * land in the same order as every other ground kill.
         */
        void assignEffectHits(int hits, boolean nonFighterFirst, int round, int passId) {
            courageousContextRound = round; // 0 in the start-of-combat block: no trigger there
            hits = sustainHooked(hits, round, passId, sustainOrderImmune, sustainOrderVulnerable, sustainOrder);
            directHitHooked(passId, sustainOrderVulnerable);
            killHooked(hits, nonFighterFirst ? roundKillOrderNonFightersFirst : roundKillOrder);
            courageousContextRound = 0;
        }

        /**
         * Assault Cannon kill: destroys this side's cheapest surviving non-fighter ship outright
         * through the death funnel — no roll, no sustain, no cancellation. A no-op when no such
         * ship survives.
         */
        void killCheapestNonFighterShip() {
            for (int idx : nonFighterShipKillOrder) {
                if (hp[idx] > 0) {
                    killUnit(idx);
                    return;
                }
            }
        }

        /**
         * Impulse Core sacrifice: destroys this side's cheapest surviving sustainer through the
         * death funnel, preferring an already-damaged one (its Sustain Damage is already spent,
         * so the fleet gives up less) — the cheapest damaged sustainer, else the cheapest
         * undamaged one. Returns whether a sacrifice happened; on {@code false} (no surviving
         * sustainer) the linked hit must not be produced.
         */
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

        /**
         * Devotion sacrifice: destroys this side's cheapest alive
         * {@link SimUnitTags#DEVOTION_FODDER} unit through the death funnel. A self-sacrifice —
         * the Courageous context is 0 at round end, so it never queues this side's own
         * Courageous, but a wipe tag on the fodder still applies. Returns whether a sacrifice
         * happened; on {@code false} (no alive fodder) the linked hit must not be produced.
         */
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

        /** Whether this side has queued retaliation hits awaiting a trigger drain. */
        boolean hasPendingRetaliation() {
            return pendingRetaliationHits > 0;
        }

        /** Takes (and clears) the retaliation hits queued by this side's triggering sustains. */
        int takePendingRetaliationHits() {
            int hits = pendingRetaliationHits;
            pendingRetaliationHits = 0;
            return hits;
        }

        /**
         * Resolves this side's queued Courageous to the End: 2 dice at the dead ship's recorded
         * steady threshold, each hit force-destroying the opponent's cheapest alive ship. When
         * the opponent is already empty the roll is skipped entirely — dice consumption stays
         * deterministic at exactly 0 or 2 — and both dice are always rolled otherwise, even if
         * the first hit's kill leaves no ship for the second.
         */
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

        /**
         * Courageous force-kill: destroys this side's cheapest alive ship through the death
         * funnel — no sustain, no cancellation ("must destroy"). An enemy-produced combat-round
         * kill: it can queue this side's own Courageous in turn.
         */
        private void forceDestroyCheapestShip(int round) {
            int savedContext = courageousContextRound;
            courageousContextRound = round;
            for (int idx : scoKillOrder) { // ships only, cheapest first
                if (hp[idx] > 0) {
                    killUnit(idx);
                    break;
                }
            }
            courageousContextRound = savedContext;
        }

        /**
         * The Emergency Repairs check, run at combat start and at each round's end: at the first
         * such moment with at least one damaged own unit, the once-per-battle play fires and
         * repairs ALL damaged own units.
         */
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

        /**
         * Round-end repairs: Duranium Armor repairs exactly one damaged unit that did not
         * sustain in {@code round} — highest cost first — unconditionally each round, even one
         * with no incoming hits; then the Emergency Repairs check runs, so a lone damaged unit
         * Duranium just repaired does not spend Emergency Repairs.
         */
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

        /**
         * The hooked sustain pass. With no opposing Direct Hit charges remaining, both policies
         * sustain along the plain highest-cost-first order, exactly like the legacy pass. While
         * charges remain, immune sustainers spend first, and
         * {@link SustainPolicy#AVOID_DIRECT_HIT} skips the vulnerable ones entirely — their hits
         * fall through to kills. Non-Euclidean Shielding makes each sustain cancel 2 hits, with
         * ceil semantics — a sustain is spent even for a single remaining hit, mirroring the real
         * assign path's {@code min(sustains, (hits + 1) / 2)}. Returns the hits remaining.
         */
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
                    // SustainRetaliation triggers on combat-round sustains (END_OF_GROUND_ROUND
                    // volley sustains included — they arrive with the current round number);
                    // round-0 opener and start-of-combat sustains never queue hits, except
                    // GROUND_ALL volley sustains, which trigger the effects that opted in via
                    // triggersOnGroundVolleys.
                    if (effects.hasRetaliations() && (round >= 1 || groundVolleyRetaliationContext)) {
                        pendingRetaliationHits += effects.retaliationHitsFor(tags[idx], round < 1);
                    }
                }
            }
            return hits;
        }

        /**
         * Spends the opposing side's Direct Hit charges: each destroys one unit that sustained
         * in this assignment pass — non-immune only ({@code vulnerableOrder} is pre-filtered),
         * highest cost first — through the {@link #killUnit(int)} funnel, so death triggers
         * (the Yin wipe) chain off a Direct Hit kill.
         */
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

        /**
         * Hooked-path death funnel: every unit death on the hooked loop — combat-round kills,
         * opener-volley kills, and effect destructions — goes through here, making it the single
         * hang point for death-triggered effects. Performs the same bookkeeping as the legacy
         * kill code, then applies death triggers: an enemy-produced combat-round kill of a ship
         * ({@code courageousContextRound > 0}) queues this side's once-per-battle Courageous to
         * the End with the dead ship's steady threshold, and a
         * {@link SimUnitTags#WIPES_SIDES_ON_DEATH} unit's death immediately empties both sides
         * through this same funnel (both-empty terminal scoring is the existing draw logic) —
         * with the Courageous context suppressed for the cascade, whose deaths are wipe deaths,
         * not enemy-hit assignment deaths.
         */
        void killUnit(int idx) {
            hp[idx] = 0;
            alive--;
            if ((tags[idx] & SimUnitTags.STRUCTURE_FODDER) == 0) {
                nonFodderAlive--; // combatAlive()'s GROUND basis; unread on SPACE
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
                // hp is zeroed before this check, so nested wipes cannot recurse forever.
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

        /**
         * The alive count that keys combat continuation, terminal scoring and the survivor
         * histograms on the hooked loop: on GROUND, non-{@link SimUnitTags#STRUCTURE_FODDER}
         * units only — a side whose remaining units are all fodder has lost — and on SPACE, the
         * plain {@link #alive()} count, byte-identical to the legacy loop (which never calls
         * this).
         */
        int combatAlive() {
            return kind == SimCombatKind.GROUND ? nonFodderAlive : alive;
        }

        int hitters() {
            return hitters;
        }

        int firstRoundHitters() {
            return firstRoundHitters;
        }

        /** Remaining hit points of the unit at {@code unitIndex} (input order); 0 = destroyed. */
        int hp(int unitIndex) {
            return hp[unitIndex];
        }
    }
}
