package ti4.service.combat.sim;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ti4.ResourceHelper;
import ti4.json.JsonMapperManager;
import ti4.model.Mapper;
import ti4.service.combat.odds.whatif.WhatIfToggles;
import ti4.testUtils.BaseTi4Test;
import tools.jackson.databind.JavaType;

class SimEffectCatalogTest extends BaseTi4Test {

    @Test
    void everyEntryInTheDataFolderIsWellFormed() {
        List<SimEffectEntry> raw = rawEntries();
        List<String> invalid = raw.stream()
                .filter(entry -> !entry.isValid())
                .map(SimEffectEntry::getAlias)
                .toList();

        assertThat(invalid).isEmpty();
        assertThat(SimEffectCatalog.entries()).hasSameSizeAs(raw);
    }

    @Test
    void aliasesAreUnique() {
        Set<String> seen = new HashSet<>();
        List<String> duplicates = SimEffectCatalog.entries().stream()
                .map(SimEffectEntry::getAlias)
                .filter(alias -> !seen.add(alias))
                .toList();

        assertThat(duplicates).isEmpty();
    }

    @Test
    void everyGrantNamesAComponentThatExists() {
        List<String> missing = new ArrayList<>();
        for (SimEffectEntry entry : SimEffectCatalog.entries()) {
            for (SimEffectEntry.Grant grant : entry.getGrantedBy()) {
                if (!componentExists(grant)) {
                    missing.add(entry.getAlias() + " -> " + grant.getType() + " " + grant.getAlias());
                }
            }
        }

        assertThat(missing).isEmpty();
    }

    @Test
    void everySimulatorEffectBuildsFromItsData() {
        for (SimEffectEntry entry : SimEffectCatalog.entries()) {
            SimEffectEntry.Spec spec = entry.getEffect();
            if (!spec.getType().buildsSimEffect()) continue;
            int amount = spec.getAmount() == null ? 1 : spec.getAmount();

            assertThat(spec.getType().build(spec, amount)).as(entry.getAlias()).isNotNull();
        }
    }

    @Test
    void everyCombatModifierEffectNamesALoadedModifier() {
        List<String> modifiers = SimEffectCatalog.entries().stream()
                .map(SimEffectEntry::getEffect)
                .filter(spec -> spec.getType() == SimEffectType.COMBAT_MODIFIER)
                .map(SimEffectEntry.Spec::getModifier)
                .toList();

        assertThat(modifiers)
                .isNotEmpty()
                .allMatch(alias -> Mapper.getCombatModifiers().containsKey(alias));
    }

    @Test
    void switchTokensUseTheEffectPrefixOrTheGravitonToken() {
        assertThat(SimEffectCatalog.switches())
                .extracting(entry -> entry.getToggle().getToken())
                .allMatch(token -> token.startsWith(WhatIfToggles.EFFECT_TOKEN_PREFIX)
                        || WhatIfToggles.GRAVITON_TOKEN.equals(token));
    }

    @Test
    void entriesSharingATokenSitTogetherSoTheFirstOfferedOneWins() {
        Map<String, List<Integer>> positions = new LinkedHashMap<>();
        List<SimEffectEntry> switches = SimEffectCatalog.switches();
        for (int i = 0; i < switches.size(); i++) {
            positions
                    .computeIfAbsent(switches.get(i).getToggle().getToken(), token -> new ArrayList<>())
                    .add(i);
        }

        assertThat(positions.values())
                .allMatch(indexes -> indexes.getLast() - indexes.getFirst() == indexes.size() - 1);
    }

    private static boolean componentExists(SimEffectEntry.Grant grant) {
        String alias = grant.getAlias();
        return switch (grant.getType()) {
            case TECH, TECH_READY -> Mapper.getTech(alias) != null;
            case ABILITY -> Mapper.isValidAbility(alias);
            case UNIT -> Mapper.getUnit(alias) != null;
            case LEADER_UNLOCKED, LEADER_READY, LEADER_LOCKED -> Mapper.getLeader(alias) != null;
            case ACTION_CARD -> Mapper.isValidActionCard(alias);
            case PROMISSORY -> Mapper.getPromissoryNote(alias) != null;
        };
    }

    private static List<SimEffectEntry> rawEntries() {
        JavaType listType =
                JsonMapperManager.basic().getTypeFactory().constructCollectionType(List.class, SimEffectEntry.class);
        File[] files = new File(ResourceHelper.getDataFolder("sim_effects"))
                .listFiles(file -> file.getName().endsWith(".json"));
        assertThat(files).isNotEmpty();
        List<SimEffectEntry> entries = new ArrayList<>();
        for (File file : files) {
            entries.addAll(JsonMapperManager.basic().readValue(file, listType));
        }
        return entries;
    }
}
