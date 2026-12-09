package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Mr. Monster's passive ({@code type: seismicecho}): whenever Rampage or Faultline impacts the
 * ground, a glowing fracture ring lingers at that spot and erupts automatically after
 * {@code delay_ticks} in a smaller upward aftershock.
 */
public class SeismicEcho extends BaseAbility {
    private final int delayTicks;
    private final double kbAngleDeg;
    private final boolean piercesWalls;
    private final int maxFractures;
    private final int fractureIntervalTicks;

    private final VisualEffect fractureVisual;
    private final SoundEffect eruptSound;
    private final VisualEffect eruptVisual;
    private final SoundEffect hitSound;
    private final VisualEffect hitVisual;

    private final List<Fracture> fractures = new ArrayList<>();

    public SeismicEcho(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.delayTicks = Configs.requireInt(this.config, "delay_ticks");
        this.kbAngleDeg = Configs.requireDouble(this.config, "kb_angle_deg");
        this.piercesWalls = Configs.requireBoolean(this.config, "pierces_walls");
        this.maxFractures = Configs.requireInt(this.config, "max_fractures");
        this.fractureIntervalTicks = Configs.requireInt(this.config, "visuals.fracture_interval_ticks");
        if (delayTicks <= 0 || maxFractures <= 0 || fractureIntervalTicks <= 0) {
            throw new IllegalStateException("SeismicEcho requires positive delay_ticks, max_fractures, and fracture_interval_ticks");
        }
        this.fractureVisual = VisualEffect.optional(this.config, "visuals.fracture_visual");
        this.eruptSound = SoundEffect.optional(this.config, "visuals.erupt_sound");
        this.eruptVisual = VisualEffect.optional(this.config, "visuals.erupt_visual");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
    }

    @Override
    public boolean isIndependent() {
        return !fractures.isEmpty();
    }

    /** Plants a delayed ground fracture at {@code location}. */
    public void plantFracture(Hero hero, Location location) {
        if (location == null || location.getWorld() == null) return;
        if (!PracticeManager.isWithinPracticeBounds(hero, location)) return;
        if (fractures.size() >= maxFractures) {
            fractures.remove(0);
        }
        fractures.add(new Fracture(hero, location.clone(), delayTicks));
        fractureVisual.play(location, new Vector(0, 1, 0), radius, hero.getSkin().getId());
    }

    @Override
    protected void onTick(Hero hero) {
        if (fractures.isEmpty()) return;
        for (Fracture f : new ArrayList<>(fractures)) {
            if (f.tick()) {
                fractures.remove(f);
            }
        }
    }

    @Override
    public void perform(Hero hero) {}

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        fractures.clear();
    }

    private final class Fracture {
        private final Hero hero;
        private final Location center;
        private int ticksLeft;
        private int visualTick;

        Fracture(Hero hero, Location center, int delay) {
            this.hero = hero;
            this.center = center;
            this.ticksLeft = delay;
        }

        boolean tick() {
            ticksLeft--;
            if (ticksLeft > 0) {
                if (++visualTick >= fractureIntervalTicks) {
                    visualTick = 0;
                    fractureVisual.play(center, new Vector(0, 1, 0), radius, hero.getSkin().getId());
                }
                return false;
            }
            erupt();
            return true;
        }

        private void erupt() {
            PracticeArena arena = PracticeManager.practiceArenaOf(hero);
            if (arena != null && !arena.contains(center)) return;

            eruptSound.play(center, hero.getController());
            double visRadius = arena != null ? Math.min(radius, arena.maxRadiusInsideXZ(center)) : radius;
            eruptVisual.play(center, new Vector(0, 1, 0), visRadius, hero.getSkin().getId());

            LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
            if (self == null) return;

            Hitbox.sphere(center, radius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(victim -> arena == null || arena.contains(victim.getLocation()))
                    .checkWalls(!piercesWalls)
                    .onHit(victim -> {
                        hitSound.play(victim.getEyeLocation(), hero.getController());
                        hitVisual.play(victim.getEyeLocation(), new Vector(0, 1, 0), hero.getSkin().getId());
                        Vector out = victim.getLocation().toVector().subtract(center.toVector()).setY(0);
                        if (out.lengthSquared() < 1e-6) {
                            out = new Vector(0, 1, 0);
                        } else {
                            out.normalize();
                        }
                        hit(hero, victim)
                                .damage(calcDamage(hero, victim))
                                .knockback(calcKnockback(hero, victim))
                                .direction(out)
                                .pitch(kbAngleDeg)
                                .execute();
                    })
                    .check();
        }
    }
}
