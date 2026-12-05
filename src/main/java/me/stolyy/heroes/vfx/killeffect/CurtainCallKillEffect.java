package me.stolyy.heroes.vfx.killeffect;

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
 * Curtain Call (general): a little theatre rises up out of the ground around them, flat by painted flat - a starry
 * backdrop, cut-out pines, red velvet curtains, a gilded proscenium - and a spotlight clicks on. They take a bow;
 * roses land at their feet. The curtains sweep shut... "THE END" drops down on its ropes... and when the curtains
 * open again the stage is empty but for a rose in the spotlight. Click. It all sinks away. Hero4Pack
 * {@code killeffect_curtaincall_*}: every piece a flat plane at its own depth.
 */
final class CurtainCallKillEffect implements KillEffects.KillEffect {
    /** A flat: its texture, size (blocks), depth (+ toward the viewer), and when it rises. */
    private record Flat(String model, float w, float h, float z, int at) {}
    private static final Flat BACKDROP = new Flat("backdrop", 4.5f, 3.5f, -1.5f, 1),
            FLATS = new Flat("flats", 4.5f, 2.5f, -0.8f, 3),
            ARCH = new Flat("arch", 5f, 4.5f, 1.25f, 5),
            CURTAIN = new Flat("curtain", 2f, 4f, 1.0f, 5),
            SIGN = new Flat("sign", 3.5f, 2.5f, 1.12f, 0),
            BEAM = new Flat("beam", 1.8f, 4.2f, 0.3f, 0);
    private static final float FLOOR_W = 5, FLOOR_D = 3, FLOOR_Z = -0.15f;
    /** The curtains' outer edge, and how much of each shows gathered at the side when they're open. */
    private static final float EDGE = 1.95f, GATHERED = 0.5f, MEET = 0.05f;
    private static final float SIGN_Y = 1.5f;

    private static final int RISE_IN = 8, SPOT = 14, BOW = 17, BOW_IN = 5, BOW_UP = 30, CLOSE = 38, CLOSE_IN = 8,
            SIGN_AT = CLOSE + CLOSE_IN + 2, SIGN_IN = 6, SIGN_UP = SIGN_AT + 20, SIGN_UP_IN = 4, OPEN = SIGN_UP + SIGN_UP_IN + 2,
            OPEN_IN = 8, SPOT2 = OPEN + OPEN_IN + 2, CLICK = SPOT2 + 8, SINK = CLICK + 4, SINK_IN = 10, END = SINK + SINK_IN + 1;
    private static final int[] ROSES = {20, 23, 26};

    @Override
    public String id() {
        return "curtaincall";
    }

