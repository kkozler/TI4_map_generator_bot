package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Model tests for the Milestone 7 sim-effect vocabulary: record validation, the
 * {@link SimSideEffects} carrier, and the {@link SimUnit}/{@link SimUnitGroup} tags threading
 * (compat constructors default to 0, {@code expand()} copies the group's tags onto every unit).
 */
class SimEffectModelTest {

    @Test
    void effectCountsMustBeAtLeastOne() {
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.DirectHit(0));
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.ShieldsHolding(0));
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.HitCancel(0));
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.SustainRetaliation(0, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.SustainRetaliation(1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.SustainRetaliation(1, 1, -1));
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.HitReprisal(0));
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.StartOfCombatHits(0, false));
        assertThrows(IllegalArgumentException.class, () -> new SimEffect.SelfReroll(0));
    }

    @Test
    void validEffectsCarryTheirParameters() {
        assertEquals(2, new SimEffect.DirectHit(2).count());
        assertEquals(1, new SimEffect.HitCancel(1).hits());
        SimEffect.SustainRetaliation reflective = new SimEffect.SustainRetaliation(2, 1, 0);
        assertEquals(2, reflective.hitsPerTrigger());
        assertEquals(1, reflective.maxUses());
        assertEquals(0, reflective.triggerTagMask());
        SimEffect.SustainRetaliation sardakkMech =
                new SimEffect.SustainRetaliation(1, Integer.MAX_VALUE, SimUnitTags.MECH);
        assertEquals(SimUnitTags.MECH, sardakkMech.triggerTagMask());
        assertTrue(new SimEffect.StartOfCombatHits(1, true).nonFighterFirst());
    }

    /**
     * The milestone-7 two-argument {@code StartOfCombatHits} constructor defaults the origin to
     * Dimensional Splicer, so every pre-milestone-8 call site keeps compiling and behaving
     * identically; the origin participates in record equality, so the same numbers from
     * different sources stay distinct effects (mapper dedup by record equality must keep both).
     */
    @Test
    void startOfCombatHitsOriginDefaultsToSplicerAndDistinguishesEffects() {
        assertEquals(SimEffect.StartOfCombatHits.Origin.SPLICER, new SimEffect.StartOfCombatHits(1, false).origin());
        assertEquals(
                new SimEffect.StartOfCombatHits(1, false, SimEffect.StartOfCombatHits.Origin.SPLICER),
                new SimEffect.StartOfCombatHits(1, false),
                "the compat constructor is the SPLICER canonical form");
        assertNotEquals(
                new SimEffect.StartOfCombatHits(1, false),
                new SimEffect.StartOfCombatHits(1, false, SimEffect.StartOfCombatHits.Origin.MAGEN_OMEGA));
        assertThrows(NullPointerException.class, () -> new SimEffect.StartOfCombatHits(1, false, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> new SimEffect.StartOfCombatHits(0, false, SimEffect.StartOfCombatHits.Origin.MAGEN_OMEGA));
    }

    @Test
    void sideEffectsNoneIsEmptyWithDefaultPolicy() {
        assertTrue(SimSideEffects.NONE.effects().isEmpty());
        assertEquals(SustainPolicy.RISK_DIRECT_HIT, SimSideEffects.NONE.sustainPolicy());
    }

    @Test
    void sideEffectsRejectNullsAndCopiesTheEffectList() {
        assertThrows(NullPointerException.class, () -> new SimSideEffects(null, SustainPolicy.RISK_DIRECT_HIT));
        assertThrows(NullPointerException.class, () -> new SimSideEffects(List.of(), null));

        List<SimEffect> source = new ArrayList<>();
        source.add(new SimEffect.NonEuclidean());
        SimSideEffects sideEffects = new SimSideEffects(source, SustainPolicy.AVOID_DIRECT_HIT);
        source.add(new SimEffect.DuraniumArmor());
        assertEquals(1, sideEffects.effects().size(), "the effect list must be defensively copied");
    }

    @Test
    void unitTagsAreDistinctBits() {
        assertEquals(1, SimUnitTags.DIRECT_HIT_IMMUNE);
        assertEquals(2, SimUnitTags.DEVOTION_FODDER);
        assertEquals(4, SimUnitTags.WIPES_SIDES_ON_DEATH);
        assertEquals(8, SimUnitTags.MECH);
    }

    @Test
    void compatConstructorsDefaultTagsToZero() {
        assertEquals(0, new SimUnit(1, 7, false, 2).tags());
        assertEquals(0, new SimUnit(1, 7, 6, false, false, false, true, 2).tags());
        assertEquals(0, new SimUnitGroup("cruiser", "ca", 2, 1, 0, 7, false, 0, 2).tags());
    }

    @Test
    void unitGroupExpandThreadsTagsOntoEveryUnit() {
        int tags = SimUnitTags.DIRECT_HIT_IMMUNE | SimUnitTags.MECH;
        SimUnitGroup group = new SimUnitGroup("dread", "dn", 3, 1, 1, 5, 4, true, 1, false, true, 4, tags);

        List<SimUnit> units = group.expand();

        assertEquals(3, units.size());
        for (SimUnit unit : units) {
            assertEquals(tags, unit.tags());
        }
        // The rest of the expansion contract is unchanged (damaged-first, extra dice on last).
        assertTrue(units.get(0).startsDamaged());
        assertEquals(2, units.get(2).diceCount());
    }
}
