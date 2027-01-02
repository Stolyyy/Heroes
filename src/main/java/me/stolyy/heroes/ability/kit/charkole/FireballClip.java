package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.PlayContext;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

/**
 * Charkole primary ({@code type: fireballclip}): fireballs from an {@code ammo:} clip, with one flame
 * circling him per shot left. The flames are drawn from the ammo count, so they cannot
 * drift from it. He sees his own lower than everyone else does, out of his view.
 */
public class FireballClip extends Projectile {
    private final double flameRadius;
    private final double flameHeight;
    private final double flameOwnHeight;
    private final double turnDegPerTick;
    private final int flameIntervalTicks;
    private final VisualEffect flameVisual;

    private double turnedDeg = 0;
    private int flameTick = 0;

    public FireballClip(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        if (ammo == null) {
            throw new IllegalStateException("Ability '" + getName() + "' (fireballclip) needs an ammo: block");
        }
        ConfigurationSection flames = Configs.requireSection(this.config, "flames");
        this.flameRadius = Configs.requireDouble(flames, "radius");
        this.flameHeight = Configs.requireDouble(flames, "height");
        this.flameOwnHeight = Configs.requireDouble(flames, "own_height");
        this.turnDegPerTick = Configs.requireDouble(flames, "turn_deg_per_tick");
        this.flameIntervalTicks = Configs.requireInt(flames, "interval_ticks");
        if (flameIntervalTicks <= 0) {
            throw new IllegalArgumentException("FireballClip flames.interval_ticks must be > 0, got " + flameIntervalTicks);
        }
        this.flameVisual = new VisualEffect(Configs.requireSection(flames, "visual"));
        if (flameVisual.hasItemDisplay()) {
            throw new IllegalArgumentException("FireballClip flames.visual is shown per viewer, so it can only use particles");
        }
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        // This also runs while he is dead or out, to let his fireballs finish flying.
        if (hero.isEliminated() || hero.isRespawning()) return;
        turnedDeg = (turnedDeg + turnDegPerTick) % 360;
        if (flameTick++ % flameIntervalTicks != 0) return;
        int shots = ammo.getCurrent();
        if (shots == 0) return;

        Location feet = hero.getController().getLocation();
        UUID id = hero.getController().getUniqueId();
        List<Player> inWorld = feet.getWorld().getPlayers();
        drawFlames(hero, feet, shots, flameHeight, inWorld.stream().filter(p -> !p.getUniqueId().equals(id)).toList());
        drawFlames(hero, feet, shots, flameOwnHeight, inWorld.stream().filter(p -> p.getUniqueId().equals(id)).toList());
    }

    private void drawFlames(Hero hero, Location feet, int shots, double height, List<Player> viewers) {
        if (viewers.isEmpty()) return;
        for (int i = 0; i < shots; i++) {
            double angle = Math.toRadians(turnedDeg + 360.0 * i / shots);
            Location at = feet.clone().add(Math.cos(angle) * flameRadius, height, Math.sin(angle) * flameRadius);
            flameVisual.play(PlayContext.at(at, hero.getSkin().getId()).seenBy(viewers));
        }
    }
}
