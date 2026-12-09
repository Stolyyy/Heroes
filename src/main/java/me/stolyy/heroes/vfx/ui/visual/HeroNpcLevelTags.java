package me.stolyy.heroes.vfx.ui.visual;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.npc.NpcManager;
import me.stolyy.heroes.npc.NpcTextLines;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.ProgressionConfig;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.effect.DisplayTags;
import me.stolyy.heroes.vfx.ui.GuiText;
import me.stolyy.heroes.vfx.ui.gui.HeroItems;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Per-viewer level/unlock lines under each lobby hero NPC's name ({@link NpcTextLines}), refreshed whenever
 * {@link LobbyScoreboard#apply(Player)} runs.
 */
public final class HeroNpcLevelTags {

    private static final Map<UUID, List<TextDisplay>> byViewer = new HashMap<>();
    private static boolean initialized;

    private HeroNpcLevelTags() {}

    public static void initialize() {
        if (initialized) return;
        Bukkit.getPluginManager().registerEvents(new QuitListener(), Heroes.getInstance());
        initialized = true;
    }

    public static void refresh(Player viewer) {
        clear(viewer);

        Heroes plugin = Heroes.getInstance();
        for (List<TextDisplay> others : byViewer.values()) {
            for (TextDisplay d : others) viewer.hideEntity(plugin, d);
        }

        FileConfiguration config = GameConfigManager.getGameConfig();
        Component lockedText = LegacyComponentSerializer.legacyAmpersand()
                .deserialize(Configs.requireString(config, "lobby.npc.locked-text"));
        PlayerStats stats = PlayerStatsManager.getStats(viewer);
        int cap = ProgressionConfig.getMasterSkinLevel();
        List<TextDisplay> tags = new ArrayList<>();
        for (Map.Entry<String, Location> entry : NpcManager.refreshHeroNpcsFor(viewer).entrySet()) {
            List<Component> rows = buildTagRows(viewer, entry.getKey(), stats, cap, lockedText);
            for (int i = 0; i < rows.size(); i++) {
                // Row 0 is the NPC's own name line.
                TextDisplay tag = NpcTextLines.spawn(entry.getValue(), i + 1, rows.get(i), DisplayTags.HERO_LEVEL_TAG);
                for (Player other : Bukkit.getOnlinePlayers()) {
                    if (!other.getUniqueId().equals(viewer.getUniqueId())) other.hideEntity(plugin, tag);
                }
                viewer.showEntity(plugin, tag);
                tags.add(tag);
            }
        }
        byViewer.put(viewer.getUniqueId(), tags);
    }

    /** The lines under a hero NPC's name for {@code viewer}: their level, or "locked" and what unlocks the hero. */
    private static List<Component> buildTagRows(Player viewer, String heroName, PlayerStats stats,
                                                int cap, Component lockedText) {
        if (HeroManager.isHeroUnlockedFor(viewer, heroName)) {
            return List.of(GuiText.component("visual.npc.level-tag",
                    "level", stats.getHeroLevel(heroName).level(),
                    "cap", cap));
        }
        List<Component> rows = new ArrayList<>();
        rows.add(lockedText);
        rows.addAll(HeroItems.lockRequirementLore(heroName, "gui.hero.cost-npc"));
        return rows;
    }

    public static void clear(Player viewer) {
        List<TextDisplay> tags = byViewer.remove(viewer.getUniqueId());
        if (tags == null) return;
        for (TextDisplay tag : tags) {
            if (tag.isValid()) tag.remove();
        }
    }

    public static void clearAll() {
        for (List<TextDisplay> tags : byViewer.values()) {
            for (TextDisplay tag : tags) {
                if (tag.isValid()) tag.remove();
            }
        }
        byViewer.clear();
    }

    public static class QuitListener implements Listener {
        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            clear(event.getPlayer());
        }
    }
}
