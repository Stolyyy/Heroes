package me.stolyy.heroes.ability.kit.gravyjones;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import me.stolyy.heroes.Heroes;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Lets players punch Gravy Jones' world objects (powder kegs, powder parrots). The jab system
 * cancels every attack event before vanilla handles it, so these objects register here and are
 * told about punches at LOWEST priority, before that cancellation.
 */
public final class GravyListener implements Listener {
    private static final Map<UUID, Consumer<Player>> punchables = new HashMap<>();

    public static void initialize() {
        Bukkit.getPluginManager().registerEvents(new GravyListener(), Heroes.getInstance());
    }

    static void register(UUID entity, Consumer<Player> onPunched) {
        punchables.put(entity, onPunched);
    }

    static void unregister(UUID entity) {
        punchables.remove(entity);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreAttack(PrePlayerAttackEntityEvent event) {
        Consumer<Player> handler = punchables.get(event.getAttacked().getUniqueId());
        if (handler != null) handler.accept(event.getPlayer());
    }
}
