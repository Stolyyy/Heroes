package me.stolyy.heroes.vfx.ui.visual;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import me.stolyy.heroes.Heroes;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps a sneaking player's nametag as clear as a standing one's. The client dims the tag, hides it behind walls and
 * halves its range when the entity's sneak flag is set, so that flag is removed from what other players are sent. The
 * crouch itself is a separate pose and still shows. Only loaded when PacketEvents is on the server.
 */
public final class SneakNametags {
    /** Index of the shared flags byte in every entity's metadata, and its "sneak key down" bit. */
    private static final int SHARED_FLAGS_INDEX = 0;
    private static final byte SNEAKING_BIT = 0x02;

    /** Entity ids of online players; packets are handled off the main thread, where entities can't be looked up. */
    private static final Set<Integer> playerEntityIds = ConcurrentHashMap.newKeySet();
    private static PacketListenerCommon packetListener;

    private SneakNametags() {}

    public static void initialize() {
        for (Player player : Bukkit.getOnlinePlayers()) playerEntityIds.add(player.getEntityId());
        Bukkit.getPluginManager().registerEvents(new RosterListener(), Heroes.getInstance());
        packetListener = PacketEvents.getAPI().getEventManager()
                .registerListener(new MetadataListener(), PacketListenerPriority.NORMAL);
    }

    public static void shutdown() {
        PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
        packetListener = null;
        playerEntityIds.clear();
    }

    private static final class MetadataListener implements PacketListener {
        @Override
        public void onPacketSend(PacketSendEvent event) {
            if (event.getPacketType() != PacketType.Play.Server.ENTITY_METADATA) return;
            WrapperPlayServerEntityMetadata packet = new WrapperPlayServerEntityMetadata(event);
            int entityId = packet.getEntityId();
            // A player's own client decides its own sneaking; only what others see changes.
            if (entityId == event.getUser().getEntityId() || !playerEntityIds.contains(entityId)) return;
            for (EntityData<?> data : packet.getEntityMetadata()) {
                if (data.getIndex() == SHARED_FLAGS_INDEX && clearSneaking(data)) event.markForReEncode(true);
            }
        }

        @SuppressWarnings("unchecked")
        private static boolean clearSneaking(EntityData<?> data) {
            byte flags = (Byte) data.getValue();
            if ((flags & SNEAKING_BIT) == 0) return false;
            ((EntityData<Byte>) data).setValue((byte) (flags & ~SNEAKING_BIT));
            return true;
        }
    }

    private static final class RosterListener implements Listener {
        @EventHandler(priority = EventPriority.LOWEST)
        public void onJoin(PlayerJoinEvent event) {
            playerEntityIds.add(event.getPlayer().getEntityId());
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            playerEntityIds.remove(event.getPlayer().getEntityId());
        }
    }
}
