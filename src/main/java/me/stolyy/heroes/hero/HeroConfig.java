package me.stolyy.heroes.hero;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.command.admin.BalanceTree;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.PatchNotesLog;
import me.stolyy.heroes.util.YmlPaths;
import me.stolyy.heroes.util.YmlSurgeon;
import me.stolyy.heroes.vfx.ui.gui.AbilityLoreValues;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.stream.Collectors;

/**
 * Handles reading/writing to hero yml files for the balance command,
 * and owns all hero config loading/lookup state.
 */
public class HeroConfig {

    // Concurrent: read off-thread by Discord bot autocomplete and /games formatting during reloads.
    private static final Map<String, YamlConfiguration> heroConfigs = new ConcurrentHashMap<>();
    // Concurrent: read off-thread via PlayerStats.smashLevel() during async board seeding, autosave, and chat formatting.
    private static final Set<String> adminOnlyHeroes = ConcurrentHashMap.newKeySet();
    private static final Map<String, String> HERO_ALIASES = Map.ofEntries(
            Map.entry("void", "voidcrawler"),
            Map.entry("skull", "skullfire"),
            Map.entry("spiderman", "spooderman"),
            Map.entry("spidey", "spooderman"),
            Map.entry("spider", "spooderman")
    );
    private static YamlConfiguration defaultConfig;

    // -----------------------------------------------------------------------
    // Loading
    // -----------------------------------------------------------------------

    public static void load() {
        heroConfigs.clear();
        adminOnlyHeroes.clear();
        AbilityLoreValues.clear();

        File heroesFolder = new File(Heroes.getInstance().getDataFolder(), "heroes");
        if (!heroesFolder.exists()) {
            heroesFolder.mkdirs();
        }

        // Load Default Config
        File defaultFile = new File(heroesFolder, "default.yml");
        if (!defaultFile.exists()) {
            throw new IllegalStateException("Missing required heroes/default.yml in " + heroesFolder.getPath());
        }
        defaultConfig = YamlConfiguration.loadConfiguration(defaultFile);

        // Load Hero Configs
        File[] files = heroesFolder.listFiles((dir, name) -> name.endsWith(".yml") && !name.equals("default.yml"));
        if (files == null) return;

        List<String> loaded = new ArrayList<>();
        for (File file : files) {
            String heroName = file.getName().replace(".yml", "");
            try {
                YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
                config.setDefaults(defaultConfig);
                config.options().copyDefaults(true);

                heroConfigs.put(heroName.toLowerCase(), config);
                if (config.getBoolean("admin-only", false)) {
                    adminOnlyHeroes.add(heroName.toLowerCase());
                }
                AbilityLoreValues.load(heroName, config);
                loaded.add(heroName);
            } catch (Exception e) {
                Heroes.getInstance().getLogger().log(Level.SEVERE, "Error loading hero file: " + file.getName(), e);
            }
        }
        Collections.sort(loaded);
        Heroes.getInstance().getLogger().info(
                "Loaded " + loaded.size() + " hero archetypes: " + String.join(", ", loaded));
        me.stolyy.heroes.vfx.cosmetic.ModelSkinAliases.rebuild();
    }

    /**
     * Reloads the config archetype for a single hero without touching active hero instances.
     */
    public static void reload(String heroName) {
        // default.yml is the fallback layer UNDER every hero config — an edit there invalidates
        // all loaded archetypes, so it escalates to the full reload. (Putting default.yml into
        // the hero map under "default", as this used to, left defaultConfig itself stale.)
        if (heroName.equalsIgnoreCase("default")) {
            load();
            return;
        }

        File heroesFolder = new File(Heroes.getInstance().getDataFolder(), "heroes");
        File file = new File(heroesFolder, heroName.toLowerCase() + ".yml");
        if (!file.exists()) return;

        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
        if (defaultConfig != null) {
            config.setDefaults(defaultConfig);
            config.options().copyDefaults(true);
        }
        heroConfigs.put(heroName.toLowerCase(), config);
        AbilityLoreValues.load(heroName, config);
        // Keep the admin-only registry in step — load() derives it, so the per-hero path must too.
        if (config.getBoolean("admin-only", false)) adminOnlyHeroes.add(heroName.toLowerCase());
        else adminOnlyHeroes.remove(heroName.toLowerCase());
        me.stolyy.heroes.vfx.cosmetic.ModelSkinAliases.rebuild();
    }

    public static void clear() {
        heroConfigs.clear();
        adminOnlyHeroes.clear();
    }

    // -----------------------------------------------------------------------
    // Lookup
    // -----------------------------------------------------------------------

    /** What {@code heroName}'s file says right now, on top of default.yml, without loading either. */
    public static YamlConfiguration readFile(String heroName) {
        YamlConfiguration defaults = Configs.readFile(getFile("default"));
        if (heroName.equalsIgnoreCase("default")) return defaults;
        YamlConfiguration yaml = Configs.readFile(getFile(heroName));
        yaml.setDefaults(defaults);
        yaml.options().copyDefaults(true);
        return yaml;
    }

