package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Targeting;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Sato's ultimate ({@code type: foureyes}): for {@code active_duration} every orb he has out seeks the enemy nearest
 * to it by itself, at the speed it would have anyway and turning at most {@code turn_deg_per_tick}. Bloo and Radd come
 * back {@code orb_cooldown_mult} times as fast meanwhile. Two orbs seeking the same enemy meet there and fuse.
 */
public class FourEyes extends ActiveAbility {
    private final double turnRadiansPerTick;
    private final double orbCooldownMult;

    public FourEyes(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        double turnDeg = Configs.requireDouble(this.config, "turn_deg_per_tick");
        if (!(turnDeg > 0 && turnDeg <= 180)) {
            throw new IllegalStateException("FourEyes turn_deg_per_tick must be above 0 and at most 180, got " + turnDeg);
        }
        this.turnRadiansPerTick = Math.toRadians(turnDeg);
        this.orbCooldownMult = Configs.requireDouble(this.config, "orb_cooldown_mult");
        if (!(orbCooldownMult > 0)) {
            throw new IllegalStateException("FourEyes orb_cooldown_mult must be > 0, got " + orbCooldownMult);
        }
    }

    @Override
    protected void onActivate(Hero hero) {
        hero.requireAbility(Bloo.class).addCooldownMultiplier(this, orbCooldownMult);
        hero.requireAbility(Radd.class).addCooldownMultiplier(this, orbCooldownMult);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        hero.requireAbility(Bloo.class).removeCooldownModifier(this);
        hero.requireAbility(Radd.class).removeCooldownModifier(this);
    }

    /** An orb's next step while it seeks, or {@code null} when the ultimate is over or nobody is left to seek. */
    @Nullable Vector seekStep(Hero hero, Location orb, Vector heading, double speed) {
        if (!isActive()) return null;
        LivingEntity enemy = Targeting.nearestEnemy(hero.getController().getEntity(), orb, true);
        if (enemy == null) return null;
        Vector way = enemy.getBoundingBox().getCenter().subtract(orb.toVector());
        double distance = way.length();
        if (distance < 1.0E-6) return new Vector();
        return turned(heading, way.multiply(1.0 / distance)).multiply(Math.min(speed, distance));
    }

    /** {@code heading} turned toward {@code aim} (both unit length) by one tick's worth. */
    private Vector turned(Vector heading, Vector aim) {
        double angle = Math.acos(Math.clamp(heading.dot(aim), -1.0, 1.0));
        if (angle <= turnRadiansPerTick) return aim.clone();
        Vector axis = heading.clone().crossProduct(aim);
        if (axis.lengthSquared() < 1.0E-9) axis = new Vector(0, 1, 0); // straight behind it: turn sideways
        return heading.clone().rotateAroundAxis(axis.normalize(), turnRadiansPerTick);
    }
}
