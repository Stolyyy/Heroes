package me.stolyy.heroes.command.admin;

import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.util.YmlPaths;
import me.stolyy.heroes.vfx.ui.ChatPanel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;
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
 * Prints one level of a balance YML in chat: its values, one per line and clickable to edit, then its sections as links
 * that open the next level. The title is a clickable path back up. A hero's top level leads with its ability slots.
 */
public final class BalanceTree {
    private static final int MAX_INLINE_VALUE = 40;
    private static final Style OWN_VALUE = Style.style(NamedTextColor.WHITE);
    private static final Style INHERITED_VALUE = Style.style(NamedTextColor.DARK_AQUA, TextDecoration.ITALIC);

    private BalanceTree() {}

    /** What {@code /bal} answers after an edit: the path with its old and its new value. */
    public static Component changed(String path, String previous, String value) {
        return Component.text("Set " + path + ": ", NamedTextColor.GREEN)
                .append(Component.text(previous, NamedTextColor.GRAY))
                .append(Component.text(" -> ", NamedTextColor.DARK_GRAY))
                .append(Component.text(value, NamedTextColor.WHITE));
    }

    /**
     * Sends the level at {@code node}.
     *
     * @param target          the first {@code /bal} argument (a hero's command name or {@code templates})
     * @param path            the path segments that reach {@code node}, reused verbatim in click commands
     * @param inheritedTarget where values missing from {@code target}'s own file live ({@code default}
     *                        for heroes), or null when nothing is inherited
     */
    public static void send(Player player, String target, List<String> path, Object node, @Nullable String inheritedTarget) {
        player.sendMessage(ChatPanel.header(breadcrumb(target, path)));

        boolean heroRoot = path.isEmpty() && inheritedTarget != null;
        if (heroRoot) {
            player.sendMessage(ChatPanel.buttons(HeroConfig.ABILITY_SHORTHANDS.stream()
                    .map(slot -> ChatPanel.button(capitalize(slot), command(target, List.of(slot)))).toList()));
        }

        List<Component> sections = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (node instanceof List<?> list) {
            for (Object item : list) {
                String id = YmlPaths.entryId(item);
                if (id == null) {
                    player.sendMessage(unreachable("- " + item, "This entry has no "
                            + String.join("/", YmlPaths.LIST_ENTRY_IDS) + " field, so /bal can't reach it. Edit the file."));
                } else if (seen.add(id.toLowerCase(Locale.ROOT))) {
                    sections.add(section(target, path, id, item, false, null));
                } else {
                    player.sendMessage(unreachable("- " + id,
                            "/bal reaches only the first entry with this name. Edit the file."));
                }
            }
        } else {
            for (String key : YmlPaths.childKeys(node)) {
                if (heroRoot && key.equals("abilities")) continue;
                Object value = YmlPaths.child(node, key);
                boolean inherited = inheritedTarget != null
                        && node instanceof ConfigurationSection parent && !parent.contains(key, true);
                if (isPlainList(value)) {
                    player.sendMessage(unreachable(key + ": " + value, "/bal edits single values only. Edit lists in the file."));
                } else if (YmlPaths.isScalar(value)) {
                    player.sendMessage(value(inherited ? inheritedTarget : target, path, key, value, inherited));
                } else {
                    sections.add(section(inherited ? inheritedTarget : target, path, key, value, inherited, inheritedTarget));
                }
            }
        }
        if (!sections.isEmpty()) player.sendMessage(ChatPanel.row("Open", sections));
    }

    private static Component breadcrumb(String target, List<String> path) {
        Component crumbs = Component.empty().append(ChatPanel.link(
                Component.text(target, NamedTextColor.GOLD, TextDecoration.BOLD), command(target, List.of())));
        for (int i = 0; i < path.size(); i++) {
            crumbs = crumbs.append(Component.text(" › ", NamedTextColor.DARK_GRAY))
                    .append(ChatPanel.link(Component.text(path.get(i), NamedTextColor.GOLD), command(target, path.subList(0, i + 1))));
        }
        return crumbs;
    }

    private static Component value(String target, List<String> parentPath, String key, Object value, boolean inherited) {
        String shown = value.toString();
        if (shown.length() > MAX_INLINE_VALUE) shown = shown.substring(0, MAX_INLINE_VALUE) + "...";
        Component hover = Component.text(key + " = " + value, NamedTextColor.WHITE);
        if (inherited) hover = hover.append(Component.newline()).append(source(target));
        hover = hover.append(Component.newline()).append(Component.text("Click to edit", NamedTextColor.GRAY));
        return ChatPanel.row(key, Component.text(shown, inherited ? INHERITED_VALUE : OWN_VALUE))
                .clickEvent(ClickEvent.suggestCommand(command(target, append(parentPath, key)) + " "))
                .hoverEvent(HoverEvent.showText(hover));
    }

    private static Component section(String target, List<String> parentPath, String key, Object value,
                                     boolean inherited, @Nullable String inheritedTarget) {
        Component name = Component.text(key, inherited ? INHERITED_VALUE : Style.style(NamedTextColor.AQUA));
        Component hover = Component.text(YmlPaths.childKeys(value).size() + " keys", NamedTextColor.GRAY);
        if (inherited) hover = hover.append(Component.newline()).append(source(inheritedTarget));
        return name.clickEvent(ClickEvent.runCommand(command(target, append(parentPath, key))))
                .hoverEvent(HoverEvent.showText(hover));
    }

    private static Component source(String target) {
        return Component.text("Comes from " + target + ".yml", NamedTextColor.DARK_AQUA);
    }

    private static Component unreachable(String text, String why) {
        return Component.text(" " + text, NamedTextColor.DARK_GRAY)
                .hoverEvent(HoverEvent.showText(Component.text(why, NamedTextColor.GRAY)));
    }

    private static boolean isPlainList(Object value) {
        return value instanceof List<?> list && list.stream().noneMatch(item -> item instanceof Map);
    }

    private static String command(String target, List<String> path) {
        return path.isEmpty() ? "/bal " + target : "/bal " + target + " " + String.join(" ", path);
    }

    private static List<String> append(List<String> path, String key) {
        List<String> longer = new ArrayList<>(path);
        longer.add(key);
        return longer;
    }

    private static String capitalize(String text) {
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
