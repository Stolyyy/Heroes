package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Targeting;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Powder Parrots (SMASH). Pirate parrots each carrying a lit powder keg. They fly to the nearest
 * enemy and circle {@code hover_height} above their head - they never dive in themselves.
 *
 * <p>The first {@code initial_parrots} pop out one after another over {@code initial_wave_time},
 * then one more every {@code spawn_interval} while the ultimate is active.
 *
 * <p>A carried keg starts at {@code carried_keg_hp} and its fuse burns 1 HP every
 * {@code fuse_interval}; at 0 it explodes over whoever is below (alone, unless
 * {@code fuse_out_chains}). A Cannon or Flintlock hit on a parrot or its keg sets it off at once,
 * and that explosion chains like any other keg.
 *
 * <p>Enemies can punch a parrot or its keg ({@code parrot_hp}, {@code punch_damage} per punch, at
 * most one punch per {@code punch_cooldown} each). A downed parrot drops its keg: the fuse goes out
 * and it lands as a normal keg.
 */
public class PowderParrots extends ActiveAbility {
    private static final double SPREAD = 2.4; // radians between parrots on the orbit (~golden angle)

    private final int initialParrots;
    private final int waveTicks;
    private final int spawnIntervalTicks;
    private final double flySpeed;
    private final double hoverHeight;
    private final double orbitRadius;
    private final double parrotHp;
    private final double punchDamage;
    private final long punchCooldownMs;
    private final int kegHp;
    private final long fuseMs;
    private final boolean fuseOutChains;
    private final SoundEffect launchSound, squawkSound, hurtSound, downSound;

    private final List<Bird> birds = new ArrayList<>();
    private int activeTicks;
    private int waveSpawned;
    private int sinceSpawn;
    private int spawnedTotal;
    private PowderKegs kegs;

