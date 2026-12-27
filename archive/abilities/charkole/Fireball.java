package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.ExplosionBoost;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * Charkole's primary ({@code type: fireball}): straight-line fireball with higher direct-hit damage
 * than splash ({@code aoe:}) and a self-only velocity-replacement boost sharing {@link ExplosionBoost}
 * math with Railgunner's Satchel. Boosts are skipped when the explosion point lies outside the map's
 * inner bounding box or while {@link FlameDash} is active.
 */
public class Fireball extends Projectile {
    private final double boostRadius;
    private final double boostMinVelocity;
    private final double boostMaxVelocity;

    public Fireball(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.boostRadius = Configs.requireDouble(this.config, "boost_radius");
        this.boostMinVelocity = Configs.requireDouble(this.config, "boost_min_velocity");
        this.boostMaxVelocity = Configs.requireDouble(this.config, "boost_max_velocity");
    }

    @Override
    protected void onImpact(Hero hero, Location location, @Nullable LivingEntity victim, ImpactCause cause) {
        if (hero.isRespawning() || hero.isEliminated()) return;
        if (hero.getController() == null) return;
        LivingEntity self = hero.getController().getEntity();
        if (self == null || !self.isValid() || self.isDead()) return;

        // Flame Dash rewrites velocity every tick; skip fireball boosts while dashing.
        boolean dashing = hero.findAbility(FlameDash.class).map(FlameDash::isDashing).orElse(false);
        if (dashing) return;

        // Outer-wall rule: no self-boost outside the map's inner box (explosion damage still runs).
        if (GameManager.isOutsideInnerBounds(hero, location)) return;
        if (!PracticeManager.isWithinPracticeBounds(hero, location)) return;

        if (self.getLocation().getWorld() != null
                && self.getLocation().getWorld().equals(location.getWorld())
                && self.getLocation().distance(location) <= boostRadius) {
            ExplosionBoost.launch(location, self, boostRadius, boostMinVelocity, boostMaxVelocity);
        }
    }
}
