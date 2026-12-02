package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemConsumeEvent;

/** Deadpool finishing a chimichanga from his Bag of Tricks (the bite is vanilla eating; the effect is ours). */
public final class DeadpoolListener implements Listener {
    public static void initialize() {
        Bukkit.getPluginManager().registerEvents(new DeadpoolListener(), Heroes.getInstance());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onEat(PlayerItemConsumeEvent event) {
        if (Chimichanga.isChimichanga(event.getItem())) { // Redpool's chimichanga
            event.setCancelled(true);
            Chimichanga.eaten(event.getPlayer());
            event.getPlayer().updateInventory();
            return;
        }
        if (!BagOfTricks.isChimichanga(event.getItem())) return;
        event.setCancelled(true); // no vanilla food effects; BagOfTricks swaps the gun back in
        Hero hero = HeroManager.getHero(event.getPlayer());
        if (hero == null) return;
        hero.findAbility(BagOfTricks.class).ifPresent(bag -> bag.ateChimichanga(hero));
        event.getPlayer().updateInventory();
    }
}
