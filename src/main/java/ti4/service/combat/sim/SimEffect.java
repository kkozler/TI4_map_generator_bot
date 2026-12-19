package ti4.service.combat.sim;

import java.util.Objects;

/**
 * One sim-effect hook the Monte Carlo engine can apply to a side of the battle — the Milestone 7
 * vocabulary for effects that flat die modifiers structurally cannot express (Direct Hit, Shields
 * Holding, Duranium Armor, ...; see docs/combat-odds/DESIGN.md). Effects are carried per side by
 * {@link SimSideEffects}; a request with no hook content runs the untouched legacy engine loop
 * (see the dispatch guarantee on {@link CombatSimulator}).
 *
 * <p>The full vocabulary was declared up front so the model stayed frozen while behaviors landed
 * over several steps; as of the reroll step, every variant is engine-implemented. All variants
 * are records nested in this file, so the sealed interface's permitted types are implicit.
 *
 * <p>No effect ever consumes extra randomness by merely being declared: the engine only ever
 * calls {@code rng.nextInt(10)}, and the assignment-family effects below are fully deterministic
 * given the roll results.
 */
public sealed interface SimEffect {

    /**
     * Direct Hit action cards: after the opposing side spends its Sustain Damage in an assignment
     * pass, destroy up to {@code count} of the units that sustained in that pass — non-immune
     * ({@link SimUnitTags#DIRECT_HIT_IMMUNE}) units only, highest cost first.
     *
     * @param count number of Direct Hit charges held (≥ 1); each destroys one just-sustained unit
     */
    record DirectHit(int count) implements SimEffect {
        public DirectHit {
            requireAtLeastOne("count", count);
        }
    }

    /**
     * Shields Holding action cards: each copy cancels up to 2 hits produced against this side in a
     * combat round, before any Sustain Damage. Combat-round card — never spent on opener volleys.
     *
     * @param count number of copies held (≥ 1)
     */
    record ShieldsHolding(int count) implements SimEffect {
        public ShieldsHolding {
            requireAtLeastOne("count", count);
        }
    }

    /**
     * Generic single-play combat-round hit cancellation of up to {@code hits} hits, before any
     * Sustain Damage (Titans agent = 1).
     *
     * @param hits hits one play of this effect cancels (≥ 1)
     */
    record HitCancel(int hits) implements SimEffect {
        public HitCancel {
            requireAtLeastOne("hits", hits);
        }
    }

    /** Non-Euclidean Shielding: each spent Sustain Damage cancels 2 hits instead of 1. */
    record NonEuclidean() implements SimEffect {}

    /** Duranium Armor: at each round's end, repair one damaged unit that did not just sustain. */
    record DuraniumArmor() implements SimEffect {}

    /** Emergency Repairs: once, at the first moment this side has a damaged unit, repair all of them. */
    record EmergencyRepairs() implements SimEffect {}

    /**
     * Hits produced against the opponent whenever a matching own unit uses Sustain Damage
     * (Reflective Shielding = {@code (2, 1, 0)}; Sardakk mech ground = {@code (1, MAX_VALUE,
     * MECH, true)}).
     *
     * <p>Combat-round sustains (round ≥ 1, the recurring {@link SimPhase#END_OF_GROUND_ROUND}
     * volleys included) always trigger the effect. Round-0 sustains never do — with one opt-in:
     * {@code triggersOnGroundVolleys} extends the trigger to sustains spent against opener
     * volleys assigned under {@link SimAssignmentPolicy#GROUND_ALL} (Bombardment / Space Cannon
     * Defense — the real bot's ground auto-assign grants the Sardakk bonus on bombardment
     * sustains too). The queued hits are then delivered immediately after that volley's
     * assignment completes, before the next volley or phase rolls (see the ground effect
     * families contract on {@link CombatSimulator}).
     *
     * @param hitsPerTrigger hits produced per triggering sustain (≥ 1)
     * @param maxUses how many sustains may trigger this effect (≥ 1)
     * @param triggerTagMask {@link SimUnitTags} bits the sustaining unit must carry, or 0 for any
     *     unit
     * @param triggersOnGroundVolleys whether round-0 sustains against
     *     {@link SimAssignmentPolicy#GROUND_ALL} opener volleys also trigger the effect
     */
    record SustainRetaliation(int hitsPerTrigger, int maxUses, int triggerTagMask, boolean triggersOnGroundVolleys)
            implements SimEffect {
        public SustainRetaliation {
            requireAtLeastOne("hitsPerTrigger", hitsPerTrigger);
            requireAtLeastOne("maxUses", maxUses);
            if (triggerTagMask < 0) {
                throw new IllegalArgumentException("triggerTagMask must be >= 0, got " + triggerTagMask);
            }
        }

        /**
         * Milestone-7 compatibility constructor: {@code triggersOnGroundVolleys} defaults to
         * {@code false} — combat-round sustains only, the Reflective Shielding space semantics
         * exactly.
         */
        public SustainRetaliation(int hitsPerTrigger, int maxUses, int triggerTagMask) {
            this(hitsPerTrigger, maxUses, triggerTagMask, false);
        }
    }

