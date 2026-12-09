package me.stolyy.heroes.vfx.ui.visual;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Subtitles kept on screen while a state lasts (Cryomancer's Time Warp readout, the status-effect
 * countdown), for one player. Each state shows under its own key; when more than one is live they
 * share the line, oldest first. It is the lowest-priority title: while a title sent through
 * {@code Controller.sendTitle} is still on screen (smash ready, the ult countdown, kit titles) it
 * sends nothing, and picks up again once that title has faded out. Clearing removes only its own
 * text, never a title that replaced it.
 */
public final class StatusSubtitle {
    private static final JoinConfiguration JOIN =
            JoinConfiguration.separator(Component.text(" | ", NamedTextColor.DARK_GRAY));

    private record Entry(Component text, long untilMs) {}

    private final Player player;
    private final Map<Object, Entry> entries = new LinkedHashMap<>();
    private long otherTitleUntilMs;
    private @Nullable Component shown;
    private long shownAtMs;
    private long shownStayMs;

    public StatusSubtitle(Player player) {
        this.player = player;
    }

    /** Records that another title was just shown, so the status subtitle waits until it has gone. */
    public void yieldTo(Title.Times times) {
        otherTitleUntilMs = System.currentTimeMillis()
                + times.fadeIn().toMillis() + times.stay().toMillis() + times.fadeOut().toMillis();
        shown = null;
    }

    /**
     * Keeps {@code subtitle} up under {@code key} for {@code stayTicks}. Call it every tick while the
     * state lasts: the packet is sent only when the line changes or half the stay has passed. No
     * fade-in, so a changing number does not flicker.
     */
    public void show(Object key, Component subtitle, int stayTicks) {
        long now = System.currentTimeMillis();
        entries.put(key, new Entry(subtitle, now + stayTicks * 50L));
        entries.values().removeIf(entry -> entry.untilMs() <= now);
        if (now < otherTitleUntilMs) return;
        Component line = line();
        if (line.equals(shown) && now - shownAtMs < shownStayMs / 2) return;
        send(line, now);
    }

    /** Removes {@code key}'s text; the title is cleared if nothing else is live and it is still on screen. */
    public void clear(Object key) {
        if (entries.remove(key) == null) return;
        if (shown == null) return;
        long now = System.currentTimeMillis();
        entries.values().removeIf(entry -> entry.untilMs() <= now);
        if (!entries.isEmpty()) {
            send(line(), now);
            return;
        }
        shown = null;
        if (now - shownAtMs < shownStayMs) player.clearTitle();
    }

    private Component line() {
        List<Component> parts = new ArrayList<>(entries.size());
        for (Entry entry : entries.values()) parts.add(entry.text());
        return Component.join(JOIN, parts);
    }

    private void send(Component line, long now) {
        long stayMs = 0;
        for (Entry entry : entries.values()) stayMs = Math.max(stayMs, entry.untilMs() - now);
        player.showTitle(Title.title(Component.empty(), line, Titles.times(0, stayMs, 0)));
        shown = line;
        shownAtMs = now;
        shownStayMs = stayMs;
    }
}