    public static YamlConfiguration getConfig(String heroName) {
        if (heroName.equalsIgnoreCase("default")) return defaultConfig;
        return heroConfigs.get(heroName.toLowerCase());
    }

    public static File getFile(String heroName) {
        return new File(Heroes.getInstance().getDataFolder(), "heroes/" + heroName.toLowerCase() + ".yml");
    }

    public static List<String> getAvailableNames() {
        return new ArrayList<>(heroConfigs.keySet());
    }

    /**
     * The hero id for what someone typed: an id, a {@link #commandName} or an alias. Anything else comes back in
     * lowercase, for {@link #exists} to turn down.
     */
    public static String resolve(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        String heroId = HERO_ALIASES.getOrDefault(lower, lower);
        if (heroConfigs.containsKey(heroId)) return heroId;
        return heroConfigs.keySet().stream().filter(id -> commandName(id).equals(heroId)).findFirst().orElse(heroId);
    }

    /** What a hero is called in commands: the display name as one lowercase word, which can differ from the id (pokita). */
    public static String commandName(String heroId) {
        return assetKey(heroId);
    }

    /** Underscore-escaped ability display names configured on {@code heroName}, plus {@code Jab}. */
    public static List<String> abilityDisplayNames(String heroName) {
        List<String> names = new ArrayList<>();
        names.add("Jab");
        YamlConfiguration config = getConfig(heroName);
        if (config == null) return names;
        for (String slot : List.of("primary", "secondary", "smash")) {
            String name = config.getString("abilities." + slot + ".name");
            if (name != null && !name.isEmpty()) names.add(name.replace(' ', '_'));
        }
        for (Map<?, ?> passive : config.getMapList("abilities.passives")) {
            Object name = passive.get("name");
            if (name != null && !name.toString().isEmpty()) names.add(name.toString().replace(' ', '_'));
        }
        return names;
    }

    public static boolean exists(String heroName) {
        if (heroName.equalsIgnoreCase("default")) return defaultConfig != null;
        return heroConfigs.containsKey(heroName.toLowerCase());
    }

    public static boolean isAdminOnly(String heroName) {
        return adminOnlyHeroes.contains(heroName.toLowerCase());
    }

    // Unlock economy: per-hero unlock block, falling back to default.yml's via copyDefaults.
    private static YamlConfiguration requireHeroConfig(String heroName) {
        YamlConfiguration config = getConfig(heroName);
        if (config == null) {
            throw new IllegalStateException("Unknown hero config: " + heroName);
        }
        return config;
    }

    public static boolean isDefaultUnlocked(String heroName) {
        return Configs.requireBoolean(requireHeroConfig(heroName), "unlock.default-unlocked");
    }

    public static int getUnlockCost(String heroName) {
        return Configs.requireInt(requireHeroConfig(heroName), "unlock.token-cost");
    }

    public static int getSmashLevelRequirement(String heroName) {
        return Configs.requireInt(requireHeroConfig(heroName), "unlock.smash-level-requirement");
    }

    /** Display name: the hero yml's {@code name:} field when present (so renaming a hero
     *  visually is a one-line yml edit), else the prettified key ("heavy_blow" → "Heavy Blow"). */
    public static String formatName(String heroName) {
        YamlConfiguration config = getConfig(heroName.toLowerCase());
        String display = config != null ? config.getString("name") : null;
        if (display != null && !display.isEmpty()) return display;
        return Arrays.stream(heroName.split("_"))
                .map(s -> s.substring(0, 1).toUpperCase() + s.substring(1).toLowerCase())
                .collect(Collectors.joining(" "));
    }

    /**
     * The resource-pack key segment for a hero: lowercase display name, spaces stripped —
     * matches what CosmeticManager emits from Hero.getName(), so skin previews and equipped
     * gear always agree even when the display name differs from the config key (pokita).
     */
    public static String assetKey(String heroName) {
        YamlConfiguration config = getConfig(heroName.toLowerCase());
        String display = config != null ? config.getString("name") : null;
        if (display == null || display.isEmpty()) return heroName.toLowerCase();
        return display.toLowerCase().replace(" ", "");
    }

    // -----------------------------------------------------------------------
    // Balance command helpers
    // -----------------------------------------------------------------------

    /** Ability slots {@code /balance} accepts without the {@code abilities.} prefix. */
    public static final List<String> ABILITY_SHORTHANDS = List.of("primary", "secondary", "smash", "passives");

    /**
     * Expands a leading ability-slot shorthand ({@code primary.damage} to {@code abilities.primary.damage})
     * unless the hero's yml has that name as a top-level key of its own.
     */
    public static String[] expandShorthand(String heroName, String[] segments) {
        if (segments.length == 0 || !ABILITY_SHORTHANDS.contains(segments[0].toLowerCase(Locale.ROOT))
                || getConfig(heroName).contains(segments[0])) {
            return segments;
        }
        String[] expanded = new String[segments.length + 1];
        expanded[0] = "abilities";
        System.arraycopy(segments, 0, expanded, 1, segments.length);
        return expanded;
    }

