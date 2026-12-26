package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.ability.template.Aoe;
import me.stolyy.heroes.ability.template.Meteors;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * Charkole's ultimate ({@code type: blastfurnace}): fires a wound-up flame arrow that detonates a
 * slowing initial explosion on hit and calls down a purely visual falling meteor onto the column's
 * roof (or impact spot if open sky) for a heavy landing blast. Impacts outside the map's inner box
 * or arrows expiring in the void fizzle silently.
 */
public class BlastFurnace extends Projectile {
    private final @Nullable Aoe initialExplosion;
    private final Meteors meteors;

    public BlastFurnace(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        ConfigurationSection initSec = this.config.getConfigurationSection("initial_explosion");
        this.initialExplosion = initSec != null ? new Aoe(initSec, this) : null;
        ConfigurationSection meteorSec = Configs.requireSection(this.config, "meteor");
        this.meteors = new Meteors(meteorSec, this, Configs.requireDouble(meteorSec, "spawn_height"), -1, 0);
    }

    @Override
    public void onHit(Hero attacker, LivingEntity victim, Location hitLoc) {
        handleArrowImpact(attacker, hitLoc);
    }

    @Override
    public void onHitWall(Hero hero, Location location) {
        handleArrowImpact(hero, location);
    }

    @Override
    public void onExpire(Hero hero, Location location) {
        // Reaching max range / void fizzles silently (ult is already spent).
    }

    private void handleArrowImpact(Hero hero, Location impactLoc) {
        // Outer-wall rule: impacts outside the map's inner box fizzle with no explosion or meteor.
        if (!Meteors.canLandAt(hero, impactLoc)) return;

        if (initialExplosion != null) {
            initialExplosion.detonate(impactLoc, currentDirection, hero, null, 0.0, 0.0);
        }
        meteors.callDown(hero, impactLoc, currentDirection);
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        meteors.tick();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        meteors.clear();
        if ((initialExplosion != null && initialExplosion.hasStatus()) || meteors.hasStatus()) {
            StatusEffects.removeAllFrom(this);
        }
    }
}
