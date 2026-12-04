package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Deadpool Kebab (SMASH katanas form). After a short {@code windup}, charges in a straight line
 * with a katana out, skewering up to {@code max_skewered} enemies along the blade. Slamming into
 * a wall pins the skewered targets via YAML {@code status:}; running out of distance or active
 * duration flings them forward off the end of the blade.
 */
public class Kebab extends ActiveAbility {
    private final double speed;
    private final double maxDistance;
    private final double bladeRadius;
    private final double skewerDamage;
    private final double wallDamage;
    private final double releaseDamage;
    private final double releaseKnockback;
    private final double verticalKnockback;
    private final double spacing;
    private final int maxSkewered;
    private final StatusEffects.Spec pinStatus;
    private final SoundEffect skewerSound;
    private final SoundEffect wallSound;
    private final SoundEffect chargeSound;

    private final List<LivingEntity> skewered = new ArrayList<>();
    private @Nullable Vector dir;
    private double travelled;
    private boolean ended;
    private int windupAge;

    public Kebab(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speed = Configs.requireDouble(this.config, "speed");
        this.maxDistance = Configs.requireDouble(this.config, "max_distance");
        this.bladeRadius = Configs.requireDouble(this.config, "blade_radius");
        this.skewerDamage = Configs.requireDouble(this.config, "skewer_damage");
        this.wallDamage = Configs.requireDouble(this.config, "wall_damage");
        this.releaseDamage = Configs.requireDouble(this.config, "release_damage");
        this.releaseKnockback = Configs.requireDouble(this.config, "release_knockback");
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.spacing = Configs.requireDouble(this.config, "spacing");
        this.maxSkewered = Configs.requireInt(this.config, "max_skewered");
        this.pinStatus = StatusEffects.Spec.fromConfig(this.config);
        this.skewerSound = SoundEffect.optional(this.config, "visuals.skewer_sound");
        this.wallSound = SoundEffect.optional(this.config, "visuals.wall_sound");
        this.chargeSound = SoundEffect.optional(this.config, "visuals.charge_sound");
    }

    static Optional<Kebab> of(Hero hero) {
        Optional<Kebab> direct = hero.findAbility(Kebab.class);
        if (direct.isPresent()) return direct;
        if (hero.getSmashAbility() instanceof ProteanAbility protean
                && protean.activeForm(hero) instanceof Kebab kebab) {
            return Optional.of(kebab);
        }
        return Optional.empty();
    }

    static boolean isBusy(Hero hero) {
        return of(hero).map(k -> k.isActive() || k.isWindingUp()).orElse(false);
    }

    @Override
    protected boolean canUse(Hero hero) {
        Controller c = hero.getController();
        return c != null && c.getEntity() != null && !NotDeadYet.isHeadless(hero);
    }

