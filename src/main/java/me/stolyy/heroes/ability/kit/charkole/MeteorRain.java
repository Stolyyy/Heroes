package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.ability.template.Meteors;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Targeting;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Charkole ultimate ({@code type: meteorrain}): meteors keep falling on random ground around him
 * while he fights, and every {@code aimed_every}th one next to the nearest enemy. Each spot is
 * locked when its warning appears.
 */
public class MeteorRain extends ActiveAbility {
    private final double rainRadius;
    private final int intervalTicks;
    private final int aimedEvery;
    private final double aimRange;
    private final double aimOffsetMin;
    private final double aimOffsetMax;
    private final int placementAttempts;
    private final Meteors meteors;

    private int activeTicks;
    private int called;

    public MeteorRain(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        ConfigurationSection rain = Configs.requireSection(this.config, "rain");
        this.rainRadius = Configs.requireDouble(rain, "radius");
        this.intervalTicks = Configs.requireInt(rain, "interval_ticks");
        this.aimedEvery = Configs.requireInt(rain, "aimed_every");
        this.aimRange = Configs.requireDouble(rain, "aim_range");
        this.aimOffsetMin = Configs.requireDouble(rain, "aim_offset_min");
        this.aimOffsetMax = Configs.requireDouble(rain, "aim_offset_max");
        this.placementAttempts = Configs.requireInt(rain, "placement_attempts");
        if (intervalTicks <= 0 || aimedEvery < 0 || placementAttempts <= 0) {
            throw new IllegalArgumentException("MeteorRain needs rain.interval_ticks > 0, rain.aimed_every >= 0 and "
                    + "rain.placement_attempts > 0, got " + intervalTicks + ", " + aimedEvery + ", " + placementAttempts);
        }
        if (aimOffsetMin < 0 || aimOffsetMax < aimOffsetMin) {
            throw new IllegalArgumentException("MeteorRain needs 0 <= rain.aim_offset_min <= rain.aim_offset_max, got "
                    + aimOffsetMin + " and " + aimOffsetMax);
        }
        this.meteors = Meteors.withBlastSizedWarning(Configs.requireSection(this.config, "meteor"), this, 0);
    }

    @Override
    protected void onActivate(Hero hero) {
        activeTicks = 0;
        called = 0;
    }

    @Override
    protected void onActiveTick(Hero hero) {
        if (activeTicks++ % intervalTicks == 0) callNext(hero);
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        meteors.tick();
    }

    /** Meteors already on their way still land while he is eliminated. */
    @Override
    public boolean isIndependent() { return true; }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        meteors.clear();
        if (meteors.hasStatus()) StatusEffects.removeAllFrom(this);
    }

    private void callNext(Hero hero) {
        called++;
        Location landing = aimedEvery > 0 && called % aimedEvery == 0 ? nearEnemy(hero) : null;
        if (landing == null) landing = aroundCaster(hero);
        // Still null when he is far out over the void: there is nothing to land on, so this one is skipped.
        if (landing != null) meteors.dropOn(hero, landing);
    }

    private @Nullable Location nearEnemy(Hero hero) {
        Location self = hero.getController().getLocation();
        LivingEntity enemy = Targeting.nearestEnemy(hero.getController().getEntity(), self, false);
        if (enemy == null) return null;
        Location at = enemy.getLocation();
        if (at.distance(self) > aimRange || !WallDetection.hasFloorBelow(at)) return null;
        return firstLanding(hero, () -> offset(at,
                aimOffsetMin + ThreadLocalRandom.current().nextDouble() * (aimOffsetMax - aimOffsetMin)));
    }

    private @Nullable Location aroundCaster(Hero hero) {
        Location self = hero.getController().getLocation();
        // The square root spreads the spots evenly over the circle instead of bunching them in the middle.
        return firstLanding(hero, () -> offset(self, rainRadius * Math.sqrt(ThreadLocalRandom.current().nextDouble())));
    }

    private @Nullable Location firstLanding(Hero hero, Supplier<Location> columns) {
        for (int attempt = 0; attempt < placementAttempts; attempt++) {
            Location landing = meteors.highestLanding(hero, columns.get());
            if (landing != null) return landing;
        }
        return null;
    }

    private static Location offset(Location center, double distance) {
        double angle = ThreadLocalRandom.current().nextDouble() * 2 * Math.PI;
        return center.clone().add(Math.cos(angle) * distance, 0, Math.sin(angle) * distance);
    }
}
