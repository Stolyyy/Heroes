package me.stolyy.heroes.util;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** What differs between two versions of a YML, by the paths {@code /bal} uses. */
public final class ConfigDiff {
    /** One value that differs; null where that version does not have it. */
    public record Change(String path, @Nullable String before, @Nullable String now) {}

    private ConfigDiff() {}

    public static List<Change> between(ConfigurationSection before, ConfigurationSection now) {
        Map<String, String> old = new LinkedHashMap<>();
        Map<String, String> current = new LinkedHashMap<>();
        collect(before, "", old);
        collect(now, "", current);
        Set<String> paths = new LinkedHashSet<>(current.keySet());
        paths.addAll(old.keySet());
        List<Change> changes = new ArrayList<>();
        for (String path : paths) {
            if (!Objects.equals(old.get(path), current.get(path))) {
                changes.add(new Change(path, old.get(path), current.get(path)));
            }
        }
        return changes;
    }

    private static void collect(Object node, String path, Map<String, String> into) {
        List<String> keys = YmlPaths.isScalar(node) ? List.of() : YmlPaths.childKeys(node);
        // A list whose entries have no names of their own, or share one, can only be compared whole.
        boolean addressable = !keys.isEmpty()
                && (!(node instanceof List<?> list) || new HashSet<>(keys).size() == list.size());
        if (!addressable) {
            if (!(node instanceof ConfigurationSection) && !(node instanceof Map<?, ?>)) into.put(path, String.valueOf(node));
            return;
        }
        for (String key : keys) {
            collect(YmlPaths.child(node, key), path.isEmpty() ? key : path + "." + key, into);
        }
    }
}
