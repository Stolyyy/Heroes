package me.stolyy.heroes.ability.kit.blade;

import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * A {@link Dash} that hits harder when it cuts an enemy the previous dash already cut. Subclasses decide
 * which hits count through {@link #isDoubleSlash}.
 */
public abstract class DoubleSlashDash extends Dash {
    private static final Particle.DustOptions CRIMSON = new Particle.DustOptions(Color.fromRGB(205, 25, 35), 1.1f);
    private static final Particle.DustOptions GOLD = new Particle.DustOptions(Color.fromRGB(255, 210, 50), 1.15f);

    private final double doubleBonus;
    private final double doubleKbBonus;
    private final SoundEffect doubleSound;
    private boolean doubleNow;

    protected DoubleSlashDash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.doubleBonus = Configs.requireDouble(this.config, "double_slash_bonus");
        this.doubleKbBonus = Configs.requireDouble(this.config, "double_slash_knockback_bonus");
        this.doubleSound = SoundEffect.optional(this.config, "visuals.double_slash_sound");
    }

    /** Records this dash's hit on {@code victim} and returns whether it is a double slash. Called once per hit. */
    protected abstract boolean isDoubleSlash(LivingEntity victim);

    @Override
    protected void onHit(Hero hero, LivingEntity victim, Vector dashDir) {
        if (!PracticeManager.isWithinPracticeBounds(hero, victim.getLocation())) return;
        doubleNow = isDoubleSlash(victim);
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
}
