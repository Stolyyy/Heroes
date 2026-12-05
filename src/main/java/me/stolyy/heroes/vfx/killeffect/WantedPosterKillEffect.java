package me.stolyy.heroes.vfx.killeffect;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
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
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Wanted Poster (general): out in the desert - far mesas and saguaros rise up as flat cut-outs - a wooden post slams
 * into the ground behind them and they throw their hands up. A poster flaps down onto it... *poof* - they're on it:
 * their face in the box, their name, a bounty. Two shots punch holes in it, CAUGHT is stamped across it, and a gust
 * tears it off the post and away while a tumbleweed rolls by. Hero4Pack {@code killeffect_wanted_*}, all flat layers.
 */
final class WantedPosterKillEffect implements KillEffects.KillEffect {
    /** A flat: texture, size (blocks), depth (+ toward the viewer), when it rises. */
    private record Flat(String model, float w, float h, float z, int at) {}
    private static final Flat MESAS = new Flat("mesas", 6f, 1.5f, -2.6f, 1), CACTI = new Flat("cacti", 5f, 1.75f, -1.5f, 3);
    private static final float POST_W = 0.5f, POST_H = 4f, POST_Z = -0.6f, POST_SUNK = -0.3f;
    /** The poster: 40 x 52 px at 16 px a block, hung by its top edge. */
    private static final float W = 2.5f, H = 3.25f, TOP = 3.4f, Z = -0.5f;
    private static final float PORTRAIT = 0.5f, PORTRAIT_Y = 23.5f / 16, NAME_Y = 40f / 16, BOUNTY_Y = 51f / 16, TEXT = 0.9f;
    /** Bullet holes: x, y on the poster, and how far in front of it - the one over the face sits in front of the
     *  (flattened, ~0.1 deep) head portrait as a flat overlay, or the head hid it. */
    private static final float[][] HOLES = {{0.08f, -1.25f, 0.14f}, {0.72f, -0.5f, 0.02f}};
    private static final float HOLE = 0.35f, STAMP_Y = -2.05f, STAMP_W = 2.3f, STAMP_TILT = -12;
    private static final TextColor INK = TextColor.color(64, 38, 24);

    private static final int POST = 4, POST_IN = 5, FLAP = 12, FLAP_IN = 8, POOF = 24, SHOT1 = 36, SHOT2 = 41,
            STAMP = 50, WIND = 66, RIP = 70, RIP_IN = 20, SINK = RIP + RIP_IN + 2, SINK_IN = 10, END = SINK + SINK_IN + 1;

    @Override
    public String id() {
        return "wantedposter";
    }

    @Override
    public String displayName() {
        return "Wanted Poster";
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
        ItemStack head = body.getEquipment().getHelmet();
        if (head == null || head.getType().isAir()) head = KillFx.head(victim);
        ItemStack portrait = head.clone();
        String name = victim.getName();
        String bounty = "$" + String.format("%,d", 500 * ThreadLocalRandom.current().nextInt(2, 41));
        float f = face;
        KillFx.afterLanding(body, at, velocity, 60, b -> run(b, f, portrait, name, bounty));
    }

