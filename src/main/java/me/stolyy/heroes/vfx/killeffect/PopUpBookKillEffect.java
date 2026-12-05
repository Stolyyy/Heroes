package me.stolyy.heroes.vfx.killeffect;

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
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * Pop-Up Book (general): a giant storybook drops at their feet. Its cover swings open - right over them, and slaps
 * them flat into the page. Then the scene pops up, layer after paper layer, back to front: the sky, a castle on a
 * hill, trees, a paper doll of THEM (their head, their colours), a picket fence, the grass. It sways a moment... then
 * it all folds down, the book slams shut, and sinks away. Every layer is a flat painted cut-out (Hero4Pack
 * {@code killeffect_popupbook_*}) standing at its own depth - the depth is what makes it.
 */
final class PopUpBookKillEffect implements KillEffects.KillEffect {
    // the book, in blocks: lying open across them, the spine just in front of their feet
    private static final float BOOK_W = 4.4f, HALF_D = 2.4f, BASE_T = 0.18f, LEAF_T = 0.1f, SPINE = 0.45f;
    private static final float PAGE_Y = BASE_T + 0.006f;
    private static final float DROP_FROM = 5;
    /** The doll: 1 x 1.5 blocks of paper body, their head (flattened) on top. */
    private static final float DOLL_W = 1f, DOLL_H = 1.5f, HEAD = 0.42f;

    /** A pop-up layer: its texture, size (blocks), how far back (-) or forward (+) it stands, and when it pops up. */
    private record Layer(String model, float w, float h, float z, int at) {}
    private static final int DROP = 6, OPEN = 10, OPEN_IN = 10, SLAP = OPEN + OPEN_IN;
    private static final Layer[] LAYERS = {
            new Layer("sky", 4f, 3f, -1.8f, SLAP + 4),
            new Layer("castle", 4f, 2.5f, -1.35f, SLAP + 7),
            new Layer("trees", 4f, 1.75f, -0.85f, SLAP + 10),
            new Layer("doll", DOLL_W, DOLL_H, -0.2f, SLAP + 14),
            new Layer("fence", 4f, 0.875f, 1.0f, SLAP + 18),
            new Layer("grass", 4f, 0.5f, 2.55f, SLAP + 21),
    };
    private static final int POP_IN = 6, FOLD = SLAP + 50, FOLD_IN = 3, SHUT = FOLD + LAYERS.length + FOLD_IN, SHUT_IN = 6,
            SLAM = SHUT + SHUT_IN, SINK = SLAM + 8, SINK_IN = 10, END = SINK + SINK_IN + 1;
    private static final int DOLL = 3;

    @Override
    public String id() {
        return "popupbook";
    }

    @Override
    public String displayName() {
        return "Pop-Up Book";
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
        // the doll's their head and their colours
        var eq = body.getEquipment();
        ItemStack head = eq.getHelmet();
        if (head == null || head.getType().isAir()) head = KillFx.head(victim);
        ItemStack headItem = head.clone();
        ItemStack doll = item("doll");
        doll.setData(io.papermc.paper.datacomponent.DataComponentTypes.CUSTOM_MODEL_DATA,
                io.papermc.paper.datacomponent.item.CustomModelData.customModelData()
                        .addColor(colour(eq.getChestplate(), Color.fromRGB(70, 110, 200)))
                        .addColor(colour(eq.getLeggings(), Color.fromRGB(60, 60, 80)))
                        .addColor(colour(eq.getBoots(), Color.fromRGB(90, 60, 40)))
                        .build());
        float f = face;
        KillFx.afterLanding(body, at, velocity, 60, b -> run(b, f, doll, headItem));
    }

    private static Color colour(ItemStack armour, Color fallback) {
        if (armour != null && armour.getItemMeta() instanceof LeatherArmorMeta m) return m.getColor();
        return fallback;
    }

