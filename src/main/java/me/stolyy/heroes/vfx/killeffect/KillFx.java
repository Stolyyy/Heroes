package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/** Shared pieces for kill effects: the body, ice/gut chunks with physics, item bursts, cleanup. */
final class KillFx {
    static final NamespacedKey TAG = new NamespacedKey("heroes", "kill_effect");

    private KillFx() {}

    static void tag(Entity e) {
        e.setPersistent(false);
        e.getPersistentDataContainer().set(TAG, PersistentDataType.BYTE, (byte) 1);
    }

    // ------------------------------------------------------------------ the body

    /** The victim's body: an armor stand in their head, armor and held items, with gravity. {@code pose} sets limbs. */
    static ArmorStand body(LivingEntity victim, Location at, Consumer<ArmorStand> pose) {
        Location spawn = at.clone();
        spawn.setPitch(0);
        return at.getWorld().spawn(spawn, ArmorStand.class, as -> {
            tag(as);
            as.setInvulnerable(true);
            as.setSilent(true);
            as.setGravity(true);
            as.setArms(true);
            as.setBasePlate(false);
            as.setCollidable(false);
            as.setCanPickupItems(false);
            as.setDisabledSlots(EquipmentSlot.values());
            dress(as, victim);
            pose.accept(as);
        });
    }

    /** Arms up to shield the face, head thrown back. */
    static void flinch(ArmorStand as) {
        as.setHeadPose(new EulerAngle(Math.toRadians(-20), Math.toRadians(8), 0));
        as.setBodyPose(new EulerAngle(Math.toRadians(-6), 0, 0));
        as.setRightArmPose(new EulerAngle(Math.toRadians(-110), Math.toRadians(-20), Math.toRadians(15)));
        as.setLeftArmPose(new EulerAngle(Math.toRadians(-95), Math.toRadians(25), Math.toRadians(-20)));
        as.setRightLegPose(new EulerAngle(Math.toRadians(12), 0, Math.toRadians(6)));
        as.setLeftLegPose(new EulerAngle(Math.toRadians(-10), 0, Math.toRadians(-6)));
    }

    /** Arms pinned to the sides, head down. */
    static void stiff(ArmorStand as) {
        as.setHeadPose(new EulerAngle(Math.toRadians(15), 0, 0));
        as.setRightArmPose(new EulerAngle(0, 0, Math.toRadians(4)));
        as.setLeftArmPose(new EulerAngle(0, 0, Math.toRadians(-4)));
        as.setRightLegPose(new EulerAngle(0, 0, 0));
        as.setLeftLegPose(new EulerAngle(0, 0, 0));
    }

    /** Arms flung up and out, head back - reaching for help. */
    static void reach(ArmorStand as) {
        as.setHeadPose(new EulerAngle(Math.toRadians(-30), 0, 0));
        as.setRightArmPose(new EulerAngle(Math.toRadians(-160), 0, Math.toRadians(20)));
        as.setLeftArmPose(new EulerAngle(Math.toRadians(-150), 0, Math.toRadians(-25)));
        as.setRightLegPose(new EulerAngle(Math.toRadians(-8), 0, Math.toRadians(5)));
        as.setLeftLegPose(new EulerAngle(Math.toRadians(10), 0, Math.toRadians(-5)));
    }

    /** Hunched over, arms hanging - burning down. */
    static void slump(ArmorStand as) {
        as.setHeadPose(new EulerAngle(Math.toRadians(35), 0, 0));
        as.setBodyPose(new EulerAngle(Math.toRadians(12), 0, 0));
        as.setRightArmPose(new EulerAngle(Math.toRadians(-25), 0, Math.toRadians(10)));
        as.setLeftArmPose(new EulerAngle(Math.toRadians(-20), 0, Math.toRadians(-10)));
        as.setRightLegPose(new EulerAngle(Math.toRadians(-15), 0, Math.toRadians(4)));
        as.setLeftLegPose(new EulerAngle(Math.toRadians(8), 0, Math.toRadians(-4)));
    }

    static boolean onSolid(Location feet) {
        return feet.clone().subtract(0, 0.15, 0).getBlock().getType().isSolid();
    }

    static Location chest(Entity e) {
        return e.getLocation().add(0, 1.1, 0);
    }

