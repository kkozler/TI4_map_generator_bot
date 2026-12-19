package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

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

    public SimCampaignSpec(
            CombatSimStateMapper.SimBattleSpec spaceSpec, CombatSimStateMapper.SimBattleSpec invasionSpec) {
        this(spaceSpec, invasionSpec, emptyBindings(invasionSpec));
    }

    @Override
    public List<int[]> invasionVolleyCrossBindings() {
        List<int[]> copy = new ArrayList<>(invasionVolleyCrossBindings.size());
        for (int[] binding : invasionVolleyCrossBindings) {
            copy.add(binding.clone());
        }
        return List.copyOf(copy);
    }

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
