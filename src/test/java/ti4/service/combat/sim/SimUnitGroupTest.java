package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SimUnitGroupTest {

    private static SimUnitGroup group(int quantity, int dicePerUnit, int extraDice, int startsDamagedCount) {
        return new SimUnitGroup("dreadnought", "dn", quantity, dicePerUnit, extraDice, 5, true, startsDamagedCount, 4);
    }

    @Test
    void expandPutsDamagedUnitsFirstAndExtraDiceLast() {
        List<SimUnit> units = group(3, 1, 2, 1).expand();

        assertEquals(3, units.size());
        assertEquals(new SimUnit(1, 5, true, true, 4), units.get(0));
        assertEquals(new SimUnit(1, 5, true, false, 4), units.get(1));
        assertEquals(new SimUnit(3, 5, true, false, 4), units.get(2));
    }

    @Test
    void negativeExtraDiceSpillAcrossUnitsFromTheBack() {
        List<SimUnit> units = group(3, 1, -2, 0).expand();

        assertEquals(1, units.get(0).diceCount());
        assertEquals(0, units.get(1).diceCount());
        assertEquals(0, units.get(2).diceCount());
        assertEquals(1, group(3, 1, -2, 0).totalDice());
    }

    @Test
    void totalDiceNeverGoesNegative() {
        assertEquals(0, group(2, 1, -5, 0).totalDice());
        assertEquals(
                0,
                group(2, 1, -5, 0).expand().stream()
                        .mapToInt(SimUnit::diceCount)
                        .sum());
    }

    @Test
    void validatesItsArguments() {
        assertThrows(IllegalArgumentException.class, () -> group(0, 1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> group(2, -1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> group(2, 1, 0, 3));
        assertThrows(IllegalArgumentException.class, () -> new SimUnitGroup("carrier", "cv", 1, 1, 0, 9, false, 1, 3));
        assertThrows(IllegalArgumentException.class, () -> new SimUnitGroup("carrier", "cv", 1, 1, 0, 0, false, 0, 3));
        // fighter implies ship, for both the group and the expanded unit.
        assertThrows(
                IllegalArgumentException.class,
                () -> new SimUnitGroup("fighter", "ff", 1, 1, 0, 9, false, 0, true, false, 0.5));
        assertThrows(IllegalArgumentException.class, () -> new SimUnit(1, 9, false, false, true, false, 0.5));
    }

    @Test
    void expandForwardsTargetClassFlags() {
        List<SimUnit> fighters = new SimUnitGroup("fighter", "ff", 2, 1, 0, 9, false, 0, true, true, 0.5).expand();
        assertTrue(fighters.get(0).fighter());
        assertTrue(fighters.get(0).ship());

        List<SimUnit> mechs = new SimUnitGroup("mech", "mf", 1, 1, 0, 6, true, 0, false, false, 2).expand();
        assertFalse(mechs.get(0).fighter());
        assertFalse(mechs.get(0).ship());
    }

    @Test
    void expandThreadsTheFirstRoundThreshold() {
        List<SimUnit> units = new SimUnitGroup("cruiser", "ca", 2, 1, 0, 7, 6, false, 0, false, true, 2).expand();
        assertEquals(7, units.get(0).hitsOn());
        assertEquals(6, units.get(0).firstRoundHitsOn());
        assertEquals(6, units.get(1).firstRoundHitsOn());

        assertThrows(
                IllegalArgumentException.class,
                () -> new SimUnitGroup("cruiser", "ca", 1, 1, 0, 7, 0, false, 0, false, true, 2));
        assertThrows(IllegalArgumentException.class, () -> new SimUnit(1, 7, 12, false, false, false, true, 2));
    }

    @Test
    void compatConstructorsDefaultToTheSteadyThreshold() {
        assertEquals(5, group(1, 1, 0, 0).firstRoundHitsOn());
        assertEquals(5, new SimUnit(1, 5, true, 4).firstRoundHitsOn());
    }

    @Test
    void compatConstructorsDefaultToNonFighterShip() {
        SimUnitGroup compatGroup = group(1, 1, 0, 0);
        assertFalse(compatGroup.fighter());
        assertTrue(compatGroup.ship());

        SimUnit compatUnit = new SimUnit(1, 5, true, 4);
        assertFalse(compatUnit.fighter());
        assertTrue(compatUnit.ship());
    }
}