    private void run(ArmorStand body, float face, ItemStack portraitItem, String name, String bounty) {
        body.setGravity(false);
        body.setVelocity(new Vector());
        body.setRotation(face, 0);
        Location spot = body.getLocation();
        spot.setYaw(0);
        spot.setPitch(0);
        World w = spot.getWorld();
        Location mid = spot.clone().add(0, 1.4, 0);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        List<Display> all = new ArrayList<>();
        ItemDisplay mesas = display(w, spot, MESAS.model, all), cacti = display(w, spot, CACTI.model, all);
        mesas.setTransformationMatrix(flatM(face, MESAS, 0, -MESAS.h - 0.2f));
        cacti.setTransformationMatrix(flatM(face, CACTI, 0, -CACTI.h - 0.2f));
        ItemDisplay[] post = {null}, poster = {null}, portrait = {null}, stamp = {null}, weed = {null};
        ItemDisplay[] holes = new ItemDisplay[HOLES.length];
        TextDisplay[] texts = {null, null};
        // the poster's frame: where it's hung, and how it's swinging / kicked / blown away
        float[] flap = {-180}, kick = {0}, spin = {0};
        float[] off = {0, 0, 0};

        KillFx.loop(t -> {
            if (!mesas.isValid()) return cleanup(body, all);

            // ---- the desert rises up behind them
            for (Flat fl : new Flat[]{MESAS, CACTI}) {
                int s = t - fl.at;
                if (s > 0 && s <= 8) place(fl == MESAS ? mesas : cacti, flatM(face, fl, 0, (float) ((-fl.h - 0.2) * Math.pow(1 - s / 8.0, 3))), 1);
            }

            // ---- a post slams into the ground behind them - hands up!
            if (t == POST) {
                post[0] = display(w, spot, "post", all);
                post[0].setTransformationMatrix(postM(face, 6));
            } else if (t > POST && t <= POST + POST_IN && post[0] != null) {
                double k = (t - POST) / (double) POST_IN;
                place(post[0], postM(face, (float) (6 * (1 - k * k)) + POST_SUNK * (float) k), 1);
                if (t == POST + POST_IN) {
                    KillFx.sound(spot, Sound.BLOCK_WOOD_FALL, 2.0f, 0.5f);
                    KillFx.sound(spot, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, 0.8f, 0.6f);
                    w.spawnParticle(Particle.BLOCK, spot.clone().add(0, 0.1, 0), 16, 0.4, 0.05, 0.4, 0.1,
                            spot.clone().subtract(0, 0.5, 0).getBlock().getBlockData());
                    if (body.isValid()) { // stick 'em up
                        body.setRightArmPose(new EulerAngle(Math.toRadians(-170), 0, Math.toRadians(12)));
                        body.setLeftArmPose(new EulerAngle(Math.toRadians(-170), 0, Math.toRadians(-12)));
                        body.setHeadPose(new EulerAngle(Math.toRadians(-5), 0, 0));
                    }
                }
            }

            // ---- the poster flaps down onto the post
            if (t == FLAP) {
                poster[0] = display(w, spot, "poster", all);
                poster[0].setTransformationMatrix(posterM(frame(face, off, spin[0], flap[0], kick[0])));
                KillFx.sound(mid, Sound.ITEM_BOOK_PAGE_TURN, 1.6f, 0.6f);
            } else if (t > FLAP && t <= FLAP + FLAP_IN) {
                double k = (t - FLAP) / (double) FLAP_IN;
                flap[0] = (float) (-180 * (1 - backOut(k)));
                placePoster(face, off, spin[0], flap[0], kick[0], poster[0], portrait[0], texts, holes, stamp[0], 1);
                if (t == FLAP + FLAP_IN) KillFx.sound(mid, Sound.BLOCK_WOOD_HIT, 1.4f, 1.6f);
            } else if (t == FLAP + FLAP_IN + 2) {
                KillFx.sound(mid, Sound.BLOCK_WOOD_HIT, 1.4f, 1.8f); // tap-tap, nailed up
            }

            // ---- *poof* - they're on the poster
            if (t == POOF) {
                if (body.isValid()) body.remove();
                w.spawnParticle(Particle.CLOUD, mid, 16, 0.3, 0.6, 0.3, 0.04);
                KillFx.sound(mid, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 1.4f, 1.2f);
                KillFx.sound(mid, Sound.BLOCK_NOTE_BLOCK_BANJO, 1.4f, 0.8f);
                portrait[0] = w.spawn(spot, ItemDisplay.class, d -> {
                    KillFx.tag(d);
                    d.setItemStack(portraitItem);
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD);
                    d.setViewRange(2f);
                });
                all.add(portrait[0]);
                texts[0] = text(w, spot, Component.text(name, INK, TextDecoration.BOLD), all);
                texts[1] = text(w, spot, Component.text(bounty, INK, TextDecoration.BOLD), all);
                placePoster(face, off, spin[0], flap[0], kick[0], poster[0], portrait[0], texts, holes, stamp[0], 0);
            } else if (t == POOF + 1) {
                KillFx.sound(mid, Sound.BLOCK_NOTE_BLOCK_BANJO, 1.4f, 1.2f);
            }

            // ---- BANG. BANG.
            int hole = t == SHOT1 ? 0 : t == SHOT2 ? 1 : -1;
            if (hole >= 0 && poster[0] != null) {
                holes[hole] = display(w, spot, "hole", all);
                kick[0] = hole == 0 ? 4 : -3;
                placePoster(face, off, spin[0], flap[0], kick[0], poster[0], portrait[0], texts, holes, stamp[0], 1);
                KillFx.sound(mid, Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 1.9f);
                KillFx.sound(mid, Sound.BLOCK_WOOD_HIT, 1.6f, 1.2f);
                w.spawnParticle(Particle.BLOCK, posterPoint(spot, face, HOLES[hole][0], HOLES[hole][1]), 8, 0.05, 0.05, 0.05, 0.05,
                        Material.OAK_PLANKS.createBlockData());
            } else if ((t == SHOT1 + 2 || t == SHOT2 + 2) && poster[0] != null) {
                kick[0] = 0;
                placePoster(face, off, spin[0], flap[0], kick[0], poster[0], portrait[0], texts, holes, stamp[0], 3);
            }

            // ---- CAUGHT
            if (t == STAMP && poster[0] != null) {
                stamp[0] = display(w, spot, "caught", all);
                stamp[0].setTransformationMatrix(stampM(frame(face, off, spin[0], flap[0], kick[0]), 2.2f));
            } else if (t == STAMP + 1 && stamp[0] != null) {
                place(stamp[0], stampM(frame(face, off, spin[0], flap[0], kick[0]), 1), 2);
            } else if (t == STAMP + 3) {
                KillFx.sound(mid, Sound.BLOCK_WOOD_PLACE, 1.6f, 0.6f);
                KillFx.sound(mid, Sound.ENTITY_VILLAGER_WORK_CARTOGRAPHER, 1.4f, 0.8f);
            }

            // ---- a gust: tumbleweed, and the poster's torn away
            if (t == WIND) {
                weed[0] = display(w, spot, "tumbleweed", all);
                weed[0].setTransformationMatrix(weedM(face, -4.5f, 0));
                KillFx.sound(mid, Sound.ENTITY_PHANTOM_FLAP, 1.2f, 0.5f);
            } else if (t > WIND && weed[0] != null && weed[0].isValid()) {
                int s = t - WIND;
                float x = -4.5f + s * 0.33f;
                place(weed[0], weedM(face, x, s), 1);
                if (x > 4.5f) weed[0].remove();
            }
            if (t == RIP) {
                KillFx.sound(mid, Sound.ITEM_BOOK_PAGE_TURN, 1.8f, 0.5f);
                KillFx.sound(mid, Sound.ENTITY_PHANTOM_FLAP, 1.4f, 0.7f);
            }
            if (t > RIP && t <= RIP + RIP_IN && poster[0] != null) {
                double k = (t - RIP) / (double) RIP_IN;
                off[0] = (float) (4.5 * k * k + 0.4 * k);
                off[1] = (float) (2.5 * Math.pow(k, 1.4));
                off[2] = (float) (0.8 * k);
                spin[0] = (float) (220 * k);
                flap[0] = (float) (-35 * Math.sin(k * 9) * (0.4 + k));
                kick[0] = (float) (25 * Math.sin(k * 6));
                placePoster(face, off, spin[0], flap[0], kick[0], poster[0], portrait[0], texts, holes, stamp[0], 1);
                if (t == RIP + RIP_IN) {
                    for (Display d : new Display[]{poster[0], portrait[0], texts[0], texts[1], stamp[0], holes[0], holes[1]}) if (d != null) d.remove();
                    poster[0] = null;
                }
            }

            // ---- and the desert sinks away
            if (t > SINK && t <= SINK + SINK_IN) {
                double k = (t - SINK) / (double) SINK_IN;
                for (Flat fl : new Flat[]{MESAS, CACTI}) place(fl == MESAS ? mesas : cacti, flatM(face, fl, 0, (float) ((-fl.h - 0.2) * k * k)), 1);
                if (post[0] != null) place(post[0], postM(face, POST_SUNK - (float) (POST_H * k * k)), 1);
            }
            if (t >= END) return cleanup(body, all);
            return true;
        });
    }

    private static double backOut(double k) {
        double c = 1.6, x = k - 1;
        return 1 + (c + 1) * x * x * x + c * x * x;
    }

    private static boolean cleanup(ArmorStand body, List<Display> all) {
        if (body.isValid()) body.remove();
        all.forEach(d -> { if (d.isValid()) d.remove(); });
        return false;
    }

    // ------------------------------------------------------------------ where things are (+Z toward the viewer)

    private static Matrix4f local(float face) {
        return new Matrix4f().rotateY((float) Math.toRadians(-face));
    }

    private static Matrix4f flatM(float face, Flat f, float x, float y) {
        return local(face).translate(x, y, f.z).scale(f.w, f.h, 1).translate(0, 0.5f, 0).rotateY((float) Math.PI);
    }

    private static Matrix4f postM(float face, float y) {
        return local(face).translate(0, y, POST_Z).scale(POST_W, POST_H, 1).translate(0, 0.5f, 0).rotateY((float) Math.PI);
    }

    /** The poster's frame: hung by its top middle, blown {@code off}, spun, flapped about its top edge, kicked. */
    private static Matrix4f frame(float face, float[] off, float spin, float flap, float kick) {
        return local(face).translate(off[0], TOP + off[1], Z + off[2]).rotateY((float) Math.toRadians(spin))
                .rotateX((float) Math.toRadians(flap)).rotateZ((float) Math.toRadians(kick));
    }

    private static Matrix4f posterM(Matrix4f frame) {
        return frame.translate(0, -H / 2, 0).scale(W, H, 1).rotateY((float) Math.PI);
    }

    private static Matrix4f stampM(Matrix4f frame, float grow) {
        float s = STAMP_W * grow;
        return frame.translate(0, STAMP_Y, 0.03f).rotateZ((float) Math.toRadians(STAMP_TILT)).scale(s, s * 14 / 40f, 1)
                .rotateY((float) Math.PI);
    }

    private static void placePoster(float face, float[] off, float spin, float flap, float kick, ItemDisplay poster,
                                    ItemDisplay portrait, TextDisplay[] texts, ItemDisplay[] holes, ItemDisplay stamp, int ticks) {
        if (poster != null) place(poster, posterM(frame(face, off, spin, flap, kick)), ticks);
        if (portrait != null) place(portrait, frame(face, off, spin, flap, kick).translate(0, -PORTRAIT_Y, 0.03f)
                .scale(PORTRAIT, PORTRAIT, PORTRAIT * 0.12f), ticks);
        if (texts[0] != null) place(texts[0], frame(face, off, spin, flap, kick).translate(0, -NAME_Y, 0.012f).scale(TEXT), ticks);
        if (texts[1] != null) place(texts[1], frame(face, off, spin, flap, kick).translate(0, -BOUNTY_Y, 0.012f).scale(TEXT), ticks);
        for (int i = 0; i < holes.length; i++) if (holes[i] != null)
            place(holes[i], frame(face, off, spin, flap, kick).translate(HOLES[i][0], HOLES[i][1], HOLES[i][2]).scale(HOLE, HOLE, 1)
                    .rotateY((float) Math.PI), ticks);
        if (stamp != null) place(stamp, stampM(frame(face, off, spin, flap, kick), 1), ticks);
    }

    /** A point on the hung poster, in the world (for the splinters). */
    private static Location posterPoint(Location spot, float face, float x, float y) {
        org.joml.Vector3f p = local(face).transformPosition(new org.joml.Vector3f(x, TOP + y, Z + 0.05f));
        return spot.clone().add(p.x, p.y, p.z);
    }

    private static Matrix4f weedM(float face, float x, int s) {
        float bounce = (float) Math.abs(Math.sin(s * 0.45)) * 0.45f;
        return local(face).translate(x, 0.4f + bounce, 1.4f).rotateZ((float) (-s * 0.42)).scale(0.8f, 0.8f, 1)
                .rotateY((float) Math.PI);
    }

    // ------------------------------------------------------------------ spawning

    private static ItemDisplay display(World w, Location spot, String model, List<Display> all) {
        ItemStack it = new ItemStack(Material.STICK);
        it.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                net.kyori.adventure.key.Key.key("minecraft", "killeffect_wanted_" + model));
        ItemDisplay d = w.spawn(spot, ItemDisplay.class, e -> {
            KillFx.tag(e);
            e.setItemStack(it);
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            e.setViewRange(2f);
        });
        all.add(d);
        return d;
    }

    private static TextDisplay text(World w, Location spot, Component c, List<Display> all) {
        TextDisplay d = w.spawn(spot, TextDisplay.class, e -> {
            KillFx.tag(e);
            e.text(c);
            e.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            e.setShadowed(false);
            e.setBillboard(Display.Billboard.FIXED);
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
