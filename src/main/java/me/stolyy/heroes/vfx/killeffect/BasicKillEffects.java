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
        return List.of(new Anvil(), new Vaporized(),
                new Abducted(), new ShrinkRay(), new Shark(), new StarKo());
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
    /** An anvil drops out of the sky and flattens them into a pancake, with stars spinning over it. */
    static final class Anvil extends AbstractKillEffect {
        Anvil() {
            super("anvil", "Anvil");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, as -> {
                KillFx.stiff(as);
                as.setHeadPose(new EulerAngle(Math.toRadians(-60), 0, 0)); // looking up at it
            });
            KillFx.afterLanding(body, at, velocity, 60, this::drop);
        }

        private void drop(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Quaternionf rot = KillFx.facing(feet.getYaw());
            KillFx.Rig anvil = new KillFx.Rig().part(Material.ANVIL, -0.5f, 0, -0.5f, 1, 1, 1).spawn(feet.clone().add(0, 14, 0), rot);
            KillFx.sound(feet, Sound.ENTITY_ARROW_SHOOT, 1.2f, 0.5f); // the whistle on the way down
            double[] y = {14}, vy = {0};
            ItemDisplay[] cake = new ItemDisplay[2];
            int[] landedAt = {-1};
            Runnable cleanup = () -> {
                anvil.remove();
                if (body.isValid()) body.remove();
                for (ItemDisplay d : cake) if (d != null && d.isValid()) d.remove();
            };
            KillFx.loop(w, age -> {
                if (landedAt[0] < 0) {
                    vy[0] += 0.09;
                    y[0] = Math.max(0, y[0] - vy[0]);
                    anvil.place(feet.clone().add(0, y[0], 0), rot, 1f);
                    if (body.isValid() && y[0] <= 1.9) squash(body, cake);
                    if (y[0] <= 0) {
                        landedAt[0] = age;
                        w.spawnParticle(Particle.BLOCK, feet.clone().add(0, 0.1, 0), 50, 0.6, 0.1, 0.6, 0, Material.STONE.createBlockData());
                        KillFx.sound(feet, Sound.BLOCK_ANVIL_LAND, 1.6f, 0.7f);
                    }
                    if (age >= 80) {
                        cleanup.run();
                        return false;
                    }
                    return true;
                }
                int since = age - landedAt[0];
                if (since < 30 && since % 2 == 0) { // dizzy stars over the pancake
                    double a = since * 0.5;
                    for (int k = 0; k < 3; k++) {
                        double b = a + k * Math.PI * 2 / 3;
                        w.spawnParticle(Particle.WAX_OFF, feet.clone().add(Math.cos(b) * 0.8, 1.3, Math.sin(b) * 0.8), 1, 0, 0, 0, 0);
                    }
                }
                if (since == 34) {
                    anvil.shrinkAway(6);
                    for (ItemDisplay d : cake) if (d != null) KillFx.shrinkOut(d, 6);
                    return false;
                }
                return true;
            }, cleanup);
        }

        /** The body's gone; what's left is a flat pancake of their head and chest under the anvil. */
        private void squash(ArmorStand body, ItemDisplay[] cake) {
            Location feet = body.getLocation();
            EntityEquipment eq = body.getEquipment();
            ItemStack head = eq != null ? eq.getHelmet() : null;
            ItemStack chest = eq != null ? eq.getChestplate() : null;
            body.remove();
            Quaternionf yaw = KillFx.facing(feet.getYaw());
            if (chest != null && !chest.getType().isAir()) {
                cake[0] = itemDisplay(feet.clone().add(0, 0.03, 0), chest, ItemDisplay.ItemDisplayTransform.FIXED,
                        new Transformation(new Vector3f(), new Quaternionf(yaw).rotateX((float) Math.toRadians(-90)), new Vector3f(1.5f, 1.5f, 1.5f), new Quaternionf()));
            }
            if (head != null && !head.getType().isAir()) {
                cake[1] = itemDisplay(feet.clone().add(0, 0.1, 0), head, ItemDisplay.ItemDisplayTransform.HEAD,
                        new Transformation(new Vector3f(), yaw, new Vector3f(1.3f, 0.18f, 1.3f), new Quaternionf()));
            }
            World w = feet.getWorld();
            w.spawnParticle(Particle.DUST, feet.clone().add(0, 0.3, 0), 40, 0.6, 0.1, 0.6, 0, BLOOD);
            w.spawnParticle(Particle.CLOUD, feet.clone().add(0, 0.3, 0), 20, 0.6, 0.1, 0.6, 0.08);
            KillFx.sound(feet, Sound.BLOCK_ANVIL_LAND, 2.0f, 0.5f);
            KillFx.sound(feet, Sound.ENTITY_SLIME_SQUISH, 1.5f, 0.6f);
            KillFx.sound(feet, Sound.ENTITY_ITEM_BREAK, 1.0f, 0.7f);
        }
    }

    // =====================================================================================================
    /** A guillotine builds itself around them; a drum roll, the blade drops, and their head rolls away. */
    static final class Guillotine extends AbstractKillEffect {
        private static final float NECK = 1.42f, TOP = 2.55f;

        Guillotine() {
            super("guillotine", "Guillotine");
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
            super("bonepile", "Bone Pile");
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
            super("vaporized", "Vaporized");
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
            super("blackhole", "Black Hole");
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
            super("abducted", "Abducted");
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
    /** Pew - a shrink ray zaps them and they shrink down to almost nothing, squeak, hop twice and pop. */
    static final class ShrinkRay extends AbstractKillEffect {
        ShrinkRay() {
            super("shrinkray", "Shrink Ray");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            KillFx.afterLanding(body, at, velocity, 60, this::zap);
        }

        private void zap(ArmorStand body) {
            World w = body.getWorld();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            double a = r.nextDouble(0, Math.PI * 2);
            Location chest = KillFx.chest(body);
            Location gun = chest.clone().add(Math.cos(a) * 9, 0.4, Math.sin(a) * 9);
            Particle.DustOptions ray = new Particle.DustOptions(Color.fromRGB(90, 255, 120), 1.2f);
            KillFx.sound(chest, Sound.ENTITY_SHULKER_SHOOT, 1.6f, 2.0f);
            KillFx.sound(chest, Sound.BLOCK_BEACON_POWER_SELECT, 1.2f, 2.0f);
            int shrink = 30;
            KillFx.loop(w, age -> {
                if (!body.isValid()) return false;
                Location c = KillFx.chest(body);
                if (age <= 5) { // the zap
                    Vector d = c.toVector().subtract(gun.toVector());
                    double len = d.length();
                    d.normalize();
                    for (double s = 0; s < len; s += 0.35) w.spawnParticle(Particle.DUST, gun.clone().add(d.clone().multiply(s)), 1, 0, 0, 0, 0, ray);
                    w.spawnParticle(Particle.HAPPY_VILLAGER, c, 4, 0.3, 0.5, 0.3, 0);
                }
                if (age <= shrink) {
                    double t = age / (double) shrink;
                    KillFx.scale(body, 1 - 0.9 * (t * t));
                    if (age % 3 == 0) KillFx.sound(c, Sound.BLOCK_NOTE_BLOCK_BIT, 1.0f, (float) (0.6 + t * 1.4));
                    return true;
                }
                int since = age - shrink;
                if (since == 4 || since == 14) { // tiny hops
                    body.setVelocity(new Vector(0, 0.32, 0));
                    KillFx.sound(c, Sound.ENTITY_BAT_AMBIENT, 1.0f, 2.0f);
                }
                if (since >= 26) {
                    w.spawnParticle(Particle.CLOUD, body.getLocation().add(0, 0.1, 0), 6, 0.05, 0.05, 0.05, 0.02);
                    KillFx.sound(body.getLocation(), Sound.ENTITY_CHICKEN_EGG, 1.2f, 2.0f);
                    body.remove();
                    return false;
                }
                return true;
            }, () -> {
                if (body.isValid()) body.remove();
            });
        }
    }

    // =====================================================================================================
    /** They puff up bigger and bigger, wobbling, then POP into confetti, their gear flying off. */
    static final class GrowAndPop extends AbstractKillEffect {
        private static final int GROW = 36;

        GrowAndPop() {
            super("growpop", "Grow and Pop");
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
    /** A fin circles them through the ground (dun... dun...), then a shark bursts up and swallows them whole. */
    static final class Shark extends AbstractKillEffect {
        private static final int CIRCLE = 40, RISE = 16, HANG = 3, FLIP = 12;
        /** Nose distance ahead of the model's middle, as a fraction of its scale (model z -0.2 vs centre 8). */
        private static final double NOSE = 0.51;
        /** The open mouth sits this far toward the belly from the shark's axis (model y 1.7, centred, x scale). */
        private static final double MOUTH_OFFSET = 1.8 / 16 * 7.0;
        /** Where its middle ends up over their feet at the top of the breach: tail clear of the ground. */
        private static final double PEAK_CENTRE = 3.8;
        private static final int[] DUN = {1, 12, 20, 26, 31, 34, 37, 39};

        Shark() {
            super("shark", "Shark");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, as -> {
                KillFx.stiff(as);
                as.setHeadPose(new EulerAngle(Math.toRadians(35), 0, 0)); // watching the fin
            });
            KillFx.afterLanding(body, at, velocity, 60, this::hunt);
        }

        private void hunt(ArmorStand body) {
            World w = body.getWorld();
            Location feet = body.getLocation();
            Vector face = feet.getDirection().setY(0);
            if (face.lengthSquared() < 1.0E-6) face = new Vector(0, 0, 1);
            face.normalize();
            ItemDisplay fin = finDisplay(feet);
            ItemDisplay[] shark = {null};
            Location[] pos = {feet.clone()};
            boolean[] dove = {false};
            Vector f = face;
            Runnable cleanup = () -> {
                if (fin.isValid()) fin.remove();
                if (shark[0] != null && shark[0].isValid()) shark[0].remove();
                if (body.isValid()) body.remove();
            };
            KillFx.loop(w, age -> {
                if (age <= CIRCLE) { // the fin, circling closer
                    for (int d = 0; d < DUN.length; d++) {
                        if (DUN[d] == age) KillFx.sound(feet, Sound.BLOCK_NOTE_BLOCK_BASS, 1.6f, d % 2 == 0 ? 0.6f : 0.65f);
                    }
                    double radius = 6.5 - 3.0 * (age / (double) CIRCLE);
                    double ang = age * 0.17;
                    Location p = feet.clone().add(Math.cos(ang) * radius, 0, Math.sin(ang) * radius);
                    Vector tangent = new Vector(-Math.sin(ang), 0, Math.cos(ang));
                    aimFin(fin, p, tangent);
                    w.spawnParticle(Particle.SPLASH, p.clone().add(0, 0.1, 0), 10, 0.5, 0.05, 0.5, 0);
                    if (age % 2 == 0) w.spawnParticle(Particle.BUBBLE_POP, p.clone().add(0, 0.1, 0), 4, 0.4, 0.05, 0.4, 0);
                    if (age == CIRCLE) {
                        fin.remove();
                        shark[0] = greatWhite(feet.clone().add(0, -9, 0), true);
                        splash(feet);
                    }
                    return true;
                }
                int t = age - CIRCLE;
                Vector up = new Vector(0, 1, 0);
                if (t <= RISE) { // the breach: straight up under them, mouth first - they go in feet first
                    double k = t / (double) RISE;
                    double ease = 1 - Math.pow(1 - k, 2.2); // bursts up, slowing near the top
                    double centreY = feet.getY() - 9 + (PEAK_CENTRE + 9) * ease;
                    // line the mouth (on the belly side, just behind the nose) up under them
                    Vector belly = belly(up, f);
                    Location p = new Location(w, feet.getX(), centreY, feet.getZ()).subtract(belly.clone().multiply(MOUTH_OFFSET));
                    aim(shark[0], p, up, f);
                    pos[0] = p;
                    double noseY = centreY + NOSE * SHARK_SCALE;
                    if (body.isValid() && noseY > feet.getY() && noseY < feet.getY() + 2.4 && t % 2 == 0) {
                        KillFx.sound(feet, Sound.ENTITY_GENERIC_EAT, 1.4f, 0.6f);
                    }
                    if (body.isValid() && noseY >= feet.getY() + 2.3) { // past the top of their head: CHOMP
                        Location c = KillFx.chest(body);
                        body.remove();
                        if (shark[0] != null && shark[0].isValid()) shark[0].setItemStack(SHARK_CLOSED);
                        w.spawnParticle(Particle.DUST, c.clone().add(0, 1.4, 0), 60, 0.5, 0.4, 0.5, 0, BLOOD);
                        KillFx.sound(c, Sound.ENTITY_RAVAGER_ATTACK, 2.0f, 0.6f);
                        KillFx.sound(c, Sound.ENTITY_EVOKER_FANGS_ATTACK, 1.8f, 0.6f);
                        KillFx.sound(c, Sound.ENTITY_PLAYER_BURP, 1.2f, 0.6f);
                    }
                    if (t % 2 == 0) w.spawnParticle(Particle.FALLING_WATER, p, 16, 0.9, 2.0, 0.9, 0);
                    w.spawnParticle(Particle.SPLASH, feet.clone().add(0, 0.2, 0), 25, 1.0, 0.2, 1.0, 0.3);
                    return true;
                }
                int d = t - RISE;
                if (d <= HANG) return true; // a beat at the top
                d -= HANG;
                // it tips over forwards and dives back down into the ground
                double theta = Math.min(1, d / (double) FLIP) * Math.toRadians(165);
                Vector dir = up.clone().multiply(Math.cos(theta)).add(f.clone().multiply(Math.sin(theta)));
                double speed = d <= FLIP ? 0.35 : 0.35 + (d - FLIP) * 0.12;
                Location p = pos[0].clone().add(dir.clone().multiply(speed));
                aim(shark[0], p, dir, f);
                pos[0] = p;
                if (d % 2 == 0) w.spawnParticle(Particle.FALLING_WATER, p, 10, 1.0, 1.0, 1.0, 0);
                double noseY = p.getY() + dir.getY() * NOSE * SHARK_SCALE;
                if (!dove[0] && dir.getY() < 0 && noseY <= feet.getY()) { // nose hits the ground: SPLASH
                    dove[0] = true;
                    splash(p.clone().add(dir.clone().multiply(NOSE * SHARK_SCALE)).add(0, feet.getY() - noseY, 0));
                }
                if (p.getY() + (1 - NOSE) * SHARK_SCALE < feet.getY() - 0.5 || d > FLIP + 30) { // all the way under
                    cleanup.run();
                    return false;
                }
                return true;
            }, cleanup);
        }

        /** The shark's belly side when it points along {@code dir} (model -Y, turned the same way). */
        private static Vector belly(Vector dir, Vector f) {
            Vector3f b = sharkTurn(dir, f).transform(new Vector3f(0, -1, 0));
            return new Vector(b.x, b.y, b.z);
        }

        private static void splash(Location at) {
            World w = at.getWorld();
            Location l = at.clone().add(0, 0.2, 0);
            w.spawnParticle(Particle.SPLASH, l, 120, 0.9, 0.3, 0.9, 0.3);
            w.spawnParticle(Particle.BUBBLE_POP, l, 30, 0.8, 0.2, 0.8, 0.05);
            w.spawnParticle(Particle.FALLING_WATER, l.clone().add(0, 1.5, 0), 40, 0.8, 0.8, 0.8, 0);
            KillFx.sound(l, Sound.ENTITY_GENERIC_SPLASH, 1.6f, 0.8f);
            KillFx.sound(l, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1.4f, 1.0f);
        }

        private static final ItemStack SHARK_OPEN = sharkItem("killeffect_greatwhite_open");
        private static final ItemStack SHARK_CLOSED = sharkItem("killeffect_greatwhite_closed");
        /** The great white is 16px nose to tail: this makes it ~7 blocks long and ~2.6 tall - well over a player. */
        private static final float SHARK_SCALE = 7.0f;
        private static final ItemStack FIN = sharkItem("killeffect_greatwhite_fin");

        private static ItemStack sharkItem(String key) {
            ItemStack item = new ItemStack(Material.STICK);
            item.setData(DataComponentTypes.ITEM_MODEL, Key.key("minecraft", key));
            return item;
        }

        /**
         * The great white model (Hero4Pack {@code killeffect/greatwhite_open|closed}). Its nose is model -Z, which the
         * display's NONE-mode flip turns to +Z - so the plugin's usual aim (+Z to the direction) has it nose-first.
         */
        private static ItemDisplay greatWhite(Location at, boolean open) {
            return at.getWorld().spawn(AbstractDisplayBuilder.canonical(at), ItemDisplay.class, d -> {
                KillFx.tag(d);
                d.setItemStack(open ? SHARK_OPEN : SHARK_CLOSED);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setTeleportDuration(1);
                d.setTransformationMatrix(sharkMatrix(new Vector(0, 1, 0), new Vector(0, 0, 1)));
            });
        }

        /**
         * Nose along {@code dir}, which always lies in the upright plane through {@code f}: a fixed heading plus a
         * pitch. (A general "point at" turn picks the roll arbitrarily near straight up/down - the shark flipped
         * about as it dove.) The model's nose is +Z once drawn, its back +Y.
         */
        private static Quaternionf sharkTurn(Vector dir, Vector f) {
            Vector d = dir.clone().normalize();
            float elev = (float) Math.asin(Math.max(-1, Math.min(1, d.getY())));
            float yaw = (float) Math.atan2(f.getX(), f.getZ());
            return new Quaternionf().rotationY(yaw).rotateX(-elev);
        }

        private static Matrix4f sharkMatrix(Vector dir, Vector f) {
            return new Matrix4f().rotate(sharkTurn(dir, f))
                    .scale(SHARK_SCALE).translate(0, 4.5f / 16f, 0);
        }

        /** The fin alone, at the shark's scale. Its root (model y 4.1, z 7.2) sits at the display origin. */
        private static ItemDisplay finDisplay(Location at) {
            return at.getWorld().spawn(AbstractDisplayBuilder.canonical(at), ItemDisplay.class, d -> {
                KillFx.tag(d);
                d.setItemStack(FIN);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setTeleportDuration(1);
                d.setTransformationMatrix(finMatrix(new Vector(0, 0, 1)));
            });
        }

        private static Matrix4f finMatrix(Vector dir) {
            return new Matrix4f().rotate(AbstractDisplayBuilder.calculateRotation(dir))
                    .scale(SHARK_SCALE).translate(0, 3.9f / 16f, -0.8f / 16f);
        }

        private static void aimFin(ItemDisplay fin, Location at, Vector dir) {
            if (!fin.isValid()) return;
            fin.teleport(AbstractDisplayBuilder.canonical(at.clone().subtract(0, 0.15, 0))); // root just under the ground
            fin.setInterpolationDelay(0);
            fin.setInterpolationDuration(1);
            fin.setTransformationMatrix(finMatrix(dir));
        }

        private static void aim(ItemDisplay shark, Location at, Vector dir, Vector f) {
            if (shark == null || !shark.isValid()) return;
            shark.teleport(AbstractDisplayBuilder.canonical(at));
            shark.setInterpolationDelay(0);
            shark.setInterpolationDuration(1);
            shark.setTransformationMatrix(sharkMatrix(dir, f));
        }
    }

    // =====================================================================================================
    /** The classic: they're launched off into the distance, spinning, and twinkle out as a star. Ding! */
    static final class StarKo extends AbstractKillEffect {
        private static final int FLIGHT = 28;

        StarKo() {
            super("starko", "Star KO");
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
