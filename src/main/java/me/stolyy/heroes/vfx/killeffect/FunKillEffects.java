package me.stolyy.heroes.vfx.killeffect;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * More general kill effects: Trapdoor, Wrecking Ball, Fireworks. Each lets a body killed in the air land first.
 */
final class FunKillEffects {
    private FunKillEffects() {}

    static List<KillEffects.KillEffect> all() {
        return List.of(new Fireworks(), new ColorSplash()); // trapdoor was cut (code kept, unregistered)
    }

    private abstract static class Base implements KillEffects.KillEffect {
        private final String id, name;

        Base(String id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String displayName() {
            return name;
        }
    }

    // =====================================================================================================
    /**
     * A cartoon trapdoor: two wooden doors appear under their feet, a beat, they swing open, the body drops away
     * into the dark with a falling whistle, the doors snap shut, and a little sign pops up.
     */
    static final class Trapdoor extends Base {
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
            KillFx.loop(age -> {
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
                    sign.forEach(org.bukkit.entity.Entity::remove);
                    return false;
                }
                return true;
            });
        }

        /** {@code x} blocks right of {@code at}, in the way {@code yaw} faces. */
        private static Location local(Location at, Quaternionf yaw, double x) {
            Vector3f v = new Quaternionf(yaw).transform(new Vector3f((float) x, 0, 0));
            return at.clone().add(v.x, v.y, v.z);
        }
    }

    // =====================================================================================================
    /**
     * Fireworks: a fizzing fuse at their feet, then they rocket straight up, spinning, on a trail of sparks - and
     * burst into a firework shaped like a skull.
     */
    static final class Fireworks extends Base {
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
            KillFx.loop(age -> {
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
            });
        }

        /** A ring-burst of coloured sparks. */
        private static void sphere(World w, Location c, Color color) {
            Particle.DustOptions dust = new Particle.DustOptions(color, 1.8f);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            for (int i = 0; i < 90; i++) {
                Vector v = new Vector(r.nextGaussian(), r.nextGaussian(), r.nextGaussian()).normalize().multiply(r.nextDouble(2.6, 3.4));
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
     * Color Splash - built on the colorful_explosion model
     * (paint splats + the burst, converted to {@code killeffects/colorsplash.json}), their particles and sound. Their
     * grey stand-in body is left out: the victim's own hero is knocked back a step, swells up and pops in its place.
     */
    static final class ColorSplash extends Base {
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
            var scale = body.getAttribute(org.bukkit.attribute.Attribute.SCALE);
            KillFx.loop(age -> {
                if (age == 5) { // their colour-shifting burst
                    for (int i = 0; i < 3; i++) {
                        w.spawnParticle(Particle.DUST_COLOR_TRANSITION, feet, 20, 2.0, 1.75, 2.0, 0,
                                new Particle.DustTransition(PAINT[i], PAINT[(i + 1) % 3], 4f));
                    }
                }
                if (!body.isValid()) return age < 6;
                if (age < SWELL) { // swelling, flailing
                    double k = age / (double) SWELL;
                    if (scale != null) scale.setBaseValue(1 + 0.45 * k * k);
                    body.setRightArmPose(new EulerAngle(Math.toRadians(-20 - r.nextDouble(60)), 0, Math.toRadians(40 + r.nextDouble(40))));
                    body.setLeftArmPose(new EulerAngle(Math.toRadians(-20 - r.nextDouble(60)), 0, Math.toRadians(-40 - r.nextDouble(40))));
                    body.setHeadPose(new EulerAngle(Math.toRadians(r.nextGaussian() * 12), Math.toRadians(r.nextGaussian() * 12), 0));
                    return true;
                }
                body.remove(); // pop
                return age < 6;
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
    static final class Wanted extends Base {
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
            KillFx.loop(age -> {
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
                    signs.forEach(org.bukkit.entity.Entity::remove);
                    post.shrinkAway(6);
                    return false;
                }
                return true;
            });
        }
    }

    // =====================================================================================================
    /**
     * Freeze Frame: a record scratch - they freeze right where they died (even mid-air), a white frame snaps up
     * around them, and a big title slams in. Then the frame shatters.
     */
    static final class FreezeFrame extends Base {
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
            KillFx.loop(age -> {
                if (age % 2 == 0) frame(c, r);
                if (age == 3) { // the title slams in
                    NamedTextColor col = NamedTextColor.NAMES.value(title[1].toLowerCase());
                    TextDisplay t = text(c.clone().add(0, 0.1, 0), bold(title[0], col != null ? col : NamedTextColor.RED),
                            Color.fromARGB(110, 0, 0, 0), Display.Billboard.CENTER);
                    texts.add(t);
                    scaleTo(t, 5f, 0, new Quaternionf(), new Vector3f());
                    org.bukkit.Bukkit.getScheduler().runTaskLater(me.stolyy.heroes.Heroes.getInstance(),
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
                    texts.forEach(org.bukkit.entity.Entity::remove);
                    w.spawnParticle(Particle.BLOCK, c, 60, 0.8, 1.1, 0.8, 0, Material.WHITE_STAINED_GLASS.createBlockData());
                    w.spawnParticle(Particle.CLOUD, c, 12, 0.3, 0.6, 0.3, 0.02);
                    KillFx.sound(c, Sound.BLOCK_GLASS_BREAK, 1.6f, 0.8f);
                    if (body.isValid()) body.remove();
                    return false;
                }
                return true;
            });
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
