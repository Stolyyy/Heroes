package me.stolyy.heroes.vfx.ui.visual;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/**
 * A subtitle an ability keeps on screen while a state lasts (Cryomancer's Time Warp readout), for one
 * player. It is the lowest-priority title: while a title sent through {@code Controller.sendTitle} is
 * still on screen (smash ready, the ult countdown, kit titles) it sends nothing, and picks up again once
 * that title has faded out. {@link #clear} removes only its own text, never a title that replaced it.
 */
public final class StatusSubtitle {
    private final Player player;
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
     * Shows {@code subtitle} under an empty title for {@code stayTicks}. Call it every tick: the packet
     * is sent only when the text changes or half the stay has passed. No fade-in, so a changing number
     * does not flicker.
     */
    public void show(Component subtitle, int stayTicks) {
        long now = System.currentTimeMillis();
        if (now < otherTitleUntilMs) return;
        long stayMs = stayTicks * 50L;
        if (subtitle.equals(shown) && now - shownAtMs < stayMs / 2) return;
        player.showTitle(Title.title(Component.empty(), subtitle, Titles.times(0, stayMs, 0)));
        shown = subtitle;
        shownAtMs = now;
        shownStayMs = stayMs;
    }

    /** Clears the title if the status subtitle is still what is on screen. */
    public void clear() {
        if (shown == null) return;
        shown = null;
        if (System.currentTimeMillis() - shownAtMs >= shownStayMs) return;
        player.clearTitle();
    }
}
