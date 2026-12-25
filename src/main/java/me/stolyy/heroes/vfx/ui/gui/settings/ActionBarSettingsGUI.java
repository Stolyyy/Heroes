package me.stolyy.heroes.vfx.ui.gui.settings;

import me.stolyy.heroes.hero.mechanics.HudPosition;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import me.stolyy.heroes.vfx.ui.gui.GUI;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/** Action bar HUD preferences: the jumps + HP readout, where it sits, and how jumps are shown. */
public class ActionBarSettingsGUI extends SettingsGUI {
    private static final int SIZE = 27;
    private static final int SLOT_JUMPS = 10;
    private static final int SLOT_HP = 11;
    private static final int SLOT_PASSIVES = 12;
    private static final int SLOT_POSITION = 14;
    private static final int SLOT_JUMP_STYLE = 16;
    private static final int SLOT_BACK = 22;
    private static final String POSITION_KEY = "gui.settings.action-bar.position";
    private static final String JUMP_STYLE_KEY = "gui.settings.action-bar.jump-style";

    public ActionBarSettingsGUI(Player player, @Nullable GUI returnTo) {
        super(null, player, SIZE,
                GuiText.raw("gui.settings.action-bar.title"),
                returnTo, SLOT_BACK, returnTo == null);

        Target<PlayerStats> target = new Target<>(
                () -> PlayerStatsManager.getStats(player),
                change -> change.apply(PlayerStatsManager.getStats(player)));

        addRow(Row.toggle(SLOT_JUMPS, target,
                Lens.mutable(PlayerStats::isHudJumpsEnabled, PlayerStats::setHudJumpsEnabled),
                "gui.settings.action-bar.jumps",
                Material.RABBIT_FOOT, Material.GRAY_DYE));

        addRow(Row.toggle(SLOT_HP, target,
                Lens.mutable(PlayerStats::isHudHpEnabled, PlayerStats::setHudHpEnabled),
                "gui.settings.action-bar.hp",
                Material.RED_DYE, Material.GRAY_DYE));

        addRow(Row.toggle(SLOT_PASSIVES, target,
                Lens.mutable(PlayerStats::isHudPassivesEnabled, PlayerStats::setHudPassivesEnabled),
                "gui.settings.action-bar.passives",
                Material.NETHER_STAR, Material.GRAY_DYE));

        addRow(Row.action(SLOT_POSITION,
                () -> {
                    int lift = PlayerStatsManager.getStats(player).hudLift();
                    String value = lift == 0 ? GuiText.raw(POSITION_KEY + ".in-line") : Integer.toString(lift);
                    return ItemBuilder.from(Material.COMPASS)
                            .name(GuiText.component(POSITION_KEY + ".name", "value", value))
                            .lore(GuiText.lore(POSITION_KEY + ".lore", "value", value))
                            .build();
                },
                (host, click) -> {
                    // Left raises, right lowers; shift moves five steps at a time. Clamped to 0..MAX.
                    int step = HudPosition.STEP * (click.isShiftClick() ? 5 : 1);
                    int delta = click.isRightClick() ? -step : click.isLeftClick() ? step : 0;
                    if (delta == 0) return;
                    PlayerStats stats = PlayerStatsManager.getStats(player);
                    stats.setHudLift(stats.hudLift() + delta);
                    host.playConfirm();
                    host.refresh();
                }));

        addRow(Row.action(SLOT_JUMP_STYLE,
                () -> {
                    String value = GuiText.raw(JUMP_STYLE_KEY + ".values." + PlayerStatsManager.getStats(player).jumpDisplayStyle().name());
                    return ItemBuilder.from(Material.FEATHER)
                            .name(GuiText.component(JUMP_STYLE_KEY + ".name", "value", value))
                            .lore(GuiText.lore(JUMP_STYLE_KEY + ".lore", "value", value))
                            .build();
                },
                (host, click) -> {
                    PlayerStats stats = PlayerStatsManager.getStats(player);
                    stats.setJumpDisplayStyle(stats.jumpDisplayStyle().next());
                    host.playConfirm();
                    host.refresh();
                }));
    }
}
