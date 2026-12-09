package me.stolyy.heroes.ability.kit.railgunner;

import me.stolyy.heroes.ability.template.Planted;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.ExplosionBoost;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

public class Satchel extends Projectile {
    private final double minVelocity;
    private final double maxVelocity;
    private final long stickyDuration;
    private final double explosionRadius;
    private final int sneakPopDelayTicks;
    private final double spawnOffset;

    private Planted planted;
    private long plantedAtMs;

    private boolean sneakThrown;
    private int ticksSinceThrow;

    private final SoundEffect popSound;
    private final SoundEffect plantSound;

    public Satchel(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.popSound = new SoundEffect(Configs.requireSection(this.config, "visuals.pop_sound"));
        this.plantSound = new SoundEffect(Configs.requireSection(this.config, "visuals.plant_sound"));
        this.minVelocity = Configs.requireDouble(this.config, "satchel.min_velocity");
        this.maxVelocity = Configs.requireDouble(this.config, "satchel.max_velocity");
        this.stickyDuration = (long) (Configs.requireDouble(this.config, "satchel.duration") * 1000);
        this.explosionRadius = Configs.requireDouble(this.config, "satchel.radius");
        this.sneakPopDelayTicks = Configs.requireInt(this.config, "sneak_pop_delay_ticks");
        this.spawnOffset = Configs.requireDouble(this.config, "spawn_offset");
    }

    @Override
    protected ProjectileInstance createInstance(Hero hero, Location start, ShotParams shot) {
        return new ProjectileInstance(hero, start, shot) {
            {
                // Unarmed satchel flight only plants the charge; only the detonation is an attack.
                this.hitbox.harmless();
            }
        };
    }

    @Override
    protected Location getStartLocation(Hero hero) {
        Location eye = hero.getController().getEyeLocation();
        if (spawnOffset <= 0) return eye;
        Vector dir = eye.getDirection().normalize();
        RayTraceResult wall = eye.getWorld().rayTraceBlocks(eye, dir, spawnOffset, FluidCollisionMode.NEVER, true);
        if (wall != null) {
            double dist = Math.max(0.0, wall.getHitPosition().distance(eye.toVector()) - 0.1);
            return eye.add(dir.multiply(dist));
        }
        return eye.add(dir.multiply(spawnOffset));
    }

    private boolean hasLive() {
        return planted != null || !activeProjectiles.isEmpty();
    }

    /**
     * Checks whether the line segment {@code [segStart, segEnd]} passes within {@code hitRadius}
     * of any live satchel (planted or mid-air). If so, removes that satchel cleanly and returns
     * its location so {@link VolatileSatchel} can trigger an overcharged detonation.
     */
    @Nullable Location consumeHitBySegment(Location segStart, Location segEnd, double hitRadius) {
        if (segStart.getWorld() == null || !segStart.getWorld().equals(segEnd.getWorld())) return null;
        double maxDistSq = hitRadius * hitRadius;

        if (planted != null) {
            planted.sync();
            Location loc = planted.location();
            if (loc.getWorld() != null && loc.getWorld().equals(segStart.getWorld())
                    && pointToSegmentDistSq(loc.toVector(), segStart.toVector(), segEnd.toVector()) <= maxDistSq) {
                Location hitLoc = loc.clone();
                planted.cleanup();
                planted = null;
                return hitLoc;
            }
        }

        for (ProjectileInstance proj : activeProjectiles) {
            if (proj.expired()) continue;
            Location loc = proj.getLocation();
            if (loc.getWorld() != null && loc.getWorld().equals(segStart.getWorld())
                    && pointToSegmentDistSq(loc.toVector(), segStart.toVector(), segEnd.toVector()) <= maxDistSq) {
                Location hitLoc = loc.clone();
                proj.cleanup();
                activeProjectiles.remove(proj);
                return hitLoc;
            }
        }
        return null;
    }

    private static double pointToSegmentDistSq(Vector p, Vector a, Vector b) {
        Vector ab = b.clone().subtract(a);
        double lenSq = ab.lengthSquared();
        if (lenSq < 1e-9) return p.distanceSquared(a);
        double t = Math.clamp(p.clone().subtract(a).dot(ab) / lenSq, 0.0, 1.0);
        Vector closest = a.clone().add(ab.multiply(t));
        return p.distanceSquared(closest);
    }

    private boolean popLive(Hero hero) {
        if (planted != null) {
            detonate(hero);
            return true;
        }
        if (!activeProjectiles.isEmpty()) {
            ProjectileInstance proj = activeProjectiles.getFirst();
            detonateAt(hero, proj.getLocation());
            proj.cleanup();
            activeProjectiles.clear();
            return true;
        }
        return false;
    }

    @Override
    protected boolean canRecast(Hero hero) {
        return hasLive();
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        sneakThrown = false;
        return popLive(hero);
    }

    @Override
    public void perform(Hero hero) {
        sneakThrown = hero.getController().isSneaking();
        ticksSinceThrow = 0;
        super.perform(hero);
        if (sneakThrown && sneakPopDelayTicks <= 0) {
            sneakThrown = false;
            popLive(hero);
        }
    }

    @Override
    public void onHit(Hero attacker, LivingEntity victim, Location hitLoc) {
        plant(attacker, hitLoc, victim);
    }

    @Override
    public void onHitWall(Hero hero, Location location) {
        plant(hero, location, null);
    }

    @Override
    public void onExpire(Hero hero, Location location) {
        detonateAt(hero, location);
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        if (planted != null) {
            planted.sync();
            if (!planted.isWithin(hero)) {
                planted.cleanup();
                planted = null;
                return;
            }
            if (System.currentTimeMillis() - plantedAtMs > stickyDuration) {
                detonate(hero);
            }
        }

        if (sneakThrown && ++ticksSinceThrow >= sneakPopDelayTicks) {
            sneakThrown = false;
            popLive(hero);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        sneakThrown = false;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        sneakThrown = false;
        if (planted != null) {
            planted.cleanup();
            planted = null;
        }
    }

    private void plant(Hero hero, Location loc, @Nullable LivingEntity attached) {
        if (!PracticeManager.isWithinPracticeBounds(hero, loc)) return;
        ItemDisplay display = projVisual.spawnDisplay(loc, hero.getSkin().getId());
        planted = new Planted(loc, attached, display);
        plantedAtMs = System.currentTimeMillis();
        plantSound.play(loc);
    }

    private void detonate(Hero hero) {
        if (planted == null) return;
        detonateAt(hero, planted.location());
        planted.cleanup();
        planted = null;
    }

    private void detonateAt(Hero hero, Location center) {
        if (!PracticeManager.isWithinPracticeBounds(hero, center)) return;
        popSound.play(center);
        hitVisual.play(center);

        boolean[] dinged = {false};
        Hitbox.sphere(center, explosionRadius)
                .caster(hero.getController().getEntity())
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .onHit((victim) -> {
                    boolean isEnemy = GameManager.canTarget(hero.getController().getEntity(), victim);

                    if (isEnemy) {
                        boolean landed = hit(hero, victim)
                                .damage(damage)
                                .knockback(knockback)
                                .fromLocation(center)
                                .execute();
                        if (landed && !dinged[0]) {
                            dinged[0] = true;
                            hitSound.play(hero.getController().getLocation(), hero.getController());
                        }
                    } else {
                        ExplosionBoost.launch(center, victim, explosionRadius, minVelocity, maxVelocity);
                    }
                })
                .check();
    }
}