    /**
     * Hits returned against the opponent when hits are produced against this side (Valkyrie
     * Particle Weave, ground combat).
     *
     * @param hits hits returned (≥ 1)
     */
    record HitReprisal(int hits) implements SimEffect {
        public HitReprisal {
            requireAtLeastOne("hits", hits);
        }
    }

    /** Courageous to the End: this side's first combat-round ship death rolls 2 avenging dice. */
    record CourageousToTheEnd() implements SimEffect {}

    /** Assault Cannon: at combat start, destroy the opponent's cheapest non-fighter outright. */
    record AssaultCannon() implements SimEffect {}

    /**
     * Flat hits injected at the start of combat (Dimensional Splicer = {@code (1, false,
     * SPLICER)}; Magen Defense Grid Ω ground = {@code (1, false, MAGEN_OMEGA)}).
     *
     * <p>The origin is a record component, so it participates in {@code equals}: two effects
     * differing only in origin are different effects, and mapper-side dedup by record equality
     * keeps them both — correct, since each models a distinct game ability.
     *
     * @param hits hits injected (≥ 1)
     * @param nonFighterFirst whether the hits must be assigned to non-fighters before fighters
     * @param origin the game ability this instance models — engine-inert, but it labels the
     *     renderer's auto-modeled disclosure line
     */
    record StartOfCombatHits(int hits, boolean nonFighterFirst, Origin origin) implements SimEffect {

        /**
         * The source ability of a {@link StartOfCombatHits}. Purely a display concern (the
         * engine treats every origin identically); new start-of-combat hit sources add a
         * constant here and a display name in the renderer's exhaustive origin switch.
         */
        public enum Origin {
            /** Dimensional Splicer (space combat in a wormhole system). */
            SPLICER,
            /** Magen Defense Grid Ω (ground combat with an own structure on the planet). */
            MAGEN_OMEGA,
            /** Ruthless, the DS Kortali ability (ground combat on the opponent's exhausted planet). */
            RUTHLESS
        }

        public StartOfCombatHits {
            requireAtLeastOne("hits", hits);
            Objects.requireNonNull(origin, "origin");
        }

        /** Milestone-7 compatibility constructor: the origin defaults to {@link Origin#SPLICER}. */
        public StartOfCombatHits(int hits, boolean nonFighterFirst) {
            this(hits, nonFighterFirst, Origin.SPLICER);
        }
    }

    /** Impulse Core: at combat start, sacrifice the cheapest own sustainer for 1 hit on the opponent. */
    record ImpulseCore() implements SimEffect {}

    /** Devotion: at each round's end, sacrifice the cheapest own fodder ship for 1 hit on the opponent. */
    record Devotion() implements SimEffect {}

    /**
     * Reroll this side's own missed combat dice (Munitions Reserves = ⌊TG/2⌋ rounds, front-loaded;
     * Fire Team ground = 1).
     *
     * @param rounds number of combat rounds, from round 1, whose misses are rerolled once (≥ 1)
     */
    record SelfReroll(int rounds) implements SimEffect {
        public SelfReroll {
            requireAtLeastOne("rounds", rounds);
        }
    }

    /**
     * War Funding: in round 1, force a complete reroll of the opponent's pool iff its realized
     * hits strictly beat expectation, and reroll this side's own round-1 misses either way (see
     * the reroll-family contract on {@link CombatSimulator}).
     */
    record WarFunding() implements SimEffect {}

