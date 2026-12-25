package me.stolyy.heroes.vfx.ui.gui.settings;

import me.stolyy.heroes.hero.mechanics.StatusDisplay;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.effect.DamageNumbers;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import me.stolyy.heroes.vfx.ui.gui.GUI;
import me.stolyy.heroes.vfx.ui.gui.GUIManager;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/** Personal player preferences menu (opened from the lobby menu or {@code /settings}). */
public class PreferencesGUI extends SettingsGUI {
    private static final int SIZE = 27;
    private static final int SLOT_CHAT_PINGS = 10;
    private static final int SLOT_ACTION_BAR = 11;
    private static final int SLOT_STATUS_DISPLAY = 12;
    private static final String STATUS_DISPLAY_KEY = "gui.settings.preferences.status-display";
    private static final int SLOT_DAMAGE_NUMBERS = 14;
    private static final int SLOT_DAMAGE_NUMBER_SIZE = 16;
    private static final int SLOT_DAMAGE_COMBO = 15;
    private static final String DAMAGE_SIZE_KEY = "gui.settings.preferences.damage-number-size";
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

        addRow(Row.action(SLOT_ACTION_BAR,
                () -> ItemBuilder.from(Material.FEATHER)
                        .name(GuiText.component("gui.settings.preferences.action-bar.name"))
                        .lore(GuiText.lore("gui.settings.preferences.action-bar.lore"))
                        .build(),
                (host, click) -> GUIManager.open(player, new ActionBarSettingsGUI(player, host))));

        addRow(Row.toggle(SLOT_DAMAGE_NUMBERS, target,
                Lens.mutable(PlayerStats::isDamageNumbersEnabled, PlayerStats::setDamageNumbersEnabled),
                "gui.settings.preferences.damage-numbers",
                Material.IRON_SWORD, Material.GRAY_DYE));

        addRow(Row.toggle(SLOT_DAMAGE_COMBO, target,
                Lens.mutable(PlayerStats::isDamageNumbersCumulative, PlayerStats::setDamageNumbersCumulative),
                "gui.settings.preferences.damage-numbers-cumulative",
                Material.BLAZE_POWDER, Material.GUNPOWDER));

        addRow(Row.action(SLOT_DAMAGE_NUMBER_SIZE,
                () -> {
                    String value = Math.round(PlayerStatsManager.getStats(player).damageNumberScale() * 100) + "%";
                    return ItemBuilder.from(Material.SPYGLASS)
                            .name(GuiText.component(DAMAGE_SIZE_KEY + ".name", "value", value))
                            .lore(GuiText.lore(DAMAGE_SIZE_KEY + ".lore", "value", value))
                            .build();
                },
                (host, click) -> {
                    PlayerStats stats = PlayerStatsManager.getStats(player);
                    stats.setDamageNumberScale(DamageNumbers.nextScale(stats.damageNumberScale()));
                    host.playConfirm();
                    host.refresh();
                }));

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
