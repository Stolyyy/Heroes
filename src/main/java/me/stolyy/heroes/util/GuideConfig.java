package me.stolyy.heroes.util;

import me.stolyy.heroes.Heroes;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code guide.yml}: the {@code /guide} topics. A topic is one block under {@code topics:}; the home page
 * lists {@code home.topics} in order. Every cross-reference and action is checked at load, so a typo is a
 * startup (or {@code /balance reload}) error rather than a dead link in chat.
 */
public final class GuideConfig {

    /** A page button: {@code run} executes {@code command} on click, otherwise it is put in the chat box. */
    public record Action(String label, String command, boolean run) {}

    public record Topic(String id, String name, String summary, List<String> lines, List<Action> actions,
                        List<String> seeAlso, @Nullable String permission) {}

    /** Every {@code format.*} string the guide renders; checked at load. */
    private static final List<String> FORMAT_KEYS = List.of("topic-entry", "topic-hover", "page-header",
            "action-run", "action-suggest", "action-run-hover", "action-suggest-hover", "see-also",
            "see-also-entry", "separator", "back", "back-hover", "unknown-topic");

    private static ConfigurationSection config;
    private static Map<String, Topic> topics = Map.of();
    private static List<String> homeTopics = List.of();

    private GuideConfig() {}

    public static void load() {
        File file = new File(Heroes.getInstance().getDataFolder(), "guide.yml");
        if (!file.exists()) {
            Heroes.getInstance().saveResource("guide.yml", false);
        }
        YamlConfiguration loaded = YamlConfiguration.loadConfiguration(file);

        Map<String, Topic> parsed = new LinkedHashMap<>();
        ConfigurationSection topicsSection = Configs.requireSection(loaded, "topics");
        for (String id : topicsSection.getKeys(false)) {
            parsed.put(id.toLowerCase(Locale.ROOT), parseTopic(id, Configs.requireSection(topicsSection, id)));
        }

        List<String> home = requireStringList(Configs.requireSection(loaded, "home"), "topics");
        for (String id : home) requireTopic(parsed, id, "home.topics");
        for (Topic topic : parsed.values()) {
            for (String id : topic.seeAlso()) requireTopic(parsed, id, "topics." + topic.id() + ".see_also");
        }
        Configs.requireString(loaded, "title");
        Configs.requireString(loaded, "home.intro");
        ConfigurationSection format = Configs.requireSection(loaded, "format");
        for (String key : FORMAT_KEYS) Configs.requireString(format, key);

        config = loaded;
        topics = parsed;
        homeTopics = home.stream().map(id -> id.toLowerCase(Locale.ROOT)).toList();
    }

    private static Topic parseTopic(String id, ConfigurationSection section) {
        List<Action> actions = new ArrayList<>();
        if (section.contains("actions")) {
            List<Map<?, ?>> raw = section.getMapList("actions");
            for (int i = 0; i < raw.size(); i++) {
                actions.add(parseAction(id, i, raw.get(i)));
            }
        }
        List<String> seeAlso = section.contains("see_also") ? requireStringList(section, "see_also") : List.of();
        return new Topic(id, Configs.requireString(section, "name"), Configs.requireString(section, "summary"),
                requireStringList(section, "lines"), List.copyOf(actions), seeAlso, section.getString("permission"));
    }

    private static Action parseAction(String topicId, int index, Map<?, ?> raw) {
        String where = "guide.yml topics." + topicId + ".actions[" + index + "]";
        Object label = raw.get("label");
        if (label == null) throw new IllegalStateException(where + " has no label");
        Object run = raw.get("run");
        Object suggest = raw.get("suggest");
        if ((run == null) == (suggest == null)) {
            throw new IllegalStateException(where + " needs exactly one of 'run' or 'suggest'");
        }
        String command = (run != null ? run : suggest).toString();
        if (!command.startsWith("/")) {
            throw new IllegalStateException(where + " command must start with '/': " + command);
        }
        return new Action(label.toString(), command, run != null);
    }

    private static List<String> requireStringList(ConfigurationSection section, String key) {
        if (!section.isList(key)) {
            throw new IllegalStateException("guide.yml key '" + section.getCurrentPath()
                    + (section.getCurrentPath().isEmpty() ? "" : ".") + key + "' must be a list");
        }
        return List.copyOf(section.getStringList(key));
    }

    private static void requireTopic(Map<String, Topic> parsed, String id, String where) {
        if (!parsed.containsKey(id.toLowerCase(Locale.ROOT))) {
            throw new IllegalStateException("guide.yml " + where + " names topic '" + id
                    + "', but there is no topics." + id + " block");
        }
    }

    /** The page title shown above the topic list. */
    public static String title() {
        return Configs.requireString(config, "title");
    }

    public static String homeIntro() {
        return Configs.requireString(config, "home.intro");
    }

    /** A chrome string under {@code format:} (buttons, links, errors). */
    public static String format(String key) {
        return Configs.requireString(config, "format." + key);
    }

    /** Home page topics, in order. */
    public static List<Topic> homeTopics() {
        return homeTopics.stream().map(topics::get).toList();
    }

    public static Collection<Topic> allTopics() {
        return topics.values();
    }

    /** The topic with this id (any case), or null when there is none. */
    public static @Nullable Topic topic(String id) {
        return topics.get(id.toLowerCase(Locale.ROOT));
    }
}
