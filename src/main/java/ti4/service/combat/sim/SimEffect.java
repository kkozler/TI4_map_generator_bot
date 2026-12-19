package ti4.service.combat.sim;

import java.util.Objects;

public sealed interface SimEffect {
    record DirectHit(int count) implements SimEffect {
        public DirectHit {
            requireAtLeastOne("count", count);
        }
    }

    record ShieldsHolding(int count) implements SimEffect {
        public ShieldsHolding {
            requireAtLeastOne("count", count);
        }
    }

    record HitCancel(int hits) implements SimEffect {
        public HitCancel {
            requireAtLeastOne("hits", hits);
        }
    }

    record NonEuclidean() implements SimEffect {}

    record DuraniumArmor() implements SimEffect {}

    record EmergencyRepairs() implements SimEffect {}

    record SustainRetaliation(int hitsPerTrigger, int maxUses, int triggerTagMask, boolean triggersOnGroundVolleys)
            implements SimEffect {
        public SustainRetaliation {
            requireAtLeastOne("hitsPerTrigger", hitsPerTrigger);
            requireAtLeastOne("maxUses", maxUses);
            if (triggerTagMask < 0) {
                throw new IllegalArgumentException("triggerTagMask must be >= 0, got " + triggerTagMask);
            }
        }

        public SustainRetaliation(int hitsPerTrigger, int maxUses, int triggerTagMask) {
            this(hitsPerTrigger, maxUses, triggerTagMask, false);
        }
    }

    record HitReprisal(int hits) implements SimEffect {
        public HitReprisal {
            requireAtLeastOne("hits", hits);
        }
    }

    record CourageousToTheEnd() implements SimEffect {}

    record AssaultCannon() implements SimEffect {}

    record StartOfCombatHits(int hits, boolean nonFighterFirst, Origin origin) implements SimEffect {
        public enum Origin {
            SPLICER,

            MAGEN_OMEGA,

            RUTHLESS
        }

        public StartOfCombatHits {
            requireAtLeastOne("hits", hits);
            Objects.requireNonNull(origin, "origin");
        }

        public StartOfCombatHits(int hits, boolean nonFighterFirst) {
            this(hits, nonFighterFirst, Origin.SPLICER);
        }
    }

    record ImpulseCore() implements SimEffect {}

    record Devotion() implements SimEffect {}

    record SelfReroll(int rounds) implements SimEffect {
        public SelfReroll {
            requireAtLeastOne("rounds", rounds);
        }
    }

    record WarFunding() implements SimEffect {}

    record HitMultiplier(int factor, int scopeMask) implements SimEffect {
        public static final int GROUND_COMBAT_ROUNDS = 1;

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