    /** While a preview plays: the gear the body wears instead of the victim's (helmet, chest, legs, boots, hands). */
    static ItemStack[] previewGear;

    /** While an effect starts: whose effect it is (the killer, or the player previewing it), or null. */
    static org.bukkit.entity.Player owner;

    /** The owner's equipped skin id for {@code hero} (so hero effects use their skin's models), else "default". */
    static String ownerSkin(String hero) {
        if (owner == null) return "default";
        var skin = me.stolyy.heroes.vfx.cosmetic.CosmeticManager.resolveEffectiveSkin(owner, hero);
        return skin == null ? "default" : skin.getId();
    }

    /** While a preview plays: the hero (config key) whose gear the body wears, or null. */
    static String previewHero;

    /** Puts the victim's look (or the preview hero's) onto {@code as}: head, armor, held items. */
    static void dress(LivingEntity as, LivingEntity victim) {
        EntityEquipment from = victim.getEquipment();
        EntityEquipment to = as.getEquipment();
        if (to == null) return;
        if (previewGear != null) {
            to.setHelmet(copy(previewGear[0]));
            to.setChestplate(copy(previewGear[1]));
            to.setLeggings(copy(previewGear[2]));
            to.setBoots(copy(previewGear[3]));
            to.setItemInMainHand(copy(previewGear[4]));
            to.setItemInOffHand(copy(previewGear[5]));
            return;
        }
        ItemStack helmet = from != null ? from.getHelmet() : null;
        if (helmet == null || helmet.getType().isAir()) helmet = head(victim);
        to.setHelmet(helmet.clone());
        if (from == null) return;
        to.setChestplate(copy(from.getChestplate()));
        to.setLeggings(copy(from.getLeggings()));
        to.setBoots(copy(from.getBoots()));
        to.setItemInMainHand(copy(from.getItemInMainHand()));
        to.setItemInOffHand(copy(from.getItemInOffHand()));
    }

    private static ItemStack copy(ItemStack item) {
        return item == null ? null : item.clone();
    }

    static ItemStack head(LivingEntity victim) {
        ItemStack skull = new ItemStack(Material.PLAYER_HEAD);
        if (victim instanceof Player p && skull.getItemMeta() instanceof SkullMeta meta) {
            meta.setPlayerProfile(p.getPlayerProfile());
            skull.setItemMeta(meta);
        }
        return skull;
    }

    // ------------------------------------------------------------------ blocks riding the body

    /** A block of size {@code size}, turned by {@code rot}, centred on {@code centre}. */
    static Transformation centred(Vector3f centre, float size, Quaternionf rot) {
        Vector3f half = rot.transform(new Vector3f(size / 2f, size / 2f, size / 2f));
        return new Transformation(new Vector3f(centre).sub(half), rot, new Vector3f(size, size, size), new Quaternionf());
    }

