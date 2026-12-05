package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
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
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Out of Thin Air (Voidcrawler): the way he took the artifact from Warlords Armory. A jagged tear in reality rips open
 * in the air over them (Hero4Pack {@code killeffect_thinair_*}), and the killer's own Voidcrawler weapon - whatever skin
 * they have on - stabs down out of it, straight through them into the ground. The blade glows and drinks them in: they
 * come apart into violet shards that stream up it into the tear, until there's nothing left. Then it's pulled back
 * through and the tear seals, as if he was never there.
 */
final class ThinAirKillEffect implements KillEffects.KillEffect {
    private static final String HERO = "voidcrawler";
    /**
     * How a skin's weapon model sits: its size-up, its middle's height in NONE mode at scale 1 (blocks), its length at
     * scale 1 (blocks), and the turn that puts its flat side to the viewer.
     */
    private record Fit(float scale, float mid, float length, float turn) {}
    // Each skin's weapon, measured from its model (y span in pixels), sized so the blade comes out ~4 blocks long
    private static final Fit SWORD = new Fit(1.4f, 9 / 16f - 0.5f, 46 / 16f, -90); // default: y -14..32, wide along z
    private static final java.util.Map<String, Fit> FITS = java.util.Map.of(
            "default", SWORD,
            "masterskin", new Fit(1.36f, 7.5f / 16 - 0.5f, 47 / 16f, 0), // y -16..31, flat
            "requiem", new Fit(4.27f, 7.5f / 16 - 0.5f, 15 / 16f, 0), // y 0..15
            "zombievoid", new Fit(3.76f, 9.5f / 16 - 0.5f, 17 / 16f, 0), // y 1..18
            "classy", new Fit(1.88f, 7 / 16f - 0.5f, 34 / 16f, 0)); // y -10..24
    private static final Fit OTHER = new Fit(2.5f, 0, 1, 0);

    private static final int OPEN = 8, STAB = 10, HIT = STAB + 3, ABSORB = HIT + 2, ABSORB_END = ABSORB + 20,
            RETRACT = ABSORB_END + 6, CLOSE = RETRACT + 4, CLOSE_IN = 6, END = CLOSE + CLOSE_IN + 1;
    private static final double TIP = -0.35; // the tip ends up in the ground
    private static final float TEAR_W = 1.5f, TEAR_H = 3.0f, RIM_GROW = 1.07f;
    private static final float TEAR_BACK = 0.26f, RIM_BACK = 0.21f; // behind the blade, from the viewer
    private static final Color GLOW = Color.fromRGB(190, 80, 255);

    @Override
    public String id() {
        return "outofthinair";
    }

