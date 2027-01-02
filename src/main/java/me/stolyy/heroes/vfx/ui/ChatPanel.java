package me.stolyy.heroes.vfx.ui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * The shared look of command output: a titled block, one fact per line, a fixed colour per kind of number, detail on
 * hover, and buttons in place of commands to type.
 */
public final class ChatPanel {
    public static final TextColor WINS = NamedTextColor.GREEN;
    public static final TextColor LOSSES = NamedTextColor.RED;
    public static final TextColor KILLS = NamedTextColor.GOLD;
    public static final TextColor DEATHS = NamedTextColor.GRAY;
    public static final TextColor DAMAGE = NamedTextColor.RED;
    public static final TextColor LEVEL = NamedTextColor.AQUA;
    public static final TextColor ELO = NamedTextColor.YELLOW;

    private static final Component BAR =
            Component.text("      ", NamedTextColor.DARK_GRAY, TextDecoration.STRIKETHROUGH);
    private static final Component DOT = Component.text(" · ", NamedTextColor.DARK_GRAY);

    private ChatPanel() {}

    /** Opens a block: a blank line to set it apart from chat, then the title between two bars. */
    public static Component header(String title) {
        return header(Component.text(title, NamedTextColor.GOLD, TextDecoration.BOLD));
    }

    public static Component header(Component title) {
        return Component.empty().append(Component.newline()).append(BAR)
                .append(Component.space()).append(title).append(Component.space()).append(BAR);
    }

    /** One line of a block: a gray label, then its values separated by dots. */
    public static Component row(String label, Component... values) {
        return row(label, Arrays.asList(values));
    }

    public static Component row(String label, Collection<? extends Component> values) {
        return Component.text(" " + label + ": ", NamedTextColor.GRAY).append(dotted(values));
    }

    public static Component dotted(Collection<? extends Component> values) {
        return Component.join(JoinConfiguration.separator(DOT), values);
    }

    public static Component value(Object value, TextColor color) {
        return Component.text(String.valueOf(value), color);
    }

    /** A number with a gray word after it, such as "12 wins". */
    public static Component count(Object value, TextColor color, String unit) {
        return value(value, color).append(Component.text(" " + unit, NamedTextColor.GRAY));
    }

    public static Component hover(Component text, Component... lines) {
        return text.hoverEvent(HoverEvent.showText(Component.join(JoinConfiguration.newlines(), lines)));
    }

    /** A bracketed button that runs {@code command} when clicked. */
    public static Component button(String label, String command) {
        return link(Component.text("[" + label + "]", NamedTextColor.YELLOW), command);
    }

    /** {@code text} that runs {@code command} when clicked, with the command on hover. */
    public static Component link(Component text, String command) {
        return text.clickEvent(ClickEvent.runCommand(command)).hoverEvent(hint(command));
    }

    /** {@code text} that puts {@code command} in the chat box when clicked, for commands that still need typing. */
    public static Component suggestion(Component text, String command) {
        return text.clickEvent(ClickEvent.suggestCommand(command)).hoverEvent(hint(command));
    }

    private static HoverEvent<Component> hint(String command) {
        return HoverEvent.showText(Component.text(command.trim(), NamedTextColor.GRAY));
    }

    /** The closing row of buttons. */
    public static Component buttons(Component... buttons) {
        return buttons(List.of(buttons));
    }

    public static Component buttons(Collection<? extends Component> buttons) {
        return Component.space().append(Component.join(JoinConfiguration.separator(Component.space()), buttons));
    }

    /** How to use a command: its name stands out from its arguments, and a click starts typing it. */
    public static Component usage(String usage) {
        int nameEnd = usage.indexOf(' ');
        String name = nameEnd < 0 ? usage : usage.substring(0, nameEnd);
        String arguments = nameEnd < 0 ? "" : usage.substring(nameEnd);
        return suggestion(Component.text("Usage: ", NamedTextColor.GRAY)
                .append(Component.text(name, NamedTextColor.YELLOW))
                .append(Component.text(arguments, NamedTextColor.WHITE)), name + " ");
    }
}
