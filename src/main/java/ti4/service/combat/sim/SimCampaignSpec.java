package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One full space-then-ground campaign at the spec level (Milestone 8, decision 6): the space
 * battle's spec, the invasion's spec, and the cross-battle binding table that lets the campaign
 * runner ({@code CombatSimulator.simulateCampaign}) silence bombardment-class shooters whose
 * space-leg carrier did not survive the space battle. Built by
 * {@code CombatSimStateMapper.mapCampaign}; both nested specs are plain data (groups, volleys,
 * effects — no {@code Game}/{@code Player} references), so the engine stays pure.
 *
 * <p><b>The cross-binding table</b> is parallel to {@code invasionSpec.volleys()} — the
 * invasion's EXPANDED volley list, in its order. Entry {@code v} is either empty (the volley
 * carries no cross-binding: Space Cannon Defence, defender-shot volleys) or one {@code int} per
 * shooter of volley {@code v} in expansion order: the index of that shooter's carrier in the
 * space spec's expanded attacker unit list ({@code spaceSpec.attackerUnits()} order), or
 * {@code -1} for a shooter with no space-leg carrier (an adjacent-tile Kalora bombarder, a
 * synthetic, or a bombarder type absent from the space fleet), which fires unconditionally.
 * This is deliberately a construct of its own, separate from
 * {@link SimVolleyUnit#boundUnitIndex()}: the invasion's own bound shooters (the Space Cannon
 * Defence rule) keep resolving against the invasion spec's sides untouched — no unit list is
 * ever swapped under a spec with bound shooters.
 *
 * @param spaceSpec the campaign's space leg, or {@code null} for a campaign without one (the
 *     invasion then runs every iteration and the cross-bindings are inert — the pure-invasion
 *     degenerate form); when present its kind must be {@link SimCombatKind#SPACE}
 * @param invasionSpec the campaign's ground leg (kind {@link SimCombatKind#GROUND}), exactly a
 *     standalone invasion spec — bombardment, Space Cannon Defence, Harrow, ground rounds
 * @param invasionVolleyCrossBindings the cross-binding table described above (deep-copied; the
 *     accessor returns a deep copy)
 */
public record SimCampaignSpec(
        CombatSimStateMapper.SimBattleSpec spaceSpec,
        CombatSimStateMapper.SimBattleSpec invasionSpec,
        List<int[]> invasionVolleyCrossBindings) {

    public SimCampaignSpec {
        Objects.requireNonNull(invasionSpec, "invasionSpec");
        Objects.requireNonNull(invasionVolleyCrossBindings, "invasionVolleyCrossBindings");
        if (invasionSpec.kind() != SimCombatKind.GROUND) {
            throw new IllegalArgumentException("invasionSpec must be a GROUND spec, got " + invasionSpec.kind());
        }
        if (spaceSpec != null && spaceSpec.kind() != SimCombatKind.SPACE) {
            throw new IllegalArgumentException("spaceSpec must be a SPACE spec, got " + spaceSpec.kind());
        }
        List<SimVolley> volleys = invasionSpec.volleys();
        if (invasionVolleyCrossBindings.size() != volleys.size()) {
            throw new IllegalArgumentException("cross-binding table has " + invasionVolleyCrossBindings.size()
                    + " entries for " + volleys.size() + " invasion volleys");
        }
        int spaceAttackerUnits = spaceSpec == null ? 0 : totalUnits(spaceSpec.attackerGroups());
        List<int[]> copied = new ArrayList<>(invasionVolleyCrossBindings.size());
        for (int v = 0; v < invasionVolleyCrossBindings.size(); v++) {
            int[] binding = Objects.requireNonNull(invasionVolleyCrossBindings.get(v), "cross-binding entry");
            int shooters = volleys.get(v).shooters().size();
            if (binding.length != 0 && binding.length != shooters) {
                throw new IllegalArgumentException("cross-binding entry " + v + " has " + binding.length
                        + " indices for a volley of " + shooters + " shooters");
            }
            for (int index : binding) {
                if (index < -1 || (spaceSpec != null && index >= spaceAttackerUnits)) {
                    throw new IllegalArgumentException("cross-binding index " + index
                            + " out of range for a space attacker of " + spaceAttackerUnits + " units");
                }
            }
            copied.add(binding.clone());
        }
        invasionVolleyCrossBindings = List.copyOf(copied);
    }

    /** Campaign without cross-bindings — every bombardment-class shooter fires unconditionally. */
    public SimCampaignSpec(
            CombatSimStateMapper.SimBattleSpec spaceSpec, CombatSimStateMapper.SimBattleSpec invasionSpec) {
        this(spaceSpec, invasionSpec, emptyBindings(invasionSpec));
    }

    /** Deep copy, so no caller can mutate the table under the record. */
    @Override
    public List<int[]> invasionVolleyCrossBindings() {
        List<int[]> copy = new ArrayList<>(invasionVolleyCrossBindings.size());
        for (int[] binding : invasionVolleyCrossBindings) {
            copy.add(binding.clone());
        }
        return List.copyOf(copy);
    }

    /**
     * Whether the space leg is a contested space battle — a non-empty defender side — whose
     * outcome gates the invasion. {@code false} both for a campaign without a space leg and for
     * an uncontested gauntlet leg (space volleys but no enemy ships), where the invasion always
     * runs (see the gate contract on {@code CombatSimulator.simulateCampaign}).
     */
    public boolean spaceContested() {
        return spaceSpec != null && !spaceSpec.defenderGroups().isEmpty();
    }

    private static List<int[]> emptyBindings(CombatSimStateMapper.SimBattleSpec invasionSpec) {
        Objects.requireNonNull(invasionSpec, "invasionSpec");
        int volleyCount = invasionSpec.volleys().size();
        List<int[]> bindings = new ArrayList<>(volleyCount);
        for (int v = 0; v < volleyCount; v++) {
            bindings.add(new int[0]);
        }
        return bindings;
    }

    private static int totalUnits(List<SimUnitGroup> groups) {
        int total = 0;
        for (SimUnitGroup group : groups) {
            total += group.quantity();
        }
        return total;
    }
}
