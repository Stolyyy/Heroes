package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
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
        return List.of(new HitAndRun(), new CarCrush(), new MassPunch(), new SaberToss(), new ImmaFirin(), new ComicPanel());
    }

    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.6f);
    private static final Material[] GORE = {Material.NETHER_WART_BLOCK, Material.REDSTONE_BLOCK, Material.RED_CONCRETE, Material.PINK_TERRACOTTA};

    // ------------------------------------------------------------------ shared

    private static ItemStack model(String hero, String texture) {
        return ItemBuilder.from(Material.STONE).modelData(hero, texture, KillFx.ownerSkin(hero)).build();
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
            super("hitandrun");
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
            super("carcrush");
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
            ItemDisplay car = aimed(start, model("bulk", "car"), throwDir, 1.12f); // 20% under the 1.4 it had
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
                        move(car, feet.clone().add(0, 0.48, 0), throwDir.clone().add(new Vector(0, 0.25, 0))); // resting height scaled with it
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
            super("masspunch");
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
            super("sabertoss");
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
     * Mr Monster - Monster Door's door. The effect itself is Hell Gate's (ModelKillEffects plays its hand and drag,
     * minus the gate); this is Mr Monster's door where the gate stood - a real 3D kid's closet door (Hero4Pack
     * {@code killeffect_monsterdoor_*}, one of four painted designs) in a white wooden frame with a red "live" lamp on
     * top. It rises out of the floor in front of them, the lamp clicks on, the door creaks open on its hinges onto
     * pitch black, and two eyes in there blink at them... then the hand. Once they're dragged through, it SLAMS,
     * rattles on its hinges, something crunches behind it, the lamp goes out and it sinks away.
     */
    static final class MonsterDoorProp implements ModelKillEffects.Fx {
        /** The whole door's size-up: its models are 2 blocks to 16 units, at 1.2 x 2.4 blocks for the door itself. */
        private static final float SIZE = 1.5f, SCALE = 2 * SIZE;
        private static final double AHEAD = 39 / 16.0; // where the gate stood in their model
        private static final double DEPTH = 22.6 / 16 * SCALE + 0.2; // the whole rig, lamp and all, below the floor
        /** The hinge, in the door model's own space (its left edge, at x 3.2 of 16). */
        private static final float HINGE_X = 3.2f / 16 - 0.5f;
        private static final float OPEN_DEG = -105;
        private static final int RISE = 8, OPEN = 8, HOLD = 12, SHUT = 7, SINK = 12;
        /** Wide open and the eyes have had their look: the hand comes out (the Hell Gate animation is held back until then). */
        static final int OPENED = RISE + OPEN + HOLD + 1;
        /** Hell Gate's body is through at 40 ticks into its animation. */
        private static final int SLAM = OPENED + 40;
        static final int TICKS = SLAM + SHUT + SINK + 2;
        private static final String[] DESIGNS = {"daisy", "stars", "dots", "moon"};

        private org.bukkit.entity.ItemDisplay frame, door, lamp, eyes;
        private Location doorAt;
        private float face;
        private BlockData ground;
        private double rise = -DEPTH, deg = 0;

        @Override
        public void at(World w, Location feet, int t) {
            if (frame == null) spawn(w, feet); // first tick (ticks start at 1)
            if (!frame.isValid()) return;
            if (t <= RISE) { // it rises out of the floor, slowing as it arrives
                double k = t / (double) RISE;
                rise = -DEPTH * Math.pow(1 - k, 2);
                placeAll(1);
                KillFx.debris(doorAt, 6, 0.9, 0.05, 0.3, 0.1, ground);
                if (t == RISE) KillFx.sound(doorAt, Sound.BLOCK_WOOD_PLACE, 1.6f, 0.6f);
            } else if (t <= RISE + OPEN) {
                if (t == RISE + 1) { // the lamp clicks on - this door's live
                    lamp.setItemStack(item("lamp_on"));
                    lamp.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
                    KillFx.sound(doorAt, Sound.BLOCK_LEVER_CLICK, 1.6f, 0.7f);
                    KillFx.sound(doorAt, Sound.BLOCK_NOTE_BLOCK_BELL, 1.0f, 0.5f);
                }
                if (t == RISE + 3) { // and it creaks open on the dark
                    KillFx.sound(doorAt, Sound.BLOCK_WOODEN_DOOR_OPEN, 1.6f, 0.5f);
                    w.playSound(doorAt, "mrmonster.active1", 1.4f, 0.8f);
                }
                if (t > RISE + 2) {
                    double k = (t - RISE - 2) / (double) (OPEN - 2);
                    deg = OPEN_DEG * (1 - Math.pow(1 - k, 3)); // swings, slowing
                    place(door, doorMatrix(), 1);
                }
                if (t == RISE + 4) { // eyes, in there
                    place(eyes, rigMatrix(), 0);
                    KillFx.sound(doorAt, Sound.ENTITY_WARDEN_NEARBY_CLOSE, 0.9f, 1.3f);
                }
            } else if (t < OPENED + 3) { // they blink at them...
                int s = t - (RISE + OPEN);
                boolean shut = s == 4 || s == 5 || s == 10;
                eyes.setItemStack(item(shut ? "eyes_shut" : "eyes_open"));
                if (t == OPENED - 2) KillFx.sound(doorAt, Sound.ENTITY_RAVAGER_ROAR, 1.4f, 0.6f);
            } else if (t == OPENED + 3) { // ...and the hand's out: they're gone back into the dark
                eyes.setTransformationMatrix(new org.joml.Matrix4f().scale(0.001f));
            } else if (t == SLAM) { // they're through - SLAM
                deg = 0;
                place(door, doorMatrix(), 2);
                KillFx.sound(doorAt, Sound.BLOCK_WOODEN_DOOR_CLOSE, 2.0f, 0.4f);
                KillFx.sound(doorAt, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, 1.6f, 0.6f);
                w.playSound(doorAt, "mrmonster.active2", 1.4f, 1.0f);
            } else if (t > SLAM && t < SLAM + SHUT) { // rattling on its hinges; something crunches behind it
                int s = t - SLAM;
                deg = s == 2 ? -7 : s == 4 ? -3 : 0;
                place(door, doorMatrix(), 1);
                if (s == 3) KillFx.sound(doorAt, Sound.ENTITY_GENERIC_EAT, 1.6f, 0.5f);
                if (s == 5) KillFx.sound(doorAt, Sound.ENTITY_GENERIC_EAT, 1.6f, 0.4f);
                if (s == 6) {
                    lamp.setItemStack(item("lamp_off"));
                    lamp.setBrightness(null);
                    KillFx.sound(doorAt, Sound.BLOCK_LEVER_CLICK, 1.6f, 0.5f);
                    KillFx.sound(doorAt, Sound.ENTITY_PLAYER_BURP, 1.2f, 0.6f);
                }
            } else if (t >= SLAM + SHUT && t <= SLAM + SHUT + SINK) { // and back into the floor
                double k = (t - SLAM - SHUT) / (double) SINK;
                rise = -DEPTH * k * k;
                placeAll(1);
                KillFx.debris(doorAt, 6, 0.9, 0.05, 0.3, 0.1, ground);
            } else if (t > SLAM + SHUT + SINK) {
                frame.remove();
                door.remove();
                lamp.remove();
                eyes.remove();
            }
        }

        private void spawn(World w, Location feet) {
            double r = Math.toRadians(feet.getYaw());
            doorAt = feet.clone().add(-Math.sin(r) * AHEAD, 0, Math.cos(r) * AHEAD);
            doorAt.setYaw(0);
            doorAt.setPitch(0);
            face = feet.getYaw() + 180f; // its front faces them
            ground = KillFx.groundBlockData(feet.clone().subtract(0, 0.5, 0));
            String design = DESIGNS[ThreadLocalRandom.current().nextInt(DESIGNS.length)];
            frame = display(w, "frame", false);
            door = display(w, "door_" + design, false);
            lamp = display(w, "lamp_off", false);
            eyes = display(w, "eyes_open", true);
            eyes.setTransformationMatrix(new org.joml.Matrix4f().scale(0.001f));
            placeAll(0);
            KillFx.sound(doorAt, Sound.BLOCK_PISTON_EXTEND, 1.2f, 0.6f);
        }

        private org.bukkit.entity.ItemDisplay display(World w, String model, boolean glow) {
            ItemStack it = item(model);
            return w.spawn(doorAt, org.bukkit.entity.ItemDisplay.class, d -> {
                KillFx.tag(d);
                d.setItemStack(it);
                d.setItemDisplayTransform(org.bukkit.entity.ItemDisplay.ItemDisplayTransform.NONE);
                d.setViewRange(2f);
                if (glow) d.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
            });
        }

        private static ItemStack item(String model) {
            ItemStack it = new ItemStack(Material.STICK);
            it.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                    net.kyori.adventure.key.Key.key("minecraft", "killeffect_monsterdoor_" + model));
            return it;
        }

        /**
         * Where the rig is: risen {@code rise}, facing them, sized up, its feet-level centre on the spot. The trailing
         * half-turn undoes the one item displays add to their model, so the model's front really faces them.
         */
        private org.joml.Matrix4f base() {
            return new org.joml.Matrix4f().translate(0, (float) rise, 0).rotateY((float) Math.toRadians(-face))
                    .scale(SCALE).translate(0, 0.5f, 0);
        }

        private org.joml.Matrix4f rigMatrix() {
            return base().rotateY((float) Math.PI);
        }

        /** The door, swung {@code deg} on its hinge. */
        private org.joml.Matrix4f doorMatrix() {
            return base().translate(HINGE_X, 0, 0).rotateY((float) Math.toRadians(deg)).translate(-HINGE_X, 0, 0)
                    .rotateY((float) Math.PI);
        }

        private void placeAll(int ticks) {
            place(frame, rigMatrix(), ticks);
            place(lamp, rigMatrix(), ticks);
            place(door, doorMatrix(), ticks);
        }

        private static void place(org.bukkit.entity.ItemDisplay d, org.joml.Matrix4f m, int ticks) {
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(ticks);
            d.setTransformationMatrix(m);
        }
    }

    // =====================================================================================================
    /**
     * Shoop - IMMA FIRIN: the Shoop da Whoop face pops up in front of them - a lopsided red mouth with googly eyes,
     * built from flat pixel layers stacked in depth (back, teeth, lips, eyes, pupils; item models
     * {@code killeffect_shoop_<layer>}) - charges up with its pupils wobbling, and fires the lazor out of its mouth
     * straight through them. They disintegrate, boots to head, and the face shrinks away.
     */
    static final class ImmaFirin extends AbstractKillEffect {
        private static final int POP = 6, CHARGE = 32, BURN = 22, GONE = 6;
        /** How far in front of them the face appears, how high its centre is, how big it is (blocks). */
        private static final double DIST = 4.2, CENTRE_Y = 1.75;
        private static final float SIZE = 2.6f;
        /** Layers front (toward them) to back, and how far back each sits as a share of SIZE. */
        private static final String[] LAYERS = {"pupils", "eyes", "lips", "teeth", "back"};
        private static final float[] DEPTH = {0.00f, 0.02f, 0.05f, 0.12f, 0.24f};
        /** The mouth hole's centre on the 64px texture is ~(33, 40): this far below the face centre. */
        private static final double MOUTH_DROP = (40 - 32) / 64.0 * SIZE;

        ImmaFirin() {
            super("immafirin");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            KillFx.afterLanding(body, at, velocity, 60, this::fire);
        }

        /** Face size at tick t: pops in with an overshoot, swells as it charges, kicks on the shot, shrinks away. */
        private static float size(int t, int end) {
            if (t <= POP) {
                double k = t / (double) POP;
                return (float) (SIZE * Math.max(0.02, 1 + 2.2 * Math.pow(k - 1, 3) + 1.2 * Math.pow(k - 1, 2)));
            }
            if (t < CHARGE) return SIZE * (1 + 0.08f * (t - POP) / (CHARGE - POP));
            if (t < CHARGE + 3) return SIZE * 1.14f;                 // the kick as it fires
            if (t < end) return SIZE * 1.08f;
            return SIZE * (float) Math.max(0, 1 - (t - end) / (double) GONE);
        }

        private void fire(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            double a = Math.toRadians(feet.getYaw());
            Vector forward = new Vector(-Math.sin(a), 0, Math.cos(a));
            Location centre = feet.clone().add(forward.clone().multiply(DIST)).add(0, CENTRE_Y, 0);
            Location spot = centre.clone();
            spot.setYaw(0);
            spot.setPitch(0);
            float face = (float) (-a + Math.PI);                    // the planes' front toward them
            ItemDisplay[] layers = new ItemDisplay[LAYERS.length];
            for (int i = 0; i < LAYERS.length; i++) {
                ItemStack item = new ItemStack(Material.STICK);
                item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                        net.kyori.adventure.key.Key.key("minecraft", "killeffect_shoop_" + LAYERS[i]));
                layers[i] = w.spawn(spot, ItemDisplay.class, d -> {
                    KillFx.tag(d);
                    d.setItemStack(item);
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                    d.setBrightness(new Display.Brightness(15, 15));
                    d.setViewRange(2f);
                    d.setTransformationMatrix(new org.joml.Matrix4f().rotateY(face).scale(0.01f));
                });
            }
            body.setGravity(false);
            body.setHeadPose(new EulerAngle(Math.toRadians(-8), 0, 0));
            w.playSound(centre, "shoopdawhoop.chargedbeam.big", 2.0f, 1.0f);
            KillFx.sound(centre, Sound.ENTITY_ITEM_PICKUP, 1.2f, 0.5f);

            ItemStack laser = model("shoop", "ult");
            Vector toThem = forward.clone().multiply(-1);
            List<ItemDisplay> beam = new ArrayList<>();
            Particle.DustOptions glow = new Particle.DustOptions(Color.fromRGB(150, 220, 255), 1.4f);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            int end = CHARGE + BURN;
            List<Display> bones = new ArrayList<>();
            Runnable cleanup = () -> {
                for (ItemDisplay l : layers) l.remove();
                beam.forEach(ItemDisplay::remove);
                bones.forEach(Display::remove);
                if (body.isValid()) body.remove();
            };
            KillFx.loop(w, t -> {
                if (!layers[0].isValid()) {
                    for (ItemDisplay l : layers) l.remove();
                    beam.forEach(ItemDisplay::remove);
                    bones.forEach(Display::remove);
                    return false;
                }
                // ---- the face: layers stacked in depth, sized for this tick; it shudders harder as it charges and
                // the pupils roll around on their own
                float s = size(t, end);
                double shake = t < POP ? 0 : t < CHARGE ? 0.012 + 0.05 * (t - POP) / (CHARGE - POP) : t < end ? 0.03 : 0;
                float bx = (float) r.nextDouble(-shake - 1e-4, shake + 1e-4), by = (float) r.nextDouble(-shake - 1e-4, shake + 1e-4);
                float px = (float) (0.035 * Math.sin(t * 0.9) + r.nextDouble(-0.01, 0.01)), py = (float) (0.03 * Math.cos(t * 1.3));
                for (int i = 0; i < LAYERS.length; i++) {
                    float jx = bx, jy = by;
                    if (i == 0) { jx += px * s; jy += py * s; }
                    layers[i].setInterpolationDelay(0);
                    layers[i].setInterpolationDuration(1);
                    layers[i].setTransformationMatrix(new org.joml.Matrix4f().rotateY(face)
                            .translate(jx, jy, -DEPTH[i] * s).scale(Math.max(0.01f, s)));
                }
                Location mouth = centre.clone().subtract(0, MOUTH_DROP * s / SIZE, 0);

                if (t < CHARGE) { // charging: light pulled into the mouth; they throw their arms up
                    if (t > POP) {
                        for (int i = 0; i < 3; i++) {
                            Vector off = new Vector(r.nextGaussian(), r.nextGaussian(), r.nextGaussian()).normalize().multiply(1.6);
                            w.spawnParticle(Particle.END_ROD, mouth.clone().add(off), 0, -off.getX(), -off.getY(), -off.getZ(), 0.12);
                        }
                        w.spawnParticle(Particle.DUST, mouth, 2, 0.25, 0.25, 0.25, 0, glow);
                    }
                    if (body.isValid()) {
                        double k = Math.max(0, (t - 18) / (double) (CHARGE - 18));
                        // arms come up to straight out in front, shielding (the arm bones are built for that pose)
                        body.setRightArmPose(new EulerAngle(Math.toRadians(-20 - 70 * k), 0, Math.toRadians(10 - 10 * k)));
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(-20 - 70 * k), 0, Math.toRadians(-10 + 10 * k)));
                    }
                    return true;
                }
                int u = t - CHARGE;
                if (u == 0) { // IMMA FIRIN: the lazor from the mouth straight through them and on past
                    Location from = mouth.clone().add(toThem.clone().multiply(0.4));
                    double len = DIST + 3;
                    for (double d = 0.8; d < len; d += 1.6) beam.add(aimed(from.clone().add(toThem.clone().multiply(d)), laser, toThem, 1.4f));
                    KillFx.sound(feet, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 0.7f);
                    KillFx.sound(feet, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.2f, 1.2f);
                    w.spawnParticle(Particle.FLASH, mouth, 1, 0, 0, 0, 0, Color.WHITE);
                    // the stand itself goes invisible: as each armour piece burns away, the bones under it show
                    if (body.isValid()) body.setInvisible(true);
                }
                if (u < BURN) { // they disintegrate in the beam: boots, legs, chest, head
                    w.spawnParticle(Particle.END_ROD, feet.clone().add(0, 1, 0), 5, 0.4, 0.8, 0.4, 0.12);
                    w.spawnParticle(Particle.WHITE_ASH, feet.clone().add(0, 1, 0), 8, 0.4, 0.9, 0.4, 0.05);
                    if (u % 6 == 0) KillFx.sound(feet, Sound.BLOCK_BEACON_AMBIENT, 1.4f, 2.0f);
                    if (body.isValid()) {
                        Location b = feet.clone().add(r.nextGaussian() * 0.04, 0, r.nextGaussian() * 0.04);
                        b.setYaw(feet.getYaw());
                        body.teleport(b);
                        EntityEquipment eq = body.getEquipment();
                        if (eq != null) {
                            if (u == 4) { burn(eq, EquipmentSlot.FEET, feet.clone().add(0, 0.2, 0)); bones.addAll(ShiverMeBonesKillEffect.standing(feet, feet.getYaw(), true, 7, 9)); }
                            if (u == 8) { burn(eq, EquipmentSlot.LEGS, feet.clone().add(0, 0.7, 0)); bones.addAll(ShiverMeBonesKillEffect.standing(feet, feet.getYaw(), true, 6, 8)); }
                            if (u == 12) { burn(eq, EquipmentSlot.CHEST, feet.clone().add(0, 1.2, 0)); bones.addAll(ShiverMeBonesKillEffect.standing(feet, feet.getYaw(), true, 0, 1, 2, 4, 5)); }
                            if (u == 16) { burn(eq, EquipmentSlot.HEAD, feet.clone().add(0, 1.8, 0)); bones.addAll(ShiverMeBonesKillEffect.standing(feet, feet.getYaw(), true, 3)); }
                        }
                        if (u == 18) {
                            w.spawnParticle(Particle.WHITE_ASH, feet.clone().add(0, 1, 0), 120, 0.4, 0.9, 0.4, 0.1);
                            w.spawnParticle(Particle.LARGE_SMOKE, feet.clone().add(0, 1, 0), 20, 0.3, 0.8, 0.3, 0.05);
                            body.remove();
                        }
                    }
                    return true;
                }
                if (u == BURN) { // the lazor cuts out, the skeleton crumbles to ash, the face shrinks away with a pop
                    beam.forEach(ItemDisplay::remove);
                    bones.forEach(Display::remove);
                    w.spawnParticle(Particle.WHITE_ASH, feet.clone().add(0, 0.9, 0), 90, 0.3, 0.7, 0.3, 0.06);
                    w.spawnParticle(Particle.BLOCK, feet.clone().add(0, 0.9, 0), 40, 0.25, 0.6, 0.25, 0, Material.BONE_BLOCK.createBlockData());
                    KillFx.sound(feet, Sound.ENTITY_SKELETON_DEATH, 1.2f, 0.8f);
                    KillFx.sound(centre, Sound.ENTITY_CHICKEN_EGG, 1.6f, 0.6f);
                }
                if (t >= end + GONE) {
                    for (ItemDisplay l : layers) l.remove();
                    bones.forEach(Display::remove);
                    if (body.isValid()) body.remove();
                    w.spawnParticle(Particle.POOF, centre, 12, 0.5, 0.5, 0.5, 0.02);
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
            super("comicpanel");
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
                t.text(GuiText.component("kill-effects.effects.comicpanel.sound-effect"));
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
