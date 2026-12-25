package me.stolyy.heroes.ability.kit.flush;

import io.papermc.paper.event.player.PlayerArmSwingEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.kit.KitStatus;
import me.stolyy.heroes.hero.mechanics.Jab;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Turns The Flush's next jab into the Infinite Mass Punch while it is armed. Runs on the same two
 * events as the normal jab ({@code JabListener}) but at LOWEST priority, so it goes first; when it
 * throws the punch it gives him a one-tick status that blocks jabs, which makes the normal jab skip
 * that click instead of landing a second hit.
 */
public final class FlushListener implements Listener {
    // Pressing Q also swings the arm; a swing in the same tick as a drop is not a jab.
    private static final Map<UUID, Integer> lastDropTick = new HashMap<>();

    public static void initialize() {
        Bukkit.getPluginManager().registerEvents(new FlushListener(), Heroes.getInstance());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent event) {
        lastDropTick.put(event.getPlayer().getUniqueId(), Bukkit.getCurrentTick());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreAttack(PrePlayerAttackEntityEvent event) {
        Player p = event.getPlayer();
        LivingEntity target = event.getAttacked() instanceof LivingEntity le && GameManager.canTarget(p, le) ? le : null;
        mirrorJab(p);
        tryPunch(p, target);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onArmSwing(PlayerArmSwingEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Integer dropped = lastDropTick.get(event.getPlayer().getUniqueId());
        if (dropped != null && dropped == Bukkit.getCurrentTick()) return;
        mirrorJab(event.getPlayer());
        tryPunch(event.getPlayer(), null);
    }

    /** A real jab is about to go off (it's off cooldown): his Speed Remnant, if he has one out, will throw it too. */
    private static void mirrorJab(Player player) {
        if (!GameManager.canUseAbility(player)) return;
        Hero hero = Jab.readyHeroFor(player);
        if (hero == null) return;
        hero.findAbility(SpeedRemnant.class).ifPresent(r -> r.recordJab(hero));
    }

    private static void tryPunch(Player player, @Nullable LivingEntity target) {
        if (!GameManager.canUseAbility(player)) return;
        Hero hero = Jab.readyHeroFor(player);
        if (hero == null) return;
        InfiniteMassPunch punch = hero.findAbility(InfiniteMassPunch.class).orElse(null);
        if (punch == null || !punch.isArmed()) return;

        punch.throwPunch(hero, target);
        // Swallow this click's ordinary jab: the normal jab skips a hero whose status blocks JAB, so a
        // one-tick "disable" (abilities + jab) on himself does it; it's gone by the next tick.
        if (swallow == null) swallow = KitStatus.timed("disable", 0.05);
        StatusEffects.applyTo(player, swallow, SWALLOW_SOURCE, hero, null);
        Bukkit.getScheduler().runTask(Heroes.getInstance(), () -> hero.status().removeFrom(hero, SWALLOW_SOURCE));
    }

    private static final Object SWALLOW_SOURCE = new Object();
    private static StatusEffects.Spec swallow; // built on first use (templates.yml is loaded by then)
}
