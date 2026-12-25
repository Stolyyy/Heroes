package me.stolyy.heroes.vfx.ui.visual;

import io.papermc.paper.event.player.PlayerTrackEntityEvent;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.npc.NpcConfig;
import me.stolyy.heroes.npc.NpcManager;
import me.stolyy.heroes.npc.NpcServiceProvider;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Sends per-viewer equipment packets so each lobby player sees every hero display NPC wearing
 * whichever skin that viewer currently has selected, or, for a few seconds, a skin they are previewing
 * from the skin menu. A lobby preview lives only here: games, kill effects and stats never see it.
 */
public final class HeroNpcSkins {
    private static boolean initialized;

    private record LobbyPreview(String heroKey, HeroSkin skin, BukkitTask expiry) {}

    private static final Map<UUID, LobbyPreview> LOBBY_PREVIEWS = new HashMap<>();

    private HeroNpcSkins() {}

    public static void initialize() {
        if (initialized) return;
        Bukkit.getPluginManager().registerEvents(new TrackListener(), Heroes.getInstance());
        initialized = true;
    }

    /** Re-sends viewer-selected skin equipment for every visible lobby hero NPC in {@code viewer}'s world. */
    public static void refresh(Player viewer) {
        if (!NpcServiceProvider.isAvailable() || !Interactions.isRealPlayer(viewer) || !viewer.isOnline()) return;
        for (Map.Entry<String, LivingEntity> entry : NpcManager.heroNpcEntities().entrySet()) {
            if (HeroConfig.isAdminOnly(entry.getKey()) && !viewer.isOp()) continue;
            LivingEntity npc = entry.getValue();
            if (npc.isValid() && npc.getWorld().equals(viewer.getWorld())) {
                apply(viewer, entry.getKey(), npc);
            }
        }
    }

    /** Re-sends viewer-selected skin equipment for one hero display NPC. */
    public static void refresh(Player viewer, String heroName) {
        String key = heroName.toLowerCase(Locale.ROOT);
        LivingEntity npc = visibleNpc(viewer, key);
        if (npc != null) apply(viewer, key, npc);
    }

    /**
     * Shows {@code skin} on {@code heroName}'s lobby NPC to {@code viewer} alone for {@link #previewTicks()},
     * replacing any preview they already had. Returns false, changing nothing, when the viewer has no such NPC
     * in their world.
     */
    public static boolean showPreview(Player viewer, String heroName, HeroSkin skin) {
        String key = heroName.toLowerCase(Locale.ROOT);
        LivingEntity npc = visibleNpc(viewer, key);
        if (npc == null) return false;
        endPreview(viewer);
        UUID viewerId = viewer.getUniqueId();
        BukkitTask expiry = Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            LOBBY_PREVIEWS.remove(viewerId);
            Player online = Bukkit.getPlayer(viewerId);
            if (online != null) refresh(online, key);
        }, previewTicks());
        LOBBY_PREVIEWS.put(viewerId, new LobbyPreview(key, skin, expiry));
        apply(viewer, key, npc);
        return true;
    }

    /** Ends {@code viewer}'s lobby preview if it is on {@code heroName}, putting that NPC back in their skin. */
    public static void endPreview(Player viewer, String heroName) {
        LobbyPreview preview = LOBBY_PREVIEWS.get(viewer.getUniqueId());
        if (preview != null && preview.heroKey().equals(heroName.toLowerCase(Locale.ROOT))) endPreview(viewer);
    }

    private static void endPreview(Player viewer) {
        LobbyPreview preview = LOBBY_PREVIEWS.remove(viewer.getUniqueId());
        if (preview == null) return;
        preview.expiry().cancel();
        refresh(viewer, preview.heroKey());
    }

    /** Drops a leaving player's lobby preview without sending them anything. */
    public static void forgetPreview(UUID viewerId) {
        LobbyPreview preview = LOBBY_PREVIEWS.remove(viewerId);
        if (preview != null) preview.expiry().cancel();
    }

    /** How long a skin-menu preview stays on a lobby NPC: lobby.yml {@code skin-preview-ticks}. */
    public static int previewTicks() {
        return NpcConfig.getSkinPreviewTicks();
    }

    private static @Nullable LivingEntity visibleNpc(Player viewer, String heroKey) {
        if (!NpcServiceProvider.isAvailable() || !Interactions.isRealPlayer(viewer) || !viewer.isOnline()) return null;
        if (HeroConfig.isAdminOnly(heroKey) && !viewer.isOp()) return null;
        LivingEntity npc = NpcManager.heroNpcEntities().get(heroKey);
        return npc != null && npc.isValid() && npc.getWorld().equals(viewer.getWorld()) ? npc : null;
    }

    public static void refreshAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            refresh(player);
        }
    }

    private static void apply(Player viewer, String heroName, LivingEntity npc) {
        LobbyPreview preview = LOBBY_PREVIEWS.get(viewer.getUniqueId());
        HeroSkin skin = preview != null && preview.heroKey().equals(heroName.toLowerCase(Locale.ROOT))
                ? preview.skin()
                : CosmeticManager.resolveEffectiveSkin(viewer, heroName);
        if (skin == null) return;
        viewer.sendEquipmentChange(npc, CosmeticManager.buildArmorEquipment(heroName, skin));
    }

    private static final class TrackListener implements Listener {
        @EventHandler
        public void onTrack(PlayerTrackEntityEvent event) {
            if (!(event.getEntity() instanceof LivingEntity npc)) return;
            Player viewer = event.getPlayer();
            if (!NpcServiceProvider.isAvailable() || !Interactions.isRealPlayer(viewer)) return;
            String heroName = NpcManager.heroNameForEntity(npc);
            if (heroName == null) return;
            // Delay 1 tick so our override lands after Paper sends the entity's initial spawn equipment.
            Bukkit.getScheduler().runTask(Heroes.getInstance(), () -> {
                if (viewer.isOnline() && npc.isValid() && npc.getWorld().equals(viewer.getWorld())) {
                    apply(viewer, heroName, npc);
                }
            });
        }
    }
}
