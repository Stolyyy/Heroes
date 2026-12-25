package me.stolyy.heroes.ability.kit.blade;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Blud's ultimate ({@code type: evilkitchen}): for its active duration, every main-hand swing
 * launches a fixed-damage slash projectile (rate-limited internally by {@code slash_cooldown},
 * independent of Blud Doping's jab bonus and Jab's whiff-free cooldown).
 */
public class BladeShrine extends ActiveAbility {
    private final long slashCooldownMs;
    private final Projectile slashProjectile;
    private long lastSlashMs = 0L;

    public BladeShrine(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.slashCooldownMs = Math.round(Configs.requireDouble(this.config, "slash_cooldown") * 1000.0);
        this.slashProjectile = new Projectile(Configs.requireSection(this.config, "slash"), skin, AbilityType.SMASH);
        this.slashProjectile.inheritNameIfDefault(getName());
    }

    @Override
    protected void onActivate(Hero hero) {
        lastSlashMs = 0L;
    }

    @Override
    public void onJabSwing(Hero hero) {
        if (!isActive()) return;
        if (hero.wasDropThisTick()) return;
        long now = System.currentTimeMillis();
        if (now - lastSlashMs < slashCooldownMs) return;
        lastSlashMs = now;
        slashProjectile.execute(hero);
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        slashProjectile.tick(hero);
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        slashProjectile.onOwnerLost(hero);
    }
}
