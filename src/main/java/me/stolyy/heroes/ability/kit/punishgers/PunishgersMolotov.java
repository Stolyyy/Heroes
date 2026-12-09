package me.stolyy.heroes.ability.kit.punishgers;

import me.stolyy.heroes.ability.template.Hazard;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * Punishgers' standalone Molotov secondary ({@code type: punishgersmolotov}): lobs a firebomb
 * projectile that spawns a timed burning {@link Hazard} on impact.
 */
public class PunishgersMolotov extends Projectile {
    private final Hazard molotovHazard;

    public PunishgersMolotov(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.molotovHazard = new Hazard(Configs.requireSection(this.config, "hazard"), this);
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    protected void applyInteraction(Hero attacker, LivingEntity victim, Location hitLoc) {
        attacker.triggerAbilityHit(this, victim);
    }

    @Override
    protected void onImpact(Hero hero, Location location, @Nullable LivingEntity victim, ImpactCause cause) {
        molotovHazard.spawn(hero, victim != null ? victim.getLocation() : location);
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        molotovHazard.tick();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        molotovHazard.clear();
    }
}
