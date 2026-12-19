package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Model tests for the Milestone 8 ground effect vocabulary: {@link SimEffect.HitMultiplier} and
 * {@link SimEffect.VolleyHitCancel} record validation and parameters, and the
 * {@link SimEffect.SustainRetaliation} compatibility constructor (milestone-7 call sites keep
 * compiling and mean {@code triggersOnGroundVolleys = false} — the space Reflective-Shielding
 * semantics exactly, pinned behaviorally in {@link CombatSimulatorGroundEffectOracleTest}).
 */
class SimEffectGroundFamilyModelTest {

    @Test
    void hitMultiplierScopeBitsAreDistinctAndStable() {
        // The mapper stage constructs masks from these constants — pin their values.
        assertEquals(1, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS);
        assertEquals(2, SimEffect.HitMultiplier.BOMBARDMENT);
    }

    @Test
    void hitMultiplierValidatesFactorAndScopeMask() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new SimEffect.HitMultiplier(1, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS));
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.HitMultiplier(2, 0));
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.HitMultiplier(2, 4));

        SimEffect.HitMultiplier x89 = new SimEffect.HitMultiplier(
                2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS | SimEffect.HitMultiplier.BOMBARDMENT);
        assertEquals(2, x89.factor());
        assertEquals(3, x89.scopeMask());
    }

    @Test
    void volleyHitCancelValidatesHitsAndPhase() {
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.VolleyHitCancel(0, SimPhase.BOMBARDMENT));
        assertThrows(NullPointerException.class, () -> new SimEffect.VolleyHitCancel(1, null));

        SimEffect.VolleyHitCancel maneuveringJets = new SimEffect.VolleyHitCancel(1, SimPhase.SPACE_CANNON_DEFENSE);
        assertEquals(1, maneuveringJets.hits());
        assertEquals(SimPhase.SPACE_CANNON_DEFENSE, maneuveringJets.phase());
    }

    @Test
    void sustainRetaliationCompatConstructorDefaultsTheGroundVolleyFlagToFalse() {
        SimEffect.SustainRetaliation compat = new SimEffect.SustainRetaliation(2, 1, 0);
        assertFalse(compat.triggersOnGroundVolleys());
        assertEquals(
                new SimEffect.SustainRetaliation(2, 1, 0, false),
                compat,
                "the compat constructor is the flag-false canonical form");
        assertNotEquals(new SimEffect.SustainRetaliation(2, 1, 0, true), compat);

        SimEffect.SustainRetaliation sardakkMech =
                new SimEffect.SustainRetaliation(1, Integer.MAX_VALUE, SimUnitTags.MECH, true);
        assertTrue(sardakkMech.triggersOnGroundVolleys());
        assertEquals(SimUnitTags.MECH, sardakkMech.triggerTagMask());
    }
}
