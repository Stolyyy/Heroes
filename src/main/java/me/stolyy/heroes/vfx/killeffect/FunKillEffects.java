package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * More general kill effects: Trapdoor, Wrecking Ball, Fireworks, Soul Rip, Head Rocket, Color Splash, Wanted, Bubble,
 * Freeze Frame. Each (except Bubble and Freeze Frame) lets a body killed in the air land first.
 */
final class FunKillEffects {
    private FunKillEffects() {}

    static List<KillEffects.KillEffect> all() {
        return List.of(new WreckingBall(), new Fireworks(), new SoulRip(), new HeadRocket(), new ColorSplash()); // trapdoor, wanted, bubble, freezeframe kept in code, unregistered
    }

    // =====================================================================================================
    /**
     * A cartoon trapdoor: two wooden doors appear under their feet, a beat, they swing open, the body drops away
     * into the dark with a falling whistle, the doors snap shut, and a little sign pops up.
     */
    static final class Trapdoor extends AbstractKillEffect {
        private static final float HALF = 0.75f;

        Trapdoor() {
            super("trapdoor", "Trapdoor");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(body, at, velocity, 60, this::open);
        }

        private void open(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Location ground = feet.clone();
            Quaternionf yaw = KillFx.facing(feet.getYaw());
            // the hole under the doors, and the two doors - each its own rig, hinged on its outer edge
            KillFx.Rig hole = new KillFx.Rig().part(Material.BLACK_CONCRETE, -HALF, 0.004f, -HALF, HALF * 2, 0.004f, HALF * 2, 0)
                    .spawn(ground, yaw);
            KillFx.Rig left = new KillFx.Rig()
                    .part(Material.SPRUCE_PLANKS, 0, 0.01f, -HALF, HALF, 0.06f, HALF * 2)
                    .part(Material.IRON_BLOCK, HALF * 0.15f, 0.07f, -HALF * 0.7f, 0.05f, 0.02f, HALF * 1.4f);
            KillFx.Rig right = new KillFx.Rig()
                    .part(Material.SPRUCE_PLANKS, -HALF, 0.01f, -HALF, HALF, 0.06f, HALF * 2)
                    .part(Material.IRON_BLOCK, -HALF * 0.2f, 0.07f, -HALF * 0.7f, 0.05f, 0.02f, HALF * 1.4f);
            Location leftHinge = local(ground, yaw, -HALF), rightHinge = local(ground, yaw, HALF);
            left.spawn(leftHinge, yaw);
            right.spawn(rightHinge, yaw);
            body.setGravity(false);
            KillFx.sound(feet, Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE, 1.2f, 0.8f);
            List<TextDisplay> sign = new ArrayList<>();
            KillFx.Rig post = new KillFx.Rig()
                    .part(Material.SPRUCE_FENCE, -0.5f, 0, -0.5f, 1, 1, 1)
                    .part(Material.SPRUCE_PLANKS, -0.45f, 0.95f, -0.04f, 0.9f, 0.5f, 0.08f);
            double[] drop = {0}, vy = {0};
            final int OPEN = 14, SHUT = 34, END = 70;
            Runnable cleanup = () -> {
                if (body.isValid()) body.remove();
                hole.remove();
                left.remove();
                right.remove();
                post.remove();
                sign.forEach(Entity::remove);
            };
            KillFx.loop(w, age -> {
                if (age < OPEN) { // a beat - they look down
                    if (age == 6 && body.isValid()) {
                        body.setHeadPose(new EulerAngle(Math.toRadians(40), 0, 0));
                        KillFx.sound(feet, Sound.BLOCK_NOTE_BLOCK_BASS, 1.0f, 0.6f);
                    }
                    return true;
                }
                int t = age - OPEN;
                if (t <= 3) { // the doors swing down
                    float a = (float) Math.toRadians(-95 * t / 3.0);
                    left.place(leftHinge, new Quaternionf(yaw).rotateZ(a), 1f);
                    right.place(rightHinge, new Quaternionf(yaw).rotateZ(-a), 1f);
                    if (t == 0) {
                        KillFx.sound(feet, Sound.BLOCK_WOODEN_TRAPDOOR_OPEN, 1.6f, 0.7f);
                        KillFx.sound(feet, Sound.BLOCK_IRON_TRAPDOOR_OPEN, 1.0f, 0.6f);
                    }
                }
                if (body.isValid()) { // and down they go
                    vy[0] += 0.06;
                    drop[0] += vy[0];
                    body.teleport(feet.clone().subtract(0, drop[0], 0));
                    if (t % 2 == 0) KillFx.sound(feet, Sound.BLOCK_NOTE_BLOCK_FLUTE, 0.9f, (float) Math.max(0.5, 2.0 - t * 0.07));
                    if (t == 0) {
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(-170), 0, Math.toRadians(-20)));
                        body.setRightArmPose(new EulerAngle(Math.toRadians(-170), 0, Math.toRadians(20)));
                    }
                    if (drop[0] > 6) body.remove();
                }
                if (age == SHUT) { // slam shut
                    left.place(leftHinge, yaw, 1f);
                    right.place(rightHinge, yaw, 1f);
                    hole.remove();
                    KillFx.sound(feet, Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE, 1.8f, 0.6f);
                    KillFx.sound(feet, Sound.ENTITY_GENERIC_BIG_FALL, 0.5f, 0.6f); // a far-off thud
                    w.spawnParticle(Particle.POOF, feet.clone().add(0, 0.1, 0), 10, 0.5, 0.05, 0.5, 0.02);
                }
                if (age == SHUT + 6) { // the sign
                    Location spot = local(ground, yaw, HALF + 0.7);
                    post.spawn(spot, yaw);
                    sign.add(w.spawn(spot.clone().add(0, 1.2, 0), TextDisplay.class, d -> {
                        KillFx.tag(d);
                        d.text(Component.text("MIND THE", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, true)
                                .append(Component.newline()).append(Component.text("GAP", NamedTextColor.RED).decoration(TextDecoration.BOLD, true)));
                        d.setBillboard(Display.Billboard.VERTICAL);
                        d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                        d.setShadowed(true);
                        d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.6f), new Quaternionf()));
                    }));
                    KillFx.sound(spot, Sound.BLOCK_WOOD_PLACE, 1.2f, 1.2f);
                }
                if (age >= END) {
                    if (body.isValid()) body.remove();
                    left.shrinkAway(6);
                    right.shrinkAway(6);
                    post.shrinkAway(6);
                    sign.forEach(Entity::remove);
                    return false;
                }
                return true;
            }, cleanup);
        }

        /** {@code x} blocks right of {@code at}, in the way {@code yaw} faces. */
        private static Location local(Location at, Quaternionf yaw, double x) {
            Vector3f v = new Quaternionf(yaw).transform(new Vector3f((float) x, 0, 0));
            return at.clone().add(v.x, v.y, v.z);
        }
    }

    // =====================================================================================================
    /** A wrecking ball swings in on a chain out of nowhere and sends them flying. */
    static final class WreckingBall extends AbstractKillEffect {
        private static final int LINKS = 7, SWING = 14, FLY = 26;

        WreckingBall() {
            super("wreckingball", "Wrecking Ball");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(body, at, velocity, 60, this::swing);
        }

        private static KillFx.Rig ball() {
            return new KillFx.Rig() // a rounded lump: three crossed boxes
                    .part(Material.POLISHED_DEEPSLATE, -0.75f, -0.55f, -0.55f, 1.5f, 1.1f, 1.1f)
                    .part(Material.POLISHED_DEEPSLATE, -0.55f, -0.75f, -0.55f, 1.1f, 1.5f, 1.1f)
                    .part(Material.POLISHED_DEEPSLATE, -0.55f, -0.55f, -0.75f, 1.1f, 1.1f, 1.5f)
                    .part(Material.IRON_BLOCK, -0.15f, 0.7f, -0.15f, 0.3f, 0.25f, 0.3f); // the eye the chain hooks on
        }

        private static KillFx.Rig chain(double length) {
            KillFx.Rig rig = new KillFx.Rig();
            for (int i = 0; i < Math.ceil(length); i++) rig.part(Material.IRON_CHAIN, -0.5f, -i - 1f, -0.5f, 1, 1, 1);
            return rig;
        }

        private void swing(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Location chest = KillFx.chest(body);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            double a = r.nextDouble(Math.PI * 2);
            Vector d = new Vector(Math.cos(a), 0, Math.sin(a)); // the way it swings (and they fly)
            double length = LINKS + 0.95; // pivot to ball centre
            Location pivot = chest.clone().add(0, length, 0);
            KillFx.Rig ball = ball(), chain = chain(LINKS);
            double startDeg = -80;
            ball.spawn(bob(pivot, d, length, startDeg), new Quaternionf());
            chain.spawn(pivot, hang(d, startDeg));
            KillFx.sound(pivot, Sound.BLOCK_CHAIN_PLACE, 1.6f, 0.5f);
            KillFx.sound(chest, Sound.ENTITY_IRON_GOLEM_STEP, 1.2f, 0.5f);
            body.setHeadPose(new EulerAngle(0, Math.toRadians(70), 0)); // looks over at it
            Vector[] fly = {null};
            Location[] pos = {null};
            Runnable cleanup = () -> {
                if (body.isValid()) body.remove();
                ball.remove();
                chain.remove();
            };
            KillFx.loop(w, age -> {
                // a true pendulum: down the arc, through them, all the way up the far side and back - it keeps
                // swinging (barely losing anything) right up until it's packed away
                double deg = startDeg * Math.cos(Math.PI / 2 * age / SWING) * Math.exp(-Math.max(0, age - SWING) / 160.0);
                ball.place(bob(pivot, d, length, deg), new Quaternionf(), 1f);
                chain.place(pivot, hang(d, deg), 1f);
                if (age == SWING / 2) KillFx.sound(chest, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.6f, 0.5f);
                if (age == SWING && body.isValid()) { // WHAM - flown by hand (armor stand physics drag it to a stop)
                    fly[0] = d.clone().multiply(1.6).setY(1.0);
                    pos[0] = body.getLocation();
                    body.setGravity(false);
                    body.setBodyPose(new EulerAngle(Math.toRadians(-30), 0, 0));
                    body.setLeftArmPose(new EulerAngle(Math.toRadians(-120), 0, Math.toRadians(-40)));
                    body.setRightArmPose(new EulerAngle(Math.toRadians(-120), 0, Math.toRadians(40)));
                    KillFx.sound(chest, Sound.BLOCK_ANVIL_LAND, 1.6f, 0.6f);
                    KillFx.sound(chest, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.4f);
                    KillFx.sound(chest, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.4f, 0.7f);
                    w.spawnParticle(Particle.EXPLOSION, chest, 1, 0, 0, 0, 0);
                    w.spawnParticle(Particle.CRIT, chest, 30, 0.3, 0.4, 0.3, 0.6);
                    w.spawnParticle(Particle.BLOCK, feet, 20, 0.4, 0.05, 0.4, 0, KillFx.groundBlockData(feet.clone().subtract(0, 0.5, 0)));
                }
                if (age > SWING && body.isValid() && fly[0] != null) {
                    fly[0].setY(fly[0].getY() - 0.06); // a long, high arc
                    Location next = pos[0].clone().add(fly[0]);
                    boolean splat = next.getBlock().getType().isSolid() || next.clone().add(0, 1, 0).getBlock().getType().isSolid();
                    if (!splat) pos[0] = next;
                    Location b = pos[0].clone();
                    b.setYaw(pos[0].getYaw() + (age - SWING) * 30); // tumbling
                    body.teleport(b);
                    if (age % 2 == 0) w.spawnParticle(Particle.CLOUD, KillFx.chest(body), 1, 0.1, 0.1, 0.1, 0);
                    if (splat) KillFx.sound(b, Sound.ENTITY_PLAYER_BIG_FALL, 1.4f, 0.7f);
                    if (splat || age >= SWING + FLY) {
                        w.spawnParticle(Particle.POOF, KillFx.chest(body), 14, 0.3, 0.4, 0.3, 0.04);
                        body.remove();
                    }
                }
                if (age >= SWING + 48) {
                    if (body.isValid()) body.remove();
                    ball.shrinkAway(6);
                    chain.shrinkAway(6);
                    return false;
                }
                return true;
            }, cleanup);
        }

        /** The ball's centre at {@code deg} from straight down, swinging along {@code d}. */
        private static Location bob(Location pivot, Vector d, double length, double deg) {
            double rad = Math.toRadians(deg);
            return pivot.clone().add(d.clone().multiply(Math.sin(rad) * length)).add(0, -Math.cos(rad) * length, 0);
        }

        /** Turns the chain (built hanging straight down) out to {@code deg}. */
        private static Quaternionf hang(Vector d, double deg) {
            double rad = Math.toRadians(deg);
            Vector3f to = new Vector3f((float) (d.getX() * Math.sin(rad)), (float) -Math.cos(rad), (float) (d.getZ() * Math.sin(rad)));
            return new Quaternionf().rotationTo(new Vector3f(0, -1, 0), to.normalize());
        }
    }

    // =====================================================================================================
    /**
     * Fireworks: a fizzing fuse at their feet, then they rocket straight up, spinning, on a trail of sparks - and
     * burst into a firework shaped like a skull.
     */
    static final class Fireworks extends AbstractKillEffect {
        private static final int FUSE = 16, CLIMB = 22, SHOW = 30;
        /** The skull, drawn in the sky (X = a spark). */
        private static final String[] SKULL = {
                ".XXXXX.",
                "XXXXXXX",
                "X..X..X",
                "X..X..X",
                "XXX.XXX",
                ".XXXXX.",
                ".X.X.X.",
        };
        private static final Color[] COLORS = {
                Color.fromRGB(255, 70, 70), Color.fromRGB(80, 160, 255), Color.fromRGB(255, 210, 60),
                Color.fromRGB(120, 255, 120), Color.fromRGB(220, 110, 255),
        };

        Fireworks() {
            super("fireworks", "Fireworks");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(body, at, velocity, 60, this::launch);
        }

        private void launch(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            Color color = COLORS[r.nextInt(COLORS.length)];
            body.setGravity(false);
            double[] up = {0}, vy = {0};
            Location[] burst = {null};
            KillFx.loop(w, age -> {
                if (age < FUSE) { // the fuse fizzing at their feet
                    w.spawnParticle(Particle.SMALL_FLAME, feet.clone().add(0, 0.1, 0), 2, 0.1, 0.02, 0.1, 0.01);
                    w.spawnParticle(Particle.SMOKE, feet.clone().add(0, 0.1, 0), 1, 0.1, 0.02, 0.1, 0.01);
                    if (age % 4 == 0) KillFx.sound(feet, Sound.ENTITY_CREEPER_PRIMED, 0.7f, 1.6f);
                    if (age == FUSE - 4 && body.isValid()) {
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(-180), 0, Math.toRadians(-10)));
                        body.setRightArmPose(new EulerAngle(Math.toRadians(-180), 0, Math.toRadians(10)));
                    }
                    return true;
                }
                int t = age - FUSE;
                if (t == 0) {
                    KillFx.sound(feet, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 2.0f, 0.8f);
                    w.spawnParticle(Particle.EXPLOSION, feet.clone().add(0, 0.3, 0), 1, 0, 0, 0, 0);
                }
                if (t <= CLIMB) { // up they go, spinning
                    vy[0] = Math.min(1.1, vy[0] + 0.09);
                    up[0] += vy[0];
                    if (body.isValid()) {
                        Location b = feet.clone().add(0, up[0], 0);
                        b.setYaw(feet.getYaw() + t * 40);
                        body.teleport(b);
                        w.spawnParticle(Particle.FIREWORK, b, 4, 0.08, 0.05, 0.08, 0.02);
                        w.spawnParticle(Particle.FLAME, b, 2, 0.05, 0.05, 0.05, 0.02);
                    }
                    if (t == CLIMB) { // BANG
                        burst[0] = (body.isValid() ? KillFx.chest(body) : feet.clone().add(0, up[0] + 1, 0));
                        if (body.isValid()) body.remove();
                        Location c = burst[0];
                        KillFx.sound(c, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 4.0f, 0.9f);
                        KillFx.sound(c, Sound.ENTITY_FIREWORK_ROCKET_BLAST_FAR, 4.0f, 0.8f);
                        w.spawnParticle(Particle.FLASH, c, 1, 0, 0, 0, 0, Color.WHITE);
                        sphere(w, c, color);
                    }
                    return true;
                }
                int s = t - CLIMB;
                if (s % 2 == 0) skull(burst[0], Color.WHITE, s);
                if (s == 10) KillFx.sound(burst[0], Sound.ENTITY_FIREWORK_ROCKET_TWINKLE_FAR, 4.0f, 1.0f);
                return s < SHOW;
            }, () -> {
                if (body.isValid()) body.remove();
            });
        }

        /** A ring-burst of coloured sparks. */
        private static void sphere(World w, Location c, Color color) {
            Particle.DustOptions dust = new Particle.DustOptions(color, 1.8f);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            for (int i = 0; i < 90; i++) {
                Vector v = new Vector(r.nextGaussian(), r.nextGaussian(), r.nextGaussian());
                if (v.lengthSquared() < 1.0E-6) v = new Vector(0, 1, 0);
                v.normalize().multiply(r.nextDouble(2.6, 3.4));
                w.spawnParticle(Particle.DUST, c.clone().add(v), 1, 0, 0, 0, 0, dust);
            }
            w.spawnParticle(Particle.FIREWORK, c, 60, 0.2, 0.2, 0.2, 0.35);
        }

        /**
         * The skull: drawn for each nearby player on a plane facing them, so everyone sees it the right way round.
         * It sinks slowly and the sparks shrink as it fades.
         */
        private static void skull(Location c, Color color, int age) {
            float size = (float) Math.max(0.6, 2.2 - age * 0.05);
            Particle.DustOptions dust = new Particle.DustOptions(color, size);
            double step = 0.5, sink = age * 0.03;
            for (Player p : c.getWorld().getPlayers()) {
                if (p.getLocation().distanceSquared(c) > 96 * 96) continue;
                Vector toward = p.getEyeLocation().toVector().subtract(c.toVector()).setY(0);
                if (toward.lengthSquared() < 1e-4) toward = new Vector(0, 0, 1);
                Vector right = new Vector(-toward.getZ(), 0, toward.getX()).normalize();
                for (int row = 0; row < SKULL.length; row++) {
                    for (int col = 0; col < SKULL[row].length(); col++) {
                        if (SKULL[row].charAt(col) != 'X') continue;
                        double x = (col - 3) * step, y = (3 - row) * step - sink;
                        Location at = c.clone().add(right.clone().multiply(x)).add(0, y, 0);
                        p.spawnParticle(Particle.DUST, at, 1, 0, 0, 0, 0, dust);
                    }
                }
            }
        }
    }

    // =====================================================================================================
    /**
     * Soul Rip: they arch backwards where they stand - head thrown back, chest out, arms hanging limp - trembling, as
     * their glowing soul is dragged up out of them, stretching on a thread... until it tears free and is gone, and the
     * empty body crumples.
     */
    static final class SoulRip extends AbstractKillEffect {
        private static final int ARCH = 10, PULL = 36, FLY = 12, LIMP = 16;
        private static final Particle.DustOptions SOUL = new Particle.DustOptions(Color.fromRGB(170, 240, 255), 0.9f);
        private static final Particle.DustOptions CORE = new Particle.DustOptions(Color.fromRGB(235, 255, 255), 1.2f);
        private static final Particle.DustOptions THREAD = new Particle.DustOptions(Color.fromRGB(120, 210, 230), 0.6f);
        /** The arched pose: head right back, torso leaning back, arms dangling down and back, knees a touch bent. */
        private static final double[][] ARCHED = {
                {-65, 0, 0},   // head
                {-22, 0, 0},   // body
                {18, 0, 12},   // right arm
                {18, 0, -12},  // left arm
                {-8, 0, 4},    // right leg
                {-8, 0, -4},   // left leg
        };
        /** The soul's silhouette, in its own plane: x right, y up from its feet. */
        private static final double[][] SHAPE = shape();

        SoulRip() {
            super("soulrip", "Soul Rip");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(body, at, velocity, 60, this::rip);
        }

        private void rip(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            body.setGravity(false);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            double[][] from = current(body);
            double[] lift = {0};
            KillFx.sound(feet, Sound.PARTICLE_SOUL_ESCAPE, 2.0f, 0.6f);
            KillFx.sound(feet, Sound.ENTITY_WARDEN_HEARTBEAT, 1.6f, 0.8f);
            KillFx.loop(w, age -> {
                if (!body.isValid()) return false;
                if (age <= ARCH) { // they arch back
                    double k = age / (double) ARCH;
                    pose(body, lerp(from, ARCHED, 1 - Math.pow(1 - k, 2)), r, 0);
                    if (age == ARCH) KillFx.sound(feet, Sound.ENTITY_VEX_CHARGE, 1.4f, 0.5f);
                    return true;
                }
                int t = age - ARCH;
                if (t <= PULL) { // the soul's dragged up out of them, fighting it
                    double k = t / (double) PULL;
                    lift[0] = 1.1 * (1 - Math.pow(1 - k, 1.6)) + r.nextGaussian() * 0.03;
                    pose(body, ARCHED, r, 4 + 6 * k); // trembling harder and harder
                    Location soulFeet = feet.clone().add(r.nextGaussian() * 0.04, lift[0], r.nextGaussian() * 0.04);
                    soul(soulFeet, 1.0, r, 0.35 + 0.6 * k);
                    thread(w, KillFx.chest(body).add(0, 0.2, 0), soulFeet.clone().add(0, 0.95, 0), r);
                    if (t % 3 == 0) w.spawnParticle(Particle.SOUL, KillFx.chest(body), 1, 0.2, 0.3, 0.2, 0.01);
                    if (t % 8 == 0) KillFx.sound(feet, Sound.PARTICLE_SOUL_ESCAPE, 1.6f, 0.5f + (float) k * 0.6f);
                    if (t % 10 == 5) KillFx.sound(feet, Sound.ENTITY_WARDEN_HEARTBEAT, 1.4f, 0.8f + (float) k * 0.4f);
                    if (t == PULL) { // RIP - it tears free
                        Location c = KillFx.chest(body).add(0, 0.2, 0);
                        w.spawnParticle(Particle.SOUL, c, 30, 0.3, 0.4, 0.3, 0.08);
                        w.spawnParticle(Particle.SCULK_SOUL, c, 20, 0.3, 0.4, 0.3, 0.06);
                        w.spawnParticle(Particle.FLASH, c, 1, 0, 0, 0, 0, Color.fromRGB(180, 240, 255));
                        KillFx.sound(c, Sound.ENTITY_ITEM_BREAK, 2.0f, 0.5f);
                        KillFx.sound(c, Sound.ENTITY_ALLAY_DEATH, 1.6f, 0.5f);
                        KillFx.sound(c, Sound.ENTITY_EVOKER_CAST_SPELL, 1.4f, 0.6f);
                        KillFx.slump(body); // the empty body goes limp
                    }
                    return true;
                }
                int f = t - PULL;
                if (f <= FLY) { // the soul streaks away upward, fading
                    double k = f / (double) FLY;
                    Location soulFeet = feet.clone().add(0, lift[0] + 9 * k * k + k, 0);
                    soul(soulFeet, 1.0 - 0.6 * k, r, 1.0 - 0.8 * k);
                    w.spawnParticle(Particle.SOUL_FIRE_FLAME, soulFeet.clone().add(0, 0.9, 0), 3, 0.2, 0.4, 0.2, 0.02);
                }
                if (f == LIMP) KillFx.sound(feet, Sound.ENTITY_ARMOR_STAND_FALL, 1.2f, 0.6f);
                if (f >= LIMP + 14) { // the husk crumbles
                    w.spawnParticle(Particle.SOUL, KillFx.chest(body), 12, 0.3, 0.5, 0.3, 0.02);
                    w.spawnParticle(Particle.ASH, KillFx.chest(body), 40, 0.3, 0.6, 0.3, 0.02);
                    KillFx.sound(feet, Sound.BLOCK_SOUL_SAND_BREAK, 1.4f, 0.6f);
                    body.remove();
                    return false;
                }
                return true;
            }, () -> {
                if (body.isValid()) body.remove();
            });
        }

        /** The soul: a glowing figure drawn for each nearby player on a plane facing them. */
        private static void soul(Location feet, double scale, ThreadLocalRandom r, double density) {
            for (Player p : feet.getWorld().getPlayers()) {
                if (p.getLocation().distanceSquared(feet) > 64 * 64) continue;
                Vector toward = p.getEyeLocation().toVector().subtract(feet.toVector()).setY(0);
                if (toward.lengthSquared() < 1e-4) toward = new Vector(0, 0, 1);
                toward.normalize();
                Vector right = new Vector(toward.getZ(), 0, -toward.getX());
                for (int i = 0; i < SHAPE.length; i++) {
                    if (r.nextDouble() > density) continue;
                    double[] s = SHAPE[i];
                    Location at = feet.clone().add(right.clone().multiply(s[0] * scale)).add(0, s[1] * scale, 0)
                            .add(r.nextGaussian() * 0.02, r.nextGaussian() * 0.02, r.nextGaussian() * 0.02);
                    p.spawnParticle(Particle.DUST, at, 1, 0, 0, 0, 0, i % 5 == 0 ? CORE : SOUL);
                }
            }
        }

        /** The thread still tying the soul to the body, wavering. */
        private static void thread(World w, Location a, Location b, ThreadLocalRandom r) {
            Vector d = b.toVector().subtract(a.toVector());
            for (double s = 0; s <= 1; s += 0.12) {
                Location p = a.clone().add(d.clone().multiply(s)).add(r.nextGaussian() * 0.04, 0, r.nextGaussian() * 0.04);
                w.spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, THREAD);
            }
        }

        /** A rough person: head ring, torso, arms hanging out a little, legs. */
        private static double[][] shape() {
            List<double[]> pts = new ArrayList<>();
            for (int i = 0; i < 12; i++) { // head
                double a = i * Math.PI * 2 / 12;
                pts.add(new double[]{Math.cos(a) * 0.22, 1.62 + Math.sin(a) * 0.22});
            }
            for (double y = 0.75; y <= 1.38; y += 0.1) { // torso sides
                pts.add(new double[]{-0.22, y});
                pts.add(new double[]{0.22, y});
            }
            for (double x = -0.22; x <= 0.22; x += 0.11) { // shoulders and hips
                pts.add(new double[]{x, 1.38});
                pts.add(new double[]{x, 0.75});
            }
            for (double k = 0; k <= 1; k += 0.14) { // arms, hanging slightly out
                pts.add(new double[]{0.27 + k * 0.18, 1.36 - k * 0.6});
                pts.add(new double[]{-0.27 - k * 0.18, 1.36 - k * 0.6});
            }
            for (double y = 0; y <= 0.74; y += 0.1) { // legs
                pts.add(new double[]{0.11 + (0.74 - y) * 0.05, y});
                pts.add(new double[]{-0.11 - (0.74 - y) * 0.05, y});
            }
            return pts.toArray(new double[0][]);
        }

        private static double[][] current(ArmorStand b) {
            EulerAngle[] e = {b.getHeadPose(), b.getBodyPose(), b.getRightArmPose(), b.getLeftArmPose(), b.getRightLegPose(), b.getLeftLegPose()};
            double[][] out = new double[6][3];
            for (int i = 0; i < 6; i++) out[i] = new double[]{Math.toDegrees(e[i].getX()), Math.toDegrees(e[i].getY()), Math.toDegrees(e[i].getZ())};
            return out;
        }

        private static double[][] lerp(double[][] a, double[][] b, double k) {
            double[][] out = new double[6][3];
            for (int i = 0; i < 6; i++) for (int j = 0; j < 3; j++) out[i][j] = a[i][j] + (b[i][j] - a[i][j]) * k;
            return out;
        }

        /** Sets the six poses, with {@code shake} degrees of tremble. */
        private static void pose(ArmorStand b, double[][] p, ThreadLocalRandom r, double shake) {
            EulerAngle[] e = new EulerAngle[6];
            for (int i = 0; i < 6; i++) {
                e[i] = new EulerAngle(Math.toRadians(p[i][0] + r.nextGaussian() * shake),
                        Math.toRadians(p[i][1] + r.nextGaussian() * shake * 0.5), Math.toRadians(p[i][2] + r.nextGaussian() * shake * 0.5));
            }
            b.setHeadPose(e[0]);
            b.setBodyPose(e[1]);
            b.setRightArmPose(e[2]);
            b.setLeftArmPose(e[3]);
            b.setRightLegPose(e[4]);
            b.setLeftLegPose(e[5]);
        }
    }

    // =====================================================================================================
    /**
     * Head Rocket: their neck starts fizzing like a fuse, the head rattles - then it blasts off like a rocket, spinning
     * up into the sky on a trail of fire and smoke, and pops like a firework. The body's left hunched over, smoking.
     */
    static final class HeadRocket extends AbstractKillEffect {
        private static final int FUSE = 14, FLIGHT = 26, END = 60;
        private static final double NECK = 1.45;

        HeadRocket() {
            super("headrocket", "Head Rocket");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(body, at, velocity, 60, this::launch);
        }

        private void launch(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Location neck = feet.clone().add(0, NECK, 0);
            body.setGravity(false);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            ItemDisplay[] head = {null};
            double[] up = {0}, vy = {0};
            Color colour = new Color[]{Color.fromRGB(255, 90, 60), Color.fromRGB(255, 210, 60), Color.fromRGB(90, 170, 255)}[r.nextInt(3)];
            Runnable cleanup = () -> {
                if (head[0] != null && head[0].isValid()) head[0].remove();
                if (body.isValid()) body.remove();
            };
            KillFx.loop(w, age -> {
                if (age < FUSE) { // the fuse: fizzing at the neck, the head rattling
                    w.spawnParticle(Particle.SMALL_FLAME, neck, 2, 0.12, 0.02, 0.12, 0.01);
                    w.spawnParticle(Particle.SMOKE, neck, 1, 0.12, 0.02, 0.12, 0.01);
                    if (age % 3 == 0) KillFx.sound(neck, Sound.ENTITY_CREEPER_PRIMED, 0.8f, 1.4f + age * 0.03f);
                    if (body.isValid()) body.setHeadPose(new EulerAngle(Math.toRadians(r.nextGaussian() * 8 * age / FUSE),
                            Math.toRadians(r.nextGaussian() * 10 * age / FUSE), Math.toRadians(r.nextGaussian() * 6 * age / FUSE)));
                    return true;
                }
                if (age == FUSE) { // LIFTOFF
                    EntityEquipment eq = body.isValid() ? body.getEquipment() : null;
                    ItemStack helmet = eq != null ? eq.getHelmet() : null;
                    if (eq != null) eq.setHelmet(null);
                    if (helmet != null && !helmet.getType().isAir()) {
                        head[0] = w.spawn(AbstractDisplayBuilder.canonical(neck.clone().add(0, 0.25, 0)), ItemDisplay.class, d -> {
                            KillFx.tag(d);
                            d.setItemStack(helmet);
                            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD);
                            d.setTeleportDuration(1);
                            d.setTransformation(new Transformation(new Vector3f(), KillFx.facing(feet.getYaw()), new Vector3f(1f), new Quaternionf()));
                        });
                    }
                    if (body.isValid()) { // and the body hunches over
                        body.setHeadPose(new EulerAngle(0, 0, 0));
                        body.setBodyPose(new EulerAngle(Math.toRadians(38), 0, 0));
                        body.setRightArmPose(new EulerAngle(Math.toRadians(-25), 0, Math.toRadians(6)));
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(-25), 0, Math.toRadians(-6)));
                        body.setRightLegPose(new EulerAngle(Math.toRadians(-10), 0, Math.toRadians(3)));
                        body.setLeftLegPose(new EulerAngle(Math.toRadians(-10), 0, Math.toRadians(-3)));
                    }
                    KillFx.sound(neck, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 2.0f, 0.7f);
                    KillFx.sound(neck, Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 1.8f);
                    w.spawnParticle(Particle.EXPLOSION, neck, 1, 0, 0, 0, 0);
                    w.spawnParticle(Particle.DUST, neck, 30, 0.15, 0.1, 0.15, 0, new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.3f));
                    return true;
                }
                int t = age - FUSE;
                if (t <= FLIGHT && head[0] != null && head[0].isValid()) { // up it goes, spinning
                    vy[0] = Math.min(1.5, vy[0] + 0.09);
                    up[0] += vy[0];
                    Location p = AbstractDisplayBuilder.canonical(neck.clone().add(Math.sin(t * 0.7) * 0.08, 0.25 + up[0], Math.cos(t * 0.7) * 0.08));
                    head[0].teleport(p);
                    head[0].setInterpolationDelay(0);
                    head[0].setInterpolationDuration(1);
                    head[0].setTransformation(new Transformation(new Vector3f(),
                            new Quaternionf(KillFx.facing(feet.getYaw())).rotateY(t * 0.9f), new Vector3f(1f), new Quaternionf()));
                    Location tail = p.clone().subtract(0, 0.35, 0);
                    w.spawnParticle(Particle.FLAME, tail, 3, 0.06, 0.1, 0.06, 0.02);
                    w.spawnParticle(Particle.FIREWORK, tail, 2, 0.05, 0.1, 0.05, 0.02);
                    w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, tail, 1, 0.05, 0.05, 0.05, 0.01);
                    if (t == FLIGHT) { // POP
                        head[0].remove();
                        w.spawnParticle(Particle.FIREWORK, p, 70, 0.2, 0.2, 0.2, 0.3);
                        w.spawnParticle(Particle.DUST, p, 50, 1.2, 1.2, 1.2, 0, new Particle.DustOptions(colour, 1.8f));
                        w.spawnParticle(Particle.FLASH, p, 1, 0, 0, 0, 0, Color.WHITE);
                        KillFx.sound(p, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 3.0f, 1.0f);
                        KillFx.sound(p, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE_FAR, 3.0f, 1.0f);
                    }
                }
                if (body.isValid() && t % 3 == 0 && t < 40) w.spawnParticle(Particle.SMOKE, neck.clone().add(0, -0.05, 0), 2, 0.05, 0.05, 0.05, 0.01);
                if (age >= END) {
                    if (body.isValid()) {
                        w.spawnParticle(Particle.CLOUD, KillFx.chest(body), 10, 0.3, 0.4, 0.3, 0.02);
                    }
                    cleanup.run();
                    return false;
                }
                return true;
            }, cleanup);
        }
    }

    // =====================================================================================================
    /**
     * Color Splash - built on the colorful_explosion model
     * (paint splats + the burst, converted to {@code killeffects/colorsplash.json}), their particles and sound. Their
     * grey stand-in body is left out: the victim's own hero is knocked back a step, swells up and pops in its place.
     */
    static final class ColorSplash extends AbstractKillEffect {
        private static final int SWELL = 9; // their body pops at 0.45s
        private static final Color[] PAINT = {Color.fromRGB(0xff, 0xc8, 0x25), Color.fromRGB(0x0c, 0xf1, 0xff), Color.fromRGB(0xf5, 0x55, 0x8b)};

        ColorSplash() {
            super("colorsplash", "Color Splash");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            KillFx.afterLanding(body, at, velocity, 60, this::splash);
        }

        private void splash(ArmorStand body) {
            World w = body.getWorld();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            Location feet = body.getLocation();
            // their model, their sound, their opening puffs
            BbAnimation.load("colorsplash").play(feet, feet.getYaw(), 1f);
            w.playSound(feet, "killeffect.colorful_explosion", 3f, 1f);
            w.spawnParticle(Particle.EXPLOSION, feet, 3, 0.5, 0.75, 0.5, 0);
            Vector back = feet.getDirection().setY(0);
            if (back.lengthSquared() < 1e-6) back = new Vector(0, 0, 1);
            body.setVelocity(back.normalize().multiply(-0.3).setY(0.2)); // knocked back a step
            KillFx.loop(w, age -> {
                if (age == 5) { // their colour-shifting burst
                    for (int i = 0; i < 3; i++) {
                        w.spawnParticle(Particle.DUST_COLOR_TRANSITION, feet, 20, 2.0, 1.75, 2.0, 0,
                                new Particle.DustTransition(PAINT[i], PAINT[(i + 1) % 3], 4f));
                    }
                }
                if (!body.isValid()) return age < 6;
                if (age < SWELL) { // swelling, flailing
                    double k = age / (double) SWELL;
                    KillFx.scale(body, 1 + 0.45 * k * k);
                    body.setRightArmPose(new EulerAngle(Math.toRadians(-20 - r.nextDouble(60)), 0, Math.toRadians(40 + r.nextDouble(40))));
                    body.setLeftArmPose(new EulerAngle(Math.toRadians(-20 - r.nextDouble(60)), 0, Math.toRadians(-40 - r.nextDouble(40))));
                    body.setHeadPose(new EulerAngle(Math.toRadians(r.nextGaussian() * 12), Math.toRadians(r.nextGaussian() * 12), 0));
                    return true;
                }
                body.remove(); // pop
                return age < 6;
            }, () -> {
                if (body.isValid()) body.remove();
            });
        }
    }

    // ------------------------------------------------------------------ shared bits for the text effects

    private static TextDisplay text(Location at, Component text, Color background, Display.Billboard billboard) {
        return at.getWorld().spawn(at, TextDisplay.class, d -> {
            KillFx.tag(d);
            d.text(text);
            d.setBillboard(billboard);
            d.setBackgroundColor(background);
            d.setShadowed(true);
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.01f), new Quaternionf()));
        });
    }

    private static void scaleTo(Display d, float scale, int ticks, Quaternionf turn, Vector3f shift) {
        if (!d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(new Transformation(shift, turn, new Vector3f(scale), new Quaternionf()));
    }

    private static Component bold(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.BOLD, true);
    }

    // =====================================================================================================
    /**
     * Wanted: a tumbleweed rolls past, a distant gunshot - they jolt and slump - and a WANTED poster slams down on a
     * post beside them, their name on it, stamped COLLECTED.
     */
    static final class Wanted extends AbstractKillEffect {
        private static final int ROLL = 30, SHOT = 18, POSTER = 32, STAMP = 42, END = 85;
        private static final Color PARCHMENT = Color.fromARGB(255, 222, 196, 140);

        Wanted() {
            super("wanted", "Wanted");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            String name = victim.getName();
            ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(body, at, velocity, 60, b -> run(b, name));
        }

        private void run(ArmorStand body, String name) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Vector face = feet.getDirection().setY(0);
            if (face.lengthSquared() < 1e-6) face = new Vector(0, 0, 1);
            face.normalize();
            Vector side = new Vector(-face.getZ(), 0, face.getX());
            Location rollFrom = feet.clone().add(face.clone().multiply(1.8)).subtract(side.clone().multiply(9));
            Location rollTo = feet.clone().add(face.clone().multiply(1.8)).add(side.clone().multiply(9));
            KillFx.Rig weed = new KillFx.Rig().part(Material.MANGROVE_ROOTS, -0.4f, -0.4f, -0.4f, 0.8f, 0.8f, 0.8f).spawn(rollFrom, new Quaternionf());
            Vector3f axis = new Vector3f((float) face.getX(), 0, (float) face.getZ()); // rolls about the way they face
            Location postAt = feet.clone().add(side.clone().multiply(1.5)).add(face.clone().multiply(0.4));
            KillFx.Rig post = new KillFx.Rig()
                    .part(Material.SPRUCE_FENCE, -0.5f, 0, -0.5f, 1, 1, 1)
                    .part(Material.SPRUCE_FENCE, -0.5f, 1, -0.5f, 1, 1, 1);
            List<TextDisplay> signs = new ArrayList<>();
            body.setHeadPose(new EulerAngle(0, Math.toRadians(-60), 0)); // watching the tumbleweed
            KillFx.sound(feet, Sound.ENTITY_BREEZE_IDLE_AIR, 1.2f, 0.5f);
            Runnable cleanup = () -> {
                if (body.isValid()) body.remove();
                weed.remove();
                post.remove();
                signs.forEach(Entity::remove);
            };
            KillFx.loop(w, age -> {
                if (age <= ROLL) { // the tumbleweed bounces by
                    double s = age / (double) ROLL;
                    Location p = rollFrom.clone().add(rollTo.toVector().subtract(rollFrom.toVector()).multiply(s))
                            .add(0, 0.4 + Math.abs(Math.sin(age * 0.5)) * 0.45, 0);
                    weed.place(p, new Quaternionf().rotateAxis((float) (-age * 0.45), axis), 1f);
                    if (age % 4 == 0) w.spawnParticle(Particle.DUST_PLUME, p.clone().subtract(0, 0.4, 0), 2, 0.1, 0, 0.1, 0.01);
                    if (age == ROLL) weed.remove();
                }
                if (age == SHOT && body.isValid()) { // BANG - from somewhere far off
                    KillFx.sound(feet, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 2.0f);
                    KillFx.sound(feet, Sound.ENTITY_FIREWORK_ROCKET_BLAST_FAR, 1.6f, 0.6f);
                    KillFx.sound(feet, Sound.ENTITY_ARROW_HIT_PLAYER, 1.4f, 0.6f);
                    w.spawnParticle(Particle.DUST, KillFx.chest(body).add(0, 0.2, 0), 25, 0.15, 0.15, 0.15, 0, new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.3f));
                    body.setHeadPose(new EulerAngle(Math.toRadians(-30), 0, 0));
                    body.setBodyPose(new EulerAngle(Math.toRadians(-12), 0, 0));
                    body.setRightArmPose(new EulerAngle(Math.toRadians(-20), 0, Math.toRadians(40)));
                    body.setLeftArmPose(new EulerAngle(Math.toRadians(-20), 0, Math.toRadians(-40)));
                }
                if (age == SHOT + 7 && body.isValid()) {
                    KillFx.slump(body);
                    KillFx.sound(feet, Sound.ENTITY_ARMOR_STAND_FALL, 1.2f, 0.7f);
                }
                if (age == POSTER - 6) { // the post, then the poster slams onto it
                    post.spawn(postAt.clone().add(0, -2, 0), KillFx.facing(feet.getYaw()));
                    post.place(postAt, KillFx.facing(feet.getYaw()), 1f);
                    KillFx.sound(postAt, Sound.BLOCK_WOOD_PLACE, 1.2f, 0.8f);
                }
                if (age == POSTER) {
                    Component poster = bold("WANTED", NamedTextColor.DARK_RED)
                            .append(Component.newline()).append(Component.text("DEAD OR ALIVE", NamedTextColor.BLACK))
                            .append(Component.newline()).append(Component.newline())
                            .append(bold(name, NamedTextColor.BLACK))
                            .append(Component.newline()).append(Component.newline())
                            .append(Component.text("$ BOUNTY $", NamedTextColor.DARK_GREEN));
                    TextDisplay sign = text(postAt.clone().add(0, 1.55, 0), poster, PARCHMENT, Display.Billboard.VERTICAL);
                    sign.setLineWidth(90);
                    signs.add(sign);
                    scaleTo(sign, 1.3f, 3, new Quaternionf(), new Vector3f());
                    KillFx.sound(postAt, Sound.ENTITY_PAINTING_PLACE, 1.6f, 0.7f);
                    KillFx.sound(postAt, Sound.BLOCK_ANVIL_PLACE, 0.6f, 1.6f);
                }
                if (age == STAMP) { // the stamp
                    TextDisplay stamp = text(postAt.clone().add(0, 1.85, 0), bold("COLLECTED", NamedTextColor.RED),
                            Color.fromARGB(0, 0, 0, 0), Display.Billboard.VERTICAL);
                    signs.add(stamp);
                    scaleTo(stamp, 1.6f, 2, new Quaternionf().rotateZ((float) Math.toRadians(-16)), new Vector3f(0, 0, 0.03f));
                    KillFx.sound(postAt, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 1.6f, 0.6f);
                    KillFx.sound(postAt, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 0.6f);
                }
                if (age >= END) {
                    if (body.isValid()) {
                        w.spawnParticle(Particle.DUST_PLUME, KillFx.chest(body), 20, 0.3, 0.4, 0.3, 0.03);
                        body.remove();
                    }
                    signs.forEach(Entity::remove);
                    post.shrinkAway(6);
                    return false;
                }
                return true;
            }, cleanup);
        }
    }

    // =====================================================================================================
    /**
     * Bubble: a bubble swells up around them and floats them away, wobbling, high into the sky - then POP, and just
     * their head drops back down.
     */
    static final class Bubble extends AbstractKillEffect {
        private static final int GROW = 8, FLOAT = 50;
        private static final double RADIUS = 1.35;
        private static final int POINTS = 80;
        private static final Particle.DustOptions[] FILM = {
                new Particle.DustOptions(Color.fromRGB(190, 235, 255), 0.75f),
                new Particle.DustOptions(Color.fromRGB(255, 200, 240), 0.7f),
                new Particle.DustOptions(Color.fromRGB(220, 255, 210), 0.7f),
        };
        private static final Particle.DustOptions SHINE = new Particle.DustOptions(Color.WHITE, 1.1f);

        Bubble() {
            super("bubble", "Bubble");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            body.setGravity(false); // caught wherever they are, ground or air
            World w = body.getWorld();
            Location start = body.getLocation();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            double[] rise = {0}, vy = {0};
            KillFx.sound(start, Sound.BLOCK_BUBBLE_COLUMN_UPWARDS_INSIDE, 1.4f, 1.2f);
            KillFx.sound(start, Sound.ENTITY_SLIME_SQUISH_SMALL, 1.2f, 1.6f);
            KillFx.loop(w, age -> {
                if (!body.isValid()) return false;
                double radius = RADIUS * Math.min(1, age / (double) GROW);
                if (age > GROW) { // floating up, wobbling, slowly turning
                    int t = age - GROW;
                    vy[0] = Math.min(0.28, vy[0] + 0.012);
                    rise[0] += vy[0];
                    Location p = start.clone().add(Math.sin(t * 0.15) * 0.4, rise[0], Math.cos(t * 0.11) * 0.4);
                    p.setYaw(start.getYaw() + t * 4);
                    body.teleport(p);
                    if (t % 6 == 0) { // flailing inside
                        body.setRightArmPose(new EulerAngle(Math.toRadians(r.nextDouble(-170, -40)), 0, Math.toRadians(r.nextDouble(10, 50))));
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(r.nextDouble(-170, -40)), 0, Math.toRadians(-r.nextDouble(10, 50))));
                        body.setRightLegPose(new EulerAngle(Math.toRadians(r.nextDouble(-40, 30)), 0, 0));
                        body.setLeftLegPose(new EulerAngle(Math.toRadians(r.nextDouble(-40, 30)), 0, 0));
                    }
                    if (t % 12 == 0) KillFx.sound(p, Sound.BLOCK_BUBBLE_COLUMN_UPWARDS_AMBIENT, 1.0f, 1.4f);
                    if (t >= FLOAT) { // POP
                        Location c = KillFx.chest(body);
                        EntityEquipment eq = body.getEquipment();
                        ItemStack head = eq != null ? eq.getHelmet() : null;
                        body.remove();
                        w.spawnParticle(Particle.BUBBLE_POP, c, 50, 1.0, 1.0, 1.0, 0.1);
                        w.spawnParticle(Particle.SPLASH, c, 60, 1.0, 1.0, 1.0, 0.2);
                        w.spawnParticle(Particle.CLOUD, c, 10, 0.3, 0.4, 0.3, 0.02);
                        KillFx.sound(c, Sound.BLOCK_BUBBLE_COLUMN_BUBBLE_POP, 2.0f, 0.8f);
                        KillFx.sound(c, Sound.ENTITY_CHICKEN_EGG, 1.6f, 1.6f);
                        KillFx.sound(c, Sound.ENTITY_ITEM_PICKUP, 1.6f, 0.6f);
                        KillFx.looseHead(c.clone().add(0, 0.5, 0), head, new Vector(r.nextGaussian() * 0.05, 0.15, r.nextGaussian() * 0.05), 80);
                        return false;
                    }
                }
                sphere(w, KillFx.chest(body).subtract(0, 0.15, 0), radius, age);
                return true;
            }, () -> {
                if (body.isValid()) body.remove();
            });
        }

        /** The bubble: an evenly spread shell of iridescent specks, slowly turning, with a white highlight. */
        private static void sphere(World w, Location c, double radius, int age) {
            if (radius <= 0.05) return;
            double golden = Math.PI * (3 - Math.sqrt(5)), spin = age * 0.05;
            for (int i = 0; i < POINTS; i++) {
                double y = 1 - (i / (double) (POINTS - 1)) * 2, ring = Math.sqrt(1 - y * y), th = golden * i + spin;
                Location p = c.clone().add(Math.cos(th) * ring * radius, y * radius * 1.1, Math.sin(th) * ring * radius);
                w.spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, FILM[i % FILM.length]);
            }
            for (int i = 0; i < 3; i++) { // the shine, up and to one side
                w.spawnParticle(Particle.DUST, c.clone().add(-0.45 * radius - i * 0.08, 0.55 * radius + i * 0.1, 0.45 * radius), 1, 0, 0, 0, 0, SHINE);
            }
        }
    }

    // =====================================================================================================
    /**
     * Freeze Frame: a record scratch - they freeze right where they died (even mid-air), a white frame snaps up
     * around them, and a big title slams in. Then the frame shatters.
     */
    static final class FreezeFrame extends AbstractKillEffect {
        private static final int HOLD = 50;
        private static final String[][] TITLES = {
                {"WASTED", "RED"}, {"K.O.!", "GOLD"}, {"GAME OVER", "WHITE"}, {"ELIMINATED", "RED"},
        };
        private static final String[] SUBTITLES = {
                "yep, that's them.", "you're probably wondering how they got here.", "they had a family.",
                "skill issue.", "press F.",
        };
        private static final Particle.DustOptions FRAME = new Particle.DustOptions(Color.WHITE, 1.0f);
        private static final Particle.DustOptions GRAIN = new Particle.DustOptions(Color.fromRGB(150, 150, 150), 0.5f);

        FreezeFrame() {
            super("freezeframe", "Freeze Frame");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            body.setGravity(false); // frozen mid-whatever
            body.setVelocity(new Vector());
            World w = body.getWorld();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            Location c = KillFx.chest(body);
            String[] title = TITLES[r.nextInt(TITLES.length)];
            String sub = SUBTITLES[r.nextInt(SUBTITLES.length)];
            List<TextDisplay> texts = new ArrayList<>();
            // the record scratch
            KillFx.sound(c, Sound.BLOCK_GRINDSTONE_USE, 1.6f, 1.8f);
            KillFx.sound(c, Sound.BLOCK_NOTE_BLOCK_SNARE, 1.6f, 0.5f);
            KillFx.sound(c, Sound.UI_STONECUTTER_TAKE_RESULT, 1.2f, 0.5f);
            w.spawnParticle(Particle.FLASH, c, 1, 0, 0, 0, 0, Color.WHITE);
            Runnable cleanup = () -> {
                texts.forEach(Entity::remove);
                if (body.isValid()) body.remove();
            };
            KillFx.loop(w, age -> {
                if (age % 2 == 0) frame(c, r);
                if (age == 3) { // the title slams in
                    NamedTextColor col = NamedTextColor.NAMES.value(title[1].toLowerCase(Locale.ROOT));
                    TextDisplay t = text(c.clone().add(0, 0.1, 0), bold(title[0], col != null ? col : NamedTextColor.RED),
                            Color.fromARGB(110, 0, 0, 0), Display.Billboard.CENTER);
                    texts.add(t);
                    scaleTo(t, 5f, 0, new Quaternionf(), new Vector3f());
                    Bukkit.getScheduler().runTaskLater(Heroes.getInstance(),
                            () -> scaleTo(t, 2.6f, 4, new Quaternionf(), new Vector3f()), 1L);
                    KillFx.sound(c, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 2.0f, 0.5f);
                    KillFx.sound(c, Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 1.8f);
                }
                if (age == 16) { // and the narrator
                    TextDisplay s = text(c.clone().add(0, -0.55, 0), Component.text(sub, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, true),
                            Color.fromARGB(0, 0, 0, 0), Display.Billboard.CENTER);
                    texts.add(s);
                    scaleTo(s, 0.9f, 3, new Quaternionf(), new Vector3f());
                    KillFx.sound(c, Sound.UI_BUTTON_CLICK, 0.8f, 0.6f);
                }
                if (age >= HOLD) { // the frame shatters
                    w.spawnParticle(Particle.BLOCK, c, 60, 0.8, 1.1, 0.8, 0, Material.WHITE_STAINED_GLASS.createBlockData());
                    w.spawnParticle(Particle.CLOUD, c, 12, 0.3, 0.6, 0.3, 0.02);
                    KillFx.sound(c, Sound.BLOCK_GLASS_BREAK, 1.6f, 0.8f);
                    cleanup.run();
                    return false;
                }
                return true;
            }, cleanup);
        }

        /** A white frame around them, drawn for each nearby player facing them, with a little film grain inside. */
        private static void frame(Location c, ThreadLocalRandom r) {
            double hw = 1.3, hh = 1.6;
            for (Player p : c.getWorld().getPlayers()) {
                if (p.getLocation().distanceSquared(c) > 64 * 64) continue;
                Vector toward = p.getEyeLocation().toVector().subtract(c.toVector()).setY(0);
                if (toward.lengthSquared() < 1e-4) toward = new Vector(0, 0, 1);
                toward.normalize();
                Vector right = new Vector(toward.getZ(), 0, -toward.getX());
                Location mid = c.clone().add(toward.clone().multiply(0.6)); // just in front of them
                for (double x = -hw; x <= hw; x += 0.18) {
                    p.spawnParticle(Particle.DUST, mid.clone().add(right.clone().multiply(x)).add(0, hh, 0), 1, 0, 0, 0, 0, FRAME);
                    p.spawnParticle(Particle.DUST, mid.clone().add(right.clone().multiply(x)).add(0, -hh, 0), 1, 0, 0, 0, 0, FRAME);
                }
                for (double y = -hh; y <= hh; y += 0.18) {
                    p.spawnParticle(Particle.DUST, mid.clone().add(right.clone().multiply(hw)).add(0, y, 0), 1, 0, 0, 0, 0, FRAME);
                    p.spawnParticle(Particle.DUST, mid.clone().add(right.clone().multiply(-hw)).add(0, y, 0), 1, 0, 0, 0, 0, FRAME);
                }
                for (int i = 0; i < 6; i++) {
                    p.spawnParticle(Particle.DUST, mid.clone().add(right.clone().multiply(r.nextDouble(-hw, hw))).add(0, r.nextDouble(-hh, hh), 0), 1, 0, 0, 0, 0, GRAIN);
                }
            }
        }
    }
}
