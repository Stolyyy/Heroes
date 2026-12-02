package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.Heroes;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDismountEvent;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Tinmanator rides his motorcycle by HOLDING Shift - and vanilla dismounts a passenger who holds
 * Shift. So while a bike is being ridden, its dismounts are cancelled; the Motorcycle itself
 * decides when he gets off (it stops tracking the bike first).
 */
public final class TinmanatorListener implements Listener {
    private static final Set<UUID> ridden = new HashSet<>();

    public static void initialize() {
        Bukkit.getPluginManager().registerEvents(new TinmanatorListener(), Heroes.getInstance());
    }

    static void trackBike(UUID display) {
        ridden.add(display);
    }

    static void untrackBike(UUID display) {
        ridden.remove(display);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDismount(EntityDismountEvent event) {
        if (ridden.contains(event.getDismounted().getUniqueId())) event.setCancelled(true);
    }
}