    private void run(ArmorStand body, float face, ItemStack dollItem, ItemStack headItem) {
        body.setGravity(false);
        body.setVelocity(new Vector());
        Location spot = body.getLocation();
        spot.setYaw(0);
        spot.setPitch(0);
        World w = spot.getWorld();
        Location book = spot.clone().add(0, 0.2, 0);

        ItemDisplay base = display(w, spot, item("base")), leaf = display(w, spot, item("leaf"));
        float[] bookY = {DROP_FROM}, leafDeg = {0};
        base.setTransformationMatrix(baseM(face, bookY[0]));
        leaf.setTransformationMatrix(leafM(face, bookY[0], 0));
        ItemDisplay[] layers = new ItemDisplay[LAYERS.length];
        ItemDisplay[] head = {null};
        float[] fold = new float[LAYERS.length];
        java.util.Arrays.fill(fold, 90);
        List<ItemDisplay> all = new ArrayList<>(List.of(base, leaf));

        KillFx.loop(t -> {
            if (!base.isValid() || !leaf.isValid()) return cleanup(body, all);

            // ---- the book drops at their feet; they look down at it
            if (t <= DROP) {
                double k = t / (double) DROP;
                bookY[0] = (float) (DROP_FROM * (1 - k * k));
                placeBook(base, leaf, face, bookY[0], 0, 1);
                if (body.isValid()) body.setHeadPose(new EulerAngle(Math.toRadians(15 + 25 * k), 0, 0));
                if (t == DROP) {
                    KillFx.sound(book, Sound.ITEM_BOOK_PUT, 2.0f, 0.5f);
                    KillFx.sound(book, Sound.BLOCK_WOOD_FALL, 1.6f, 0.6f);
                    w.spawnParticle(Particle.CLOUD, book, 10, 1.4, 0.05, 1.0, 0.02);
                }
            }

            // ---- the cover swings open... right over them - and slaps them into the page
            if (t > OPEN && t <= SLAP) {
                double k = (t - OPEN) / (double) OPEN_IN;
                leafDeg[0] = (float) (-180 * k * k);
                place(leaf, leafM(face, 0, leafDeg[0]), 1);
                if (t == OPEN + 1) KillFx.sound(book, Sound.ITEM_BOOK_PAGE_TURN, 1.8f, 0.5f);
                if (body.isValid() && leafDeg[0] < -95) body.setHeadPose(new EulerAngle(Math.toRadians(-40), 0, 0)); // uh oh
            }
            if (t == SLAP) {
                if (body.isValid()) body.remove();
                KillFx.sound(book, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.6f, 0.6f);
                KillFx.sound(book, Sound.ITEM_BOOK_PUT, 2.0f, 0.7f);
                w.spawnParticle(Particle.CLOUD, spot.clone().add(0, 0.25, -1.0), 12, 1.2, 0.05, 0.8, 0.03);
            }

            // ---- the scene pops up, layer by layer, back to front
            for (int i = 0; i < LAYERS.length; i++) {
                Layer l = LAYERS[i];
                int s = t - l.at;
                if (s == 0) {
                    layers[i] = display(w, spot, i == DOLL ? dollItem : item(l.model));
                    layers[i].setTransformationMatrix(layerM(face, l, 90, 0));
                    all.add(layers[i]);
                    if (i == DOLL) {
                        head[0] = w.spawn(spot, ItemDisplay.class, d -> {
                            KillFx.tag(d);
                            d.setItemStack(headItem);
                            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD);
                            d.setViewRange(2f);
                            d.setTransformationMatrix(headM(face, LAYERS[DOLL], 90, 0));
                        });
                        all.add(head[0]);
                    }
                } else if (s > 0 && s <= POP_IN && layers[i] != null) {
                    double k = s / (double) POP_IN;
                    fold[i] = (float) (90 * (1 - backOut(k))); // up, overshooting a touch, settling
                    place(layers[i], layerM(face, l, fold[i], 0), 1);
                    if (i == DOLL && head[0] != null) place(head[0], headM(face, l, fold[i], 0), 1);
                    if (s == 1) {
                        KillFx.sound(book, Sound.ITEM_BOOK_PAGE_TURN, 1.4f, 1.1f + i * 0.12f);
                        if (i == DOLL) KillFx.sound(book, Sound.BLOCK_NOTE_BLOCK_PLING, 1.2f, 1.2f);
                    }
                }
            }
            // the doll sways on its paper hinge while the scene's up
            if (t > LAYERS[DOLL].at + POP_IN && t < FOLD && layers[DOLL] != null) {
                float sway = (float) (6 * Math.sin((t - LAYERS[DOLL].at) * 0.35));
                place(layers[DOLL], layerM(face, LAYERS[DOLL], 0, sway), 2);
                if (head[0] != null) place(head[0], headM(face, LAYERS[DOLL], 0, sway), 2);
            }

            // ---- it all folds down, front first...
            for (int i = 0; i < LAYERS.length; i++) {
                int from = FOLD + (LAYERS.length - 1 - i), s = t - from;
                if (s > 0 && s <= FOLD_IN && layers[i] != null) {
                    float deg = 90f * s / FOLD_IN;
                    place(layers[i], layerM(face, LAYERS[i], deg, 0), 1);
                    if (i == DOLL && head[0] != null) place(head[0], headM(face, LAYERS[i], deg, 0), 1);
                    if (s == 1) KillFx.sound(book, Sound.ITEM_BOOK_PAGE_TURN, 1.0f, 1.6f);
                }
            }
            // ---- ...and the book slams shut on them
            if (t > SHUT && t <= SLAM) {
                if (t == SHUT + 1) for (int i = 0; i < layers.length; i++) if (layers[i] != null) { layers[i].remove(); layers[i] = null; }
                if (t == SHUT + 1 && head[0] != null) { head[0].remove(); head[0] = null; }
                double k = (t - SHUT) / (double) SHUT_IN;
                place(leaf, leafM(face, 0, (float) (-180 * (1 - k * k))), 1);
                if (t == SLAM) {
                    KillFx.sound(book, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, 1.0f, 1.2f);
                    KillFx.sound(book, Sound.ITEM_BOOK_PUT, 2.0f, 0.4f);
                    w.spawnParticle(Particle.CLOUD, book, 14, 1.4, 0.1, 1.0, 0.04);
                }
            }
            // ---- and it sinks away
            if (t > SINK && t <= SINK + SINK_IN) {
                double k = (t - SINK) / (double) SINK_IN;
                placeBook(base, leaf, face, (float) (-0.5 * k * k), 0, 1);
            }
            if (t >= END) return cleanup(body, all);
            return true;
        });
    }

    /** Ease out with a little overshoot. */
    private static double backOut(double k) {
        double c = 1.9, x = k - 1;
        return 1 + (c + 1) * x * x * x + c * x * x;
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

    /** The trailing half-turn undoes the one item displays add, so a model's front really faces front. */
    private static Matrix4f fix(Matrix4f m) {
        return m.rotateY((float) Math.PI);
    }

    private static Matrix4f baseM(float face, float y) {
        return fix(local(face).translate(0, y + BASE_T / 2, SPINE + HALF_D / 2).scale(BOOK_W, BASE_T, HALF_D));
    }

    /** The cover leaf, hinged on the spine: 0 = shut on top of the book, -180 = open, lying over the far side. */
    private static Matrix4f leafM(float face, float y, float deg) {
        return fix(local(face).translate(0, y + BASE_T, SPINE).rotateX((float) Math.toRadians(deg))
                .translate(0, LEAF_T / 2, HALF_D / 2).scale(BOOK_W, LEAF_T, HALF_D));
    }

    /** A layer standing on the page, folded {@code fold} degrees down toward the viewer (90 = flat), swayed. */
    private static Matrix4f layerFrame(float face, Layer l, float fold, float sway) {
        return local(face).translate(0, PAGE_Y, l.z).rotateX((float) Math.toRadians(fold))
                .rotateZ((float) Math.toRadians(sway));
    }

    private static Matrix4f layerM(float face, Layer l, float fold, float sway) {
        return fix(layerFrame(face, l, fold, sway).scale(l.w, l.h, 1).translate(0, 0.5f, 0));
    }

    /** The doll's head: flattened, just in front of the paper, sat on its shoulders. */
    private static Matrix4f headM(float face, Layer l, float fold, float sway) {
        return layerFrame(face, l, fold, sway).translate(0, l.h + HEAD * 0.45f, 0.03f).scale(HEAD, HEAD, HEAD * 0.12f);
    }

    private static void placeBook(ItemDisplay base, ItemDisplay leaf, float face, float y, float deg, int ticks) {
        place(base, baseM(face, y), ticks);
        place(leaf, leafM(face, y, deg), ticks);
    }

    // ------------------------------------------------------------------ spawning

    private static ItemStack item(String model) {
        ItemStack it = new ItemStack(Material.STICK);
        it.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                net.kyori.adventure.key.Key.key("minecraft", "killeffect_popupbook_" + model));
        return it;
    }

    private static ItemDisplay display(World w, Location spot, ItemStack it) {
        return w.spawn(spot, ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(it);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setViewRange(2f);
        });
    }

    private static void place(Display d, Matrix4f m, int ticks) {
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformationMatrix(m);
    }
}