    @Override
    public String displayName() {
        return "Out of Thin Air";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
        Player owner = KillFx.owner;
        // it faces whoever's effect it is (a preview's body stands in front of the one previewing); else the body's way
        float face = at.getYaw();
        if (owner != null) {
            Vector to = owner.getLocation().toVector().subtract(at.toVector());
            if (to.getX() * to.getX() + to.getZ() * to.getZ() > 0.01) face = (float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
        }
        HeroSkin skin = owner != null ? CosmeticManager.resolveEffectiveSkin(owner, HERO) : null;
        if (skin == null) skin = CosmeticManager.resolveSkin(HERO, "default");
        ItemStack weapon = skin != null ? CosmeticManager.buildPrimaryItem(HERO, skin) : new ItemStack(Material.NETHERITE_SWORD);
        Fit fit = skin == null ? OTHER : FITS.getOrDefault(skin.getId(), OTHER);
        float f = face;
        KillFx.afterLanding(body, at, velocity, 60, b -> run(b, f, weapon, fit));
    }

    private void run(ArmorStand body, float face, ItemStack weapon, Fit fit) {
        body.setGravity(false);
        body.setVelocity(new Vector());
        Location spot = body.getLocation();
        spot.setYaw(0);
        spot.setPitch(0);
        World w = spot.getWorld();
        float length = fit.length * fit.scale;
        float pommel = (float) (TIP + length); // where the hilt's end hangs, in the tear
        float tearY = pommel + 0.15f;
        Location tearAt = spot.clone().add(0, tearY, 0);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        ItemDisplay voidPlane = display(w, spot, "void"), rim = display(w, spot, "rim");
        voidPlane.setTransformationMatrix(tear(tearY, face, 0, TEAR_BACK, 1));
        rim.setTransformationMatrix(tear(tearY, face, 0, RIM_BACK, RIM_GROW));
        ItemDisplay[] sword = {null};
        List<Shard> shards = new ArrayList<>();
        List<Blood> blood = new ArrayList<>();

        KillFx.sound(tearAt, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.5f);
        KillFx.sound(tearAt, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.0f, 0.6f);
        KillFx.loop(t -> {
            if (!voidPlane.isValid() || !rim.isValid()) return cleanup(voidPlane, rim, sword[0], shards, blood, body);

            // ---- the tear rips open, overshooting a touch, crackling at its edges; they look up at it
            if (t <= OPEN) {
                double k = t / (double) OPEN;
                double open = k < 0.7 ? 1.12 * (1 - Math.pow(1 - k / 0.7, 3)) : 1.12 - 0.12 * (k - 0.7) / 0.3;
                placeTear(voidPlane, rim, tearY, face, open, 1);
                if (body.isValid()) body.setHeadPose(new EulerAngle(Math.toRadians(-45 * k), 0, 0));
                if (t == 4) KillFx.sound(tearAt, Sound.BLOCK_GLASS_BREAK, 1.0f, 0.5f);
            }

            // ---- the weapon stabs down out of it: its hilt stays in the tear, the blade shoots out
            if (t == STAB) {
                sword[0] = w.spawn(spot, ItemDisplay.class, d -> {
                    KillFx.tag(d);
                    d.setItemStack(weapon);
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                    d.setViewRange(2f);
                    d.setTransformationMatrix(sword(fit, pommel, face, 0.05f));
                });
                KillFx.sound(tearAt, Sound.ITEM_TRIDENT_THROW, 1.4f, 0.6f);
            } else if (t == STAB + 1 && sword[0] != null) {
                place(sword[0], sword(fit, pommel, face, 1), HIT - STAB - 1);
            }
            if (t == HIT) { // through them, into the ground
                w.playSound(spot, "melee.sword.meleehit", 1.6f, 0.7f);
                KillFx.sound(spot, Sound.ITEM_TRIDENT_HIT, 1.4f, 0.6f);
                KillFx.sound(spot, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.2f, 0.6f);
                w.spawnParticle(Particle.BLOCK, spot, 14, 0.2, 0.05, 0.2, 0.1,
                        spot.clone().subtract(0, 0.5, 0).getBlock().getBlockData());
                if (body.isValid()) {
                    body.setHeadPose(new EulerAngle(Math.toRadians(-60), 0, 0));
                    body.setRightArmPose(new EulerAngle(Math.toRadians(-20), 0, Math.toRadians(70)));
                    body.setLeftArmPose(new EulerAngle(Math.toRadians(-20), 0, Math.toRadians(-70)));
                }
                placeTear(voidPlane, rim, tearY, face, 1.15, 1); // the tear jolts with it
                KillFx.sound(spot, Sound.ENTITY_SLIME_SQUISH, 1.2f, 0.6f);
                for (int i = 0; i < 16; i++) { // blood sprays out of them
                    double a = rnd.nextDouble(Math.PI * 2), sp = rnd.nextDouble(0.1, 0.3);
                    Vector3f p = new Vector3f((float) rnd.nextDouble(-0.12, 0.12), (float) rnd.nextDouble(0.9, 1.2),
                            (float) rnd.nextDouble(-0.12, 0.12));
                    Vector3f v = new Vector3f((float) (Math.cos(a) * sp), (float) rnd.nextDouble(0.08, 0.32),
                            (float) (Math.sin(a) * sp));
                    blood.add(new Blood(display(w, spot, "blood"), p, v, rnd.nextFloat(0.12f, 0.24f), rnd.nextFloat(360)));
                }
            } else if (t == HIT + 2) {
                placeTear(voidPlane, rim, tearY, face, 1.0, 3);
            }

            // ---- the blade glows and drinks them in: shards of them stream up it into the tear
            if (t == ABSORB && sword[0] != null) {
                sword[0].setGlowColorOverride(GLOW);
                sword[0].setGlowing(true);
                KillFx.sound(spot, Sound.BLOCK_BEACON_POWER_SELECT, 1.2f, 1.4f);
            }
            if (t >= ABSORB && t < ABSORB_END) {
                int s = t - ABSORB;
                double k = s / (double) (ABSORB_END - ABSORB);
                // they come apart a piece at a time, from the feet up - each piece bursting into shards
                if (s == 0 && body.isValid() && !body.getEquipment().getChestplate().getType().isAir())
                    body.setInvisible(true); // just their gear shows, so a piece gone is really gone
                for (Piece p : Piece.values()) {
                    if (s != p.at) continue;
                    if (body.isValid()) p.strip(body);
                    for (int i = 0; i < 8; i++) shards.add(shard(w, spot, rnd, p.lo, p.hi, t));
                    KillFx.sound(spot.clone().add(0, (p.lo + p.hi) / 2, 0), Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1.2f,
                            0.7f + p.ordinal() * 0.15f);
                }
                double left = 0.05; // what's still there streams off too
                for (Piece p : Piece.values()) if (s >= p.at) left = p.hi;
                if (left < 1.85) shards.add(shard(w, spot, rnd, left, 1.85, t));
                if (body.isValid()) {
                    double shake = (t % 2 == 0 ? 1 : -1) * 4 * (1 - k);
                    body.setRightArmPose(new EulerAngle(Math.toRadians(-20 + shake), 0, Math.toRadians(70 - 30 * k)));
                    body.setLeftArmPose(new EulerAngle(Math.toRadians(-20 - shake), 0, Math.toRadians(-70 + 30 * k)));
                }
                if (s % 4 == 0) KillFx.sound(spot, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 0.6f + (float) k);
                if (s % 2 == 0 && s < Piece.CHEST.at) { // and it runs out of the wound, down the blade
                    Vector3f p = new Vector3f((float) rnd.nextDouble(-0.08, 0.08), 1.0f,
                            (float) rnd.nextDouble(-0.08, 0.08));
                    Vector3f v = new Vector3f((float) rnd.nextDouble(-0.03, 0.03), 0, (float) rnd.nextDouble(-0.03, 0.03));
                    blood.add(new Blood(display(w, spot, "blood"), p, v, rnd.nextFloat(0.1f, 0.16f), rnd.nextFloat(360)));
                }
            }
            for (Blood b : blood) b.step();
            if (t == ABSORB_END) { // gone - all of them, into the blade
                if (body.isValid()) body.remove();
                w.spawnParticle(Particle.REVERSE_PORTAL, spot.clone().add(0, 0.5, 0), 12, 0.15, 0.3, 0.15, 0.02);
                w.playSound(spot, "duskcrawler.crystal", 1.0f, 1.2f);
                KillFx.sound(spot, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1.2f, 0.7f);
            }
            for (Shard s : shards) s.step(t, pommel);
            shards.removeIf(s -> !s.alive());

            // ---- pulled back through, and the tear seals
            if (t == RETRACT && sword[0] != null) {
                sword[0].setGlowing(false);
                place(sword[0], sword(fit, pommel, face, 0.05f), CLOSE - RETRACT);
                KillFx.sound(tearAt, Sound.ITEM_TRIDENT_RETURN, 1.4f, 0.7f);
            }
            if (t == CLOSE && sword[0] != null) {
                sword[0].remove();
                sword[0] = null;
            }
            if (t == CLOSE) blood.forEach(b -> place(b.d, new Matrix4f().translate(b.p).scale(0.001f), CLOSE_IN)); // the mess fades
            if (t > CLOSE && t < END) {
                double k = (t - CLOSE) / (double) CLOSE_IN;
                placeTear(voidPlane, rim, tearY, face, 1 - k * k, 1);
                if (t == CLOSE + 1) KillFx.sound(tearAt, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.3f);
            }
            if (t >= END) {
                w.spawnParticle(Particle.REVERSE_PORTAL, tearAt, 16, 0.05, 0.6, 0.05, 0.03);
                KillFx.sound(tearAt, Sound.BLOCK_END_PORTAL_FRAME_FILL, 1.2f, 0.6f);
                return cleanup(voidPlane, rim, sword[0], shards, blood, body);
            }
            return true;
        });
    }

    /** The pieces they come apart in, feet first: when (ticks into the absorb), and how high it spans. */
    private enum Piece {
        BOOTS(3, 0.0, 0.35), LEGS(7, 0.1, 0.95), CHEST(11, 0.75, 1.5), HEAD(15, 1.45, 2.0);

        final int at;
        final double lo, hi;

        Piece(int at, double lo, double hi) {
            this.at = at;
            this.lo = lo;
            this.hi = hi;
        }

        void strip(ArmorStand body) {
            var eq = body.getEquipment();
            switch (this) {
                case BOOTS -> eq.setBoots(null);
                case LEGS -> eq.setLeggings(null);
                case CHEST -> {
                    eq.setChestplate(null);
                    eq.setItemInMainHand(null);
                    eq.setItemInOffHand(null);
                    body.setArms(false);
                }
                case HEAD -> eq.setHelmet(null);
            }
        }
    }

    /** A shard from somewhere between {@code lo} and {@code hi} over the feet. */
    private static Shard shard(World w, Location spot, ThreadLocalRandom rnd, double lo, double hi, int t) {
        double a = rnd.nextDouble(Math.PI * 2), r = rnd.nextDouble(0.1, 0.35);
        Vector3f from = new Vector3f((float) (Math.cos(a) * r), (float) rnd.nextDouble(lo, hi), (float) (Math.sin(a) * r));
        return new Shard(display(w, spot, "shard"), from, t, rnd.nextFloat(360));
    }

    /** A bit of them: a violet chip that flies in to the blade, then streams up it into the tear and is gone. */
    private static final class Shard {
        private static final int IN = 5, UP = 6;
        private final ItemDisplay d;
        private final Vector3f from;
        private final int born;
        private final float spin;

        Shard(ItemDisplay d, Vector3f from, int born, float spin) {
            this.d = d;
            this.from = from;
            this.born = born;
            this.spin = spin;
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformationMatrix(at(from, spin, 0.32f));
        }

        void step(int t, float pommel) {
            int s = t - born;
            if (s == 1) place(d, at(new Vector3f(0, from.y + 0.25f, 0), spin + 120, 0.26f), IN);
            else if (s == 1 + IN) place(d, at(new Vector3f(0, pommel, 0), spin + 300, 0.02f), UP);
            else if (s > 1 + IN + UP) d.remove();
        }

        boolean alive() {
            return d.isValid();
        }

        private static Matrix4f at(Vector3f p, float spin, float size) {
            return new Matrix4f().translate(p).rotateY((float) Math.toRadians(spin))
                    .rotateX((float) Math.toRadians(spin * 0.7)).scale(size);
        }
    }

    /**
     * A drop of blood: a little 3D cube that flies with gravity, tumbling, and flattens into a splat where it lands
     * (the ground's the feet's level).
     */
    private static final class Blood {
        private final ItemDisplay d;
        private final Vector3f p, v;
        private final float size;
        private float spin;
        private boolean landed;

        Blood(ItemDisplay d, Vector3f p, Vector3f v, float size, float spin) {
            this.d = d;
            this.p = p;
            this.v = v;
            this.size = size;
            this.spin = spin;
            d.setTransformationMatrix(drop());
        }

        void step() {
            if (landed || !d.isValid()) return;
            v.y -= 0.06f;
            v.x *= 0.97f;
            v.z *= 0.97f;
            p.add(v);
            spin += 30;
            if (p.y <= 0.02f) {
                p.y = 0.02f;
                landed = true;
                place(d, new Matrix4f().translate(p).rotateY((float) Math.toRadians(spin))
                        .scale(size * 2.6f, 0.03f, size * 2.6f), 2);
                return;
            }
            place(d, drop(), 1);
        }

        /** In the air: tumbling, stretched a little along its fall. */
        private Matrix4f drop() {
            return new Matrix4f().translate(p).rotateY((float) Math.toRadians(spin))
                    .rotateX((float) Math.toRadians(spin * 0.6)).scale(size, size * 1.3f, size);
        }
    }

    private static boolean cleanup(ItemDisplay voidPlane, ItemDisplay rim, ItemDisplay sword, List<Shard> shards,
                                   List<Blood> blood, ArmorStand body) {
        voidPlane.remove();
        rim.remove();
        if (sword != null) sword.remove();
        shards.forEach(s -> s.d.remove());
        blood.forEach(b -> b.d.remove());
        if (body.isValid()) body.remove();
        return false;
    }

    /**
     * The weapon, point down, its pommel at {@code pommel} over the feet and {@code grow} of its full size, flat side
     * to the viewer.
     */
    private static Matrix4f sword(Fit fit, float pommel, float face, float grow) {
        float s = fit.scale * grow;
        float mid = pommel - fit.length * s / 2;
        return new Matrix4f().translate(0, mid, 0)
                .rotateY((float) Math.toRadians(-face))
                .rotateY((float) Math.toRadians(fit.turn))
                .rotateZ((float) Math.PI)
                .scale(s)
                .translate(0, -fit.mid, 0);
    }

    /** A layer of the tear, {@code open} of its width, set {@code back} behind the blade from the viewer. */
    private static Matrix4f tear(float y, float face, double open, float back, float grow) {
        return new Matrix4f().translate(0, y, 0)
                .rotateY((float) Math.toRadians(-face))
                .translate(0, 0, -back)
                .scale((float) Math.max(0.001, TEAR_W * grow * open), TEAR_H * grow, 1)
                .rotateY((float) Math.PI);
    }

    private static void placeTear(ItemDisplay voidPlane, ItemDisplay rim, float y, float face, double open, int ticks) {
        place(voidPlane, tear(y, face, open, TEAR_BACK, 1), ticks);
        place(rim, tear(y, face, open, RIM_BACK, RIM_GROW), ticks);
    }

    private static ItemDisplay display(World w, Location spot, String model) {
        ItemStack it = new ItemStack(Material.STICK);
        it.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                net.kyori.adventure.key.Key.key("minecraft", "killeffect_thinair_" + model));
        return w.spawn(spot, ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(it);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setViewRange(2f);
            if (!model.equals("shard")) d.setBrightness(new Display.Brightness(15, 15));
        });
    }

    private static void place(Display d, Matrix4f m, int ticks) {
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformationMatrix(m);
    }
}