    /**
     * Post-multiply of this side's REALIZED hit totals (X-89 Bacterial Weapon ΩΩ =
     * {@code (2, GROUND_COMBAT_ROUNDS | BOMBARDMENT)}) — mirroring the real bot's
     * {@code totalHits *= 2} applied after the roll, never a per-die probability change.
     *
     * <p>Scopes, as {@code scopeMask} bits:
     *
     * <ul>
     *   <li>{@link #GROUND_COMBAT_ROUNDS}: in {@link SimCombatKind#GROUND} battles' combat
     *       rounds (inert in SPACE battles), the side's realized round total — primary roll,
     *       War Funding forced re-passes and self-miss-reroll additions included — is multiplied
     *       by {@code factor} before the opponent's {@link HitReprisal} add. Reprisal hits are
     *       never multiplied, and reprisal triggers read the pre-multiplier raw totals.
     *   <li>{@link #BOMBARDMENT}: every bombardment-class volley SHOT BY this side — the
     *       {@link SimPhase#BOMBARDMENT} opener phase and the recurring
     *       {@link SimPhase#END_OF_GROUND_ROUND} phase (a Harrow volley is a bombardment roll
     *       re-made at each round's end), but never Space Cannon Defense or any other phase —
     *       has its rolled hit total (inline miss-rerolls included) multiplied by {@code factor}
     *       before any {@link VolleyHitCancel} spend and before assignment.
     * </ul>
     *
     * <p>Multiple multipliers in scope compose multiplicatively; a zero-hit total stays zero.
     * See the ground effect families contract on {@link CombatSimulator}.
     *
     * @param factor the multiplier (≥ 2)
     * @param scopeMask OR of the scope bits above (at least one bit; no unknown bits)
     */
    record HitMultiplier(int factor, int scopeMask) implements SimEffect {

        /** Scope bit: this side's realized combat-round totals in GROUND battles. */
        public static final int GROUND_COMBAT_ROUNDS = 1;

        /**
         * Scope bit: bombardment-class volleys shot by this side ({@link SimPhase#BOMBARDMENT}
         * and {@link SimPhase#END_OF_GROUND_ROUND}).
         */
        public static final int BOMBARDMENT = 2;

        private static final int ALL_SCOPES = GROUND_COMBAT_ROUNDS | BOMBARDMENT;

        public HitMultiplier {
            if (factor < 2) {
                throw new IllegalArgumentException("factor must be >= 2, got " + factor);
            }
            if (scopeMask == 0 || (scopeMask & ~ALL_SCOPES) != 0) {
                throw new IllegalArgumentException(
                        "scopeMask must be a non-empty combination of the known scope bits, got " + scopeMask);
            }
        }
    }

    /**
     * Cancels up to {@code hits} volley hits produced against this side in volleys of EXACTLY
     * {@code phase}, before any Sustain Damage or kill assignment (Proxima Targeting VI =
     * {@code (n, BOMBARDMENT)}; Maneuvering Jets = {@code (1, SPACE_CANNON_DEFENSE)}). The
     * budget is once per battle in total, spent greedy-earliest across the phase's volleys in
     * their resolution order (a volley may drain part of it and leave the rest for a later
     * volley of the same phase, the recurring {@link SimPhase#END_OF_GROUND_ROUND} rounds
     * included). Owned by the volley's TARGET side; multiple effects spend in declaration order.
     *
     * <p>Phase matching is exact — a {@code BOMBARDMENT} cancel never touches an
     * {@code END_OF_GROUND_ROUND} (Harrow) volley or vice versa; a card covering several roll
     * windows registers one effect per phase. Combat-round hits are never touched (that is
     * {@link HitCancel} / {@link ShieldsHolding} vocabulary). See the ground effect families
     * contract on {@link CombatSimulator}.
     *
     * @param hits the per-battle cancellation budget (≥ 1)
     * @param phase the volley phase this effect cancels, matched exactly
     */
    record VolleyHitCancel(int hits, SimPhase phase) implements SimEffect {
        public VolleyHitCancel {
            requireAtLeastOne("hits", hits);
            Objects.requireNonNull(phase, "phase");
        }
    }

    private static void requireAtLeastOne(String name, int value) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be >= 1, got " + value);
        }
    }
}
