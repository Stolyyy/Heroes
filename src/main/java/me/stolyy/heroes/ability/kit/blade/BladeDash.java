package me.stolyy.heroes.ability.kit.blade;

import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Blade Hero's Primary ({@code type: bladedash}): Double Dash copied from KatanaDash with offhand
 * sword management. While {@link SwordThrow} has the offhand sword thrown out, the offhand item is
 * removed and Double Dash is limited to a single dash until the sword returns.
 */
public class BladeDash extends Dash {
    private static final Particle.DustOptions CRIMSON = new Particle.DustOptions(Color.fromRGB(205, 25, 35), 1.1f);
    private static final Particle.DustOptions GOLD = new Particle.DustOptions(Color.fromRGB(255, 210, 50), 1.15f);

    private final int windowTicks;
    private final int recastGapTicks;
    private final double doubleBonus;
    private final double doubleKbBonus;
    private final String offhandHero;
    private final String offhandTexture;
    private final SoundEffect doubleSound;
    private final Set<UUID> firstHits = new HashSet<>();

    private int dashesUsed;
    private int windowEndsAt;
    private int recastFrom;
    private boolean doubleNow;
    private int offhandSyncTick;

    public BladeDash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.windowTicks = (int) Math.round(Configs.requireDouble(this.config, "recast_window") * 20);
        this.recastGapTicks = (int) Math.round(Configs.requireDouble(this.config, "recast_delay") * 20);
        this.doubleBonus = Configs.requireDouble(this.config, "double_slash_bonus");
        this.doubleKbBonus = Configs.requireDouble(this.config, "double_slash_knockback_bonus");
        this.offhandHero = Configs.requireString(this.config, "offhand_model.hero");
        this.offhandTexture = Configs.requireString(this.config, "offhand_model.texture");
        this.doubleSound = SoundEffect.optional(this.config, "visuals.double_slash_sound");
    }

    private boolean isOffhandAvailable(Hero hero) {
        return !hero.findAbility(SwordThrow.class).map(SwordThrow::isSwordOut).orElse(false);
    }

    /** Refreshes the hero's offhand katana visual based on whether {@link SwordThrow} currently has it out. */
    void syncOffhand(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null || hero.isRespawning()) return;
        EntityEquipment eq = c.getEntity().getEquipment();
        if (eq == null) return;
        if (isOffhandAvailable(hero)) {
            ItemStack item = ItemBuilder.from(Material.STICK)
                    .name(GameConfigManager.getMessage("ability.blade.offhand-item"))
                    .unbreakable(true)
                    .modelData(offhandHero, offhandTexture, CosmeticManager.resolvedHeldSkin(hero))
                    .build();
            eq.setItemInOffHand(item);
        } else {
            clearOffhand(hero);
        }
    }

    private void clearOffhand(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        EntityEquipment eq = c.getEntity().getEquipment();
        if (eq != null && eq.getItemInOffHand().getType() == Material.STICK) {
            eq.setItemInOffHand(null);
        }
    }

    @Override
    public void onCosmeticsApplied(Controller controller) {
        Hero hero = HeroManager.getHero(controller.getUniqueId());
        if (hero != null) syncOffhand(hero);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return dashesUsed == 0 && super.canUse(hero);
    }

    @Override
    protected boolean canRecast(Hero hero) {
        if (!isOffhandAvailable(hero)) return false;
        int now = Bukkit.getCurrentTick();
        return dashesUsed == 1 && currentDash == null && now >= recastFrom && now <= windowEndsAt;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        dashesUsed = 2;
        launch(hero, false);
        return true;
    }

    @Override
    public void perform(Hero hero) {
        firstHits.clear();
        dashesUsed = 1;
        launch(hero, true);
    }

    private void launch(Hero hero, boolean right) {
        super.perform(hero);
        LivingEntity self = hero.getController().getEntity();
        if (right) self.swingMainHand();
        else self.swingOffHand();
    }

    @Override
    protected void onDashEnd(Hero hero) {
        int now = Bukkit.getCurrentTick();
        if (dashesUsed == 1) {
            if (!isOffhandAvailable(hero)) {
                finish(hero);
                return;
            }
            recastFrom = now + recastGapTicks;
            windowEndsAt = now + windowTicks;
        } else if (dashesUsed == 2) {
            finish(hero);
        }
    }

    @Override
    protected void onDashTick(Hero hero) {
        if (++offhandSyncTick >= 10) {
            offhandSyncTick = 0;
            syncOffhand(hero);
        }
        if (dashesUsed == 1 && currentDash == null) {
            if (!isOffhandAvailable(hero) || Bukkit.getCurrentTick() > windowEndsAt) {
                finish(hero);
                return;
            }
            Controller c = hero.getController();
            if (Bukkit.getCurrentTick() % 4 == 0) {
                double left = Math.max(0, windowEndsAt - Bukkit.getCurrentTick()) / 20.0;
                c.sendActionBar(GameConfigManager.getMessage("ability.blade.dash-again",
                        Map.of("seconds", String.format("%.1f", left))));
            }
        }
    }

    private void finish(Hero hero) {
        dashesUsed = 0;
        firstHits.clear();
        resolveCooldown(hero);
    }

    @Override
    protected void onHit(Hero hero, LivingEntity victim, Vector dashDir) {
        if (!PracticeManager.isWithinPracticeBounds(hero, victim.getLocation())) return;
        doubleNow = dashesUsed == 2 && firstHits.remove(victim.getUniqueId());
        if (dashesUsed == 1) firstHits.add(victim.getUniqueId());
        Location chest = victim.getLocation().add(0, victim.getHeight() * 0.6, 0);
        chest.getWorld().spawnParticle(Particle.SWEEP_ATTACK, chest, 1, 0, 0, 0, 0);
        chest.getWorld().spawnParticle(Particle.DUST, chest, 10, 0.2, 0.3, 0.2, 0, CRIMSON);
        if (doubleNow) {
            doubleSound.play(chest, hero.getController());
            chest.getWorld().spawnParticle(Particle.DUST, chest, 14, 0.3, 0.3, 0.3, 0, GOLD);
            chest.getWorld().spawnParticle(Particle.CRIT, chest, 14, 0.25, 0.3, 0.25, 0.35);
        } else {
            hitSound.play(victim.getEyeLocation(), hero.getController());
        }
        applyInteraction(hero, victim, dashDir);
        doubleNow = false;
    }

    @Override
    protected double calcDamage(Hero hero, LivingEntity victim) {
        return super.calcDamage(hero, victim) + (doubleNow ? doubleBonus : 0);
    }

    @Override
    protected double calcKnockback(Hero hero, LivingEntity victim) {
        return super.calcKnockback(hero, victim) + (doubleNow ? doubleKbBonus : 0);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        dashesUsed = 0;
        firstHits.clear();
        clearOffhand(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        dashesUsed = 0;
        firstHits.clear();
        clearOffhand(hero);
    }
}
