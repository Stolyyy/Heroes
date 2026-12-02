package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Double Dash (the primary with the katanas out). Right-click dashes along your aim, cutting everyone on the way
 * with the right blade. Then you have {@code recast_window} seconds to dash again (left blade) - only after that
 * second dash (or once the window runs out) does the cooldown start. Cut the same enemy with both dashes for a
 * Double Slash: {@code double_slash_bonus} more damage and {@code double_slash_knockback_bonus} more knockback.
 */
public class KatanaDash extends Dash {
    private static final Particle.DustOptions GOLD = new Particle.DustOptions(Color.fromRGB(255, 200, 40), 1.1f);

    private final int windowTicks, recastGapTicks;
    private final double doubleBonus, doubleKbBonus;
    private final SoundEffect doubleSound;
    private final Set<UUID> firstHits = new HashSet<>();
    private int dashesUsed; // 0 = ready, 1 = first dash done (window open), 2 = second dash going
    private int windowEndsAt, recastFrom;
    private boolean doubleNow;

    public KatanaDash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin, AbilityType.PRIMARY);
        this.windowTicks = (int) Math.round(Configs.requireDouble(this.config, "recast_window") * 20);
        this.recastGapTicks = (int) Math.round(Configs.requireDouble(this.config, "recast_delay") * 20);
        this.doubleBonus = Configs.requireDouble(this.config, "double_slash_bonus");
        this.doubleKbBonus = Configs.requireDouble(this.config, "double_slash_knockback_bonus");
        this.doubleSound = SoundEffect.optional(this.config, "visuals.double_slash_sound");
    }

    /** The second dash is waiting for you. */
    boolean windowOpen() {
        return dashesUsed == 1;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return dashesUsed == 0 && super.canUse(hero); // mid-pair: only the recast
    }

    @Override
    protected boolean canRecast(Hero hero) {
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
        Controller c = hero.getController();
        if (c.getEntity() != null) {
            if (right) c.getEntity().swingMainHand();
            else c.getEntity().swingOffHand();
        }
    }

    @Override
    protected void onDashEnd(Hero hero) {
        int now = Bukkit.getCurrentTick();
        if (dashesUsed == 1) {
            recastFrom = now + recastGapTicks;
            windowEndsAt = now + windowTicks;
        } else if (dashesUsed == 2) {
            finish(hero);
        }
    }

    @Override
    protected void onDashTick(Hero hero) {
        if (dashesUsed == 1 && currentDash == null && Bukkit.getCurrentTick() > windowEndsAt) finish(hero);
        Controller c = hero.getController();
        if (dashesUsed == 1 && currentDash == null && c != null && Bukkit.getCurrentTick() % 4 == 0) {
            double left = Math.max(0, windowEndsAt - Bukkit.getCurrentTick()) / 20.0;
            c.sendActionBar(Component.text("Dash again! " + String.format("%.1f", left) + "s", NamedTextColor.RED));
        }
    }

    private void finish(Hero hero) {
        dashesUsed = 0;
        firstHits.clear();
        resolveCooldown(hero);
    }

    @Override
    protected void onHit(Hero hero, LivingEntity victim, Vector dashDir) {
        doubleNow = dashesUsed == 2 && firstHits.remove(victim.getUniqueId());
        if (dashesUsed == 1) firstHits.add(victim.getUniqueId());
        Location chest = victim.getLocation().add(0, victim.getHeight() * 0.6, 0);
        chest.getWorld().spawnParticle(Particle.SWEEP_ATTACK, chest, 1, 0, 0, 0, 0);
        chest.getWorld().spawnParticle(Particle.DUST, chest, 10, 0.2, 0.3, 0.2, 0, BagOfTricks.BLOOD);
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
    }
}
