package me.stolyy.heroes.util;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * List-aware path resolution over a loaded yml tree, shared by {@code /balance} reads, tab completion
 * and the tree view. A segment is a mapping key, except when the current node is a list: then it
 * names the first entry whose identifier field ({@link #LIST_ENTRY_IDS}, checked in order) equals it,
 * ignoring case. {@link YmlSurgeon} locates the same entry by the same fields when writing.
 */
public final class YmlPaths {

    /** Fields that name a list entry: {@code type:} for passives, {@code target:} for modifiers, {@code action:} for bot movement. */
    public static final List<String> LIST_ENTRY_IDS = List.of("type", "target", "action");

    private YmlPaths() {}

    /** The node at {@code segments} under {@code root}, or null when any segment does not resolve. */
    public static Object resolve(Object root, String[] segments) {
        Object current = root;
        for (String segment : segments) {
            if (segment.isEmpty()) continue;
            current = child(current, segment);
            if (current == null) return null;
        }
        return current;
    }

    /** The named child of a section, map or addressable list; null when there is none. */
    public static Object child(Object node, String segment) {
        if (node instanceof ConfigurationSection section) return section.get(segment);
        if (node instanceof Map<?, ?> map) return map.get(segment);
        if (node instanceof List<?> list) {
            for (Object item : list) {
                String id = entryId(item);
                if (id != null && id.equalsIgnoreCase(segment)) return item;
            }
        }
        return null;
    }

    /** The identifier of a list entry (its first {@link #LIST_ENTRY_IDS} field), or null when it has none. */
    public static String entryId(Object item) {
        if (!(item instanceof Map<?, ?> map)) return null;
        for (String idKey : LIST_ENTRY_IDS) {
            Object id = map.get(idKey);
            if (id != null) return id.toString();
        }
        return null;
    }

    /** Names a path can continue with from {@code node}: section/map keys, or list entry identifiers. */
    public static List<String> childKeys(Object node) {
        List<String> keys = new ArrayList<>();
        if (node instanceof ConfigurationSection section) {
            keys.addAll(section.getKeys(false));
        } else if (node instanceof Map<?, ?> map) {
            for (Object key : map.keySet()) keys.add(key.toString());
        } else if (node instanceof List<?> list) {
            for (Object item : list) {
                String id = entryId(item);
                if (id != null) keys.add(id);
            }
        }
        return keys;
    }

    /** True for a value {@code /balance} can read and write directly (not a section, map or list). */
    public static boolean isScalar(Object node) {
        return node != null && !(node instanceof ConfigurationSection)
                && !(node instanceof Map) && !(node instanceof List);
    }
}
