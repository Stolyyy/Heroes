package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Hero kill effects for Botmon, Bulk, Flush, Marauder, Mr Monster, Shoop and Redpool. Each uses the hero's own model
 * from Hero4Pack, placed the way their abilities place it (an item display in HEAD mode, pointed with
 * {@link AbstractDisplayBuilder} - the pack's models point along +Z for that).
 */
final class RosterKillEffects {
    private RosterKillEffects() {}

    static List<KillEffects.KillEffect> all() {
        return List.of(new HitAndRun(), new CarCrush(), new MassPunch(), new SaberToss(), new MonsterDoor(), new ImmaFirin(), new ComicPanel());
    }

    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.6f);
    private static final Material[] GORE = {Material.NETHER_WART_BLOCK, Material.REDSTONE_BLOCK, Material.RED_CONCRETE, Material.PINK_TERRACOTTA};

    // ------------------------------------------------------------------ shared

    private static ItemStack model(String hero, String texture) {
        return ItemBuilder.from(Material.STONE).modelData(hero, texture, "default").build();
    }

    /** A hero model, pointed along {@code dir} the way the abilities point theirs. */
    private static ItemDisplay aimed(Location at, ItemStack item, Vector dir, float scale) {
        return aimed(at, item, dir, scale, ItemDisplay.ItemDisplayTransform.HEAD);
    }

    /**
     * As above, in a given display mode. Fist models (Flush's punch) are drawn FIXED, as his ability does - their
     * FIXED display tips the arm forward so the fist leads.
     */
    private static ItemDisplay aimed(Location at, ItemStack item, Vector dir, float scale, ItemDisplay.ItemDisplayTransform mode) {
        ItemDisplay d = ItemDisplayBuilder.create(at)
                .item(item)
                .transformType(mode)
                .scale(scale)
                .oriented(dir, 0)
                .teleportDuration(1)
                .interpolationDuration(1)
                .spawn();
        KillFx.tag(d);
        d.setBrightness(new Display.Brightness(13, 15));
        return d;
    }

    private static void move(ItemDisplay d, Location at, Vector dir) {
        if (!d.isValid()) return;
        d.setInterpolationDelay(0);
        AbstractDisplayBuilder.follow(d, at, dir, 0);
    }

    private static void move(ItemDisplay d, Location at, Vector dir, float spin) {
        if (!d.isValid()) return;
        d.setInterpolationDelay(0);
        AbstractDisplayBuilder.follow(d, at, dir, 0, spin);
    }

    private static Vector flat(Vector v) {
        Vector f = v.clone().setY(0);
        return f.lengthSquared() < 1.0E-6 ? new Vector(0, 0, 1) : f.normalize();
    }

    private static Vector facing(LivingEntity e) {
        return flat(e.getLocation().getDirection());
    }

    private static List<ItemStack> worn(LivingEntity body) {
        List<ItemStack> out = new ArrayList<>();
        EntityEquipment eq = body.getEquipment();
        if (eq == null) return out;
        out.add(eq.getHelmet());
        out.add(eq.getChestplate());
        out.add(eq.getLeggings());
        out.add(eq.getBoots());
        return out;
    }

    /** Body to guts: blood, gore chunks, flesh, and their gear flying. */
    private static void guts(Location at, List<ItemStack> gear, double power) {
        World w = at.getWorld();
        w.spawnParticle(Particle.DUST, at, 140, 0.8, 0.8, 0.8, 0, BLOOD);
        w.spawnParticle(Particle.BLOCK, at, 120, 0.6, 0.7, 0.6, 0.3, Material.REDSTONE_BLOCK.createBlockData());
        KillFx.sound(at, Sound.ENTITY_SLIME_SQUISH, 1.8f, 0.5f);
        KillFx.sound(at, Sound.ENTITY_SLIME_SQUISH, 1.5f, 0.8f);
        KillFx.chunks(at, 7, GORE, 0.22, 0.45, power);
        List<ItemStack> bits = KillFx.stacks(Material.ROTTEN_FLESH, Material.BONE, Material.BEEF, Material.BONE, Material.ROTTEN_FLESH);
        bits.addAll(gear);
        KillFx.items(at, bits, power, 45L, Material.REDSTONE_BLOCK.createBlockData());
    }

    /** An invisible stand wearing only some of a body's gear (for cutting a body in two). */
    private static ArmorStand part(Location at, ItemStack helmet, ItemStack chest, ItemStack legs, ItemStack boots, ItemStack hand) {
        return at.getWorld().spawn(at, ArmorStand.class, as -> {
            KillFx.tag(as);
            as.setInvulnerable(true);
            as.setSilent(true);
            as.setGravity(false);
            as.setVisible(false);
            as.setArms(true);
            as.setBasePlate(false);
            as.setDisabledSlots(EquipmentSlot.values());
            EntityEquipment eq = as.getEquipment();
            if (eq == null) return;
            eq.setHelmet(helmet);
            eq.setChestplate(chest);
            eq.setLeggings(legs);
            eq.setBoots(boots);
            eq.setItemInMainHand(hand);
        });
    }

    // =====================================================================================================
    /**
     * Botmon - Hit and Run: the Botmobile screams in, slams into them, and keeps going with the body splayed across
     * its nose - until it hits the map's wall, and explodes.
     */
    static final class HitAndRun extends AbstractKillEffect {
        private static final double SPEED = 1.7, APPROACH = 22, MAX_RUN = 160;

        HitAndRun() {
            super("hitandrun", "Hit and Run");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            KillFx.afterLanding(body, at, velocity, 60, this::run);
        }

        private void run(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            double a = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
            Vector dir = new Vector(Math.cos(a), 0, Math.sin(a));
            Location start = feet.clone().subtract(dir.clone().multiply(APPROACH)).add(0, 0.8, 0);
            ItemDisplay car = aimed(start, model("botmon", "botmobile"), dir, 1.2f);
            KillFx.sound(feet, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.6f, 0.5f);
            Location[] pos = {start.clone()};
            boolean[] hit = {false};
            double[] travelled = {0};
            Runnable cleanup = () -> {
                if (body.isValid()) body.remove();
                if (car.isValid()) car.remove();
            };
            KillFx.loop(w, age -> {
                if (!car.isValid()) {
                    cleanup.run();
                    return false;
                }
                Location next = pos[0].clone().add(dir.clone().multiply(SPEED));
                // The map's wall (or anything solid) ahead?
                RayTraceResult wall = w.rayTraceBlocks(pos[0], dir, SPEED + 1.4, FluidCollisionMode.NEVER, true);
                if (hit[0] && (wall != null || travelled[0] > MAX_RUN)) {
                    Location boom = wall != null ? wall.getHitPosition().toLocation(w).subtract(dir.clone().multiply(0.8)) : pos[0];
                    explode(boom, body, car);
                    return false;
                }
                pos[0] = next;
                travelled[0] += SPEED;
                move(car, next, dir);
                w.spawnParticle(Particle.LARGE_SMOKE, next.clone().subtract(dir.clone().multiply(1.4)), 2, 0.2, 0.1, 0.2, 0.01);
                w.spawnParticle(Particle.FLAME, next.clone().subtract(dir.clone().multiply(1.6)), 3, 0.1, 0.1, 0.1, 0.01);
                if (age % 5 == 0) KillFx.sound(next, Sound.ENTITY_MINECART_RIDING, 1.4f, 0.5f);
                if (!hit[0] && next.distance(feet.clone().add(0, 0.8, 0)) < SPEED + 0.6) { // WHAM
                    hit[0] = true;
                    KillFx.sound(feet, Sound.BLOCK_ANVIL_LAND, 1.6f, 0.6f);
                    KillFx.sound(feet, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.6f, 0.6f);
                    w.playSound(feet, "melee.explosion", 1.0f, 1.4f);
                    w.spawnParticle(Particle.DUST, feet.clone().add(0, 1, 0), 40, 0.4, 0.5, 0.4, 0, BLOOD);
                    if (body.isValid()) {
                        body.setGravity(false);
                        body.setRightArmPose(new EulerAngle(Math.toRadians(-160), 0, Math.toRadians(40)));
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(-160), 0, Math.toRadians(-40)));
                        body.setRightLegPose(new EulerAngle(Math.toRadians(-40), 0, Math.toRadians(10)));
                        body.setLeftLegPose(new EulerAngle(Math.toRadians(30), 0, Math.toRadians(-10)));
                        body.setHeadPose(new EulerAngle(Math.toRadians(-40), 0, 0));
                    }
                }
                if (hit[0] && body.isValid()) { // splayed across the nose
                    Location b = next.clone().add(dir.clone().multiply(1.0)).subtract(0, 0.5, 0);
                    b.setDirection(dir.clone().multiply(-1));
                    b.setPitch(0);
                    body.teleport(b);
                }
                if (age >= 200) {
                    cleanup.run();
                    return false;
                }
                return true;
            }, cleanup);
        }

        private static void explode(Location at, ArmorStand body, ItemDisplay car) {
            World w = at.getWorld();
            w.spawnParticle(Particle.EXPLOSION_EMITTER, at, 2, 0.4, 0.4, 0.4, 0, null, true);
            w.spawnParticle(Particle.FLAME, at, 80, 1.2, 1.0, 1.2, 0.2);
            w.spawnParticle(Particle.LARGE_SMOKE, at, 60, 1.2, 1.0, 1.2, 0.08);
            KillFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 3.0f, 0.7f);
            w.playSound(at, "melee.explosion", 2.5f, 0.8f);
            KillFx.chunks(at, 8, new Material[]{Material.BLACK_CONCRETE, Material.GRAY_CONCRETE, Material.COAL_BLOCK}, 0.25, 0.55, 0.8);
            List<ItemStack> gear = body.isValid() ? worn(body) : List.of();
            guts(at.clone().add(0, 0.5, 0), gear, 0.8);
            if (body.isValid()) body.remove();
            car.remove();
        }
    }

    // =====================================================================================================
    /** Bulk - Car Crush: a car comes tumbling through the air and lands right on their head. Splat. */
    static final class CarCrush extends AbstractKillEffect {
        private static final int FLIGHT = 22, LINGER = 30;

        CarCrush() {
            super("carcrush", "Car Crush");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, as -> {
                KillFx.stiff(as);
                as.setHeadPose(new EulerAngle(Math.toRadians(-60), 0, 0)); // watching it come
                as.setRightArmPose(new EulerAngle(Math.toRadians(-120), 0, Math.toRadians(20)));
                as.setLeftArmPose(new EulerAngle(Math.toRadians(-120), 0, Math.toRadians(-20)));
            });
            KillFx.afterLanding(body, at, velocity, 60, this::crush);
        }

        private void crush(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            double a = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
            Vector side = new Vector(Math.cos(a), 0, Math.sin(a));
            Location start = feet.clone().add(side.clone().multiply(16)).add(0, 8, 0);
            Location target = feet.clone().add(0, 1.3, 0);
            Vector throwDir = target.toVector().subtract(start.toVector()).setY(0).normalize();
            Vector up = new Vector(0, 1, 0);
            ItemDisplay car = aimed(start, model("bulk", "car"), throwDir, 1.4f);
            w.playSound(start, "bulk.active", 1.4f, 1.0f);
            KillFx.sound(feet, Sound.ENTITY_ARROW_SHOOT, 1.4f, 0.4f); // whistle
            Runnable cleanup = () -> {
                if (body.isValid()) body.remove();
                if (car.isValid()) car.remove();
            };
            KillFx.loop(w, age -> {
                if (!car.isValid()) {
                    cleanup.run();
                    return false;
                }
                if (age <= FLIGHT) { // tumbling end over end in a big arc
                    double t = age / (double) FLIGHT;
                    Location p = start.clone().add(target.toVector().subtract(start.toVector()).multiply(t)).add(0, Math.sin(t * Math.PI) * 6, 0);
                    double flip = t * Math.PI * 3;
                    Vector nose = throwDir.clone().multiply(Math.cos(flip)).add(up.clone().multiply(Math.sin(flip)));
                    move(car, p, nose);
                    if (age == FLIGHT) { // SPLAT
                        Location head = feet.clone().add(0, 1.2, 0);
                        List<ItemStack> gear = body.isValid() ? worn(body) : List.of();
                        if (body.isValid()) body.remove();
                        w.playSound(head, "bulk.car.impact", 2.0f, 1.0f);
                        KillFx.sound(head, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 1.1f);
                        guts(head, gear, 0.6);
                        move(car, feet.clone().add(0, 0.6, 0), throwDir.clone().add(new Vector(0, 0.25, 0)));
                    }
                    return true;
                }
                int since = age - FLIGHT;
                if (since % 3 == 0) w.spawnParticle(Particle.LARGE_SMOKE, feet.clone().add(0, 1.2, 0), 2, 0.4, 0.2, 0.4, 0.02);
                if (since == 4) KillFx.sound(feet, Sound.BLOCK_METAL_FALL, 1.2f, 0.6f);
                if (since >= LINGER) {
                    KillFx.shrinkOut(car, 6);
                    return false;
                }
                return true;
            }, cleanup);
        }
    }

    // =====================================================================================================
    /**
     * Flush - Infinite Mass Punch: a time remnant of Flush streaks in on a lightning trail, unloads a punch into them,
     * and sends them flying - straight into a lightning strike.
     */
    static final class MassPunch extends AbstractKillEffect {
        private static final int FLY = 16;
        private static final Particle.DustOptions BOLT = new Particle.DustOptions(Color.fromRGB(255, 220, 40), 1.3f);

        MassPunch() {
            super("masspunch", "Infinite Mass Punch");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            KillFx.afterLanding(body, at, velocity, 60, this::punch);
        }

        private void punch(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            double a = r.nextDouble(0, Math.PI * 2);
            Vector in = new Vector(Math.cos(a), 0, Math.sin(a)); // the way the remnant runs (and punches)
            Location from = feet.clone().subtract(in.clone().multiply(26));
            // The time remnant: Flush's look, on a stand, mid-sprint.
            ItemStack[] gear = KillEffects.heroGear("flush");
            ArmorStand remnant = w.spawn(face(from, in), ArmorStand.class, as -> {
                KillFx.tag(as);
                as.setInvulnerable(true);
                as.setSilent(true);
                as.setGravity(false);
                as.setArms(true);
                as.setBasePlate(false);
                as.setGlowing(true);
                as.setDisabledSlots(EquipmentSlot.values());
                EntityEquipment eq = as.getEquipment();
                if (eq != null) {
                    eq.setHelmet(gear[0]);
                    eq.setChestplate(gear[1]);
                    eq.setLeggings(gear[2]);
                    eq.setBoots(gear[3]);
                }
                as.setRightLegPose(new EulerAngle(Math.toRadians(-50), 0, 0));
                as.setLeftLegPose(new EulerAngle(Math.toRadians(40), 0, 0));
                as.setRightArmPose(new EulerAngle(Math.toRadians(-30), 0, 0));
                as.setLeftArmPose(new EulerAngle(Math.toRadians(30), 0, 0));
            });
            body.setGravity(false);
            Location bodyFace = feet.clone();
            bodyFace.setDirection(in.clone().multiply(-1));
            body.teleport(bodyFace);
            KillFx.sound(feet, Sound.ENTITY_BREEZE_CHARGE, 1.6f, 1.6f);
            KillFx.sound(feet, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.6f, 2.0f);
            ItemStack fist = model("flush", "punch");
            double speed = 2.2;
            double[] dist = {0};
            boolean[] punched = {false};
            Location[] flying = {null};
            int[] flyAge = {0};
            Runnable cleanup = () -> {
                if (remnant.isValid()) remnant.remove();
                if (body.isValid()) body.remove();
            };
            KillFx.loop(w, age -> {
                // The remnant never stops: in, through the punch, and on past until it's gone.
                if (remnant.isValid()) {
                    Location prev = remnant.getLocation();
                    dist[0] += speed;
                    Location p = face(from.clone().add(in.clone().multiply(dist[0])), in);
                    remnant.teleport(p);
                    trail(w, prev, p);
                    if (age % 3 == 0) KillFx.sound(p, Sound.ENTITY_BREEZE_WIND_BURST, 0.6f, 1.8f);
                    boolean punching = punched[0] && dist[0] <= 26 + 1.5;
                    if (!punching) sprint(remnant, age);
                    if (!punched[0] && dist[0] >= 26 - 1.5) { // ONE punch, on the way through
                        punched[0] = true;
                        remnant.setRightArmPose(new EulerAngle(Math.toRadians(-90), 0, 0));
                        Location chest = feet.clone().add(0, 1.1, 0);
                        ItemDisplay big = aimed(chest.clone().subtract(in.clone().multiply(0.5)), fist, in, 1.8f, ItemDisplay.ItemDisplayTransform.FIXED);
                        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
                            if (big.isValid()) big.remove();
                        }, 4L);
                        w.spawnParticle(Particle.SONIC_BOOM, chest, 1, 0, 0, 0, 0);
                        w.spawnParticle(Particle.ELECTRIC_SPARK, chest, 40, 0.4, 0.4, 0.4, 0.4);
                        w.spawnParticle(Particle.FLASH, chest, 1, 0, 0, 0, 0, Color.WHITE);
                        KillFx.sound(chest, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.4f, 1.6f);
                        KillFx.sound(chest, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 1.6f, 1.2f);
                        KillFx.sound(chest, Sound.ENTITY_PLAYER_ATTACK_STRONG, 1.6f, 0.6f);
                        flying[0] = feet.clone();
                    }
                    if (punched[0] && dist[0] > 26 + 1.5) remnant.setRightArmPose(new EulerAngle(Math.toRadians(-30), 0, 0));
                    if (dist[0] > 26 + 34) { // fizzles out down the road
                        w.spawnParticle(Particle.ELECTRIC_SPARK, p.clone().add(0, 1, 0), 30, 0.3, 0.6, 0.3, 0.3);
                        remnant.remove();
                    }
                }
                // The body: launched up and away, tumbling - then BOOM.
                if (flying[0] != null && body.isValid()) {
                    int f = ++flyAge[0];
                    flying[0].add(in.clone().multiply(1.5 - f * 0.05)).add(0, 0.55 - f * 0.06, 0);
                    Location b = flying[0].clone();
                    b.setYaw(feet.getYaw() + f * 40);
                    body.teleport(b);
                    body.setRightArmPose(new EulerAngle(Math.toRadians(-150 + f * 10), 0, Math.toRadians(40)));
                    body.setLeftArmPose(new EulerAngle(Math.toRadians(-150 + f * 10), 0, Math.toRadians(-40)));
                    w.spawnParticle(Particle.ELECTRIC_SPARK, b.clone().add(0, 1, 0), 4, 0.3, 0.5, 0.3, 0.1);
                    if (f >= FLY) {
                        Location boom = b.clone().add(0, 1, 0);
                        w.strikeLightningEffect(b);
                        w.spawnParticle(Particle.EXPLOSION_EMITTER, boom, 1, 0, 0, 0, 0);
                        KillFx.sound(boom, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 1.0f);
                        guts(boom, worn(body), 0.7);
                        body.remove();
                    }
                }
                if (!remnant.isValid() && !punched[0] && body.isValid()) {
                    body.remove();
                }
                return remnant.isValid() || body.isValid();
            }, cleanup);
        }

        private static Location face(Location l, Vector dir) {
            Location c = l.clone();
            c.setDirection(dir);
            c.setPitch(0);
            return c;
        }

        /** A full-tilt sprint: arms pumping, legs striding, leaning into it. */
        private static void sprint(ArmorStand s, int age) {
            double c = Math.sin(age * 1.4); // a fast stride
            s.setBodyPose(new EulerAngle(Math.toRadians(18), 0, 0));
            s.setHeadPose(new EulerAngle(Math.toRadians(-10), 0, 0));
            s.setRightArmPose(new EulerAngle(Math.toRadians(-60 * c - 10), 0, Math.toRadians(6)));
            s.setLeftArmPose(new EulerAngle(Math.toRadians(60 * c - 10), 0, Math.toRadians(-6)));
            s.setRightLegPose(new EulerAngle(Math.toRadians(55 * c), 0, 0));
            s.setLeftLegPose(new EulerAngle(Math.toRadians(-55 * c), 0, 0));
        }

        /** The lightning trail: a jagged yellow line. */
        private static void trail(World w, Location a, Location b) {
            Vector d = b.toVector().subtract(a.toVector());
            double len = d.length();
            if (len < 1.0E-3) return;
            d.multiply(1 / len);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            for (double s = 0; s < len; s += 0.35) {
                Location p = a.clone().add(d.clone().multiply(s)).add(r.nextGaussian() * 0.12, 1.0 + r.nextGaussian() * 0.2, r.nextGaussian() * 0.12);
                w.spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, BOLT);
            }
            w.spawnParticle(Particle.ELECTRIC_SPARK, b.clone().add(0, 1, 0), 3, 0.2, 0.4, 0.2, 0.1);
        }
    }

    // =====================================================================================================
    /**
     * Marauder - Saber Toss: his lightsaber spins in at neck height and takes their head off, swings round like a
     * boomerang, and comes back through the waist - cutting them in half on its way home.
     */
    static final class SaberToss extends AbstractKillEffect {
        private static final int IN = 11, TURN = 12, RETURN = 12, TOPPLE = 10, LINGER = 22;
        private static final double DIST = 14, NECK = 1.45;

        SaberToss() {
            super("sabertoss", "Saber Toss");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            KillFx.afterLanding(body, at, velocity, 60, this::toss);
        }

        private void toss(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            double a = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
            Vector dir = new Vector(Math.cos(a), 0, Math.sin(a));
            Vector side = new Vector(-dir.getZ(), 0, dir.getX());
            Location neck = feet.clone().add(0, NECK, 0);
            Location waist = feet.clone().add(0, 0.85, 0);
            Location from = neck.clone().subtract(dir.clone().multiply(DIST));
            Location pastHead = neck.clone().add(dir.clone().multiply(3));
            Location back = waist.clone().add(dir.clone().multiply(3));
            // the boomerang turn: out past them, swinging wide and dropping to waist height, heading back
            Location bend = waist.clone().add(dir.clone().multiply(8)).add(side.clone().multiply(3.5)).add(0, 0.3, 0);
            Location home = waist.clone().subtract(dir.clone().multiply(DIST));
            ItemDisplay saber = aimed(from, model("marauder", "item"), dir, 1.0f);
            KillFx.sound(from, Sound.ITEM_TRIDENT_THROW, 1.4f, 0.8f);
            w.playSound(feet, "melee.marauder.meleemiss", 1.2f, 1.0f);
            ArmorStand[] halves = {null, null};
            boolean[] headOff = {false};
            int[] cutAt = {-1};
            Runnable cleanup = () -> {
                if (saber.isValid()) saber.remove();
                if (body.isValid()) body.remove();
                for (ArmorStand h : halves) if (h != null && h.isValid()) h.remove();
            };
            KillFx.loop(w, age -> {
                if (!saber.isValid() && age <= IN + TURN) {
                    cleanup.run();
                    return false;
                }
                float spin = age * 1.1f;
                if (age <= IN) { // first pass: spinning in at neck height - off comes the head
                    double t = age / (double) IN;
                    move(saber, lerp(from, pastHead, t), dir, spin);
                    if (age % 3 == 0) KillFx.sound(saber.getLocation(), Sound.BLOCK_BEACON_AMBIENT, 0.8f, 2.0f);
                    if (!headOff[0] && saber.getLocation().distance(neck) < 1.3 && body.isValid()) {
                        headOff[0] = true;
                        behead(body, dir);
                    }
                    return true;
                }
                int t = age - IN;
                if (headOff[0] && t < TURN + RETURN && t % 2 == 0 && body.isValid()) { // the neck spurting
                    w.spawnParticle(Particle.DUST, neck.clone().add(0, 0.1, 0), 4, 0.06, 0.15, 0.06, 0, BLOOD);
                }
                if (t <= TURN) { // swings round like a boomerang
                    double s = t / (double) TURN;
                    Location p = bezier(pastHead, bend, back, s);
                    Vector tangent = bezier(pastHead, bend, back, Math.min(1, s + 0.05)).toVector().subtract(p.toVector());
                    move(saber, p, tangent.lengthSquared() > 1e-6 ? tangent.normalize() : dir, spin);
                    if (t == TURN / 2) KillFx.sound(p, Sound.BLOCK_BEACON_AMBIENT, 1.0f, 1.8f);
                    return true;
                }
                int u = t - TURN;
                if (u <= RETURN) { // second pass: back through the waist - and in half they go
                    double s = u / (double) RETURN;
                    move(saber, lerp(back, home, s), dir.clone().multiply(-1), spin);
                    if (halves[0] == null && saber.getLocation().distance(waist) < 1.6 && body.isValid()) {
                        halves[0] = cut(body, halves);
                        cutAt[0] = age;
                    }
                    if (u == RETURN && saber.isValid()) saber.remove(); // gone, back to him
                }
                t = cutAt[0] < 0 ? u : age - cutAt[0]; // the rest runs off the cut
                if (halves[1] != null && t <= TOPPLE) { // the top half slides off (the way the saber pushed it) and drops
                    double s = t / (double) TOPPLE;
                    Location top = feet.clone().subtract(dir.clone().multiply(0.9 * s)).subtract(0, 0.95 * s * s, 0);
                    top.setYaw(feet.getYaw() + (float) (s * 40));
                    if (halves[1].isValid()) halves[1].teleport(top);
                    if (t == TOPPLE) KillFx.sound(top, Sound.ENTITY_ARMOR_STAND_FALL, 1.4f, 0.7f);
                }
                if (halves[0] != null && t > 0 && t < 20 && t % 2 == 0) {
                    w.spawnParticle(Particle.DUST, feet.clone().add(0, 0.85, 0), 3, 0.1, 0.05, 0.1, 0, BLOOD);
                }
                if (t >= TOPPLE + LINGER || age > IN + TURN + RETURN + TOPPLE + LINGER + 10) {
                    for (ArmorStand h : halves) {
                        if (h != null && h.isValid()) {
                            w.spawnParticle(Particle.CLOUD, h.getLocation().add(0, 0.5, 0), 8, 0.3, 0.3, 0.3, 0.02);
                        }
                    }
                    cleanup.run();
                    return false;
                }
                return true;
            }, cleanup);
        }

        /** Off with the head: it flies off the way the saber was going, and the body stands there headless. */
        private static void behead(ArmorStand body, Vector dir) {
            World w = body.getWorld();
            Location neck = body.getLocation().add(0, NECK, 0);
            EntityEquipment eq = body.getEquipment();
            ItemStack head = eq != null ? eq.getHelmet() : null;
            if (eq != null) eq.setHelmet(null);
            KillFx.looseHead(neck.clone().add(0, 0.25, 0), head,
                    dir.clone().multiply(0.35).add(new Vector(0, 0.45, 0)), 70);
            w.spawnParticle(Particle.DUST, neck, 40, 0.15, 0.15, 0.15, 0, BLOOD);
            KillFx.sound(neck, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.6f, 0.9f);
            KillFx.sound(neck, Sound.ENTITY_SLIME_SQUISH_SMALL, 1.4f, 0.8f);
            w.playSound(neck, "melee.marauder.meleemiss", 1.6f, 1.1f);
        }

        private static Location lerp(Location a, Location b, double t) {
            return a.clone().add(b.toVector().subtract(a.toVector()).multiply(t));
        }

        private static Location bezier(Location a, Location c, Location b, double t) {
            double u = 1 - t;
            Vector v = a.toVector().multiply(u * u).add(c.toVector().multiply(2 * u * t)).add(b.toVector().multiply(t * t));
            return new Location(a.getWorld(), v.getX(), v.getY(), v.getZ());
        }

        /** Through the waist: legs stay standing, the top half's free. Returns the legs. */
        private static ArmorStand cut(ArmorStand body, ArmorStand[] halves) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            EntityEquipment eq = body.getEquipment();
            ItemStack helmet = eq != null ? eq.getHelmet() : null, chest = eq != null ? eq.getChestplate() : null;
            ItemStack legs = eq != null ? eq.getLeggings() : null, boots = eq != null ? eq.getBoots() : null;
            ItemStack hand = eq != null ? eq.getItemInMainHand() : null;
            body.remove();
            ArmorStand lower = part(feet, null, null, legs, boots, null);
            ArmorStand upper = part(feet, helmet, chest, null, null, hand);
            upper.setRightArmPose(new EulerAngle(Math.toRadians(-60), 0, Math.toRadians(30)));
            upper.setLeftArmPose(new EulerAngle(Math.toRadians(-60), 0, Math.toRadians(-30)));
            halves[1] = upper;
            Location cut = feet.clone().add(0, 0.85, 0);
            w.spawnParticle(Particle.DUST, cut, 50, 0.3, 0.05, 0.3, 0, BLOOD);
            w.spawnParticle(Particle.DUST, cut, 30, 0.3, 0.05, 0.3, 0, new Particle.DustOptions(Color.fromRGB(255, 40, 40), 1.0f));
            KillFx.sound(cut, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.6f, 0.6f);
            KillFx.sound(cut, Sound.ENTITY_SLIME_SQUISH, 1.4f, 0.7f);
            w.playSound(cut, "melee.marauder.meleemiss", 1.6f, 0.8f);
            return lower;
        }
    }

    // =====================================================================================================
    /**
     * Mr Monster - Monster Door: a door rises out of the ground behind them and swings open on pitch black. A huge
     * monster fist shoots out, impales them, and drags them back through before the door slams.
     */
    static final class MonsterDoor extends AbstractKillEffect {
        private static final int RISE = 10, OPEN = 8, PUNCH = 5, HOLD = 8, DRAG = 16, SLAM = 6, SINK = 10;
        private static final float SIZE = 1.5f; // the whole door, scaled up from a 1.2 x 2.4 door

        MonsterDoor() {
            super("monsterdoor", "Monster Door");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            KillFx.afterLanding(body, at, velocity, 60, this::door);
        }

        private void door(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Vector f = facing(body);
            Location doorAt = feet.clone().subtract(f.clone().multiply(2.2)); // right behind them
            Quaternionf rot = KillFx.facing(feet.getYaw());
            ThreadLocalRandom r = ThreadLocalRandom.current();
            Material colour = new Material[]{Material.PINK_CONCRETE, Material.LIGHT_BLUE_CONCRETE, Material.LIME_CONCRETE,
                    Material.YELLOW_CONCRETE, Material.PURPLE_CONCRETE}[r.nextInt(5)];
            KillFx.Rig frame = new KillFx.Rig()
                    .part(Material.WHITE_CONCRETE, -0.75f, 0, -0.1f, 0.15f, 2.4f, 0.2f)
                    .part(Material.WHITE_CONCRETE, 0.6f, 0, -0.1f, 0.15f, 2.4f, 0.2f)
                    .part(Material.WHITE_CONCRETE, -0.75f, 2.4f, -0.1f, 1.5f, 0.15f, 0.2f)
                    .part(Material.BLACK_CONCRETE, -0.6f, 0, -0.05f, 1.2f, 2.4f, 0.05f, 0); // the dark behind it
            Location under = doorAt.clone().subtract(0, 2.4 * SIZE + 0.3, 0);
            frame.spawn(under, rot);
            frame.place(under, rot, SIZE);
            BlockDisplay panel = w.spawn(AbstractDisplayBuilder.canonical(under), BlockDisplay.class, d -> {
                KillFx.tag(d);
                d.setBlock(colour.createBlockData());
                d.setTeleportDuration(1);
                d.setTransformation(doorPose(rot, 0));
            });
            BlockData ground = KillFx.groundBlockData(feet.clone().subtract(0, 0.5, 0));
            KillFx.sound(doorAt, Sound.BLOCK_PISTON_EXTEND, 1.2f, 0.6f);
            ItemStack hand = ItemBuilder.from(Material.STICK).modelData("mrmonster", "item", "default").build();
            ItemDisplay[] fist = {null};
            Location doorMouth = doorAt.clone().add(0, 1.3, 0);
            Location impaled = feet.clone().add(0, 1.1, 0).add(f.clone().multiply(0.35)); // through them, out the front
            int open = RISE + OPEN, punch = open + PUNCH, hold = punch + HOLD, drag = hold + DRAG, slam = drag + SLAM;
            Runnable cleanup = () -> {
                frame.remove();
                if (panel.isValid()) panel.remove();
                if (fist[0] != null && fist[0].isValid()) fist[0].remove();
                if (body.isValid()) body.remove();
            };
            KillFx.loop(w, age -> {
                if (!panel.isValid()) {
                    cleanup.run();
                    return false;
                }
                if (age <= RISE) { // it rises out of the floor
                    double t = age / (double) RISE;
                    Location l = doorAt.clone().subtract(0, (2.4 * SIZE + 0.3) * (1 - t), 0);
                    frame.place(l, rot, SIZE);
                    panel.teleport(AbstractDisplayBuilder.canonical(l));
                    w.spawnParticle(Particle.BLOCK, doorAt, 14, 1.0, 0.1, 0.3, 0.1, ground);
                    return true;
                }
                if (age <= open) { // creaks open on darkness
                    double t = (age - RISE) / (double) OPEN;
                    panel.setInterpolationDelay(0);
                    panel.setInterpolationDuration(1);
                    panel.setTransformation(doorPose(rot, -105 * t));
                    if (age == RISE + 1) {
                        KillFx.sound(doorAt, Sound.BLOCK_WOODEN_DOOR_OPEN, 1.6f, 0.5f);
                        w.playSound(doorAt, "mrmonster.active1", 1.4f, 0.8f);
                    }
                    return true;
                }
                if (age <= punch) { // the fist SHOOTS out and impales them on its spikes
                    double t = (age - open) / (double) PUNCH;
                    Location p = lerp(doorMouth, impaled, t * t);
                    if (fist[0] == null) {
                        fist[0] = fist(p, hand, f);
                        KillFx.sound(doorAt, Sound.ENTITY_RAVAGER_ROAR, 1.6f, 0.6f);
                    }
                    moveFist(fist[0], p, f);
                    if (age == punch && body.isValid()) {
                        Location c = feet.clone().add(0, 1.1, 0);
                        w.spawnParticle(Particle.DUST, c.clone().add(f.clone().multiply(0.4)), 60, 0.2, 0.3, 0.2, 0, BLOOD);
                        w.spawnParticle(Particle.BLOCK, c, 30, 0.2, 0.3, 0.2, 0.3, Material.REDSTONE_BLOCK.createBlockData());
                        KillFx.sound(c, Sound.ITEM_TRIDENT_HIT, 1.6f, 0.6f);
                        KillFx.sound(c, Sound.ENTITY_SLIME_SQUISH, 1.6f, 0.6f);
                        w.playSound(c, "mrmonster.active2", 1.4f, 1.0f);
                        body.setGravity(false);
                        body.setHeadPose(new EulerAngle(Math.toRadians(-40), 0, 0));
                        body.setRightArmPose(new EulerAngle(Math.toRadians(-60), 0, Math.toRadians(60)));
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(-60), 0, Math.toRadians(-60)));
                        body.setRightLegPose(new EulerAngle(Math.toRadians(-20), 0, Math.toRadians(5)));
                        body.setLeftLegPose(new EulerAngle(Math.toRadians(15), 0, Math.toRadians(-5)));
                    }
                    return true;
                }
                if (age <= hold) { // skewered there a moment, twitching
                    if (body.isValid() && age % 2 == 0) {
                        body.setRightArmPose(new EulerAngle(Math.toRadians(-60 + r.nextDouble(-20, 20)), 0, Math.toRadians(60)));
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(-60 + r.nextDouble(-20, 20)), 0, Math.toRadians(-60)));
                        w.spawnParticle(Particle.DUST, feet.clone().add(0, 1.0, 0).add(f.clone().multiply(0.4)), 5, 0.1, 0.1, 0.1, 0, BLOOD);
                    }
                    return true;
                }
                if (age <= drag) { // dragged back through the door
                    double t = (age - hold) / (double) DRAG;
                    double e = t * t;
                    Location p = lerp(impaled, doorMouth.clone().subtract(f.clone().multiply(1.2)), e);
                    moveFist(fist[0], p, f);
                    if (body.isValid()) {
                        Location b = p.clone().subtract(0, 1.1, 0).subtract(f.clone().multiply(0.35));
                        b.setYaw(feet.getYaw());
                        body.teleport(b);
                        if (age % 2 == 0) w.spawnParticle(Particle.BLOCK, b, 4, 0.2, 0.05, 0.2, 0, ground);
                        // Through the doorway: gone.
                        if (b.toVector().subtract(doorAt.toVector()).dot(f) < -0.3) body.remove();
                    }
                    if (age == hold + 1) KillFx.sound(feet, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.4f, 0.5f);
                    return true;
                }
                if (age <= slam) { // SLAM
                    if (age == drag + 1) {
                        if (fist[0] != null) fist[0].remove();
                        if (body.isValid()) body.remove();
                        panel.setInterpolationDelay(0);
                        panel.setInterpolationDuration(3);
                        panel.setTransformation(doorPose(rot, 0));
                        KillFx.sound(doorAt, Sound.BLOCK_WOODEN_DOOR_CLOSE, 2.0f, 0.4f);
                        KillFx.sound(doorAt, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, 1.6f, 0.6f);
                    }
                    return true;
                }
                if (age <= slam + SINK) { // and back into the floor
                    double t = (age - slam) / (double) SINK;
                    Location l = doorAt.clone().subtract(0, (2.4 * SIZE + 0.3) * t, 0);
                    frame.place(l, rot, SIZE);
                    panel.teleport(AbstractDisplayBuilder.canonical(l));
                    w.spawnParticle(Particle.BLOCK, doorAt, 10, 1.0, 0.1, 0.3, 0.1, ground);
                    return true;
                }
                cleanup.run();
                return false;
            }, cleanup);
        }

        /** Mr Monster's fist model is an arm pointing straight up (+Y) - tip it forward so the fist points at them. */
        private static ItemDisplay fist(Location at, ItemStack item, Vector dir) {
            return at.getWorld().spawn(AbstractDisplayBuilder.canonical(at), ItemDisplay.class, e -> {
                KillFx.tag(e);
                e.setItemStack(item);
                e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                e.setTeleportDuration(1);
                e.setBrightness(new Display.Brightness(13, 15));
                e.setTransformation(fistPose(dir));
            });
        }

        private static void moveFist(ItemDisplay d, Location at, Vector dir) {
            if (d == null || !d.isValid()) return;
            d.teleport(AbstractDisplayBuilder.canonical(at));
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(1);
            d.setTransformation(fistPose(dir));
        }

        private static Transformation fistPose(Vector dir) {
            Quaternionf rot = AbstractDisplayBuilder.calculateRotation(dir).rotateX((float) Math.toRadians(90));
            return new Transformation(new Vector3f(), rot, new Vector3f(2.2f), new Quaternionf());
        }

        private static Location lerp(Location a, Location b, double t) {
            return a.clone().add(b.toVector().subtract(a.toVector()).multiply(t));
        }

        /** The door slab (scaled with the frame), hinged on the frame's left edge, swung open {@code deg}. */
        private static Transformation doorPose(Quaternionf facing, double deg) {
            Quaternionf turn = new Quaternionf(facing).rotateY((float) Math.toRadians(deg));
            Vector3f hinge = new Quaternionf(facing).transform(new Vector3f(-0.6f * SIZE, 0, 0));
            Vector3f corner = new Quaternionf(turn).transform(new Vector3f(0, 0, -0.04f * SIZE));
            return new Transformation(hinge.add(corner), turn, new Vector3f(1.2f * SIZE, 2.4f * SIZE, 0.08f * SIZE), new Quaternionf());
        }
    }

    // =====================================================================================================
    /** Shoop - IMMA FIRIN: his ult's laser slams down from the sky onto them and they disintegrate, piece by piece. */
    static final class ImmaFirin extends AbstractKillEffect {
        private static final int CHARGE = 20, BEAM = 34;
        private static final double TOP = 34;

        ImmaFirin() {
            super("immafirin", "IMMA FIRIN");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, as -> {
                KillFx.flinch(as);
                as.setHeadPose(new EulerAngle(Math.toRadians(-70), 0, 0)); // looking up at it
            });
            KillFx.afterLanding(body, at, velocity, 60, this::fire);
        }

        private void fire(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Vector down = new Vector(0, -1, 0);
            ItemStack laser = model("shoop", "ult");
            List<ItemDisplay> beam = new ArrayList<>();
            Particle.DustOptions warn = new Particle.DustOptions(Color.fromRGB(120, 200, 255), 1.2f);
            w.playSound(feet, "shoopdawhoop.chargedbeam.big", 2.0f, 1.0f);
            Runnable cleanup = () -> {
                beam.forEach(Entity::remove);
                if (body.isValid()) body.remove();
            };
            KillFx.loop(w, age -> {
                if (age <= CHARGE) { // a glowing ring on the ground, tightening
                    double rad = 2.4 - 1.6 * age / (double) CHARGE;
                    for (int i = 0; i < 16; i++) {
                        double a = i * Math.PI / 8 + age * 0.2;
                        w.spawnParticle(Particle.DUST, feet.clone().add(Math.cos(a) * rad, 0.1, Math.sin(a) * rad), 1, 0, 0, 0, 0, warn);
                    }
                    w.spawnParticle(Particle.END_ROD, feet.clone().add(0, TOP * (1 - age / (double) CHARGE), 0), 3, 0.3, 0.3, 0.3, 0.02, null, true);
                    return true;
                }
                int t = age - CHARGE;
                if (t <= 4) { // the beam comes down from the sky
                    for (double y = TOP - (t - 1) * 9; y > TOP - t * 9 && y > -0.5; y -= 2) {
                        beam.add(aimed(feet.clone().add(0, y, 0), laser, down, 1.4f));
                    }
                    if (t == 1) {
                        KillFx.sound(feet, Sound.ENTITY_WITHER_DEATH, 0.5f, 0.6f);
                        KillFx.sound(feet, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 0.6f);
                    }
                    return true;
                }
                if (t <= BEAM) { // they disintegrate: boots, legs, chest, head
                    w.spawnParticle(Particle.FLASH, feet.clone().add(0, 1, 0), 1, 0, 0, 0, 0, Color.WHITE);
                    w.spawnParticle(Particle.END_ROD, feet.clone().add(0, 1, 0), 6, 0.5, 0.8, 0.5, 0.15);
                    w.spawnParticle(Particle.WHITE_ASH, feet.clone().add(0, 1, 0), 10, 0.5, 0.9, 0.5, 0.05);
                    if (t % 6 == 0) KillFx.sound(feet, Sound.BLOCK_BEACON_AMBIENT, 1.4f, 2.0f);
                    if (body.isValid()) {
                        Location b = feet.clone().add(ThreadLocalRandom.current().nextGaussian() * 0.04, 0, ThreadLocalRandom.current().nextGaussian() * 0.04);
                        b.setYaw(feet.getYaw());
                        body.setGravity(false);
                        body.teleport(b);
                        EntityEquipment eq = body.getEquipment();
                        if (eq != null) {
                            if (t == 8) burn(eq, EquipmentSlot.FEET, feet.clone().add(0, 0.2, 0));
                            if (t == 14) burn(eq, EquipmentSlot.LEGS, feet.clone().add(0, 0.7, 0));
                            if (t == 20) burn(eq, EquipmentSlot.CHEST, feet.clone().add(0, 1.2, 0));
                            if (t == 26) burn(eq, EquipmentSlot.HEAD, feet.clone().add(0, 1.8, 0));
                        }
                        if (t == 28) {
                            w.spawnParticle(Particle.WHITE_ASH, feet.clone().add(0, 1, 0), 120, 0.4, 0.9, 0.4, 0.1);
                            w.spawnParticle(Particle.LARGE_SMOKE, feet.clone().add(0, 1, 0), 20, 0.3, 0.8, 0.3, 0.05);
                            body.remove();
                        }
                    }
                    return true;
                }
                // The beam lifts back up into the sky.
                int out = t - BEAM;
                for (ItemDisplay d : beam) {
                    if (d.isValid() && d.getLocation().getY() - feet.getY() < out * 9) d.remove();
                }
                if (out >= 5) {
                    cleanup.run();
                    return false;
                }
                return true;
            }, cleanup);
        }

        private static void burn(EntityEquipment eq, EquipmentSlot slot, Location at) {
            eq.setItem(slot, null);
            at.getWorld().spawnParticle(Particle.WHITE_ASH, at, 40, 0.3, 0.2, 0.3, 0.05);
            at.getWorld().spawnParticle(Particle.SMOKE, at, 15, 0.3, 0.2, 0.3, 0.02);
            KillFx.sound(at, Sound.ENTITY_GENERIC_EXTINGUISH_FIRE, 1.0f, 1.4f);
        }
    }

    // =====================================================================================================
    /**
     * Redpool - Comic Panel: the kill freezes inside a comic-book panel - a black frame, a halftone backdrop, a giant
     * "SHHNK!" - two katana slashes cross in an X, the body comes apart, and the panel tears away like a page.
     */
    static final class ComicPanel extends AbstractKillEffect {
        private static final int FRAME = 6, SLASH1 = 12, SLASH2 = 17, SPLIT = 20, FALL = 10, TEAR = 30;

        ComicPanel() {
            super("comicpanel", "Comic Panel");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            KillFx.afterLanding(body, at, velocity, 60, this::panel);
        }

        private void panel(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Vector f = facing(body);
            Vector side = new Vector(-f.getZ(), 0, f.getX());
            Quaternionf rot = KillFx.facing(feet.getYaw());
            // The panel: a halftone backdrop behind them and a thick black frame around it.
            // A yellow page, or (half the time) a blue one.
            boolean blue = ThreadLocalRandom.current().nextBoolean();
            Material page = blue ? Material.LIGHT_BLUE_CONCRETE : Material.YELLOW_CONCRETE;
            Material dots = blue ? Material.BLUE_CONCRETE : Material.ORANGE_CONCRETE;
            KillFx.Rig frame = new KillFx.Rig()
                    .part(page, -1.6f, -0.2f, -0.7f, 3.2f, 3.0f, 0.04f, 15)
                    .part(Material.BLACK_CONCRETE, -1.75f, -0.35f, -0.72f, 0.18f, 3.3f, 0.1f)
                    .part(Material.BLACK_CONCRETE, 1.57f, -0.35f, -0.72f, 0.18f, 3.3f, 0.1f)
                    .part(Material.BLACK_CONCRETE, -1.75f, 2.8f, -0.72f, 3.5f, 0.18f, 0.1f)
                    .part(Material.BLACK_CONCRETE, -1.75f, -0.35f, -0.72f, 3.5f, 0.18f, 0.1f);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            for (int i = 0; i < 14; i++) { // halftone dots
                float x = (float) r.nextDouble(-1.4, 1.3), y = (float) r.nextDouble(0, 2.6), s = (float) r.nextDouble(0.06, 0.14);
                frame.part(dots, x, y, -0.72f, s, s, 0.02f, 15);
            }
            Location spot = feet.clone();
            frame.spawn(spot, rot);
            frame.place(spot, rot, 0.01f);
            TextDisplay sfx = w.spawn(feet.clone().add(0, 2.35, 0).add(side.clone().multiply(0.6)), TextDisplay.class, t -> {
                KillFx.tag(t);
                t.text(Component.text("SHHNK!", NamedTextColor.RED).decorate(TextDecoration.BOLD));
                t.setBillboard(Display.Billboard.CENTER);
                t.setShadowed(true);
                t.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                t.setTransformation(new Transformation(new Vector3f(), new Quaternionf().rotateZ((float) Math.toRadians(8)), new Vector3f(0.01f), new Quaternionf()));
            });
            ArmorStand[] halves = {null, null};
            KillFx.sound(feet, Sound.ITEM_BOOK_PAGE_TURN, 1.6f, 0.8f);
            Runnable cleanup = () -> {
                frame.remove();
                if (sfx.isValid()) sfx.remove();
                if (body.isValid()) body.remove();
                for (ArmorStand h : halves) if (h != null && h.isValid()) h.remove();
            };
            KillFx.loop(w, age -> {
                if (age <= FRAME) { // the panel snaps in around them
                    float s = (float) Math.min(1, age / (double) FRAME);
                    frame.place(spot, rot, 0.2f + 0.8f * s);
                    return true;
                }
                if (age == SLASH1 || age == SLASH2) { // two slashes - an X
                    boolean first = age == SLASH1;
                    Location c = feet.clone().add(0, 1.0, 0);
                    for (double s = -1.1; s <= 1.1; s += 0.08) {
                        Location p = c.clone().add(side.clone().multiply(first ? s : -s)).add(0, s * 0.9, 0);
                        w.spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, new Particle.DustOptions(Color.WHITE, 1.4f));
                    }
                    w.spawnParticle(Particle.SWEEP_ATTACK, c, 3, 0.4, 0.4, 0.4, 0);
                    KillFx.sound(c, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.6f, first ? 0.7f : 0.9f);
                    KillFx.sound(c, Sound.ITEM_TRIDENT_HIT, 1.0f, 1.6f);
                    if (first && sfx.isValid()) { // the SFX pops in
                        sfx.setInterpolationDelay(0);
                        sfx.setInterpolationDuration(3);
                        sfx.setTransformation(new Transformation(new Vector3f(), new Quaternionf().rotateZ((float) Math.toRadians(8)), new Vector3f(4.5f), new Quaternionf()));
                    }
                    return true;
                }
                if (age == SPLIT && body.isValid()) { // it comes apart
                    EntityEquipment eq = body.getEquipment();
                    ItemStack helmet = eq != null ? eq.getHelmet() : null, chest = eq != null ? eq.getChestplate() : null;
                    ItemStack legs = eq != null ? eq.getLeggings() : null, boots = eq != null ? eq.getBoots() : null;
                    ItemStack hand = eq != null ? eq.getItemInMainHand() : null;
                    body.remove();
                    halves[0] = part(feet, null, null, legs, boots, null);
                    halves[1] = part(feet, helmet, chest, null, null, hand);
                    w.spawnParticle(Particle.DUST, feet.clone().add(0, 1, 0), 60, 0.4, 0.5, 0.4, 0, BLOOD);
                    KillFx.sound(feet, Sound.ENTITY_SLIME_SQUISH, 1.6f, 0.6f);
                    return true;
                }
                if (age > SPLIT && age <= SPLIT + FALL && halves[1] != null) { // the top slides off diagonally, the legs fold
                    double t = (age - SPLIT) / (double) FALL;
                    Location top = feet.clone().add(side.clone().multiply(0.7 * t)).subtract(0, 0.95 * t * t, 0);
                    top.setYaw(feet.getYaw() + (float) (t * 50));
                    if (halves[1].isValid()) halves[1].teleport(top);
                    if (halves[0] != null && halves[0].isValid()) {
                        halves[0].setRightLegPose(new EulerAngle(Math.toRadians(-70 * t), 0, Math.toRadians(5)));
                        halves[0].setLeftLegPose(new EulerAngle(Math.toRadians(-70 * t), 0, Math.toRadians(-5)));
                        Location legs = feet.clone().subtract(0, 0.5 * t, 0);
                        legs.setYaw(feet.getYaw());
                        halves[0].teleport(legs);
                    }
                    return true;
                }
                if (age == SPLIT + FALL + TEAR) { // the page tears away
                    KillFx.sound(feet, Sound.ITEM_BOOK_PAGE_TURN, 2.0f, 0.6f);
                    KillFx.sound(feet, Sound.BLOCK_WOOL_BREAK, 1.4f, 1.4f);
                    w.spawnParticle(Particle.BLOCK, feet.clone().add(0, 1.3, 0).subtract(f.clone().multiply(0.7)), 60, 1.2, 1.2, 0.1, 0.1,
                            page.createBlockData());
                    frame.shrinkAway(5);
                    if (sfx.isValid()) sfx.remove();
                    if (body.isValid()) body.remove();
                    for (ArmorStand h : halves) {
                        if (h != null && h.isValid()) {
                            w.spawnParticle(Particle.CLOUD, h.getLocation().add(0, 0.5, 0), 6, 0.2, 0.2, 0.2, 0.02);
                            h.remove();
                        }
                    }
                    return false;
                }
                return true;
            }, cleanup);
        }
    }
}
