package me.stolyy.heroes.hero;

import me.stolyy.heroes.util.Configs;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

/**
 * Values several abilities of one hero have in common. They live once under {@code shared.<name>} in
 * the hero file, and every ability section (or nested section) with {@code shared_block: <name>}
 * reads them as if they were its own. A key may be set in one of the two places only: a copy left in
 * the ability would silently win over the shared value.
 */
public final class SharedBlocks {
    private static final String REFERENCE_KEY = "shared_block";
    private static final String BLOCKS_ROOT = "shared";

    private SharedBlocks() {}

    /** A copy of {@code section} with its shared values filled in. */
    public static ConfigurationSection resolvedCopy(ConfigurationSection section, ConfigurationSection heroConfig) {
        MemoryConfiguration copy = new MemoryConfiguration();
        for (String key : section.getKeys(true)) {
            if (!section.isConfigurationSection(key)) copy.set(key, section.get(key));
        }
        mergeInto(copy, heroConfig);
        return copy;
    }

    /** Fills in the shared values {@code section} and its nested sections ask for. Changes {@code section}, so pass a copy. */
    public static void mergeInto(ConfigurationSection section, ConfigurationSection heroConfig) {
        if (section.contains(REFERENCE_KEY)) {
            String name = Configs.requireString(section, REFERENCE_KEY);
            ConfigurationSection block = Configs.requireSection(heroConfig, BLOCKS_ROOT + "." + name);
            for (String key : block.getKeys(true)) {
                if (block.isConfigurationSection(key)) continue;
                if (section.contains(key)) {
                    throw new IllegalStateException("'" + key + "' is set both in " + BLOCKS_ROOT + "." + name
                            + " and in the ability that uses it; keep one of them");
                }
                section.set(key, block.get(key));
            }
        }
        for (String key : section.getKeys(false)) {
            ConfigurationSection nested = section.getConfigurationSection(key);
            if (nested != null) mergeInto(nested, heroConfig);
        }
    }
}