    /**
     * Gets available keys at a given path in the hero config.
     * Supports list traversal by entry id (e.g., "abilities.passives" returns type names, see {@link YmlPaths}).
     * Used for tab completion.
     */
    public static List<String> getConfigKeys(String heroName, String path) {
        YamlConfiguration config = getConfig(heroName);
        if (config == null) return Collections.emptyList();
        return YmlPaths.childKeys(YmlPaths.resolve(config, path.split("\\.")));
    }

    /**
     * Gets a leaf value from the hero config.
     * Supports list traversal by entry id (e.g., "abilities.passives.bulkslam.damage",
     * "abilities.smash.modifiers.DAMAGE_TAKEN.mult").
     * Returns null for non-leaf values (sections, lists, maps).
     */
    public static String getValue(String heroName, String path) {
        YamlConfiguration config = getConfig(heroName);
        if (config == null) return null;

        Object resolved = YmlPaths.resolve(config, path.split("\\."));
        return YmlPaths.isScalar(resolved) ? resolved.toString() : null;
    }

    /**
     * Sets a value in the hero config and saves, then reloads THIS hero's archetype so the edit
     * is live for the next hero construction without a full /balance reload.
     * Supports list traversal by type name (e.g., "abilities.passives.bulkslam.damage").
     *
     * <p>Written via {@link YmlSurgeon} text surgery, NOT a YamlConfiguration round-trip — the
     * round-trip strips every comment that isn't attached to a config path, which is most of a
     * hero yml (inline {@code # FILL} notes and everything inside ability lists). Throws
     * {@link IllegalStateException} with the reason when the path can't be located.
     */
    public static boolean setValue(String heroName, String path, String value, String editor) {
        File file = getFile(heroName);
        if (!file.exists()) return false;

        // The path must already resolve to a scalar leaf — the surgeon walks the document by
        // first match, and a strict pre-check keeps an invalid path (typo'd level) from ever
        // landing on some deeper line that happens to share the key name.
        String oldValue = getValue(heroName, path);
        if (oldValue == null) {
            throw new IllegalStateException("'" + path + "' is not an existing value in "
                    + heroName + " — /balance can edit existing keys only");
        }
        if (oldValue.equalsIgnoreCase(value)) {
            return true;
        }

        String original;
        try {
            original = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read " + file.getName(), e);
        }

        YmlSurgeon.setScalar(file, path.split("\\."), value);
        reload(heroName);

        // Transactional verify: re-resolve the path from the edited file. A mismatch means the
        // surgery hit a different line than strict path resolution — restore and refuse.
        String now = getValue(heroName, path);
        if (now == null || !now.equalsIgnoreCase(value)) {
            try {
                Files.writeString(file.toPath(), original, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("Bad edit AND restore failed for " + file.getName(), e);
            }
            reload(heroName);
            throw new IllegalStateException("Edit verification failed ('" + path + "' reads back as "
                    + now + ") — " + file.getName() + " was restored unchanged");
        }
        PatchNotesLog.record(heroName.toLowerCase(Locale.ROOT), path, oldValue, now, editor);
        return true;
    }

    /**
     * Handles the balance command logic for get/set operations. Returns true only when a value was changed.
     */
    public static boolean handleConfigCommand(Player player, String heroName, String[] pathArgs) {
        String fullPath = String.join(".", expandShorthand(heroName, pathArgs));
        String pathWithoutLast = String.join(".",
                expandShorthand(heroName, Arrays.copyOfRange(pathArgs, 0, Math.max(0, pathArgs.length - 1))));

        // Try as GET first
        Object node = YmlPaths.resolve(getConfig(heroName), fullPath.split("\\."));
        if (YmlPaths.isScalar(node)) {
            player.sendMessage(Component.text(fullPath + " = " + node, NamedTextColor.GREEN));
            return false;
        }

        // A section: show everything under it
        if (node != null) {
            BalanceTree.send(player, commandName(heroName), Arrays.asList(pathArgs), node,
                    heroName.equalsIgnoreCase("default") ? null : "default");
            return false;
        }

        // Try as SET (last arg is value)
        if (pathArgs.length >= 2) {
            String value = pathArgs[pathArgs.length - 1];
            String previous = getValue(heroName, pathWithoutLast);
            try {
                if (setValue(heroName, pathWithoutLast, value, player.getName())) {
                    player.sendMessage(BalanceTree.changed(pathWithoutLast, previous, value));
                    return true;
                }
            } catch (IllegalStateException e) {
                // Surgery failures carry the exact reason (path not found / not a scalar /
                // would corrupt the file) — show it rather than the generic path error.
                player.sendMessage(Component.text(e.getMessage(), NamedTextColor.RED));
                return false;
            }
        }

        player.sendMessage(Component.text("Path not found: " + fullPath, NamedTextColor.RED));
        return false;
    }
}
