package me.stolyy.heroes.ability.kit.crossbone;

import io.papermc.paper.event.entity.EntityLoadCrossbowEvent;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.FireworkExplodeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;

/**
 * Routes Paper/Bukkit vanilla crossbow, arrow, and firework events to the shooter's
 * {@link CrossboneCrossbow}.
 */
public class CrossboneListener implements Listener {
    public static void initialize() {
        Bukkit.getPluginManager().registerEvents(new CrossboneListener(), Heroes.getInstance());
    }

    @EventHandler
    public void onLoadCrossbow(EntityLoadCrossbowEvent event) {
        if (!(event.getEntity() instanceof Player p)) return;
        Hero hero = HeroManager.getHero(p);
        if (hero == null || !(hero.getPrimaryAbility() instanceof CrossboneCrossbow crossbow)) return;

        event.setConsumeItem(false);
        if (!GameManager.canUseAbility(p) || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) {
            event.setCancelled(true);
            return;
        }
        crossbow.handleLoad(hero, event);
    }

    @EventHandler
    public void onShootCrossbow(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player p)) return;
        if (event.getBow() == null || event.getBow().getType() != Material.CROSSBOW) return;
        Hero hero = HeroManager.getHero(p);
        if (hero == null || !(hero.getPrimaryAbility() instanceof CrossboneCrossbow crossbow)) return;

        if (!GameManager.canUseAbility(p) || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) {
            event.setCancelled(true);
            return;
        }
        crossbow.handleShoot(hero, event);
    }

    @EventHandler
    public void onProjectileDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof AbstractArrow arrow && arrow.getShooter() instanceof Player shooter) {
            Hero hero = HeroManager.getHero(shooter);
            if (hero == null || !(hero.getPrimaryAbility() instanceof CrossboneCrossbow crossbow)) return;
            if (!crossbow.ownsArrow(arrow.getUniqueId())) return;
            event.setCancelled(true);
            if (!arrow.isValid()) return;
            if (!(event.getEntity() instanceof LivingEntity victim)) {
                arrow.remove();
                return;
            }
            if (!GameManager.canTarget(shooter, victim)) return;
            crossbow.handleArrowEntityHit(hero, arrow, victim);
            return;
        }

        if (event.getDamager() instanceof Firework firework && firework.getShooter() instanceof Player shooter) {
            Hero hero = HeroManager.getHero(shooter);
            if (hero == null || !(hero.getPrimaryAbility() instanceof CrossboneCrossbow crossbow)) return;
            if (!crossbow.ownsFirework(firework.getUniqueId())) return;
            // Cancel all vanilla firework damage (no self-damage, no vanilla blast dmg; our Aoe handles it).
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onProjectileHit(ProjectileHitEvent event) {
        if (event.getEntity() instanceof AbstractArrow arrow && arrow.getShooter() instanceof Player shooter) {
            if (event.getHitBlock() == null) return;
            Hero hero = HeroManager.getHero(shooter);
            if (hero == null || !(hero.getPrimaryAbility() instanceof CrossboneCrossbow crossbow)) return;
            if (!crossbow.ownsArrow(arrow.getUniqueId())) return;
            crossbow.handleArrowGroundHit(hero, arrow, event.getHitBlock());
            return;
        }

        if (event.getEntity() instanceof Firework firework && firework.getShooter() instanceof Player shooter) {
            Hero hero = HeroManager.getHero(shooter);
            if (hero == null || !(hero.getPrimaryAbility() instanceof CrossboneCrossbow crossbow)) return;
            if (!crossbow.ownsFirework(firework.getUniqueId())) return;

            // Let fireworks pass through teammates, spectators, and self without detonating early.
            if (event.getHitEntity() != null) {
                if (!(event.getHitEntity() instanceof LivingEntity target)
                        || !GameManager.canTarget(shooter, target)) {
                    event.setCancelled(true);
                }
            }
        }
    }

    @EventHandler
    public void onFireworkExplode(FireworkExplodeEvent event) {
        Firework firework = event.getEntity();
        if (!(firework.getShooter() instanceof Player shooter)) return;
        Hero hero = HeroManager.getHero(shooter);
        if (hero == null || !(hero.getPrimaryAbility() instanceof CrossboneCrossbow crossbow)) return;
        if (!crossbow.ownsFirework(firework.getUniqueId())) return;
        crossbow.handleFireworkExplode(hero, firework);
    }
}