    public PowderParrots(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.initialParrots = Configs.requireInt(this.config, "initial_parrots");
        this.waveTicks = (int) Math.round(Configs.requireDouble(this.config, "initial_wave_time") * 20);
        this.spawnIntervalTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "spawn_interval") * 20));
        this.flySpeed = Configs.requireDouble(this.config, "fly_speed");
        this.hoverHeight = Configs.requireDouble(this.config, "hover_height");
        this.orbitRadius = Configs.requireDouble(this.config, "orbit_radius");
        this.parrotHp = Configs.requireDouble(this.config, "parrot_hp");
        this.punchDamage = Configs.requireDouble(this.config, "punch_damage");
        this.punchCooldownMs = (long) (Configs.requireDouble(this.config, "punch_cooldown") * 1000);
        this.kegHp = Math.max(1, Configs.requireInt(this.config, "carried_keg_hp"));
        this.fuseMs = Math.max(50, (long) (Configs.requireDouble(this.config, "fuse_interval") * 1000));
        this.fuseOutChains = Configs.requireBoolean(this.config, "fuse_out_chains");
        this.launchSound = SoundEffect.optional(this.config, "visuals.launch_sound");
        this.squawkSound = SoundEffect.optional(this.config, "visuals.squawk_sound");
        this.hurtSound = SoundEffect.optional(this.config, "visuals.hurt_sound");
        this.downSound = SoundEffect.optional(this.config, "visuals.down_sound");
    }

    private PowderKegs kegs(Hero hero) {
        if (kegs == null) kegs = hero.requireAbility(PowderKegs.class);
        return kegs;
    }

    @Override
    protected void onActivate(Hero hero) {
        activeTicks = 0;
        waveSpawned = 0;
        sinceSpawn = 0;
        spawnWave(hero);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        activeTicks++;
        if (waveSpawned < initialParrots) {
            spawnWave(hero);
            return;
        }
        if (++sinceSpawn >= spawnIntervalTicks) {
            sinceSpawn = 0;
            spawn(hero);
        }
    }

    /** The opening wave: pop, pop, pop - evenly spaced over initial_wave_time. */
    private void spawnWave(Hero hero) {
        while (waveSpawned < initialParrots && activeTicks >= waveTick(waveSpawned)) {
            spawn(hero);
            waveSpawned++;
        }
        sinceSpawn = 0;
    }

    private int waveTick(int index) {
        if (initialParrots <= 1) return 0;
        return (int) Math.round(index * (double) waveTicks / (initialParrots - 1));
    }

    @Override
    protected void onDeactivate(Hero hero) {
        // Parrots already in the air keep flying until they blow, get shot or get punched down.
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        birds.removeIf(b -> b.tick(hero));
    }

    private void spawn(Hero hero) {
        int index = spawnedTotal++;
        LivingEntity self = hero.getController().getEntity();
        double side = index % 2 == 0 ? 0.6 : -0.6;
        Vector dir = self.getLocation().getDirection().setY(0);
        Vector right = new Vector(-dir.getZ(), 0, dir.getX());
        if (right.lengthSquared() > 1.0E-6) right.normalize();
        Location at = self.getEyeLocation().add(right.multiply(side)).add(0, 0.6, 0);
        Parrot parrot = at.getWorld().spawn(at, Parrot.class, p -> {
            p.setPersistent(false);
            p.setAI(false);
            p.setGravity(false);
            p.setInvulnerable(true);
            p.setSilent(true);
            p.setVariant(Parrot.Variant.RED);
            p.setCollidable(false);
        });
        Keg keg = kegs(hero).carry(hero, parrot, kegHp, fuseMs, fuseOutChains);

        // One punchable box over the parrot and its keg, so enemies can hit either.
        float width = (float) Math.max(keg.radius * 2, 0.8);
        float height = (float) (keg.top() - keg.pos.getY());
        Interaction box = at.getWorld().spawn(keg.location(), Interaction.class, i -> {
            i.setInteractionWidth(width);
            i.setInteractionHeight(height);
            i.setResponsive(true);
            i.setPersistent(false);
        });

        Bird bird = new Bird(parrot, keg, box, index * SPREAD);
        GravyListener.register(parrot.getUniqueId(), puncher -> bird.punched(hero, puncher));
        GravyListener.register(box.getUniqueId(), puncher -> bird.punched(hero, puncher));
        birds.add(bird);

        at.getWorld().spawnParticle(Particle.POOF, at, 10, 0.25, 0.25, 0.25, 0.04);
        at.getWorld().spawnParticle(Particle.CLOUD, at, 4, 0.15, 0.15, 0.15, 0.02);
        launchSound.play(at);
        squawkSound.play(at);
    }

    private void removeAll(Hero hero) {
        for (Bird b : birds) {
            b.finish();
            kegs(hero).discard(b.keg);
        }
        birds.clear();
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        removeAll(hero);
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        for (Bird b : birds) b.finish(); // PowderKegs clears the kegs themselves
        birds.clear();
    }

    // ------------------------------------------------------------------------------------------

    private final class Bird {
        private final Parrot parrot;
        private final Keg keg;
        private final Interaction box;
        private final double phase;
        private final Map<UUID, Long> lastPunch = new HashMap<>();
        private double hp = parrotHp;
        private int age;
        private boolean done;

        Bird(Parrot parrot, Keg keg, Interaction box, double phase) {
            this.parrot = parrot;
            this.keg = keg;
            this.box = box;
            this.phase = phase;
        }

        /** Returns true when this bird is finished. */
        boolean tick(Hero hero) {
            age++;
            if (done) return true;
            if (keg.dead || !parrot.isValid()) { // its keg went off (fuse, shot, chain)
                finish();
                return true;
            }

            Location at = parrot.getLocation();
            LivingEntity self = hero.getController().getEntity();
            // Targeting only knows real matches (it throws on the practice range): there, just circle Gravy.
            LivingEntity target = GameManager.getEntityGame(self) != null ? Targeting.nearestEnemy(self, at, false) : null;
            double hang = keg.halfHeight * 2 + 0.05; // the parrot flies this far above its keg's bottom
            Location goal;
            double speed;
            if (target != null && target.getWorld().equals(at.getWorld())) {
                // Circle above their head, the keg hanging hover_height over them.
                double angle = phase + age * 0.12;
                goal = target.getLocation().add(Math.cos(angle) * orbitRadius,
                        target.getHeight() + hoverHeight + hang, Math.sin(angle) * orbitRadius);
                speed = flySpeed;
            } else {
                // Nobody to chase: circle above Gravy.
                double angle = phase + age * 0.15;
                goal = hero.getController().getLocation().add(Math.cos(angle) * 2, 2.5 + hang, Math.sin(angle) * 2);
                speed = flySpeed * 0.6;
            }
            Vector aim = goal.toVector().subtract(at.toVector());
            double d = aim.length();
            Vector step = d > 1.0E-3 ? aim.multiply(Math.min(speed, d) / d) : new Vector();
            Location next = at.clone().add(step);
            Vector facing = target != null && target.getWorld().equals(at.getWorld())
                    ? target.getLocation().toVector().subtract(next.toVector()).setY(0)
                    : step.clone().setY(0);
            if (facing.lengthSquared() > 1.0E-6) next.setDirection(facing);
            parrot.teleport(next);
            if (box.isValid()) box.teleport(next.clone().subtract(0, hang, 0));

            if (age % 3 == 0) at.getWorld().spawnParticle(Particle.SMOKE, at.clone().add(0, 0.3, 0), 1, 0.05, 0.05, 0.05, 0.01);
            if (age % 30 == 0) squawkSound.play(next);
            return false;
        }

        void punched(Hero hero, Player puncher) {
            if (done || keg.dead) return;
            if (puncher.getUniqueId().equals(hero.getController().getUniqueId())) {
                kegs(hero).damageKeg(hero, keg, 1); // Gravy's own punch knocks 1 off, like a keg on the ground
                return;
            }
            if (!GameManager.canTarget(hero.getController().getEntity(), puncher)) return;
            long now = System.currentTimeMillis();
            Long last = lastPunch.get(puncher.getUniqueId());
            if (last != null && now - last < punchCooldownMs) return;
            lastPunch.put(puncher.getUniqueId(), now);

            hp -= punchDamage;
            parrot.playHurtAnimation(0);
            parrot.getWorld().spawnParticle(Particle.CRIT, parrot.getLocation().add(0, 0.4, 0), 8, 0.2, 0.2, 0.2, 0.1);
            hurtSound.play(parrot.getLocation());
            if (hp <= 0) {
                kegs(hero).drop(hero, keg);
                downAndFinish();
            }
        }

        private void downAndFinish() {
            Location at = parrot.getLocation();
            at.getWorld().spawnParticle(Particle.CLOUD, at, 10, 0.2, 0.2, 0.2, 0.05);
            downSound.play(at);
            finish();
        }

        void finish() {
            done = true;
            GravyListener.unregister(parrot.getUniqueId());
            GravyListener.unregister(box.getUniqueId());
            if (parrot.isValid()) parrot.remove();
            if (box.isValid()) box.remove();
        }
    }
}
