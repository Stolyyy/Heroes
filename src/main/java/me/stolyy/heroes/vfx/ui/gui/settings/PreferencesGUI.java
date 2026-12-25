package me.stolyy.heroes.vfx.ui.gui.settings;

import me.stolyy.heroes.hero.mechanics.StatusDisplay;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import me.stolyy.heroes.vfx.ui.gui.GUI;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/** Personal player preferences menu (opened from the lobby menu or {@code /settings}). */
public class PreferencesGUI extends SettingsGUI {
    private static final int SIZE = 27;
    private static final int SLOT_WALK_IN_PRACTICE = 10;
    private static final int SLOT_CHAT_PINGS = 12;
    private static final int SLOT_STATUS_DISPLAY = 14;
    private static final String STATUS_DISPLAY_KEY = "gui.settings.preferences.status-display";
    private static final int SLOT_BACK = 22;

    public PreferencesGUI(Player player, @Nullable GUI returnTo) {
        super(null, player, SIZE,
                GuiText.raw("gui.settings.preferences.title"),
                returnTo, SLOT_BACK, returnTo == null);

        Target<PlayerStats> target = new Target<>(
                () -> PlayerStatsManager.getStats(player),
                change -> change.apply(PlayerStatsManager.getStats(player)));

        addRow(Row.toggle(SLOT_CHAT_PINGS, target,
                Lens.mutable(PlayerStats::isChatPingsEnabled, PlayerStats::setChatPingsEnabled),
                "gui.settings.preferences.chat-pings",
                Material.BELL, Material.GRAY_DYE));

        addRow(Row.toggle(SLOT_WALK_IN_PRACTICE, target,
                Lens.mutable(PlayerStats::isWalkInPracticeEnabled, PlayerStats::setWalkInPracticeEnabled),
                "gui.settings.preferences.walk-in-practice",
                Material.TARGET, Material.GRAY_DYE));

        addRow(Row.action(SLOT_STATUS_DISPLAY,
                () -> {
                    String value = GuiText.raw(STATUS_DISPLAY_KEY + ".values." + current(player).name());
                    return ItemBuilder.from(Material.NAME_TAG)
                            .name(GuiText.component(STATUS_DISPLAY_KEY + ".name", "value", value))
                            .lore(GuiText.lore(STATUS_DISPLAY_KEY + ".lore", "value", value))
                            .build();
                },
                (host, click) -> {
                    PlayerStatsManager.getStats(player).setStatusDisplay(current(player).next());
                    host.playConfirm();
                    host.refresh();
                }));
    }

    /** The player's status-effect display: their own choice, or the server default until they make one. */
    private static StatusDisplay current(Player player) {
        StatusDisplay chosen = PlayerStatsManager.getStats(player).statusDisplay();
        return chosen != null ? chosen : GameConfigManager.getStatusDisplayDefault();
    }
}