    @Override
    public String displayName() {
        return "Curtain Call";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
        Player owner = KillFx.owner;
        float face = at.getYaw();
        if (owner != null) {
            Vector to = owner.getLocation().toVector().subtract(at.toVector());
            if (to.getX() * to.getX() + to.getZ() * to.getZ() > 0.01) face = (float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
        }
        float f = face;
        KillFx.afterLanding(body, at, velocity, 60, b -> run(b, f));
    }

    private void run(ArmorStand body, float face) {
        body.setGravity(false);
        body.setVelocity(new Vector());
        body.setRotation(face, 0); // facing their audience
        Location spot = body.getLocation();
        spot.setYaw(0);
        spot.setPitch(0);
        World w = spot.getWorld();
        Location mid = spot.clone().add(0, 1.2, 0);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        List<ItemDisplay> all = new ArrayList<>();
        ItemDisplay backdrop = display(w, spot, BACKDROP.model, all), flats = display(w, spot, FLATS.model, all),
                arch = display(w, spot, ARCH.model, all), left = display(w, spot, CURTAIN.model, all),
                right = display(w, spot, CURTAIN.model, all), floor = display(w, spot, "floor", all);
        ItemDisplay[] beam = {null}, pool = {null}, sign = {null};
        float[] rise = {0}; // how far it's all sunk (for the end)
        for (Flat fl : new Flat[]{BACKDROP, FLATS, ARCH}) displayOf(fl, backdrop, flats, arch).setTransformationMatrix(flatM(face, fl, 0, -fl.h - 0.2f));
        left.setTransformationMatrix(curtainM(face, -1, 1, -CURTAIN.h - 0.2f));
        right.setTransformationMatrix(curtainM(face, 1, 1, -CURTAIN.h - 0.2f));
        floor.setTransformationMatrix(floorM(face, 0.01f, 0));
        List<Rose> roses = new ArrayList<>();
        KillFx.sound(spot, Sound.BLOCK_PISTON_EXTEND, 1.2f, 0.5f);

        KillFx.loop(t -> {
            if (!arch.isValid()) return cleanup(body, all);

            // ---- the stage rises out of the ground, back to front; the floor unrolls under them
            if (t <= 6) place(floor, floorM(face, (float) Math.min(1, t / 6.0), 0), 1);
            for (Flat fl : new Flat[]{BACKDROP, FLATS, ARCH}) {
                int s = t - fl.at;
                if (s > 0 && s <= RISE_IN) {
                    double k = s / (double) RISE_IN;
                    place(displayOf(fl, backdrop, flats, arch), flatM(face, fl, 0, (float) ((-fl.h - 0.2) * Math.pow(1 - k, 3))), 1);
                }
            }
            int cs = t - CURTAIN.at;
            if (cs > 0 && cs <= RISE_IN) {
                float y = (float) ((-CURTAIN.h - 0.2) * Math.pow(1 - cs / (double) RISE_IN, 3));
                place(left, curtainM(face, -1, 1, y), 1);
                place(right, curtainM(face, 1, 1, y), 1);
            }
            if (t == 4 || t == 7 || t == 10 || t == 13) // a little fanfare
                KillFx.sound(mid, Sound.BLOCK_NOTE_BLOCK_BELL, 1.4f, new float[]{0.7f, 0.9f, 1.05f, 1.4f}[(t - 4) / 3]);

            // ---- spotlight
            if (t == SPOT || t == SPOT2) {
                beam[0] = display(w, spot, BEAM.model, all);
                beam[0].setBrightness(new Display.Brightness(15, 15));
                beam[0].setTransformationMatrix(flatM(face, BEAM, 0, 0));
                pool[0] = display(w, spot, "spot", all);
                pool[0].setBrightness(new Display.Brightness(15, 15));
                pool[0].setTransformationMatrix(poolM(face));
                KillFx.sound(mid, Sound.BLOCK_LEVER_CLICK, 1.6f, 0.6f);
                KillFx.sound(mid, Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 2.0f);
            }

            // ---- they take a bow
            if (body.isValid() && t > BOW && t <= BOW_UP + BOW_IN) {
                double k = t <= BOW + BOW_IN ? (t - BOW) / (double) BOW_IN : t <= BOW_UP ? 1 : 1 - (t - BOW_UP) / (double) BOW_IN;
                double e = k * k * (3 - 2 * k);
                body.setBodyPose(new EulerAngle(Math.toRadians(32 * e), 0, 0));
                body.setHeadPose(new EulerAngle(Math.toRadians(50 * e), 0, 0));
                body.setRightArmPose(new EulerAngle(Math.toRadians(-25 * e), 0, Math.toRadians(4)));
                body.setLeftArmPose(new EulerAngle(Math.toRadians(-25 * e), 0, Math.toRadians(-4)));
                if (t == BOW + 1 || t == BOW + 6 || t == BOW + 11)
                    KillFx.sound(mid, Sound.ENTITY_VILLAGER_CELEBRATE, 1.2f, 1.2f + rnd.nextFloat() * 0.4f);
            }
            for (int r : ROSES) if (t == r) { // roses from the audience
                Vector3f p = new Vector3f(rnd.nextFloat(-0.8f, 0.8f), 1.7f, 3.4f);
                Vector3f v = new Vector3f(-p.x * 0.07f + rnd.nextFloat(-0.02f, 0.02f), 0.22f, rnd.nextFloat(-0.32f, -0.26f));
                roses.add(new Rose(w, spot, face, p, v, all));
                KillFx.sound(mid, Sound.ENTITY_SNOWBALL_THROW, 0.8f, 1.4f);
            }
            for (Rose r : roses) r.step(face);

            // ---- the curtains sweep shut
            if (t > CLOSE && t <= CLOSE + CLOSE_IN) {
                double k = (t - CLOSE) / (double) CLOSE_IN;
                float shut = (float) (k * k * (3 - 2 * k));
                place(left, curtainM(face, -1, 1 - shut, 0), 1);
                place(right, curtainM(face, 1, 1 - shut, 0), 1);
                if (t == CLOSE + 1) KillFx.sound(mid, Sound.ITEM_ARMOR_EQUIP_LEATHER, 1.6f, 0.5f);
                if (t == CLOSE + CLOSE_IN) {
                    KillFx.sound(mid, Sound.BLOCK_WOOL_PLACE, 1.4f, 0.6f);
                    if (body.isValid()) body.remove();
                    if (beam[0] != null) { beam[0].remove(); beam[0] = null; }
                    if (pool[0] != null) { pool[0].remove(); pool[0] = null; }
                }
            }

            // ---- THE END
            if (t == SIGN_AT) {
                sign[0] = display(w, spot, SIGN.model, all);
                sign[0].setTransformationMatrix(signM(face, 4.5f, 0));
                KillFx.sound(mid, Sound.BLOCK_CHAIN_PLACE, 1.4f, 0.6f);
            } else if (t > SIGN_AT && t < SIGN_UP && sign[0] != null) {
                int s = t - SIGN_AT;
                float y = s <= SIGN_IN ? (float) (SIGN_Y + 3 * Math.pow(1 - s / (double) SIGN_IN, 2)) : SIGN_Y;
                float swing = s <= SIGN_IN ? 0 : (float) (7 * Math.sin((s - SIGN_IN) * 0.7) * Math.exp(-(s - SIGN_IN) / 5.0));
                place(sign[0], signM(face, y, swing), 1);
                if (s == SIGN_IN) {
                    KillFx.sound(mid, Sound.BLOCK_WOOD_HIT, 1.6f, 0.7f);
                    KillFx.sound(mid, Sound.BLOCK_CHAIN_HIT, 1.2f, 0.8f);
                }
            } else if (t > SIGN_UP && t <= SIGN_UP + SIGN_UP_IN && sign[0] != null) {
                double k = (t - SIGN_UP) / (double) SIGN_UP_IN;
                place(sign[0], signM(face, (float) (SIGN_Y + 3 * k * k), 0), 1);
                if (t == SIGN_UP + SIGN_UP_IN) { sign[0].remove(); sign[0] = null; }
            }

            // ---- open again: nobody there
            if (t > OPEN && t <= OPEN + OPEN_IN) {
                double k = (t - OPEN) / (double) OPEN_IN;
                float open = (float) (k * k * (3 - 2 * k));
                place(left, curtainM(face, -1, open, 0), 1);
                place(right, curtainM(face, 1, open, 0), 1);
                if (t == OPEN + 1) KillFx.sound(mid, Sound.ITEM_ARMOR_EQUIP_LEATHER, 1.6f, 0.6f);
            }
            if (t == CLICK) { // click.
                if (beam[0] != null) { beam[0].remove(); beam[0] = null; }
                if (pool[0] != null) { pool[0].remove(); pool[0] = null; }
                KillFx.sound(mid, Sound.BLOCK_LEVER_CLICK, 1.6f, 0.5f);
            }

            // ---- and it all sinks away
            if (t > SINK && t <= SINK + SINK_IN) {
                double k = (t - SINK) / (double) SINK_IN;
                rise[0] = (float) (-4.8 * k * k);
                for (Flat fl : new Flat[]{BACKDROP, FLATS, ARCH}) place(displayOf(fl, backdrop, flats, arch), flatM(face, fl, 0, rise[0]), 1);
                place(left, curtainM(face, -1, 1, rise[0]), 1);
                place(right, curtainM(face, 1, 1, rise[0]), 1);
                place(floor, floorM(face, (float) (1 - k), 0), 1);
                if (t == SINK + 1) {
                    for (Rose r : roses) { w.spawnParticle(Particle.CLOUD, r.at(spot, face), 3, 0.05, 0.05, 0.05, 0.01); r.d.remove(); }
                    KillFx.sound(spot, Sound.BLOCK_PISTON_CONTRACT, 1.2f, 0.5f);
                }
            }
            if (t >= END) return cleanup(body, all);
            return true;
        });
    }

    /** A rose tossed onto the stage: flies, tumbling, and lands lying on the boards. */
    private static final class Rose {
        final ItemDisplay d;
        final Vector3f p, v;
        float spin;
        boolean landed;

        Rose(World w, Location spot, float face, Vector3f p, Vector3f v, List<ItemDisplay> all) {
            this.p = p;
            this.v = v;
            this.spin = ThreadLocalRandom.current().nextFloat(360);
            ItemStack poppy = new ItemStack(Material.POPPY);
            d = w.spawn(spot, ItemDisplay.class, e -> {
                KillFx.tag(e);
                e.setItemStack(poppy);
                e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                e.setViewRange(2f);
            });
            all.add(d);
            d.setTransformationMatrix(m(face));
        }

        void step(float face) {
            if (landed || !d.isValid()) return;
            v.y -= 0.05f;
            p.add(v);
            spin += 40;
            if (p.y <= 0.05f) {
                p.y = 0.05f;
                landed = true;
                place(d, local(face).translate(p).rotateY((float) Math.toRadians(spin)).rotateX((float) Math.toRadians(90)).scale(0.45f), 2);
                return;
            }
            place(d, m(face), 1);
        }

        private Matrix4f m(float face) {
            return local(face).translate(p).rotateZ((float) Math.toRadians(spin)).scale(0.45f);
        }

        Location at(Location spot, float face) {
            Vector3f wp = local(face).transformPosition(new Vector3f(p));
            return spot.clone().add(wp.x, wp.y, wp.z);
        }
    }

    private static boolean cleanup(ArmorStand body, List<ItemDisplay> all) {
        if (body.isValid()) body.remove();
        all.forEach(d -> { if (d.isValid()) d.remove(); });
        return false;
    }

    // ------------------------------------------------------------------ where things are (+Z toward the viewer)

    private static Matrix4f local(float face) {
        return new Matrix4f().rotateY((float) Math.toRadians(-face));
    }

    /** A flat standing with its bottom middle at ({@code x}, {@code y}); the half-turn undoes the item display's own. */
    private static Matrix4f flatM(float face, Flat f, float x, float y) {
        return local(face).translate(x, y, f.z).scale(f.w, f.h, 1).translate(0, 0.5f, 0).rotateY((float) Math.PI);
    }

    /** A curtain on {@code side} (-1 left, 1 right), {@code open} 0 (shut) to 1 (gathered at the side). */
    private static Matrix4f curtainM(float face, int side, float open, float y) {
        float inner = MEET + (EDGE - GATHERED - MEET) * open; // its inside edge, from the middle
        float width = EDGE - inner, centre = side * (inner + width / 2);
        return local(face).translate(centre, y, CURTAIN.z).scale(width, CURTAIN.h, 1).translate(0, 0.5f, 0)
                .rotateY((float) Math.PI);
    }

    private static Matrix4f floorM(float face, float unroll, float y) {
        return local(face).translate(0, 0.02f + y, FLOOR_Z).scale(FLOOR_W * Math.max(0.01f, unroll), 1, FLOOR_D)
                .rotateY((float) Math.PI);
    }

    private static Matrix4f poolM(float face) {
        return local(face).translate(0, 0.035f, 0.05f).scale(1.8f, 1, 0.9f).rotateY((float) Math.PI);
    }

    /** The sign, its bottom at {@code y}, swinging {@code swing} degrees from where its ropes go up out of sight. */
    private static Matrix4f signM(float face, float y, float swing) {
        float pivot = y + SIGN.h + 1;
        return local(face).translate(0, pivot, SIGN.z).rotateZ((float) Math.toRadians(swing)).translate(0, -SIGN.h - 1, 0)
                .scale(SIGN.w, SIGN.h, 1).translate(0, 0.5f, 0).rotateY((float) Math.PI);
    }

    private static ItemDisplay displayOf(Flat f, ItemDisplay backdrop, ItemDisplay flats, ItemDisplay arch) {
        return f == BACKDROP ? backdrop : f == FLATS ? flats : arch;
    }

    // ------------------------------------------------------------------ spawning

    private static ItemDisplay display(World w, Location spot, String model, List<ItemDisplay> all) {
        ItemStack it = new ItemStack(Material.STICK);
        it.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                net.kyori.adventure.key.Key.key("minecraft", "killeffect_curtaincall_" + model));
        ItemDisplay d = w.spawn(spot, ItemDisplay.class, e -> {
            KillFx.tag(e);
            e.setItemStack(it);
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            e.setViewRange(2f);
        });
        all.add(d);
        return d;
    }

    private static void place(Display d, Matrix4f m, int ticks) {
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformationMatrix(m);
    }
}
