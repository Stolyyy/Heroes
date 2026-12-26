package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.hero.SharedBlocks;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.util.TemplateConfig;
import me.stolyy.heroes.vfx.ui.GuiText;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * The optional {@code lore_values} list on an ability or passive: which of the ability's own values
 * the hero info menu shows under its description. Entries are parsed and checked when the hero
 * config loads, so a bad entry is a SEVERE at load naming hero, slot and entry (that slot then shows
 * no values), never an error when a player opens the menu. Values themselves are read when the menu
 * is built, so a {@code /balance} edit shows up at once.
 */
public final class AbilityLoreValues {
    private static final String KEY = "lore_values";
    private static final String LABELS = "gui.hero-info.lore-values.labels";
    private static final List<String> SLOTS = List.of("primary", "secondary", "smash");
    private static final Set<String> INLINE_KEYS = Set.of("key", "label");
    /** Keys the ability templates read in seconds (docs/DEVELOPMENT.md §2 units). */
    private static final Set<String> SECONDS_KEYS = Set.of("cooldown", "active_duration", "windup", "miss_cooldown");
    private static final DecimalFormat DECIMAL = new DecimalFormat("0.0##", DecimalFormatSymbols.getInstance(Locale.ROOT));

    private record Entry(String key, String label) {}

    /** hero -> slot id ({@code primary}, {@code passives[0]}, ...) -> entries; slots that failed to parse are absent. */
    private static final Map<String, Map<String, List<Entry>>> entries = new ConcurrentHashMap<>();

    private AbilityLoreValues() {}

    public static void clear() {
        entries.clear();
    }

    /** Parses and checks every {@code lore_values} list of one hero, replacing what was loaded for it. */
    public static void load(String heroName, ConfigurationSection heroConfig) {
        Map<String, List<Entry>> slots = new HashMap<>();
        for (String slot : SLOTS) {
            ConfigurationSection ability = heroConfig.getConfigurationSection("abilities." + slot);
            if (ability != null) parseSlot(heroName, slot, ability, heroConfig, slots);
        }
        List<Map<?, ?>> passives = heroConfig.getMapList("abilities.passives");
        for (int i = 0; i < passives.size(); i++) {
            parseSlot(heroName, passiveSlot(i), passiveSection(passives.get(i)), heroConfig, slots);
        }
        entries.put(heroName.toLowerCase(Locale.ROOT), slots);
    }

    /** Lore lines for the passive at {@code index} in {@code abilities.passives}. */
    public static List<Component> passiveLines(String heroName, int index, Map<?, ?> passive) {
        return lines(heroName, passiveSlot(index), passiveSection(passive));
    }

    /** Lore lines for an active slot ({@code primary}, {@code secondary}, {@code smash}). */
    public static List<Component> lines(String heroName, String slot, ConfigurationSection ability) {
        Map<String, List<Entry>> slots = entries.get(heroName.toLowerCase(Locale.ROOT));
        if (slots == null) {
            throw new IllegalStateException("lore_values for hero '" + heroName + "' were never loaded");
        }
        List<Entry> slotEntries = slots.getOrDefault(slot, List.of());
        if (slotEntries.isEmpty()) return List.of();
        ConfigurationSection values = SharedBlocks.resolvedCopy(ability, HeroConfig.getConfig(heroName));
        List<Component> lines = new ArrayList<>();
        for (Entry entry : slotEntries) {
            lines.add(line(values, entry));
        }
        return lines;
    }

    private static Component line(ConfigurationSection ability, Entry entry) {
        return GuiText.component("gui.hero-info.lore-values.line",
                "label", entry.label(), "value", format(entry.key(), resolve(ability, entry.key())));
    }