    @Override
    protected void onWindupStart(Hero hero) {
        windupAge = 0;
        Controller c = hero.getController();
        if (c == null) return;
        chargeSound.play(c.getLocation(), c);
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (!isWindingUp()) return;
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        // Sent on the first windup tick rather than at cast: the ult HUD's countdown title goes
        // out earlier in the same tick and would otherwise blank this one immediately.
        if (windupAge == 0) {
            c.sendTitle(Component.text("KEBAB TIME", NamedTextColor.RED).decorate(TextDecoration.BOLD),
                    Component.empty(), 2, 14, 4);
        }
        c.setVelocity(c.getVelocity().multiply(0.3));
        if (windupAge++ % 2 == 0) {
            Location front = c.getEyeLocation().add(c.getEyeLocation().getDirection().multiply(1.0)).add(0, -0.4, 0);
            front.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, front, 3, 0.1, 0.1, 0.1, 0.02);
        }
    }

    @Override
    protected void onActivate(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) {
            deactivateNow(hero);
            return;
        }
        Vector look = c.getEyeLocation().getDirection();
        look.setY(look.getY() * 0.4);
        dir = look.lengthSquared() > 1.0E-6 ? look.normalize() : new Vector(1, 0, 0);
        travelled = 0;
        ended = false;
        skewered.clear();
        c.getEntity().swingMainHand();
    }

    private static Location chest(LivingEntity e) {
        return e.getLocation().add(0, e.getHeight() * 0.6, 0);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        if (ended) return;
        Controller c = hero.getController();
        LivingEntity me = c != null ? c.getEntity() : null;
        if (me == null || dir == null) {
            deactivateNow(hero);
            return;
        }
        World w = me.getWorld();
        skewered.removeIf(v -> !v.isValid() || v.isDead() || !v.getWorld().equals(w) || !Hitbox.isAlive(v));

        Location base = chest(me);
        Location tip = base.clone().add(dir.clone().multiply(1.2 + spacing * skewered.size()));

        if (skewered.size() < maxSkewered) {
            for (LivingEntity v : Hitbox.sphere(tip, bladeRadius + 0.6)
                    .exclude(me)
                    .excludeTeammates(me)
                    .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                    .get()) {
                if (skewered.size() >= maxSkewered) break;
                if (!v.isValid() || v.isDead() || !v.getWorld().equals(w) || skewered.contains(v)) continue;
                if (!hit(hero, v).damage(skewerDamage).knockback(0).execute()) continue;
                skewered.add(v);
                w.spawnParticle(Particle.DUST, chest(v), 18, 0.2, 0.3, 0.2, 0, RedpoolVfx.BLOOD);
                skewerSound.play(chest(v), c);
            }
            tip = base.clone().add(dir.clone().multiply(1.2 + spacing * skewered.size()));
        }

        RayTraceResult wall = w.rayTraceBlocks(tip, dir, speed + 0.3, FluidCollisionMode.NEVER, true,
                b -> b.getType() != Material.BARRIER && b.getType() != Material.LIGHT);
        RayTraceResult selfWall = w.rayTraceBlocks(base, dir, speed + 0.6, FluidCollisionMode.NEVER, true,
                b -> b.getType() != Material.BARRIER && b.getType() != Material.LIGHT);
        if (wall != null || selfWall != null) {
            pinAll(hero, me, c);
            return;
        }
        if (travelled >= maxDistance) {
            releaseAll(hero);
            deactivateNow(hero);
            return;
        }

        c.setVelocity(dir.clone().multiply(speed));
        me.setFallDistance(0);
        travelled += speed;
        for (int i = 0; i < skewered.size(); i++) {
            LivingEntity v = skewered.get(i);
            if (!v.isValid() || v.isDead() || !v.getWorld().equals(w) || !Hitbox.isAlive(v)) continue;
            Location want = base.clone().add(dir.clone().multiply(1.2 + spacing * (i + 1)));
            Vector pull = want.toVector().subtract(chest(v).toVector());
            Interactions.applyVelocity(v, dir.clone().multiply(speed).add(pull.multiply(0.5)));
            v.setFallDistance(0);
        }
        w.spawnParticle(Particle.SWEEP_ATTACK, tip, 1, 0, 0, 0, 0);
        w.spawnParticle(Particle.CLOUD, me.getLocation().add(0, 0.2, 0), 2, 0.2, 0.05, 0.2, 0.01);
    }

    private void pinAll(Hero hero, LivingEntity me, Controller c) {
        ended = true;
        c.setVelocity(new Vector());
        World w = me.getWorld();
        int pinnedCount = 0;
        for (LivingEntity v : skewered) {
            if (!v.isValid() || v.isDead() || !v.getWorld().equals(w) || !Hitbox.isAlive(v)) continue;
            if (!PracticeManager.isWithinPracticeBounds(hero, v.getLocation())) continue;
            Interactions.applyVelocity(v, new Vector());
            if (hit(hero, v).damage(wallDamage).knockback(0).execute()) {
                StatusEffects.applyTo(v, pinStatus, this, hero, null);
                w.spawnParticle(Particle.DUST, chest(v), 24, 0.25, 0.35, 0.25, 0, RedpoolVfx.BLOOD_DARK);
                w.spawnParticle(Particle.CRIT, chest(v), 14, 0.2, 0.3, 0.2, 0.3);
                pinnedCount++;
            }
        }
        wallSound.play(me.getLocation(), c);
        if (pinnedCount > 0) {
            c.sendActionBar(Component.text(pinnedCount + "-PIECE KEBAB, PINNED!", NamedTextColor.RED).decorate(TextDecoration.BOLD));
        }
        skewered.clear();
        deactivateNow(hero);
    }

    private void releaseAll(Hero hero) {
        ended = true;
        Controller c = hero.getController();
        LivingEntity me = c != null ? c.getEntity() : null;
        World w = me != null ? me.getWorld() : null;
        for (LivingEntity v : skewered) {
            if (!v.isValid() || v.isDead() || dir == null || !Hitbox.isAlive(v)) continue;
            if (w != null && !v.getWorld().equals(w)) continue;
            if (!PracticeManager.isWithinPracticeBounds(hero, v.getLocation())) continue;
            hit(hero, v)
                    .damage(releaseDamage)
                    .knockback(releaseKnockback)
                    .verticalKnockback(verticalKnockback)
                    .direction(dir)
                    .execute();
        }
        skewered.clear();
    }

    @Override
    protected void onActiveExpired(Hero hero) {
        if (!ended && !skewered.isEmpty()) {
            releaseAll(hero);
        }
    }

    @Override
    protected void onDeactivate(Hero hero) {
        // Do not releaseAll here: death or disconnect must not launch skewered enemies posthumously.
        skewered.clear();
        dir = null;
        ended = false;
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        StatusEffects.removeAllFrom(this);
        skewered.clear();
        dir = null;
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        StatusEffects.removeAllFrom(this);
        skewered.clear();
        dir = null;
    }
}
