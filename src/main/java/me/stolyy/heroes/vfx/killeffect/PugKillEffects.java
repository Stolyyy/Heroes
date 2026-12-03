package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Pug's kill effects - all mini pugs (Hero4Pack {@code pug/pugmini}, Pug's own summons):
 * <ul>
 *   <li>{@code dogpile} - they swarm in and bury the body under a wriggling heap, then scatter; one runs off with the head</li>
 *   <li>{@code walkies} - they grab the arms and drag the body off, then they all hop down a hole together</li>
 *   <li>{@code funeral} - they dig a grave, the body sinks in, a little mound and cross, and one howls on top</li>
 *   <li>{@code fetch} - one bites the head off and runs laps with it while the others chase it</li>
 * </ul>
 */
final class PugKillEffects {
    private PugKillEffects() {}

    static List<KillEffects.KillEffect> all() {
        return List.of(new Dogpile()); // walkies, funeral and fetch are kept in code but unregistered
    }

    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.4f);

    // ------------------------------------------------------------------ a mini pug

    /**
     * One mini pug: an item display of Pug's mini model. The model is built to be worn as a head (rotated, pushed
     * 24px down), so here it's placed by hand: feet on the spot, facing a direction, with a hop and a tilt.
     */
    static final class MiniPug {
        private static final float SCALE = 0.85f;
        /** The model's feet (pixels, from its (8,8,8) centre, after the item display's 180-degree flip). */
        private static final Vector3f FEET = new Vector3f(0, -20f, 1f).div(16f).mul(SCALE);
        private static final ItemStack MODEL = ItemBuilder.from(Material.STONE).modelData("pug", "mini", "default").build();

        final ItemDisplay display;
        Location feet;
        Vector facing;

        MiniPug(Location feet, Vector facing) {
            this.feet = feet.clone();
            this.facing = flat(facing);
            Location spot = AbstractDisplayBuilder.canonical(feet);
            this.display = feet.getWorld().spawn(spot, ItemDisplay.class, d -> {
                KillFx.tag(d);
                d.setItemStack(MODEL);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setTeleportDuration(1);
                d.setBrightness(new Display.Brightness(12, 15));
                d.setTransformation(transform(this.facing, 0, 0, 0));
            });
        }

        private static Vector flat(Vector v) {
            Vector f = v.clone().setY(0);
            return f.lengthSquared() < 1.0E-6 ? new Vector(0, 0, 1) : f.normalize();
        }

        /** The model faces -Z after the display's flip; point that along {@code facing}. */
        private static Transformation transform(Vector facing, double hop, double tiltDeg, double rollDeg) {
            Quaternionf rot = AbstractDisplayBuilder.calculateRotation(facing.clone().multiply(-1))
                    .rotateX((float) Math.toRadians(tiltDeg)).rotateZ((float) Math.toRadians(rollDeg));
            Vector3f t = new Quaternionf(rot).transform(new Vector3f(FEET)).negate().add(0, (float) hop, 0);
            return new Transformation(t, rot, new Vector3f(SCALE), new Quaternionf());
        }

        /** Moves it (its feet to {@code to}), facing {@code facing}, lifted {@code hop}, nose tipped {@code tilt}. */
        void place(Location to, Vector facing, double hop, double tilt, double roll) {
            if (!display.isValid()) return;
            this.feet = to.clone();
            this.facing = flat(facing);
            display.teleport(AbstractDisplayBuilder.canonical(to));
            display.setInterpolationDelay(0);
            display.setInterpolationDuration(1);
            display.setTransformation(transform(this.facing, hop, tilt, roll));
        }

        /** Trots toward {@code to} at {@code speed} a tick; true once there. */
        boolean runTo(Location to, double speed, int age) {
            Vector d = to.toVector().subtract(feet.toVector());
            d.setY(0);
            double dist = d.length();
            if (dist <= speed) {
                place(to, dist > 1.0E-3 ? d : facing, 0, 0, 0);
                return true;
            }
            Location next = feet.clone().add(d.normalize().multiply(speed));
            next.setY(to.getY());
            place(next, d, Math.abs(Math.sin(age * 0.9)) * 0.18, 0, 0);
            return false;
        }

        /** Where its mouth is - for carrying things. */
        Location mouth() {
            return feet.clone().add(facing.clone().multiply(0.55 * SCALE / 0.85)).add(0, 0.42 * SCALE / 0.85, 0);
        }

        void remove() {
            if (display.isValid()) {
                if (KillFx.isWorldLoaded(display.getWorld())) {
                    display.getWorld().spawnParticle(Particle.CLOUD, display.getLocation().add(0, 0.3, 0), 3, 0.1, 0.1, 0.1, 0.01);
                }
                display.remove();
            }
        }
    }

    /** Something carried in a mini pug's mouth (a head). */
    private static ItemDisplay carried(Location at, ItemStack item) {
        return at.getWorld().spawn(AbstractDisplayBuilder.canonical(at), ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(item);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD);
            d.setTeleportDuration(1);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.6f), new Quaternionf()));
        });
    }

    /** A held item (a weapon) carried crosswise in a mini pug's mouth. */
    private static ItemDisplay carriedItem(Location at, ItemStack item) {
        return at.getWorld().spawn(AbstractDisplayBuilder.canonical(at), ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(item.clone());
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            d.setTeleportDuration(1);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.7f), new Quaternionf()));
        });
    }

    /** Keeps a carried item in a pug's mouth, held sideways across its jaws. */
    private static void holdItem(ItemDisplay d, MiniPug pug) {
        d.teleport(AbstractDisplayBuilder.canonical(pug.mouth()));
        Quaternionf across = AbstractDisplayBuilder.calculateRotation(new Vector(-pug.facing.getZ(), 0, pug.facing.getX()))
                .rotateZ((float) Math.toRadians(90));
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(1);
        d.setTransformation(new Transformation(new Vector3f(), across, new Vector3f(0.7f), new Quaternionf()));
    }

    private static void yap(Location at) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        KillFx.sound(at, Sound.ENTITY_WOLF_PUGLIN_AMBIENT, 0.9f, (float) r.nextDouble(0.9, 1.3));
    }

    private static Vector flatDir(Location from, Location to) {
        Vector v = to.toVector().subtract(from.toVector()).setY(0);
        return v.lengthSquared() < 1.0E-6 ? new Vector(0, 0, 1) : v.normalize();
    }

    private static ItemStack takeHead(ArmorStand body) {
        EntityEquipment eq = body.getEquipment();
        if (eq == null) return null;
        ItemStack head = eq.getHelmet();
        eq.setHelmet(null);
        return head == null || head.getType().isAir() ? null : head;
    }

    // =====================================================================================================
    /** Dogpile: mini pugs swarm in and bury them under a wriggling heap - then scatter; one runs off with the head. */
    static final class Dogpile extends AbstractKillEffect {
        private static final int[] LEVEL = {0, 0, 0, 0, 1, 1, 1, 2, 2, 3};
        private static final int ARRIVE = 24, WRIGGLE = 28, SCATTER = 24;
        private static final double SINK_DEPTH = 1.4; // how far the pile's weight presses the body into the ground

        Dogpile() {
            super("dogpile", "Dogpile");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
            KillFx.afterLanding(body, at, velocity, 60, this::swarm);
        }

        private void swarm(ArmorStand body) {
            World w = body.getWorld();
            Location centre = body.getLocation();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            int n = LEVEL.length;
            List<MiniPug> pugs = new ArrayList<>();
            Location[] spot = new Location[n];
            int[] delay = new int[n];
            Vector[] fly = new Vector[n];
            for (int i = 0; i < n; i++) {
                double a = r.nextDouble(0, Math.PI * 2);
                Location from = centre.clone().add(Math.cos(a) * 9, 0, Math.sin(a) * 9);
                double sa = i * 2.4;
                double rad = 0.55 - LEVEL[i] * 0.12;
                spot[i] = centre.clone().add(Math.cos(sa) * rad, LEVEL[i] * 0.5, Math.sin(sa) * rad);
                delay[i] = r.nextInt(0, 9);
                pugs.add(new MiniPug(from, flatDir(from, centre)));
            }
            w.playSound(centre, "pug.intruders.activation", 1.6f, 1.0f);
            ItemStack[] head = {null};
            ItemDisplay[] headDisplay = {null};
            ItemDisplay[] weaponDisplay = {null};
            BlockData ground = KillFx.groundBlockData(centre.clone().subtract(0, 0.5, 0));
            Runnable cleanup = () -> {
                pugs.forEach(MiniPug::remove);
                if (headDisplay[0] != null && headDisplay[0].isValid()) headDisplay[0].remove();
                if (weaponDisplay[0] != null && weaponDisplay[0].isValid()) weaponDisplay[0].remove();
                if (body.isValid()) body.remove();
            };
            KillFx.loop(w, age -> {
                if (age <= ARRIVE + 8) { // run in and climb on
                    for (int i = 0; i < n; i++) {
                        if (age < delay[i]) continue;
                        MiniPug p = pugs.get(i);
                        Location under = spot[i].clone();
                        under.setY(centre.getY());
                        boolean there = p.runTo(under, 0.6, age);
                        if (there) p.place(spot[i], flatDir(spot[i], centre).multiply(-1).rotateAroundY(i * 0.7), 0, -20, 0);
                    }
                    if (age % 4 == 0) yap(centre);
                    return true;
                }
                if (age <= ARRIVE + 8 + WRIGGLE) { // the heap wriggles - and its weight presses the body into the ground
                    if (body.isValid()) {
                        double sink = SINK_DEPTH * (age - ARRIVE - 8) / (double) WRIGGLE;
                        body.setGravity(false);
                        Location b = centre.clone().subtract(0, sink, 0);
                        b.setYaw(centre.getYaw() + (float) r.nextGaussian() * 3); // shoved about under there
                        body.teleport(b);
                        if (age % 3 == 0) w.spawnParticle(Particle.BLOCK, centre.clone().add(0, 0.1, 0), 8, 0.5, 0.05, 0.5, 0.05, ground);
                        if (age % 8 == 0) KillFx.sound(centre, Sound.BLOCK_GRAVEL_STEP, 1.0f, 0.7f);
                    }
                    for (int i = 0; i < n; i++) {
                        Location s = spot[i].clone().add(r.nextGaussian() * 0.06, 0, r.nextGaussian() * 0.06);
                        pugs.get(i).place(s, flatDir(s, centre).rotateAroundY(r.nextDouble(-2, 2)), Math.abs(r.nextGaussian()) * 0.06,
                                r.nextDouble(-25, 10), r.nextDouble(-15, 15));
                    }
                    if (age % 3 == 0) KillFx.sound(centre, Sound.ENTITY_GENERIC_EAT, 1.0f, (float) r.nextDouble(0.9, 1.4));
                    if (age % 5 == 0) KillFx.sound(centre, Sound.ENTITY_WOLF_PUGLIN_GROWL, 0.9f, (float) r.nextDouble(1.3, 1.7));
                    if (age % 4 == 0) yap(centre);
                    if (age % 2 == 0) w.spawnParticle(Particle.CLOUD, centre.clone().add(0, 0.6, 0), 2, 0.5, 0.5, 0.5, 0.02);
                    return true;
                }
                int t = age - ARRIVE - 8 - WRIGGLE;
                if (t == 1) { // POOF - they scatter
                    w.spawnParticle(Particle.CLOUD, centre.clone().add(0, 0.8, 0), 30, 0.6, 0.6, 0.6, 0.12);
                    w.spawnParticle(Particle.DUST, centre.clone().add(0, 0.6, 0), 40, 0.6, 0.5, 0.6, 0, BLOOD);
                    KillFx.sound(centre, Sound.ENTITY_WOLF_PUGLIN_AMBIENT, 1.4f, 1.0f);
                    KillFx.sound(centre, Sound.ENTITY_PLAYER_BURP, 1.0f, 1.6f);
                    for (int i = 0; i < n; i++) {
                        Vector out = flatDir(centre, spot[i]).multiply(r.nextDouble(0.25, 0.4)).setY(r.nextDouble(0.3, 0.5));
                        fly[i] = out;
                    }
                    // What's left of them: one pug grabs the head, another the weapon.
                    if (body.isValid()) {
                        head[0] = takeHead(body);
                        EntityEquipment eq = body.getEquipment();
                        ItemStack held = eq != null ? eq.getItemInMainHand() : null;
                        if (held != null && !held.getType().isAir()) weaponDisplay[0] = carriedItem(pugs.get(1).mouth(), held);
                        w.spawnParticle(Particle.BLOCK, centre.clone().add(0, 0.1, 0), 30, 0.5, 0.1, 0.5, 0.1, ground);
                        body.remove();
                    }
                    if (head[0] != null) headDisplay[0] = carried(pugs.get(0).mouth(), head[0]);
                }
                for (int i = 0; i < n; i++) {
                    MiniPug p = pugs.get(i);
                    Vector v = fly[i];
                    Location next = p.feet.clone().add(v);
                    if (next.getY() <= centre.getY()) { // landed: run for it
                        next.setY(centre.getY());
                        v.setY(0);
                        v.setX(v.getX() * 1.02);
                        v.setZ(v.getZ() * 1.02);
                    } else {
                        v.setY(v.getY() - 0.07);
                    }
                    p.place(next, v, next.getY() > centre.getY() ? 0 : Math.abs(Math.sin((age + i) * 0.9)) * 0.15, 0, 0);
                }
                if (headDisplay[0] != null && headDisplay[0].isValid()) {
                    headDisplay[0].teleport(AbstractDisplayBuilder.canonical(pugs.get(0).mouth()));
                }
                if (weaponDisplay[0] != null && weaponDisplay[0].isValid()) holdItem(weaponDisplay[0], pugs.get(1));
                if (t % 5 == 0) yap(centre);
                if (t >= SCATTER) {
                    cleanup.run();
                    return false;
                }
                return true;
            }, cleanup);
        }
    }

    // =====================================================================================================
    /** Walkies: mini pugs grab them by the arms and drag the body off - then they all hop down a hole together. */
    static final class Walkies extends AbstractKillEffect {
        private static final int ARRIVE = 18, DRAG = 40, DROP = 16;

        Walkies() {
            super("walkies", "Walkies");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(body, at, velocity, 60, this::walk);
        }

        private void walk(ArmorStand body) {
            World w = body.getWorld();
            Location start = body.getLocation();
            Vector fwd = start.getDirection().setY(0);
            if (fwd.lengthSquared() < 1.0E-6) fwd = new Vector(0, 0, 1);
            fwd.normalize();
            Vector f = fwd;
            Vector side = new Vector(-f.getZ(), 0, f.getX());
            double[][] slots = {{0.45, 0.9}, {-0.45, 0.9}, {0.35, 1.7}, {-0.35, 1.7}}; // side, ahead
            List<MiniPug> pugs = new ArrayList<>();
            for (double[] s : slots) {
                Location from = start.clone().add(f.clone().multiply(8)).add(side.clone().multiply(s[0] * 4));
                pugs.add(new MiniPug(from, f.clone().multiply(-1)));
            }
            BlockData ground = KillFx.groundBlockData(start.clone().subtract(0, 0.5, 0));
            w.playSound(start, "pug.intruders.activation", 1.4f, 1.2f);
            Location[] bodyAt = {start.clone()};
            BlockDisplay[] hole = {null};
            Runnable cleanup = () -> {
                if (body.isValid()) body.remove();
                pugs.forEach(MiniPug::remove);
                if (hole[0] != null && hole[0].isValid()) hole[0].remove();
            };
            KillFx.loop(w, age -> {
                if (age <= ARRIVE) { // run up to their spots
                    for (int i = 0; i < pugs.size(); i++) {
                        Location target = bodyAt[0].clone().add(f.clone().multiply(slots[i][1])).add(side.clone().multiply(slots[i][0]));
                        if (pugs.get(i).runTo(target, 0.55, age)) pugs.get(i).place(target, f.clone().multiply(-1), 0, 0, 0);
                    }
                    if (age % 5 == 0) yap(bodyAt[0]);
                    if (age == ARRIVE && body.isValid()) { // they grab hold
                        body.setGravity(false);
                        body.setRightArmPose(new EulerAngle(Math.toRadians(-90), 0, Math.toRadians(-8)));
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(-90), 0, Math.toRadians(8)));
                        body.setBodyPose(new EulerAngle(Math.toRadians(-12), 0, 0));
                        body.setHeadPose(new EulerAngle(Math.toRadians(-30), 0, 0));
                        body.setRightLegPose(new EulerAngle(Math.toRadians(20), 0, 0));
                        body.setLeftLegPose(new EulerAngle(Math.toRadians(20), 0, 0));
                        KillFx.sound(bodyAt[0], Sound.ENTITY_WOLF_PUGLIN_GROWL, 1.2f, 1.5f);
                    }
                    return true;
                }
                if (age <= ARRIVE + DRAG) { // drag
                    Location next = bodyAt[0].clone().add(f.clone().multiply(0.16));
                    boolean wall = next.clone().add(f.clone().multiply(2.4)).add(0, 0.5, 0).getBlock().getType().isSolid();
                    if (!wall) bodyAt[0] = next;
                    if (body.isValid()) {
                        Location b = bodyAt[0].clone().add(0, Math.abs(Math.sin(age * 0.7)) * 0.05, 0);
                        b.setYaw(start.getYaw() + (float) (Math.sin(age * 0.5) * 7));
                        body.teleport(b);
                    }
                    for (int i = 0; i < pugs.size(); i++) {
                        Location target = bodyAt[0].clone().add(f.clone().multiply(slots[i][1])).add(side.clone().multiply(slots[i][0]));
                        pugs.get(i).place(target, f, Math.abs(Math.sin((age + i * 2) * 0.9)) * 0.16, -8, 0);
                    }
                    if (age % 2 == 0) w.spawnParticle(Particle.BLOCK, bodyAt[0], 4, 0.25, 0.05, 0.25, 0, ground);
                    if (age % 6 == 0) yap(bodyAt[0]);
                    if (age % 8 == 0) KillFx.sound(bodyAt[0], Sound.ENTITY_WOLF_PUGLIN_PANT, 1.0f, 1.6f);
                    if (age == ARRIVE + DRAG - 8) { // a hole opens just ahead
                        Location h = bodyAt[0].clone().add(f.clone().multiply(1.3));
                        hole[0] = hole(h);
                        KillFx.sound(h, Sound.BLOCK_ROOTED_DIRT_BREAK, 1.4f, 0.8f);
                    }
                    return true;
                }
                int t = age - ARRIVE - DRAG;
                if (t <= DROP) { // everyone in
                    double sink = t * 0.15;
                    if (body.isValid()) {
                        Location b = bodyAt[0].clone().add(f.clone().multiply(Math.min(1.3, t * 0.12))).subtract(0, sink, 0);
                        b.setYaw(start.getYaw());
                        body.teleport(b);
                    }
                    for (int i = 0; i < pugs.size(); i++) {
                        Location target = bodyAt[0].clone().add(f.clone().multiply(1.3 + i * 0.1)).add(side.clone().multiply(slots[i][0] * 0.5));
                        target.subtract(0, Math.max(0, (t - i * 2) * 0.18), 0);
                        pugs.get(i).place(target, f, t < 4 ? 0.3 : 0, -30, 0);
                    }
                    if (t == 3) KillFx.sound(bodyAt[0], Sound.ENTITY_WOLF_PUGLIN_AMBIENT, 1.2f, 1.9f);
                    return true;
                }
                if (body.isValid()) body.remove();
                pugs.forEach(MiniPug::remove);
                if (hole[0] != null) close(hole[0]);
                return false;
            }, cleanup);
        }
    }

    /** A dark hole in the ground that opens from nothing. */
    private static BlockDisplay hole(Location at) {
        Location spot = AbstractDisplayBuilder.canonical(at.clone().add(0, 0.02, 0));
        BlockDisplay d = at.getWorld().spawn(spot, BlockDisplay.class, bd -> {
            KillFx.tag(bd);
            bd.setBlock(Material.BLACK_CONCRETE.createBlockData());
            bd.setBrightness(new Display.Brightness(0, 0));
            bd.setTransformation(flatDisc(0.02f));
        });
        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            if (!d.isValid()) return;
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(6);
            d.setTransformation(flatDisc(1.8f));
        }, 1L);
        return d;
    }

    private static void close(BlockDisplay d) {
        if (!d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(5);
        d.setTransformation(flatDisc(0.02f));
        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            if (d.isValid()) d.remove();
        }, 6L);
    }

    private static Transformation flatDisc(float size) {
        Quaternionf rot = new Quaternionf().rotateY((float) Math.toRadians(45));
        Vector3f half = rot.transform(new Vector3f(size / 2f, 0, size / 2f));
        return new Transformation(new Vector3f(-half.x, 0, -half.z), rot, new Vector3f(size, 0.01f, size), new Quaternionf());
    }

    // =====================================================================================================
    /** Funeral: mini pugs dig a grave, the body sinks in, a mound and a little cross - and one howls on top. */
    static final class Funeral extends AbstractKillEffect {
        private static final int ARRIVE = 16, DIG = 30, MOURN = 50;

        Funeral() {
            super("funeral", "Good Boy Funeral");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(body, at, velocity, 60, this::bury);
        }

        private void bury(ArmorStand body) {
            World w = body.getWorld();
            Location centre = body.getLocation();
            float yaw = centre.getYaw();
            BlockData ground = KillFx.groundBlockData(centre.clone().subtract(0, 0.5, 0));
            ThreadLocalRandom r = ThreadLocalRandom.current();
            List<MiniPug> pugs = new ArrayList<>();
            Location[] spots = new Location[3];
            for (int i = 0; i < 3; i++) {
                double a = Math.toRadians(yaw) + i * Math.PI * 2 / 3 + 0.5;
                spots[i] = centre.clone().add(Math.cos(a) * 1.0, 0, Math.sin(a) * 1.0);
                Location from = centre.clone().add(Math.cos(a) * 8, 0, Math.sin(a) * 8);
                pugs.add(new MiniPug(from, flatDir(from, centre)));
            }
            KillFx.Rig[] grave = {null};
            Runnable cleanup = () -> {
                if (body.isValid()) body.remove();
                pugs.forEach(MiniPug::remove);
                if (grave[0] != null) grave[0].remove();
            };
            KillFx.loop(w, age -> {
                if (age <= ARRIVE) {
                    for (int i = 0; i < 3; i++) {
                        if (pugs.get(i).runTo(spots[i], 0.55, age)) pugs.get(i).place(spots[i], flatDir(spots[i], centre), 0, 0, 0);
                    }
                    if (age % 5 == 0) yap(centre);
                    return true;
                }
                if (age <= ARRIVE + DIG) { // dig
                    int t = age - ARRIVE;
                    for (int i = 0; i < 3; i++) {
                        MiniPug p = pugs.get(i);
                        p.place(spots[i], flatDir(spots[i], centre), 0, -25 + Math.sin((t + i) * 1.4) * 10, 0);
                        if ((t + i) % 2 == 0) w.spawnParticle(Particle.BLOCK, p.mouth().subtract(0, 0.3, 0), 6, 0.15, 0.1, 0.15, 0.1, ground);
                    }
                    if (t % 3 == 0) KillFx.sound(centre, Sound.BLOCK_ROOTED_DIRT_BREAK, 1.0f, (float) r.nextDouble(0.9, 1.3));
                    if (body.isValid()) { // it sinks into the hole
                        body.setGravity(false);
                        Location b = centre.clone().subtract(0, 2.2 * t / DIG, 0);
                        b.setYaw(yaw);
                        body.teleport(b);
                    }
                    if (t == DIG) {
                        if (body.isValid()) body.remove();
                        Quaternionf rot = KillFx.facing(yaw);
                        grave[0] = new KillFx.Rig()
                                .part(Material.COARSE_DIRT, -0.5f, 0, -0.95f, 1.0f, 0.28f, 1.9f)
                                .part(Material.DARK_OAK_PLANKS, -0.05f, 0, 0.85f, 0.1f, 0.95f, 0.1f)
                                .part(Material.DARK_OAK_PLANKS, -0.28f, 0.58f, 0.85f, 0.56f, 0.1f, 0.1f)
                                .spawn(centre, rot);
                        w.spawnParticle(Particle.BLOCK, centre, 40, 0.6, 0.2, 0.9, 0.1, ground);
                        KillFx.sound(centre, Sound.BLOCK_GRAVEL_PLACE, 1.4f, 0.8f);
                    }
                    return true;
                }
                int t = age - ARRIVE - DIG;
                // One hops onto the mound and howls; the others wander off.
                MiniPug mourner = pugs.get(0);
                Location top = centre.clone().add(0, 0.28, 0);
                if (t <= 6) mourner.place(centre.clone().add(spots[0].toVector().subtract(centre.toVector()).multiply(1 - t / 6.0)).add(0, 0.28 * t / 6.0, 0),
                        flatDir(spots[0], centre), Math.sin(t / 6.0 * Math.PI) * 0.5, 0, 0);
                else mourner.place(top, flatDir(spots[0], centre).multiply(-1), 0, t % 30 < 12 ? 35 : 5, 0); // nose up to howl
                if (t == 9 || t == 32) KillFx.sound(top, Sound.ENTITY_WOLF_SAD_WHINE, 1.6f, 0.8f);
                for (int i = 1; i < 3; i++) {
                    Vector away = flatDir(centre, spots[i]);
                    pugs.get(i).place(spots[i].clone().add(away.clone().multiply(t * 0.12)), away, Math.abs(Math.sin((t + i) * 0.8)) * 0.12, 0, 0);
                }
                if (t >= MOURN) {
                    pugs.forEach(MiniPug::remove);
                    if (grave[0] != null) grave[0].shrinkAway(8);
                    return false;
                }
                return true;
            }, cleanup);
        }
    }

    // =====================================================================================================
    /** Fetch: a mini pug leaps up, bites their head off and runs laps with it, the others chasing - the body just stands there. */
    static final class Fetch extends AbstractKillEffect {
        private static final int ARRIVE = 14, LAPS = 54, LEAVE = 18;

        Fetch() {
            super("fetch", "Fetch");
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(body, at, velocity, 60, this::fetch);
        }

        private void fetch(ArmorStand body) {
            World w = body.getWorld();
            Location centre = body.getLocation();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            double a0 = r.nextDouble(0, Math.PI * 2);
            Location from = centre.clone().add(Math.cos(a0) * 8, 0, Math.sin(a0) * 8);
            MiniPug fetcher = new MiniPug(from, flatDir(from, centre));
            List<MiniPug> chasers = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Location c = centre.clone().add(Math.cos(a0 + 1 + i) * 9, 0, Math.sin(a0 + 1 + i) * 9);
                chasers.add(new MiniPug(c, flatDir(c, centre)));
            }
            ItemDisplay[] head = {null};
            double radius = 2.6;
            Runnable cleanup = () -> {
                fetcher.remove();
                chasers.forEach(MiniPug::remove);
                if (head[0] != null && head[0].isValid()) head[0].remove();
                if (body.isValid()) body.remove();
            };
            KillFx.loop(w, age -> {
                Location neck = centre.clone().add(0, 1.45, 0);
                if (age <= ARRIVE) { // runs in and leaps for the head
                    Location stop = centre.clone().add(flatDir(centre, from).multiply(0.6));
                    double t = age / (double) ARRIVE;
                    Location p = from.clone().add(stop.toVector().subtract(from.toVector()).multiply(t));
                    double jump = t > 0.6 ? Math.sin((t - 0.6) / 0.4 * Math.PI / 2) * 1.35 : Math.abs(Math.sin(age * 0.9)) * 0.15;
                    fetcher.place(p, flatDir(from, centre), jump, t > 0.6 ? -25 : 0, 0);
                    for (MiniPug c : chasers) c.runTo(centre.clone().add(flatDir(centre, c.feet).multiply(radius + 1)), 0.4, age);
                    if (age == ARRIVE && body.isValid()) { // CHOMP
                        ItemStack h = takeHead(body);
                        if (h != null) head[0] = carried(fetcher.mouth(), h);
                        w.spawnParticle(Particle.DUST, neck, 30, 0.15, 0.15, 0.15, 0, BLOOD);
                        KillFx.sound(neck, Sound.ENTITY_FOX_BITE, 1.4f, 1.5f);
                        KillFx.sound(neck, Sound.ENTITY_WOLF_PUGLIN_AMBIENT, 1.2f, 1.8f);
                    }
                    return true;
                }
                int t = age - ARRIVE;
                if (body.isValid() && t % 2 == 0) w.spawnParticle(Particle.DUST, neck, 3, 0.05, 0.05, 0.05, 0, BLOOD);
                if (t <= LAPS) { // laps around the body, the others chasing
                    double ang = a0 + t * 0.22;
                    for (int i = -1; i < 2; i++) {
                        MiniPug p = i < 0 ? fetcher : chasers.get(i);
                        double my = ang - (i + 1) * 0.75;
                        Location spot = centre.clone().add(Math.cos(my) * radius, 0, Math.sin(my) * radius);
                        Vector run = new Vector(-Math.sin(my), 0, Math.cos(my));
                        p.place(spot, run, Math.abs(Math.sin((t + i * 3) * 0.9)) * 0.18, 0, 0);
                    }
                    if (t % 4 == 0) yap(centre);
                    if (t % 7 == 0) KillFx.sound(centre, Sound.ENTITY_WOLF_PUGLIN_PANT, 0.9f, 1.7f);
                } else { // off they go, still chasing
                    Vector out = flatDir(centre, fetcher.feet);
                    fetcher.place(fetcher.feet.clone().add(out.clone().multiply(0.45)), out, Math.abs(Math.sin(t * 0.9)) * 0.18, 0, 0);
                    for (MiniPug c : chasers) {
                        Vector to = flatDir(c.feet, fetcher.feet);
                        c.place(c.feet.clone().add(to.multiply(0.45)), flatDir(c.feet, fetcher.feet), Math.abs(Math.sin((t + 2) * 0.9)) * 0.18, 0, 0);
                    }
                    if (t == LAPS + 4 && body.isValid()) { // the body finally keels
                        w.spawnParticle(Particle.CLOUD, KillFx.chest(body), 12, 0.3, 0.5, 0.3, 0.02);
                        body.remove();
                    }
                    if (t >= LAPS + LEAVE) {
                        cleanup.run();
                        return false;
                    }
                }
                if (head[0] != null && head[0].isValid()) {
                    head[0].teleport(AbstractDisplayBuilder.canonical(fetcher.mouth()));
                }
                return true;
            }, cleanup);
        }
    }
}
