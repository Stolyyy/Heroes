package me.stolyy.heroes.vfx.killeffect;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The general (not hero-themed) kill effects. Every one but Star KO lets a body killed in the air fall to the
 * ground first, then plays.
 */
final class BasicKillEffects {
    private BasicKillEffects() {}

    static List<KillEffects.KillEffect> all() {
        return List.of(new Vaporized(), new Abducted(), new StarKo());
    }

    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.6f);

    /** A point {@code x} right, {@code y} up, {@code z} forward of the body's feet, in the way it faces. */
    private static Location local(ArmorStand body, double x, double y, double z) {
        Location feet = body.getLocation();
        Vector3f v = KillFx.facing(feet.getYaw()).transform(new Vector3f((float) -x, (float) y, (float) z));
        return feet.clone().add(v.x, v.y, v.z);
    }

    private static List<ItemStack> worn(ArmorStand body) {
        List<ItemStack> out = new ArrayList<>();
        EntityEquipment eq = body.getEquipment();
        if (eq == null) return out;
        out.add(eq.getHelmet());
        out.add(eq.getChestplate());
        out.add(eq.getLeggings());
        out.add(eq.getBoots());
        out.add(eq.getItemInMainHand());
        return out;
    }

    private static ItemDisplay itemDisplay(Location at, ItemStack item, ItemDisplay.ItemDisplayTransform mode, Transformation t) {
        return at.getWorld().spawn(AbstractDisplayBuilder.canonical(at), ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(item);
            d.setItemDisplayTransform(mode);
            d.setTransformation(t);
        });
    }

    // =====================================================================================================
    /** A guillotine builds itself around them; a drum roll, the blade drops, and their head rolls away. */
    static final class Guillotine extends AbstractKillEffect {
        private static final float NECK = 1.42f, TOP = 2.55f;

        Guillotine() {
            super("guillotine");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(body, at, velocity, 60, this::execute);
        }

        private void execute(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Quaternionf rot = KillFx.facing(feet.getYaw());
            KillFx.Rig frame = new KillFx.Rig()
                    .part(Material.DARK_OAK_PLANKS, -0.85f, 0, -0.12f, 0.2f, 2.9f, 0.24f)
                    .part(Material.DARK_OAK_PLANKS, 0.65f, 0, -0.12f, 0.2f, 2.9f, 0.24f)
                    .part(Material.DARK_OAK_PLANKS, -0.9f, 2.9f, -0.16f, 1.8f, 0.25f, 0.32f)
                    .part(Material.DARK_OAK_SLAB, -0.65f, NECK - 0.2f, -0.12f, 1.3f, 0.12f, 0.24f) // the neck board
                    .spawn(feet, rot);
            KillFx.Rig blade = new KillFx.Rig()
                    .part(Material.IRON_BLOCK, -0.65f, 0, -0.04f, 1.3f, 0.32f, 0.08f)
                    .part(Material.LIGHT_GRAY_CONCRETE, -0.65f, 0.32f, -0.06f, 1.3f, 0.12f, 0.12f)
                    .spawn(feet.clone().add(0, TOP, 0), rot);
            KillFx.sound(feet, Sound.BLOCK_WOOD_PLACE, 1.4f, 0.7f);
            double[] y = {TOP};
            int[] cutAt = {-1};
            Runnable cleanup = () -> {
                if (body.isValid()) body.remove();
                frame.remove();
                blade.remove();
            };
            KillFx.loop(w, age -> {
                if (age < 26) { // drum roll
                    if (age % 2 == 0) KillFx.sound(feet, Sound.BLOCK_NOTE_BLOCK_SNARE, 1.0f, 0.8f + age * 0.01f);
                    return true;
                }
                if (cutAt[0] < 0) {
                    y[0] = Math.max(NECK, y[0] - 0.45);
                    blade.place(feet.clone().add(0, y[0], 0), rot, 1f);
                    if (age == 26) KillFx.sound(feet, Sound.ITEM_TRIDENT_RETURN, 1.4f, 0.6f);
                    if (y[0] <= NECK) {
                        cutAt[0] = age;
                        chop(body);
                    }
                    return true;
                }
                int since = age - cutAt[0];
                if (since < 24 && body.isValid()) { // the neck bleeds
                    w.spawnParticle(Particle.DUST, feet.clone().add(0, NECK + 0.15, 0), 6, 0.08, 0.15, 0.08, 0, BLOOD);
                }
                if (since == 32) {
                    if (body.isValid()) {
                        w.spawnParticle(Particle.CLOUD, KillFx.chest(body), 15, 0.3, 0.6, 0.3, 0.03);
                        body.remove();
                    }
                    frame.shrinkAway(8);
                    blade.shrinkAway(8);
                    return false;
                }
                return true;
            }, cleanup);
        }

        private void chop(ArmorStand body) {
            Location neck = body.getLocation().add(0, NECK + 0.3, 0);
            EntityEquipment eq = body.getEquipment();
            ItemStack head = eq != null ? eq.getHelmet() : null;
            if (eq != null) eq.setHelmet(null);
            KillFx.sound(neck, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.6f, 0.6f);
            KillFx.sound(neck, Sound.BLOCK_ANVIL_PLACE, 1.2f, 1.6f);
            KillFx.sound(neck, Sound.ENTITY_SLIME_SQUISH, 1.4f, 0.7f);
            neck.getWorld().spawnParticle(Particle.DUST, neck, 50, 0.2, 0.2, 0.2, 0, BLOOD);
            // It rolls - a real head, block-sized, with physics.
            double a = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
            KillFx.looseHead(neck, head, new Vector(Math.cos(a) * 0.22, 0.3, Math.sin(a) * 0.22), 60);
        }
    }

    // =====================================================================================================
    /** They rattle, then collapse into a heap of bones with their skull on top. */
    static final class BonePile extends AbstractKillEffect {
        BonePile() {
            super("bonepile");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::slump);
            KillFx.afterLanding(body, at, velocity, 60, b -> KillFx.loop(b.getWorld(), age -> {
                if (!b.isValid()) return false;
                if (age < 10) { // the rattle
                    Location l = b.getLocation();
                    l.setYaw(l.getYaw() + (age % 2 == 0 ? 8 : -8));
                    b.teleport(l);
                    if (age % 3 == 0) KillFx.sound(l, Sound.ENTITY_SKELETON_AMBIENT, 1.0f, 1.2f);
                    return true;
                }
                collapse(b);
                return false;
            }, () -> {
                if (b.isValid()) b.remove();
            }));
        }

        private void collapse(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Location mid = KillFx.chest(body);
            body.remove();
            w.spawnParticle(Particle.BLOCK, mid, 80, 0.3, 0.7, 0.3, 0.05, Material.BONE_BLOCK.createBlockData());
            w.spawnParticle(Particle.CLOUD, feet.clone().add(0, 0.3, 0), 12, 0.4, 0.1, 0.4, 0.03);
            KillFx.sound(mid, Sound.ENTITY_SKELETON_DEATH, 1.4f, 0.9f);
            KillFx.sound(mid, Sound.BLOCK_BONE_BLOCK_BREAK, 1.6f, 0.8f);
            KillFx.sound(mid, Sound.BLOCK_BONE_BLOCK_FALL, 1.4f, 0.8f);
            KillFx.chunks(mid, 9, new Material[]{Material.BONE_BLOCK}, 0.18, 0.38, 0.12, 0.0, 0.2, 70);
            KillFx.items(mid, KillFx.stacks(Material.BONE, Material.BONE, Material.BONE, Material.BONE, Material.BONE,
                    Material.BONE_MEAL), 0.12, 78L, Material.BONE_BLOCK.createBlockData());
            ItemDisplay skull = itemDisplay(feet.clone().add(0, 0.55, 0), new ItemStack(Material.SKELETON_SKULL),
                    ItemDisplay.ItemDisplayTransform.FIXED,
                    new Transformation(new Vector3f(), new Quaternionf(KillFx.facing(feet.getYaw())).rotateZ((float) Math.toRadians(12)),
                            new Vector3f(0.75f), new Quaternionf()));
            Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> KillFx.shrinkOut(skull, 8), 72L);
        }
    }

    // =====================================================================================================
    /** A white flash and they're gone - just a glowing outline of them left hanging in the air, fading. */
    static final class Vaporized extends AbstractKillEffect {
        private static final int FADE_TICKS = 40;

        Vaporized() {
            super("vaporized");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            KillFx.afterLanding(body, at, velocity, 60, this::zap);
        }

        private void zap(ArmorStand body) {
            World w = body.getWorld();
            Location mid = KillFx.chest(body);
            // The outline, sampled once over the body's shape: head, torso, arms, legs.
            List<Location> outline = new ArrayList<>();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            double[][] boxes = { // x0, x1, y0, y1, z0, z1 in the body's frame
                    {-0.25, 0.25, 1.45, 1.95, -0.25, 0.25},
                    {-0.25, 0.25, 0.75, 1.45, -0.13, 0.13},
                    {-0.5, -0.25, 0.75, 1.45, -0.13, 0.13},
                    {0.25, 0.5, 0.75, 1.45, -0.13, 0.13},
                    {-0.25, 0.0, 0.0, 0.75, -0.13, 0.13},
                    {0.0, 0.25, 0.0, 0.75, -0.13, 0.13}};
            for (double[] b : boxes) {
                for (int i = 0; i < 26; i++) {
                    double x = r.nextDouble(b[0], b[1]), y = r.nextDouble(b[2], b[3]), z = r.nextDouble(b[4], b[5]);
                    switch (r.nextInt(3)) { // snap to a face, so it reads as a shell
                        case 0 -> x = r.nextBoolean() ? b[0] : b[1];
                        case 1 -> y = r.nextBoolean() ? b[2] : b[3];
                        default -> z = r.nextBoolean() ? b[4] : b[5];
                    }
                    outline.add(local(body, x, y, z));
                }
            }
            body.remove();
            w.spawnParticle(Particle.FLASH, mid, 2, 0, 0, 0, 0, Color.WHITE);
            w.spawnParticle(Particle.END_ROD, mid, 70, 0.3, 0.7, 0.3, 0.25);
            w.spawnParticle(Particle.ELECTRIC_SPARK, mid, 40, 0.4, 0.8, 0.4, 0.3);
            KillFx.sound(mid, Sound.BLOCK_BEACON_DEACTIVATE, 1.6f, 1.8f);
            KillFx.sound(mid, Sound.ENTITY_GENERIC_EXTINGUISH_FIRE, 1.4f, 0.6f);
            KillFx.sound(mid, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 1.2f, 1.2f);
            KillFx.loop(w, age -> {
                double fade = 1.0 - (double) age / FADE_TICKS;
                if (fade <= 0) {
                    for (int i = 0; i < outline.size(); i += 4) w.spawnParticle(Particle.WHITE_ASH, outline.get(i), 2, 0.05, 0.05, 0.05, 0);
                    return false;
                }
                int g = (int) (120 + 135 * fade);
                Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(g, g, 255), (float) (0.4 + 0.7 * fade));
                for (Location p : outline) {
                    if (r.nextDouble() > fade) continue;
                    w.spawnParticle(Particle.DUST, p.clone().add(0, age * 0.012, 0), 1, 0, 0, 0, 0, dust);
                }
                return true;
            });
        }
    }

    // =====================================================================================================
    /** A black hole opens over them and sucks the body in, spinning and stretching smaller, then collapses. */
    static final class BlackHole extends AbstractKillEffect {
        BlackHole() {
            super("blackhole");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::reach);
            KillFx.afterLanding(body, at, velocity, 60, this::open);
        }

        private void open(ArmorStand body) {
            World w = body.getWorld();
            Location centre = body.getLocation().add(0, 3.4, 0);
            KillFx.Rig hole = new KillFx.Rig()
                    .part(Material.BLACK_CONCRETE, -0.5f, -0.5f, -0.5f, 1, 1, 1, 0)
                    .part(Material.MAGENTA_STAINED_GLASS, -1.2f, -0.03f, -1.2f, 2.4f, 0.06f, 2.4f, 15)
                    .part(Material.PURPLE_STAINED_GLASS, -0.8f, -0.06f, -0.8f, 1.6f, 0.12f, 1.6f, 15)
                    .spawn(centre, new Quaternionf());
            body.setGravity(false);
            KillFx.sound(centre, Sound.BLOCK_END_PORTAL_SPAWN, 1.0f, 0.5f);
            KillFx.sound(centre, Sound.BLOCK_BEACON_ACTIVATE, 1.0f, 0.5f);
            double startDist = KillFx.chest(body).distance(centre);
            Runnable cleanup = () -> {
                hole.remove();
                if (body.isValid()) body.remove();
            };
            KillFx.loop(w, age -> {
                float grow = (float) Math.min(1.0, age / 10.0);
                Quaternionf spin = new Quaternionf().rotateZ((float) Math.toRadians(20)).rotateY(age * 0.35f);
                hole.place(centre, spin, Math.max(0.01f, grow));
                w.spawnParticle(Particle.PORTAL, centre, 10, 1.5, 1.5, 1.5, 1.2);
                if (age % 2 == 0) w.spawnParticle(Particle.REVERSE_PORTAL, centre, 4, 0.4, 0.4, 0.4, 0.02);
                if (age % 10 == 0) KillFx.sound(centre, Sound.BLOCK_BEACON_AMBIENT, 1.2f, 0.6f);
                if (age < 10) return true;
                if (body.isValid()) { // pulled in, spinning, shrinking as it goes
                    Location l = body.getLocation();
                    Vector pull = centre.toVector().subtract(KillFx.chest(body).toVector());
                    double dist = pull.length();
                    l.add(pull.multiply(Math.min(1.0, 0.06 + (age - 10) * 0.006)));
                    l.setYaw(l.getYaw() + 30);
                    body.teleport(l);
                    KillFx.scale(body, Math.max(0.07, dist / startDist));
                    if (dist < 0.4 || age > 80) {
                        body.remove();
                        KillFx.sound(centre, Sound.ENTITY_ENDERMAN_TELEPORT, 1.4f, 0.4f);
                    }
                    return true;
                }
                // Collapse.
                hole.shrinkAway(4);
                w.spawnParticle(Particle.FLASH, centre, 1, 0, 0, 0, 0, Color.fromRGB(180, 60, 255));
                w.spawnParticle(Particle.REVERSE_PORTAL, centre, 80, 0.3, 0.3, 0.3, 0.3);
                KillFx.sound(centre, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.8f);
                KillFx.sound(centre, Sound.BLOCK_BEACON_DEACTIVATE, 1.4f, 0.5f);
                return false;
            }, cleanup);
        }
    }

    // =====================================================================================================
    /** A UFO flies in, beams the body up, and zooms off with it. */
    static final class Abducted extends AbstractKillEffect {
        Abducted() {
            super("abducted");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::reach);
            KillFx.afterLanding(body, at, velocity, 60, this::abduct);
        }

        private void abduct(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Location hover = feet.clone().add(0, 8, 0);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            double a = r.nextDouble(0, Math.PI * 2);
            Location from = hover.clone().add(Math.cos(a) * 18, 12, Math.sin(a) * 18);
            // The boss-mode UFO model (Hero4Pack items/killeffect_ufo.json), shown the way it was built to be: as a head.
            ItemStack model = new ItemStack(Material.STICK);
            model.setData(DataComponentTypes.ITEM_MODEL, Key.key("minecraft", "killeffect_ufo"));
            ItemDisplay ufo = itemDisplay(from, model, ItemDisplay.ItemDisplayTransform.HEAD,
                    new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(1f), new Quaternionf()));
            ufo.setTeleportDuration(1);
            ufo.setBrightness(new Display.Brightness(15, 15));
            KillFx.sound(feet, Sound.BLOCK_BEACON_POWER_SELECT, 1.6f, 0.6f);
            Particle.DustOptions beam = new Particle.DustOptions(Color.fromRGB(140, 255, 140), 1.3f);
            int arrive = 22, beamUp = 46;
            Location[] away = {null};
            Runnable cleanup = () -> {
                if (ufo.isValid()) ufo.remove();
                if (body.isValid()) body.remove();
            };
            KillFx.loop(w, age -> {
                if (!ufo.isValid()) {
                    cleanup.run();
                    return false;
                }
                Quaternionf spin = new Quaternionf().rotateY(age * 0.25f);
                Location pos;
                if (age <= arrive) { // fly in, easing out
                    double t = 1 - Math.pow(1 - age / (double) arrive, 3);
                    pos = from.clone().add(hover.toVector().subtract(from.toVector()).multiply(t));
                    if (age == arrive) {
                        KillFx.sound(hover, Sound.BLOCK_BEACON_ACTIVATE, 1.6f, 1.4f);
                        if (body.isValid()) body.setGravity(false);
                    }
                } else if (body.isValid()) { // the beam
                    pos = hover.clone().add(0, Math.sin(age * 0.2) * 0.1, 0);
                    double t = Math.min(1, (age - arrive) / (double) beamUp);
                    Location l = feet.clone().add(0, t * 6.5, 0);
                    l.setYaw(body.getLocation().getYaw() + 12);
                    body.teleport(l);
                    for (double y = 0; y < 7.8; y += 0.5) {
                        double rad = 0.4 + (7.8 - y) * 0.1;
                        double b = r.nextDouble(0, Math.PI * 2);
                        w.spawnParticle(Particle.DUST, feet.clone().add(Math.cos(b) * rad, y, Math.sin(b) * rad), 1, 0, 0, 0, 0, beam);
                    }
                    if (age % 3 == 0) w.spawnParticle(Particle.END_ROD, feet.clone().add(0, r.nextDouble(0, 7), 0), 1, 0.4, 0, 0.4, 0.02);
                    if (age % 12 == 0) KillFx.sound(hover, Sound.BLOCK_BEACON_AMBIENT, 1.6f, 1.6f);
                    if (t >= 1) {
                        body.remove();
                        KillFx.sound(hover, Sound.ENTITY_ENDERMAN_TELEPORT, 1.4f, 1.6f);
                        KillFx.sound(hover, Sound.BLOCK_NOTE_BLOCK_PLING, 1.4f, 2.0f);
                        away[0] = hover.clone();
                    }
                } else { // zoom off
                    if (away[0] == null) away[0] = hover.clone();
                    int since = (int) Math.round(away[0].distance(hover));
                    away[0].add(Math.cos(a + Math.PI) * (0.4 + since * 0.08), 0.25 + since * 0.04, Math.sin(a + Math.PI) * (0.4 + since * 0.08));
                    pos = away[0];
                    if (pos.distance(hover) > 45) {
                        ufo.remove();
                        return false;
                    }
                }
                ufo.teleport(AbstractDisplayBuilder.canonical(pos));
                ufo.setInterpolationDelay(0);
                ufo.setInterpolationDuration(1);
                ufo.setTransformation(new Transformation(new Vector3f(), spin, new Vector3f(1f), new Quaternionf()));
                if (age >= 200) {
                    cleanup.run();
                    return false;
                }
                return true;
            }, cleanup);
        }
    }

    // =====================================================================================================
    /** They puff up bigger and bigger, wobbling, then POP into confetti, their gear flying off. */
    static final class GrowAndPop extends AbstractKillEffect {
        private static final int GROW = 36;

        GrowAndPop() {
            super("growpop");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, as -> {
                as.setRightArmPose(new EulerAngle(0, 0, Math.toRadians(80)));  // arms out, puffed up
                as.setLeftArmPose(new EulerAngle(0, 0, Math.toRadians(-80)));
                as.setRightLegPose(new EulerAngle(0, 0, Math.toRadians(20)));
                as.setLeftLegPose(new EulerAngle(0, 0, Math.toRadians(-20)));
                as.setHeadPose(new EulerAngle(Math.toRadians(-15), 0, 0));
            });
            KillFx.afterLanding(body, at, velocity, 60, b -> {
                float yaw0 = b.getLocation().getYaw();
                KillFx.loop(b.getWorld(), age -> {
                    if (!b.isValid()) return false;
                    double t = age / (double) GROW;
                    if (age <= GROW) {
                        KillFx.scale(b, 1 + 2.3 * t * t);
                        Location l = b.getLocation();
                        l.setYaw(yaw0 + (float) (Math.sin(age * 0.9) * 10 * t));
                        b.teleport(l);
                        if (age % 4 == 0) KillFx.sound(l, Sound.ENTITY_PUFFER_FISH_BLOW_UP, 1.2f, (float) (0.6 + t));
                        return true;
                    }
                    pop(b);
                    return false;
                }, () -> {
                    if (b.isValid()) b.remove();
                });
            });
        }

        private void pop(ArmorStand body) {
            World w = body.getWorld();
            Location mid = body.getLocation().add(0, 2.4, 0);
            List<ItemStack> gear = worn(body);
            body.remove();
            w.spawnParticle(Particle.FLASH, mid, 1, 0, 0, 0, 0, Color.WHITE);
            w.spawnParticle(Particle.EXPLOSION, mid, 3, 0.6, 0.6, 0.6, 0);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            for (int i = 0; i < 160; i++) { // confetti
                Color c = Color.fromRGB(r.nextInt(80, 256), r.nextInt(80, 256), r.nextInt(80, 256));
                w.spawnParticle(Particle.DUST, mid.clone().add(r.nextGaussian() * 1.2, r.nextGaussian() * 1.2, r.nextGaussian() * 1.2),
                        1, 0, 0, 0, 0, new Particle.DustOptions(c, 1.3f));
            }
            KillFx.sound(mid, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 1.7f);
            KillFx.sound(mid, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 1.6f, 1.0f);
            KillFx.sound(mid, Sound.ENTITY_CHICKEN_EGG, 1.4f, 0.6f);
            KillFx.items(mid, gear, 0.6, 40L, null);
        }
    }

    // =====================================================================================================
    /** The classic: they're launched off into the distance, spinning, and twinkle out as a star. Ding! */
    static final class StarKo extends AbstractKillEffect {
        private static final int FLIGHT = 28;

        StarKo() {
            super("starko");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            body.setGravity(false);
            World w = at.getWorld();
            Vector flat = velocity.clone().setY(0);
            if (flat.lengthSquared() < 0.01) {
                double a = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
                flat = new Vector(Math.cos(a), 0, Math.sin(a));
            }
            Vector dir = flat.normalize().multiply(0.8).setY(0.6).normalize();
            Location origin = at.clone();
            KillFx.sound(origin, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.6f, 0.8f);
            KillFx.sound(origin, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.6f, 0.8f);
            KillFx.sound(origin, Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 1.6f);
            Vector d = dir;
            KillFx.loop(w, age -> {
                if (!body.isValid()) return false;
                Location l = body.getLocation().add(d.clone().multiply(1.5));
                l.setYaw(l.getYaw() + 45);
                body.teleport(l);
                w.spawnParticle(Particle.CLOUD, KillFx.chest(body), 2, 0.2, 0.2, 0.2, 0.01, null, true);
                w.spawnParticle(Particle.FIREWORK, KillFx.chest(body), 2, 0.2, 0.2, 0.2, 0.02, null, true);
                if (age < FLIGHT) return true;
                Location star = KillFx.chest(body);
                body.remove();
                twinkle(star, d);
                KillFx.sound(origin, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 2.0f, 2.0f);
                KillFx.sound(origin, Sound.BLOCK_NOTE_BLOCK_CHIME, 2.0f, 2.0f);
                KillFx.sound(origin, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.6f, 2.0f);
                return false;
            }, () -> {
                if (body.isValid()) body.remove();
            });
        }

        /** A five-pointed star, facing back the way they came. */
        private static void twinkle(Location at, Vector dir) {
            World w = at.getWorld();
            Vector right = new Vector(-dir.getZ(), 0, dir.getX());
            if (right.lengthSquared() < 1.0E-6) right = new Vector(1, 0, 0);
            right.normalize();
            Vector up = new Vector(0, 1, 0);
            Particle.DustOptions gold = new Particle.DustOptions(Color.fromRGB(255, 225, 60), 2.4f);
            List<Location> points = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                double ang = Math.PI / 2 + i * Math.PI / 5;
                double rad = i % 2 == 0 ? 2.2 : 0.9;
                points.add(at.clone().add(right.clone().multiply(Math.cos(ang) * rad)).add(up.clone().multiply(Math.sin(ang) * rad)));
            }
            // Redrawn every other tick (dust lingers longer than that, so the outline stays solid), ~6 points an edge.
            KillFx.loop(w, age -> {
                if (age % 2 == 1) {
                    for (int i = 0; i < points.size(); i++) {
                        Location a = points.get(i), b = points.get((i + 1) % points.size());
                        Vector seg = b.toVector().subtract(a.toVector());
                        for (double s = 0; s < 1; s += 0.17) {
                            w.spawnParticle(Particle.DUST, a.clone().add(seg.clone().multiply(s)), 1, 0, 0, 0, 0, gold, true);
                        }
                    }
                    w.spawnParticle(Particle.FIREWORK, at, 2, 0.6, 0.6, 0.6, 0.05, null, true);
                }
                if (age == 1) w.spawnParticle(Particle.END_ROD, at, 30, 0.4, 0.4, 0.4, 0.25, null, true);
                return age < 16;
            });
        }
    }
}
