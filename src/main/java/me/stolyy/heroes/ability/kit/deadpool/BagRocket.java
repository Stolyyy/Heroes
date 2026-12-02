package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * The Bag of Tricks rocket launcher: Railgunner's rocket (the Clusterbuck's), fired straight off. Firing kicks
 * Deadpool back ({@code kick}, {@code kick_y}), and if he's within {@code self_launch_radius} of where it blows up
 * he's thrown away from the blast ({@code self_launch}, {@code self_launch_lift}) - no damage to himself. Shoot
 * the floor under you to rocket jump.
 */
public class BagRocket extends Projectile {
    private final double kick, kickY, selfRadius, selfLaunch, selfLift;

    public BagRocket(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.kick = Configs.requireDouble(this.config, "kick");
        this.kickY = Configs.requireDouble(this.config, "kick_y");
        this.selfRadius = Configs.requireDouble(this.config, "self_launch_radius");
        this.selfLaunch = Configs.requireDouble(this.config, "self_launch");
        this.selfLift = Configs.requireDouble(this.config, "self_launch_lift");
    }

    @Override
    public void perform(Hero hero) {
        super.perform(hero);
        Controller c = hero.getController();
        Vector back = c.getEyeLocation().getDirection().multiply(-kick);
        back.setY(back.getY() + kickY);
        c.setVelocity(c.getVelocity().add(back));
    }

    @Override
    protected void onImpact(Hero hero, Location location, @Nullable LivingEntity victim, ImpactCause cause) {
        super.onImpact(hero, location, victim, cause);
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null || hero.isRespawning() || !self.getWorld().equals(location.getWorld())) return;
        Vector away = self.getLocation().add(0, self.getHeight() * 0.5, 0).toVector().subtract(location.toVector());
        double distance = away.length();
        if (distance > selfRadius) return;
        if (distance < 1.0E-3) away = new Vector(0, 1, 0);
        double strength = selfLaunch * (1.0 - 0.5 * distance / selfRadius); // stronger the closer he is
        Vector launch = away.normalize().multiply(strength);
        launch.setY(Math.max(launch.getY(), 0) + selfLift);
        c.setVelocity(launch);
        c.setFallDistance(0);
    }
}
