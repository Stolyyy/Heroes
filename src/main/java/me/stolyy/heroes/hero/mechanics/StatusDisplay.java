package me.stolyy.heroes.hero.mechanics;

import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.util.GameConfigManager;

/**
 * Where a player sees the live countdown of the status effect on them. Every effect is announced in
 * chat when it lands, whichever of these is chosen.
 */
public enum StatusDisplay {
    /** In front of the primary's action bar. Heroes whose primary shows no bar (bows) get no countdown. */
    ACTION_BAR,
    /** As a subtitle, through the status subtitle channel. */
    SUBTITLE,
    /** No countdown: the chat line only. */
    CHAT;

    /** The player's own choice, or {@code status-display.default} in game-config.yml if they never chose. */
    public static StatusDisplay of(Controller controller) {
        StatusDisplay chosen = PlayerStatsManager.getStats(controller.getUniqueId()).statusDisplay();
        return chosen != null ? chosen : GameConfigManager.getStatusDisplayDefault();
    }

    public StatusDisplay next() {
        return values()[(ordinal() + 1) % values().length];
    }
}
