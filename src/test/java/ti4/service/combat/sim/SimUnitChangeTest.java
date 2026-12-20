package ti4.service.combat.sim;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import ti4.game.Player;
import ti4.model.UnitModel;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

class SimUnitChangeTest extends BaseTi4Test {

    private static final SimUnitChange INFANTRY_TO_MECH = new SimUnitChange(Map.of("gf", -1, "mf", 1));

    private final CombatTestHarness harness = new CombatTestHarness();
    private final Player l1z1x = harness.player("l1z1x");

    private UnitModel unit(String asyncId) {
        return l1z1x.getPriorityUnitByAsyncID(asyncId, null);
    }

    private SimSideInput side(Map<String, Integer> counts) {
        return SimSideInput.hypotheticalGround(l1z1x, counts);
    }

    @Test
    void aSwapReplacesOneUnitWithAnother() {
        SimSideInput changed = INFANTRY_TO_MECH.applyTo(side(Map.of("gf", 2)));

        assertThat(changed.unitCounts()).containsEntry(unit("gf"), 1).containsEntry(unit("mf"), 1);
    }

    @Test
    void aSwapWithNothingToRemoveLeavesTheSideAlone() {
        SimSideInput original = side(Map.of("mf", 1));

        assertThat(INFANTRY_TO_MECH.applyTo(original)).isSameAs(original);
    }

    @Test
    void aSwapThatCannotPlaceTheNewUnitKeepsTheOldOne() {
        // L1Z1X has four mechs; a fifth would break the unit limit, so the infantry stays.
        SimSideInput original = side(Map.of("gf", 1, "mf", 4));

        assertThat(INFANTRY_TO_MECH.applyTo(original)).isSameAs(original);
    }

    @Test
    void anAdditionStopsAtTheUnitLimit() {
        Player keleres = harness.player("keleresa");
        SimSideInput withFlagship = SimSideInput.hypothetical(keleres, Map.of("fs", 1));

        SimSideInput changed = new SimUnitChange(Map.of("fs", 1, "ca", 2)).applyTo(withFlagship);

        assertThat(changed.unitCounts())
                .containsEntry(keleres.getPriorityUnitByAsyncID("fs", null), 1)
                .containsEntry(keleres.getPriorityUnitByAsyncID("ca", null), 2);
    }
}
