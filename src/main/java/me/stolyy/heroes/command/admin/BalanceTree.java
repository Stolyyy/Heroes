package me.stolyy.heroes.command.admin;

import me.stolyy.heroes.util.YmlPaths;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The {@code /balance} tree view: every key and value under a path, indented, with each value line
 * clickable to put {@code /bal <target> <path> } in the chat box and each section line clickable to
 * open that section. When the whole tree is longer than {@link #MAX_LINES}, the deepest levels are
 * collapsed (their section lines stay clickable) until it fits.
 */
public final class BalanceTree {

    /** Chat keeps 100 lines; staying well under it keeps the header on screen. */
    static final int MAX_LINES = 60;
    private static final int MAX_INLINE_VALUE = 40;

    private BalanceTree() {}

    private record Line(int depth, Component text, int descendants) {}

    /** What {@code /bal} answers after an edit: the path with its old and its new value. */
    public static Component changed(String path, String previous, String value) {
        return Component.text("Set " + path + ": ", NamedTextColor.GREEN)
                .append(Component.text(previous, NamedTextColor.GRAY))
                .append(Component.text(" -> ", NamedTextColor.DARK_GRAY))
                .append(Component.text(value, NamedTextColor.WHITE));
    }

    /**
     * Sends the tree for {@code node}.
     *
     * @param target          the first {@code /bal} argument (hero id or {@code templates})
     * @param path            the path segments that reach {@code node}, reused verbatim in click commands
     * @param inheritedTarget where values missing from {@code target}'s own file live ({@code default}
     *                        for heroes), or null when nothing is inherited
     */
    public static void send(Player player, String target, List<String> path, Object node, @Nullable String inheritedTarget) {
        List<Line> lines = new ArrayList<>();
        appendChildren(lines, target, path, node, 0, false, true, inheritedTarget);

        int maxDepth = Integer.MAX_VALUE;
        if (lines.size() > MAX_LINES) {
            maxDepth = 0;
            for (int depth = 1; countUpTo(lines, depth) <= MAX_LINES; depth++) {
                if (countUpTo(lines, depth) == countUpTo(lines, depth - 1)) break;
                maxDepth = depth;
            }
        }

        String title = path.isEmpty() ? target : target + " " + String.join(".", path);
        player.sendMessage(Component.text(title, NamedTextColor.GOLD)
                .append(Component.text("  click a value to edit it, a section to open it", NamedTextColor.DARK_GRAY)));

        int shown = 0;
        int hidden = 0;
        for (Line line : lines) {
            if (line.depth() > maxDepth) continue;
            if (shown >= MAX_LINES) {
                hidden++;
                continue;
            }
            Component text = line.text();
            if (line.depth() == maxDepth && line.descendants() > 0) {
                text = text.append(Component.text(" (+" + line.descendants() + ")", NamedTextColor.DARK_GRAY));
            }
            player.sendMessage(text);
            shown++;
        }
        if (maxDepth != Integer.MAX_VALUE) {
            player.sendMessage(Component.text("Deeper levels collapsed to fit chat; click a section to open it.",
                    NamedTextColor.YELLOW));
        }
        if (hidden > 0) {
            player.sendMessage(Component.text(hidden + " more lines cut; open a section above to see them.",
                    NamedTextColor.YELLOW));
        }
    }

    private static int countUpTo(List<Line> lines, int maxDepth) {
        int count = 0;
        for (Line line : lines) {
            if (line.depth() <= maxDepth) count++;
        }
        return count;
    }

    private static void appendChildren(List<Line> out, String target, List<String> path, Object node,
                                       int depth, boolean inherited, boolean reachable, @Nullable String inheritedTarget) {
        if (node instanceof List<?> list) {
            Set<String> seen = new HashSet<>();
            for (Object item : list) {
                String id = YmlPaths.entryId(item);
                if (id == null) {
                    out.add(new Line(depth, indent(depth).append(Component.text("- " + item, NamedTextColor.DARK_GRAY)
                            .hoverEvent(HoverEvent.showText(Component.text(
                                    "This entry has no " + String.join("/", YmlPaths.LIST_ENTRY_IDS)
                                            + " field, so /bal cannot reach it; edit the file.", NamedTextColor.GRAY)))), 0));
                    continue;
                }
                boolean duplicate = !seen.add(id.toLowerCase(Locale.ROOT));
                appendNode(out, target, path, id, item, depth, inherited, reachable && !duplicate, inheritedTarget);
            }
            return;
        }
        for (String key : YmlPaths.childKeys(node)) {
            boolean childInherited = inherited
                    || (node instanceof ConfigurationSection section && !section.contains(key, true));
            appendNode(out, target, path, key, YmlPaths.child(node, key), depth, childInherited, reachable, inheritedTarget);
        }
    }

    private static void appendNode(List<Line> out, String target, List<String> parentPath, String key, Object value,
                                   int depth, boolean inherited, boolean reachable, @Nullable String inheritedTarget) {
        List<String> path = new ArrayList<>(parentPath);
        path.add(key);
        String clickTarget = inherited && inheritedTarget != null ? inheritedTarget : target;
        String command = "/bal " + clickTarget + " " + String.join(" ", path);
        String source = inherited && inheritedTarget != null ? " (from " + inheritedTarget + ".yml)" : "";

        if (YmlPaths.isScalar(value)) {
            String shownValue = value.toString();
            if (shownValue.length() > MAX_INLINE_VALUE) shownValue = shownValue.substring(0, MAX_INLINE_VALUE) + "...";
            Component line = indent(depth)
                    .append(Component.text(key + ": ", NamedTextColor.GRAY))
                    .append(Component.text(shownValue, inherited ? NamedTextColor.DARK_AQUA : NamedTextColor.WHITE));
            Component hover = Component.text(String.join(".", path) + " = " + value + source, NamedTextColor.WHITE);
            if (reachable) {
                line = line.clickEvent(ClickEvent.suggestCommand(command + " "))
                        .hoverEvent(HoverEvent.showText(hover.append(Component.newline())
                                .append(Component.text("Click to edit", NamedTextColor.GRAY))));
            } else {
                line = line.hoverEvent(HoverEvent.showText(hover.append(Component.newline())
                        .append(Component.text("Duplicate entry: /bal reaches only the first one with this name",
                                NamedTextColor.RED))));
            }
            out.add(new Line(depth, line, 0));
            return;
        }

        if (value instanceof List<?> list && list.stream().noneMatch(item -> item instanceof Map)) {
            out.add(new Line(depth, indent(depth)
                    .append(Component.text(key + ": ", NamedTextColor.GRAY))
                    .append(Component.text(list.toString(), NamedTextColor.DARK_GRAY))
                    .hoverEvent(HoverEvent.showText(Component.text(
                            "A list: /bal edits single values only; edit it in the file.", NamedTextColor.GRAY))), 0));
            return;
        }

        int at = out.size();
        out.add(null);
        appendChildren(out, target, path, value, depth + 1, inherited, reachable, inheritedTarget);
        Component line = indent(depth).append(Component.text(key + ":", NamedTextColor.AQUA));
        if (reachable) {
            line = line.clickEvent(ClickEvent.runCommand(command))
                    .hoverEvent(HoverEvent.showText(Component.text("Open " + String.join(".", path) + source,
                            NamedTextColor.GRAY)));
        }
        out.set(at, new Line(depth, line, out.size() - at - 1));
    }

    private static Component indent(int depth) {
        return Component.text("  ".repeat(depth));
    }
}
