package me.stolyy.heroes.vfx.ui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.ArrayList;
import java.util.List;

/**
 * Breaks lore lines longer than a width onto several lines at word boundaries. Minecraft never
 * wraps a tooltip, so one long description runs off screen. Every piece of text keeps the full
 * style it had in the original line, so colour and decoration carry over to continuation lines.
 */
public final class LoreWrap {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private LoreWrap() {}

    /** Wraps every line in {@code lines} to at most {@code width} visible characters where a space allows it. */
    public static List<Component> wrap(List<Component> lines, int width) {
        if (width < 1) {
            throw new IllegalArgumentException("Lore wrap width must be at least 1, was " + width);
        }
        List<Component> out = new ArrayList<>(lines.size());
        for (Component line : lines) {
            if (PLAIN.serialize(line).length() <= width) {
                out.add(line);
            } else {
                out.addAll(wrapLine(line, width));
            }
        }
        return out;
    }

    /** One visible character with its resolved style, or a whole non-text component that cannot be split. */
    private record Unit(char ch, Style style, Component atomic, int length) {
        boolean isSpace() {
            return atomic == null && ch == ' ';
        }
    }

    private static List<Component> wrapLine(Component line, int width) {
        List<Unit> units = new ArrayList<>();
        flatten(line, Style.empty(), units);

        List<Component> out = new ArrayList<>();
        List<Unit> current = new ArrayList<>();
        int currentLength = 0;
        int i = 0;
        while (i < units.size()) {
            int spacesEnd = i;
            while (spacesEnd < units.size() && units.get(spacesEnd).isSpace()) spacesEnd++;
            int wordEnd = spacesEnd;
            while (wordEnd < units.size() && !units.get(wordEnd).isSpace()) wordEnd++;

            int spacesLength = spacesEnd - i;
            int wordLength = 0;
            for (int j = spacesEnd; j < wordEnd; j++) wordLength += units.get(j).length();

            boolean lineHasWord = currentLength > 0 && current.stream().anyMatch(u -> !u.isSpace());
            if (lineHasWord && currentLength + spacesLength + wordLength > width) {
                out.add(build(current));
                current = new ArrayList<>();
                currentLength = 0;
            } else {
                current.addAll(units.subList(i, spacesEnd));
                currentLength += spacesLength;
            }
            current.addAll(units.subList(spacesEnd, wordEnd));
            currentLength += wordLength;
            i = wordEnd;
        }
        if (!current.isEmpty()) out.add(build(current));
        return out;
    }

    private static void flatten(Component component, Style parent, List<Unit> units) {
        Style style = component.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (component instanceof TextComponent text) {
            for (char ch : text.content().toCharArray()) {
                units.add(new Unit(ch, style, null, 1));
            }
        } else {
            Component atomic = component.children(List.of()).style(style);
            units.add(new Unit('\0', style, atomic, PLAIN.serialize(atomic).length()));
        }
        for (Component child : component.children()) {
            flatten(child, style, units);
        }
    }

    private static Component build(List<Unit> units) {
        TextComponent.Builder line = Component.text();
        StringBuilder run = new StringBuilder();
        Style runStyle = null;
        for (Unit unit : units) {
            if (unit.atomic() != null) {
                if (!run.isEmpty()) line.append(Component.text(run.toString(), runStyle));
                run.setLength(0);
                runStyle = null;
                line.append(unit.atomic());
                continue;
            }
            if (runStyle != null && !runStyle.equals(unit.style())) {
                line.append(Component.text(run.toString(), runStyle));
                run.setLength(0);
            }
            runStyle = unit.style();
            run.append(unit.ch());
        }
        if (!run.isEmpty()) line.append(Component.text(run.toString(), runStyle));
        return line.build();
    }
}