    private static void parseSlot(String heroName, String slot, ConfigurationSection ability,
                                  ConfigurationSection heroConfig, Map<String, List<Entry>> slots) {
        if (!ability.contains(KEY)) return;
        try {
            List<?> raw = ability.getList(KEY);
            if (raw == null) {
                throw new IllegalStateException(KEY + " must be a list");
            }
            ConfigurationSection values = SharedBlocks.resolvedCopy(ability, heroConfig);
            List<Entry> parsed = new ArrayList<>(raw.size());
            for (Object item : raw) {
                Entry entry = parseEntry(item);
                line(values, entry);
                parsed.add(entry);
            }
            slots.put(slot, parsed);
        } catch (Exception e) {
            Heroes.getInstance().getLogger().log(Level.SEVERE, "Hero '" + heroName + "' abilities." + slot + "."
                    + KEY + " is invalid, showing no values for it: " + e.getMessage());
        }
    }

    private static Entry parseEntry(Object item) {
        if (item instanceof String key) {
            return new Entry(key, defaultLabel(key));
        }
        if (item instanceof Map<?, ?> map) {
            for (Object k : map.keySet()) {
                if (!INLINE_KEYS.contains(String.valueOf(k))) {
                    throw new IllegalStateException("entry " + map + " has unknown field '" + k + "' (allowed: key, label)");
                }
            }
            Object key = map.get("key");
            if (!(key instanceof String keyString)) {
                throw new IllegalStateException("entry " + map + " needs a 'key' string");
            }
            Object label = map.get("label");
            return new Entry(keyString, label != null ? label.toString() : defaultLabel(keyString));
        }
        throw new IllegalStateException("entry '" + item + "' must be a key path or {key: ..., label: ...}");
    }

    private static String defaultLabel(String key) {
        String last = lastSegment(key);
        ConfigurationSection labels = Configs.requireSection(GameConfigManager.getMessagesConfig(), LABELS);
        if (!labels.contains(last)) {
            throw new IllegalStateException("no label for '" + key + "': add " + LABELS + "." + last
                    + " to messages.yml or write {key: " + key + ", label: \"...\"}");
        }
        return Configs.requireString(labels, last);
    }

    /**
     * The ability's own value, else for a top-level key the {@code templates.yml ability.*} default:
     * {@code BaseAbility} reads that section for every ability, so it is the template that applies
     * without knowing the kit. Nested paths must be set in the hero file.
     */
    private static Object resolve(ConfigurationSection ability, String key) {
        if (ability.contains(key)) return ability.get(key);
        ConfigurationSection template = TemplateConfig.requireSection("ability");
        if (!key.contains(".") && template.contains(key)) return template.get(key);
        throw new IllegalStateException("'" + key + "' is not set on this ability"
                + (key.contains(".") ? "" : " or in templates.yml ability." + key));
    }

    /**
     * Numbers keep the type the YML gives them; time is shown in seconds: keys in
     * {@link #SECONDS_KEYS} as written, {@code _ticks} divided by 20 and {@code _ms} by 1000.
     */
    private static String format(String key, Object value) {
        if (value instanceof ConfigurationSection || value instanceof List || value instanceof Map) {
            throw new IllegalStateException("'" + key + "' is a section or list, not a single value");
        }
        if (value instanceof Boolean flag) {
            return GuiText.raw(flag ? "gui.hero-info.lore-values.yes" : "gui.hero-info.lore-values.no");
        }
        if (!(value instanceof Number number)) {
            return value.toString();
        }
        String last = lastSegment(key);
        if (last.endsWith("_ticks")) return seconds(DECIMAL.format(number.doubleValue() / 20.0));
        if (last.endsWith("_ms")) return seconds(DECIMAL.format(number.doubleValue() / 1000.0));
        String plain = number instanceof Double || number instanceof Float
                ? DECIMAL.format(number.doubleValue())
                : number.toString();
        return SECONDS_KEYS.contains(last) ? seconds(plain) : plain;
    }

    private static String seconds(String value) {
        return GuiText.raw("gui.hero-info.lore-values.seconds", "value", value);
    }

    private static String lastSegment(String key) {
        return key.substring(key.lastIndexOf('.') + 1);
    }

    private static String passiveSlot(int index) {
        return "passives[" + index + "]";
    }

    private static ConfigurationSection passiveSection(Map<?, ?> passive) {
        return new MemoryConfiguration().createSection("passive", passive);
    }
}