    static Quaternionf randomTilt(double tiltDeg) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        float yaw = (float) Math.toRadians(r.nextDouble(0, 90));
        if (tiltDeg <= 0) return new Quaternionf().rotateY(yaw); // upright (nextDouble(-0, 0) would throw)
        return new Quaternionf().rotateXYZ(
                (float) Math.toRadians(r.nextDouble(-tiltDeg, tiltDeg)),
                yaw,
                (float) Math.toRadians(r.nextDouble(-tiltDeg, tiltDeg)));
    }

    /**
     * Blocks that ride the body (so they go wherever it goes) and grow out of nothing over {@code growTicks}.
     * Each entry of {@code layout} is x, y, z (from the feet) and size. Returns them; remove them with the body.
     */
    static List<BlockDisplay> encase(ArmorStand body, float[][] layout, Material[] materials, int growTicks, double tiltDeg) {
        World world = body.getWorld();
        float seat = (float) body.getHeight(); // riders sit on top of the stand: shift down to its feet
        List<BlockDisplay> out = new ArrayList<>();
        List<Transformation> full = new ArrayList<>();
        Location spot = body.getLocation();
        spot.setYaw(0);
        spot.setPitch(0);
        for (int i = 0; i < layout.length; i++) {
            float[] c = layout[i];
            Quaternionf rot = randomTilt(tiltDeg);
            Vector3f centre = new Vector3f(c[0], c[1] - seat, c[2]);
            full.add(centred(centre, c[3], rot));
            Transformation tiny = centred(centre, 0.02f, rot);
            BlockData data = materials[i % materials.length].createBlockData();
            BlockDisplay d = world.spawn(spot, BlockDisplay.class, bd -> {
                tag(bd);
                bd.setBlock(data);
                bd.setTransformation(tiny);
                bd.setBrightness(new Display.Brightness(12, 15));
            });
            body.addPassenger(d);
            out.add(d);
        }
        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            for (int i = 0; i < out.size(); i++) {
                BlockDisplay d = out.get(i);
                if (!d.isValid()) continue;
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(growTicks);
                d.setTransformation(full.get(i));
            }
        }, 1L);
        return out;
    }

    // ------------------------------------------------------------------ bursts

    /** Throws {@code count} chunks of these blocks out from {@code from}: they tumble, bounce, then shrink away. */
    static void chunks(Location from, int count, Material[] materials, double minSize, double maxSize, double power) {
        chunks(from, count, materials, minSize, maxSize, power, 0.35, 0.65, 34);
    }

    /** As above, with the upward kick ({@code minUp}-{@code maxUp}) and how long they last ({@code life} ticks). */
    static void chunks(Location from, int count, Material[] materials, double minSize, double maxSize, double power,
                       double minUp, double maxUp, int life) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            Material m = materials[r.nextInt(materials.length)];
            float size = (float) r.nextDouble(minSize, maxSize);
            double a = r.nextDouble(0, Math.PI * 2);
            double p = power * r.nextDouble(0.6, 1.0);
            Vector vel = new Vector(Math.cos(a) * p, r.nextDouble(minUp, maxUp), Math.sin(a) * p);
            new Chunk(from.clone().add(r.nextDouble(-0.3, 0.3), r.nextDouble(-0.5, 0.5), r.nextDouble(-0.3, 0.3)), vel, m, size, life)
                    .runTaskTimer(Heroes.getInstance(), 1L, 1L);
        }
    }

    /** Throws real items out (they bounce and roll; nobody can pick them up), gone after {@code lifeTicks}. */
    static void items(Location from, List<ItemStack> stacks, double power, long lifeTicks, BlockData puff) {
        World world = from.getWorld();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        List<Item> thrown = new ArrayList<>();
        for (ItemStack stack : stacks) {
            if (stack == null || stack.getType().isAir()) continue;
            Location at = from.clone().add(r.nextDouble(-0.3, 0.3), r.nextDouble(-0.5, 0.5), r.nextDouble(-0.3, 0.3));
            Item it = world.dropItem(at, stack.clone(), i -> {
                tag(i);
                i.setPickupDelay(Integer.MAX_VALUE);
                i.setCanMobPickup(false);
            });
            double a = r.nextDouble(0, Math.PI * 2);
            it.setVelocity(new Vector(Math.cos(a) * power, r.nextDouble(0.25, 0.55), Math.sin(a) * power));
            thrown.add(it);
        }
        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            for (Item it : thrown) {
                if (!it.isValid()) continue;
                if (puff != null) it.getWorld().spawnParticle(Particle.BLOCK, it.getLocation(), 6, 0.1, 0.1, 0.1, 0, puff);
                it.remove();
            }
        }, lifeTicks);
    }

    static List<ItemStack> stacks(Material... materials) {
        List<ItemStack> out = new ArrayList<>();
        for (Material m : materials) out.add(new ItemStack(m));
        return out;
    }

    /**
     * A chunk as a block display with its own little physics: gravity, bouncing off floors and walls, tumbling.
     * It never touches the map - it's only ever moved, never placed.
     */
    static final class Chunk extends BukkitRunnable {
        private static final double GRAVITY = 0.07;
        private static final int MELT = 8;

        private final int LIFE;
        private final World world;
        private final BlockDisplay display;
        private final Material material;
        private final float size;
        private final Quaternionf rot = new Quaternionf();
        private final Vector3f spin;
        private Vector pos;
        private final Vector vel;
        private int age;

        Chunk(Location from, Vector vel, Material m, float size, int life) {
            this.LIFE = life;
            this.world = from.getWorld();
            this.pos = from.toVector();
            this.vel = vel;
            this.size = size;
            this.material = m;
            ThreadLocalRandom r = ThreadLocalRandom.current();
            this.spin = new Vector3f((float) r.nextDouble(-0.5, 0.5), (float) r.nextDouble(-0.5, 0.5), (float) r.nextDouble(-0.5, 0.5));
            Location spawn = from.clone();
            spawn.setYaw(0);
            spawn.setPitch(0);
            this.display = world.spawn(spawn, BlockDisplay.class, bd -> {
                tag(bd);
                bd.setBlock(m.createBlockData());
                bd.setTransformation(centred(new Vector3f(), size, rot));
                bd.setTeleportDuration(1);
                bd.setBrightness(new Display.Brightness(12, 15));
            });
        }

        @Override
        public void run() {
            age++;
            if (!display.isValid() || age > LIFE + MELT) {
                display.remove();
                cancel();
                return;
            }
            if (age <= LIFE) {
                vel.setY(vel.getY() - GRAVITY);
                Vector next = pos.clone().add(vel);
                double half = size / 2;
                if (vel.getY() < 0 && solid(next.getX(), next.getY() - half, next.getZ())) { // floor: bounce
                    next.setY(Math.floor(next.getY() - half) + 1 + half);
                    vel.setY(-vel.getY() * 0.35);
                    vel.setX(vel.getX() * 0.6);
                    vel.setZ(vel.getZ() * 0.6);
                    spin.mul(0.6f);
                    if (Math.abs(vel.getY()) > 0.08) {
                        world.playSound(next.toLocation(world), material.createBlockData().getSoundGroup().getStepSound(), 0.6f, 1.4f);
                        world.spawnParticle(Particle.BLOCK, next.toLocation(world), 4, 0.1, 0.05, 0.1, 0, material.createBlockData());
                    }
                }
                if (solid(next.getX(), next.getY(), pos.getZ())) { // walls: bounce back
                    vel.setX(-vel.getX() * 0.4);
                    next.setX(pos.getX());
                }
                if (solid(pos.getX(), next.getY(), next.getZ())) {
                    vel.setZ(-vel.getZ() * 0.4);
                    next.setZ(pos.getZ());
                }
                pos = next;
                display.teleport(pos.toLocation(world));
                if (age % 2 == 0) { // tumble
                    rot.rotateXYZ(spin.x, spin.y, spin.z);
                    display.setInterpolationDelay(0);
                    display.setInterpolationDuration(2);
                    display.setTransformation(centred(new Vector3f(), size, new Quaternionf(rot)));
                }
            } else if (age == LIFE + 1) { // shrink away
                display.setInterpolationDelay(0);
                display.setInterpolationDuration(MELT);
                display.setTransformation(centred(new Vector3f(), 0.01f, new Quaternionf(rot)));
                world.spawnParticle(Particle.BLOCK, pos.toLocation(world), 8, 0.15, 0.1, 0.15, 0, material.createBlockData());
            }
        }

        private boolean solid(double x, double y, double z) {
            return world.getBlockAt((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)).getType().isSolid();
        }
    }

    // ------------------------------------------------------------------ timing

    /** Runs {@code step} every tick (age 1, 2, 3...) until it returns false. */
    static void loop(java.util.function.IntPredicate step) {
        // whose effect this is: kept for every tick, so skin lookups made later (after landing, mid-animation)
        // still find the killer's equipped skin instead of falling back to default
        Player who = owner;
        new BukkitRunnable() {
            int age;

            @Override
            public void run() {
                boolean keep;
                Player prev = owner;
                owner = who;
                try {
                    keep = step.test(++age);
                } catch (RuntimeException e) {
                    Heroes.getInstance().getLogger().warning("Kill effect tick failed: " + e);
                    keep = false;
                } finally {
                    owner = prev;
                }
                if (!keep) cancel();
            }
        }.runTaskTimer(Heroes.getInstance(), 1L, 1L);
    }

    /**
     * Killed in the air: the body keeps their momentum and falls. Once it's on the ground (or after
     * {@code maxTicks}), {@code then} runs. On the ground already, {@code then} runs next tick.
     */
    static <T extends LivingEntity> void afterLanding(T body, Location at, Vector velocity, int maxTicks, Consumer<T> then) {
        boolean grounded = onSolid(at);
        if (!grounded) {
            Vector v = velocity.clone();
            if (v.length() > 1.0) v.normalize().multiply(1.0);
            body.setVelocity(v);
        }
        loop(age -> {
            if (!body.isValid()) return false;
            if (grounded || body.isOnGround() || age >= maxTicks) {
                then.accept(body);
                return false;
            }
            return true;
        });
    }

    /** Sets a living entity's size (1 = normal). */
    static void scale(LivingEntity e, double scale) {
        var attr = e.getAttribute(org.bukkit.attribute.Attribute.SCALE);
        if (attr != null) attr.setBaseValue(Math.max(0.0625, Math.min(16, scale)));
    }

    // ------------------------------------------------------------------ block models

    /**
     * A model made of block displays that move and turn together (a shark, a UFO, a guillotine). Each part is a
     * box: its min corner and size in the model's own frame. {@link #place} puts the model's origin at a spot,
     * turned by a rotation; parts glide there smoothly over a tick.
     */
    static final class Rig {
        private record Part(BlockData block, Vector3f corner, Vector3f size, int light) {}

        private final List<Part> parts = new ArrayList<>();
        private final List<BlockDisplay> displays = new ArrayList<>();

        Rig part(Material m, float x, float y, float z, float sx, float sy, float sz) {
            return part(m, x, y, z, sx, sy, sz, -1);
        }

        /** {@code light} 0-15 forces a brightness (15 = glowing); -1 = lit by the world. */
        Rig part(Material m, float x, float y, float z, float sx, float sy, float sz, int light) {
            parts.add(new Part(m.createBlockData(), new Vector3f(x, y, z), new Vector3f(sx, sy, sz), light));
            return this;
        }

        Rig spawn(Location at, Quaternionf rot) {
            Location spot = at.clone();
            spot.setYaw(0);
            spot.setPitch(0);
            for (Part p : parts) {
                BlockDisplay d = at.getWorld().spawn(spot, BlockDisplay.class, bd -> {
                    tag(bd);
                    bd.setBlock(p.block);
                    bd.setTeleportDuration(1);
                    if (p.light >= 0) bd.setBrightness(new Display.Brightness(p.light, 15));
                    bd.setTransformation(transform(p, rot, 1f));
                });
                displays.add(d);
            }
            return this;
        }

        private static Transformation transform(Part p, Quaternionf rot, float scale) {
            Vector3f corner = new Vector3f(p.corner).mul(scale);
            return new Transformation(new Quaternionf(rot).transform(corner), new Quaternionf(rot),
                    new Vector3f(p.size).mul(scale), new Quaternionf());
        }

        /** Moves the model's origin to {@code at}, turned by {@code rot}, scaled by {@code scale}. */
        void place(Location at, Quaternionf rot, float scale) {
            Location spot = at.clone();
            spot.setYaw(0);
            spot.setPitch(0);
            for (int i = 0; i < displays.size(); i++) {
                BlockDisplay d = displays.get(i);
                if (!d.isValid()) continue;
                d.teleport(spot);
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(1);
                d.setTransformation(transform(parts.get(i), rot, scale));
            }
        }

        /** Shrinks every part to nothing over {@code ticks}, then removes it. */
        void shrinkAway(int ticks) {
            for (BlockDisplay d : displays) {
                if (!d.isValid()) continue;
                Transformation t = d.getTransformation();
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(ticks);
                d.setTransformation(new Transformation(t.getTranslation(), t.getLeftRotation(), new Vector3f(0.01f), t.getRightRotation()));
            }
            Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), this::remove, ticks + 1L);
        }

        void remove() {
            displays.forEach(Entity::remove);
        }

        /** Spawned and not removed (or unloaded). */
        boolean alive() {
            return !displays.isEmpty() && displays.get(0).isValid();
        }
    }

    // ------------------------------------------------------------------ a loose head

    private static final Particle.DustOptions HEAD_BLOOD = new Particle.DustOptions(org.bukkit.Color.fromRGB(150, 8, 12), 1.2f);

    /**
     * A head knocked off: shown full size, the way it's worn (an item display in HEAD mode - hero heads are block
     * models), with its own physics. It flies off at {@code vel}, tumbles, bounces off floors and walls, rolls to a
     * stop, trailing blood - then poofs after {@code lifeTicks}.
     */
    static void looseHead(Location from, ItemStack head, Vector vel, int lifeTicks) {
        looseHead(from, head, vel, lifeTicks, false);
    }

    /** As above; {@code burning} = it's on fire the whole time (flames and smoke trailing off it). */
    static void looseHead(Location from, ItemStack head, Vector vel, int lifeTicks, boolean burning) {
        if (head == null || head.getType().isAir()) return;
        World w = from.getWorld();
        Location spot = from.clone();
        spot.setYaw(0);
        spot.setPitch(0);
        ItemDisplay d = w.spawn(spot, ItemDisplay.class, e -> {
            tag(e);
            e.setItemStack(head.clone());
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD);
            e.setTeleportDuration(1);
            e.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(1f), new Quaternionf()));
        });
        Vector pos = from.toVector();
        Vector v = vel.clone();
        Quaternionf rot = new Quaternionf();
        final double half = 0.25; // a head is half a block
        loop(age -> {
            if (!d.isValid()) return false;
            if (age > lifeTicks) {
                w.spawnParticle(Particle.CLOUD, d.getLocation(), 5, 0.1, 0.1, 0.1, 0.01);
                d.remove();
                return false;
            }
            v.setY(v.getY() - 0.06);
            Vector next = pos.clone().add(v);
            boolean grounded = false;
            if (v.getY() < 0 && w.getBlockAt(next.getBlockX(), (int) Math.floor(next.getY() - half), next.getBlockZ()).getType().isSolid()) {
                next.setY(Math.floor(next.getY() - half) + 1 + half);
                if (Math.abs(v.getY()) > 0.12) KillFx.sound(next.toLocation(w), Sound.ENTITY_SLIME_SQUISH_SMALL, 1.0f, 1.1f);
                v.setY(-v.getY() * 0.35);
                v.setX(v.getX() * 0.75);
                v.setZ(v.getZ() * 0.75);
                grounded = true;
            }
            if (w.getBlockAt(next.getBlockX(), next.getBlockY(), pos.getBlockZ()).getType().isSolid()) { // wall (x)
                v.setX(-v.getX() * 0.4);
                next.setX(pos.getX());
            }
            if (w.getBlockAt(pos.getBlockX(), next.getBlockY(), next.getBlockZ()).getType().isSolid()) { // wall (z)
                v.setZ(-v.getZ() * 0.4);
                next.setZ(pos.getZ());
            }
            pos.copy(next);
            // Tumble in the air, roll along the ground - both turn about the axis across its travel.
            Vector flat = v.clone().setY(0);
            double speed = flat.length();
            if (speed > 1.0E-3) {
                Vector axis = new Vector(flat.getZ(), 0, -flat.getX()).normalize();
                float turn = (float) (grounded || Math.abs(v.getY()) < 0.05 ? speed / half : speed * 1.2 + 0.25);
                rot.premul(new Quaternionf().rotateAxis(turn, (float) axis.getX(), 0f, (float) axis.getZ()));
            }
            Location l = pos.toLocation(w);
            l.setYaw(0);
            l.setPitch(0);
            d.teleport(l);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(1);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(rot), new Vector3f(1f), new Quaternionf()));
            if (burning) {
                Location top = l.clone().add(0, 0.25, 0);
                w.spawnParticle(Particle.FLAME, top, 3, 0.12, 0.08, 0.12, 0.02);
                w.spawnParticle(Particle.SOUL_FIRE_FLAME, top, 1, 0.1, 0.05, 0.1, 0.01);
                if (age % 2 == 0) w.spawnParticle(Particle.LARGE_SMOKE, top.clone().add(0, 0.2, 0), 1, 0.05, 0.05, 0.05, 0.01);
                if (age % 10 == 0) KillFx.sound(l, Sound.BLOCK_FIRE_AMBIENT, 1.0f, 1.0f);
            } else if (age < 30 && age % 2 == 0) {
                w.spawnParticle(Particle.DUST, l, 2, 0.05, 0.05, 0.05, 0, HEAD_BLOOD);
            }
            return true;
        });
    }

    /** The yaw a body faces, as a rotation (so a rig can be built in front of / around it). */
    static Quaternionf facing(float yawDegrees) {
        return new Quaternionf().rotateY((float) Math.toRadians(-yawDegrees));
    }

    static void sound(Location at, Sound sound, float volume, float pitch) {
        at.getWorld().playSound(at, sound, volume, pitch);
    }

    /** Anything left from a crash mid-effect. */
    static void cleanupLeftovers() {
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (e.getPersistentDataContainer().has(TAG, PersistentDataType.BYTE)) e.remove();
            }
        }
    }
}
