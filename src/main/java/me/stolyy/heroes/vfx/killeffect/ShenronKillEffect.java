package me.stolyy.heroes.vfx.killeffect;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.stolyy.heroes.Heroes;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Eternal Dragon: the seven Dragon Balls burst out of the body and ring it, the sky rumbles, and Shenron erupts out of
 * the ground beside them - coiling up into the sky - turns his head down to them and roars. Their wish is granted: they
 * float up into the light and are gone. Then he dissolves back into the balls, tail first, and the balls rise, turn to
 * stone and scatter across the world.
 *
 * <p>The dragon is the converted Bedrock model (Hero4Pack {@code killeffect_shenron_<n>}, one item display per piece;
 * {@code killeffects/shenron_rig.json} has the bone tree). It isn't keyframed: the head and the 42 body segments are
 * laid along a path (a column out of the ground that winds up into a helix) by their distance down the body, and the
 * path slides through them as he emerges - the arms, legs, horns, whiskers and jaw hang off those with the rig's own
 * transforms (plus a little paddling, whisker sway and the jaw opening).
 */
final class ShenronKillEffect implements KillEffects.KillEffect {
    // ---- the rig (loaded once)
    private static Rig rig;

    private record Piece(int bone, int model, float k, Vector3f rot) {}

    private static final class Rig {
        final List<String> names = new ArrayList<>();
        final List<Integer> parent = new ArrayList<>();
        final List<Vector3f> pivot = new ArrayList<>(), rot = new ArrayList<>();
        final List<Piece> pieces = new ArrayList<>();
        int head = -1, head2 = -1, jaw = -1, snout = -1;
        boolean[] path;   // laid along the path (head + body1..42)
        int[] anchor;     // the path bone each bone hangs from (itself for path bones)
        int[] swing;      // 0 none, +/-1 a limb that paddles, +/-2 a whisker that sways
        List<Integer> fx = new ArrayList<>(); // locator bones down the body (for the dissolve's sparkles)
    }

    private static Rig rig() {
        if (rig != null) return rig;
        Rig r = new Rig();
        JsonObject root;
        try (InputStream in = Heroes.getInstance().getResource("killeffects/shenron_rig.json")) {
            if (in == null) throw new IllegalStateException("missing killeffects/shenron_rig.json");
            root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        for (JsonElement e : root.getAsJsonArray("bones")) {
            JsonObject b = e.getAsJsonObject();
            r.names.add(b.get("name").getAsString());
            r.parent.add(b.get("parent").getAsInt());
            r.pivot.add(vec(b.getAsJsonArray("pivot")));
            r.rot.add(vec(b.getAsJsonArray("rotation")));
        }
        for (JsonElement e : root.getAsJsonArray("pieces")) {
            JsonObject p = e.getAsJsonObject();
            r.pieces.add(new Piece(p.get("bone").getAsInt(), p.get("model").getAsInt(), p.get("k").getAsFloat(), vec(p.getAsJsonArray("rot"))));
        }
        int n = r.names.size();
        r.head = r.names.indexOf("head");
        r.head2 = r.names.indexOf("Head2");
        r.jaw = r.names.indexOf("mouthbottom");
        r.snout = r.names.indexOf("fx23");
        r.path = new boolean[n];
        r.anchor = new int[n];
        r.swing = new int[n];
        for (int i = 0; i < n; i++) {
            String name = r.names.get(i);
            r.path[i] = i == r.head || name.matches("body\\d+");
            if (name.matches("fx\\d+") && !name.equals("fx1") && !name.equals("fx23")) r.fx.add(i);
            r.swing[i] = switch (name) {
                case "rightarm", "rightleg" -> 1;
                case "leftarm", "leftleg" -> -1;
                case "whisker" -> 2;
                case "whisker2" -> -2;
                default -> 0;
            };
        }
        for (int i = 0; i < n; i++) {
            if (r.path[i]) { r.anchor[i] = i; continue; }
            if (i == r.head2) { r.anchor[i] = r.head; continue; }
            int a = -1;
            for (int b = r.parent.get(i); b >= 0; b = r.parent.get(b)) {
                if (r.path[b]) { a = b; break; }
                if (b == r.head2) { a = r.head; break; }
            }
            r.anchor[i] = a < 0 ? r.head : a;
        }
        rig = r;
        return r;
    }

    private static Vector3f vec(JsonArray a) {
        return new Vector3f(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat());
    }

    // ---- tuning
    /** Blocks per 16 model pixels: the model is ~3300px nose to tail, so ~41 blocks long. */
    private static final float SCALE = 0.2f;
    /** The body's centre line in the model (pixels): every segment keeps its offset from it. */
    private static final float CX = -2.5f, CY = 9.4f;
    private static final double OUT = 9.0, RADIUS = 5.0, STEP = 0.25, UNDER = 12;
    private static final int RING = 12, THUNDER = 22, EMERGE_AT = 30, EMERGE = 50, LOOK = 15, ROAR = 95, WISH = 115,
            GRANTED = 140, DISSOLVE_AT = 148, DISSOLVE = 30, RISE_AT = 182, RISE = 12, SCATTER_AT = 196, END = 218;
    private static final Particle.DustOptions GOLD = new Particle.DustOptions(Color.fromRGB(255, 214, 90), 1.6f);
    private static final Particle.DustOptions GREEN = new Particle.DustOptions(Color.fromRGB(120, 230, 110), 1.4f);

    @Override
    public String id() {
        return "shenron";
    }

    @Override
    public String displayName() {
        return "Eternal Dragon";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
        KillFx.afterLanding(body, at, velocity, 60, this::summon);
    }

    private void summon(ArmorStand body) {
        Rig r = rig();
        World w = body.getWorld();
        Location feet = body.getLocation();
        Location anchor = feet.clone();
        anchor.setYaw(0);
        anchor.setPitch(0);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        BlockData ground = feet.clone().subtract(0, 0.5, 0).getBlock().getBlockData();
        if (!ground.getMaterial().isSolid()) ground = Material.DIRT.createBlockData();
        final BlockData dirt = ground;

        // ---- the path, in blocks from the anchor: up out of the ground at E, winding into a helix around C
        double a = rnd.nextDouble(0, Math.PI * 2);
        Vector3f out = new Vector3f((float) Math.cos(a), 0, (float) Math.sin(a));       // victim -> where he comes up
        Vector3f e = new Vector3f(out).mul((float) OUT);
        Vector3f centre = new Vector3f(out).mul((float) (OUT + RADIUS));                 // the helix's axis, beyond E
        float bodyLen = (r.pivot.get(r.names.indexOf("fx22")).z - r.pivot.get(r.head).z) * SCALE / 16f;
        int samples = (int) Math.ceil((UNDER + bodyLen + 4) / STEP) + 1;
        Vector3f[] basePath = new Vector3f[samples];
        {
            double psi = Math.atan2(-out.x, out.z); // heading that puts the circle's centre on the far side of E
            Vector3f p = new Vector3f(e).add(0, (float) -UNDER, 0);
            for (int i = 0; i < samples; i++) {
                double u = i * STEP - UNDER;
                basePath[i] = new Vector3f(p);
                double climb = u <= 0 ? Math.PI / 2 : Math.toRadians(90 - 68 * smooth(u / 7.0));
                p.add((float) (Math.cos(climb) * Math.cos(psi) * STEP), (float) (Math.sin(climb) * STEP), (float) (Math.cos(climb) * Math.sin(psi) * STEP));
                if (u > 0) psi += STEP * Math.cos(climb) / RADIUS;
            }
        }
        float lFinal = bodyLen - 1.0f;

        // ---- spawn: one display per piece, all at the anchor (their matrices place them)
        List<ItemDisplay> pieces = new ArrayList<>();
        for (Piece p : r.pieces) {
            ItemStack item = new ItemStack(Material.STICK);
            item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL, Key.key("minecraft", "killeffect_shenron_" + p.model));
            Matrix4f hidden = new Matrix4f().translation(e).scale(1.0E-4f);
            pieces.add(w.spawn(anchor, ItemDisplay.class, d -> {
                KillFx.tag(d);
                d.setItemStack(item);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setDisplayWidth(64f);   // it spans far from the anchor: don't let the client cull it by the anchor
                d.setDisplayHeight(48f);
                d.setViewRange(4f);
                d.setTransformationMatrix(hidden);
            }));
        }

        // ---- the seven balls burst out of the body
        Location chest = feet.clone().add(0, 1.0, 0);
        ItemDisplay[] balls = new ItemDisplay[7];
        Vector3f[] ballPos = new Vector3f[7];
        for (int i = 0; i < 7; i++) {
            ItemStack item = new ItemStack(Material.STICK);
            item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL, Key.key("minecraft", "killeffect_dragonball_" + (i + 1)));
            ballPos[i] = new Vector3f(0, 1.0f, 0);
            balls[i] = w.spawn(chest, ItemDisplay.class, d -> {
                KillFx.tag(d);
                d.setItemStack(item);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setBillboard(Display.Billboard.CENTER);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setTeleportDuration(1);
                d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.05f), new Quaternionf()));
            });
        }
        KillFx.sound(chest, Sound.BLOCK_BEACON_ACTIVATE, 1.6f, 1.4f);
        KillFx.sound(chest, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.6f, 0.8f);
        w.spawnParticle(Particle.END_ROD, chest, 30, 0.2, 0.3, 0.2, 0.15);
        double spin = rnd.nextDouble(0, Math.PI * 2);
        Vector3f[] scatter = new Vector3f[7];
        for (int i = 0; i < 7; i++) {
            double sa = spin + i * Math.PI * 2 / 7 + rnd.nextDouble(-0.2, 0.2);
            scatter[i] = new Vector3f((float) Math.cos(sa), (float) rnd.nextDouble(0.6, 1.1), (float) Math.sin(sa)).normalize().mul(1.3f);
        }

        TextDisplay[] text = {null};
        Matrix4f[][] lastWorld = {null};
        Vector3f[] lastMouth = {new Vector3f(e)};
        Vector3f[] lastHead = {new Vector3f(e)};
        Vector3f[] smoothLook = {null};
        Vector3f bodyPos = new Vector3f(0, 0, 0);

        KillFx.loop(age -> {
            if (!balls[0].isValid()) return false;
            // ---------------- the balls
            for (int i = 0; i < 7; i++) {
                double ang = spin + i * Math.PI * 2 / 7 + age * 0.01;
                Vector3f ring = new Vector3f((float) (Math.cos(ang) * 2.4), 0.7f + (float) Math.sin(age * 0.15 + i) * 0.12f, (float) (Math.sin(ang) * 2.4));
                float size = 0.55f;
                if (age <= RING) { // out of the body and into a ring
                    float t = (float) easeOut(age / (double) RING);
                    ballPos[i].set(new Vector3f(0, 1.0f, 0).lerp(ring, t)).add(0, (float) Math.sin(t * Math.PI) * 1.2f, 0);
                    size = 0.05f + 0.5f * t;
                    if (age == RING) KillFx.sound(chest, Sound.BLOCK_END_PORTAL_FRAME_FILL, 1.4f, 0.8f + i * 0.08f);
                } else if (age < DISSOLVE_AT + DISSOLVE) { // glowing, pulsing - brighter when he's called
                    ballPos[i].set(ring);
                    size = 0.55f + (float) Math.sin(age * 0.4 + i) * (age < EMERGE_AT ? 0.08f : 0.04f);
                } else if (age < RISE_AT + RISE) { // up together, closing in
                    float t = (float) easeOut((age - (DISSOLVE_AT + DISSOLVE)) / (double) (RISE_AT + RISE - DISSOLVE_AT - DISSOLVE));
                    Vector3f top = new Vector3f(ring.x * 0.35f, 5.5f, ring.z * 0.35f);
                    ballPos[i].set(ring).lerp(top, t);
                    size = 0.55f + t * 0.15f;
                } else if (age < SCATTER_AT) { // a moment of light, then stone
                    ballPos[i].set(ring.x * 0.35f, 5.5f + (float) Math.sin(age * 0.5) * 0.05f, ring.z * 0.35f);
                    size = 0.7f;
                    if (age == RISE_AT + RISE + 4) {
                        ItemStack stone = new ItemStack(Material.STICK);
                        stone.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL, Key.key("minecraft", "killeffect_dragonball_stone"));
                        balls[i].setItemStack(stone);
                        if (i == 0) {
                            Location top = anchor.clone().add(0, 5.5, 0);
                            w.spawnParticle(Particle.END_ROD, top, 60, 0.5, 0.5, 0.5, 0.25);
                            w.spawnParticle(Particle.FIREWORK, top, 40, 0.4, 0.4, 0.4, 0.2);
                            KillFx.sound(top, Sound.BLOCK_BEACON_DEACTIVATE, 1.6f, 1.2f);
                            KillFx.sound(top, Sound.BLOCK_STONE_PLACE, 1.6f, 0.6f);
                        }
                    }
                } else { // scatter across the world
                    int t = age - SCATTER_AT;
                    ballPos[i].add(new Vector3f(scatter[i]).mul(1f + t * 0.08f));
                    size = 0.7f;
                    if (t == 0 && i == 0) {
                        KillFx.sound(anchor.clone().add(0, 5.5, 0), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.6f, 0.7f);
                        KillFx.sound(anchor.clone().add(0, 5.5, 0), Sound.ENTITY_BREEZE_WIND_BURST, 1.4f, 0.8f);
                    }
                    if (t % 2 == 0) w.spawnParticle(Particle.END_ROD, anchor.clone().add(ballPos[i].x, ballPos[i].y, ballPos[i].z), 1, 0, 0, 0, 0);
                }
                Location l = anchor.clone().add(ballPos[i].x, ballPos[i].y, ballPos[i].z);
                balls[i].teleport(l);
                balls[i].setInterpolationDelay(0);
                balls[i].setInterpolationDuration(1);
                balls[i].setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(size), new Quaternionf()));
                if (age > RING && age < DISSOLVE_AT + DISSOLVE && age % 6 == i % 6)
                    w.spawnParticle(Particle.DUST, l, 1, 0.1, 0.1, 0.1, 0, GOLD);
            }

            // ---------------- the call: thunder, a pillar of light, the ground splits
            if (age == THUNDER) {
                KillFx.sound(feet, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 2.0f, 0.6f);
                KillFx.sound(feet, Sound.BLOCK_BEACON_POWER_SELECT, 1.6f, 0.6f);
            }
            if (age >= THUNDER && age < EMERGE_AT + 10) {
                for (double y = 0; y < 14; y += 1.4) w.spawnParticle(Particle.END_ROD, anchor.clone().add(0, y + rnd.nextDouble(), 0), 1, 0.15, 0, 0.15, 0.02);
            }
            if (age >= THUNDER && age <= EMERGE_AT + EMERGE) {
                Location hole = anchor.clone().add(e.x, 0.2, e.z);
                w.spawnParticle(Particle.BLOCK, hole, age < EMERGE_AT ? 6 : 16, 1.0, 0.2, 1.0, 0.2, dirt);
                if (age % 4 == 0) w.spawnParticle(Particle.DUST, hole, 8, 1.0, 0.6, 1.0, 0, GREEN);
                if (age == EMERGE_AT) {
                    w.spawnParticle(Particle.EXPLOSION, hole, 3, 0.8, 0.3, 0.8, 0);
                    KillFx.sound(hole, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.6f);
                    KillFx.sound(hole, Sound.ENTITY_ENDER_DRAGON_GROWL, 2.0f, 0.7f);
                    KillFx.chunks(hole, 8, new Material[]{dirt.getMaterial()}, 0.3, 0.6, 0.45, 0.5, 0.9, 30);
                }
                if (age > EMERGE_AT && age % 8 == 0) KillFx.sound(hole, Sound.ENTITY_ENDER_DRAGON_FLAP, 1.6f, 0.6f);
            }

            // ---------------- Shenron
            if (age >= EMERGE_AT && age <= DISSOLVE_AT + DISSOLVE + 2) {
                int t = age - EMERGE_AT;
                float lHead = (float) (lFinal * easeOut(Math.min(1, t / (double) EMERGE)));
                // the path this tick: the base path, rippling side to side (more higher up)
                Vector3f[] path = new Vector3f[samples];
                for (int i = 0; i < samples; i++) {
                    double u = i * STEP - UNDER;
                    Vector3f p = new Vector3f(basePath[i]);
                    if (u > 0) {
                        Vector3f radial = new Vector3f(p.x - centre.x, 0, p.z - centre.z);
                        if (radial.lengthSquared() > 1e-4) radial.normalize();
                        double amp = 0.35 * smooth(u / 6.0);
                        p.add(new Vector3f(radial).mul((float) (Math.sin(u * 0.55 - age * 0.16) * amp)))
                                .add(0, (float) (Math.sin(u * 0.4 - age * 0.12) * amp * 0.8), 0);
                    }
                    path[i] = p;
                }
                // the head turns down to look at them once he's up
                Vector3f headPos = pathPoint(path, lHead);
                Vector3f target = new Vector3f(bodyPos).add(0, age < GRANTED ? 1.4f : 3.5f, 0);
                float look = (float) smooth((t - EMERGE + 4) / (double) LOOK) * 0.9f;
                Vector3f wantLook = new Vector3f(target).sub(headPos).normalize();
                if (smoothLook[0] == null) smoothLook[0] = wantLook;
                else smoothLook[0].lerp(wantLook, 0.2f).normalize();
                Matrix4f headFrame = frame(path, lHead, centre, look > 0.001f ? smoothLook[0] : null, look);
                headFrame.translate(0, (float) Math.sin(age * 0.1) * 0.12f, 0); // breathing bob
                lastHead[0].set(headPos);

                float jaw = 0;
                if (t < EMERGE) jaw = -18 - (float) Math.sin(age * 0.6) * 6;
                else if (age >= ROAR && age < WISH) jaw = -30 * (float) Math.min(1, (age - ROAR) / 4.0);
                else if (age >= WISH && age < GRANTED) jaw = -16;
                if (age == ROAR) {
                    KillFx.sound(lastMouth[0].isFinite() ? anchor.clone().add(lastMouth[0].x, lastMouth[0].y, lastMouth[0].z) : feet, Sound.ENTITY_ENDER_DRAGON_GROWL, 2.5f, 0.85f);
                    KillFx.sound(feet, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.4f, 1.2f);
                    text[0] = say(w, anchor.clone().add(0, 3.2, 0), Component.text("SPEAK YOUR WISH", NamedTextColor.GOLD, TextDecoration.BOLD));
                }

                // every bone's world matrix (blocks, relative to the anchor)
                int n = r.names.size();
                Matrix4f[] world = new Matrix4f[n];
                float[] boneL = new float[n];
                for (int i = 0; i < n; i++) {
                    if (!r.path[i]) continue;
                    float z = r.pivot.get(i).z;
                    float L = i == r.head ? lHead : lHead - (z - r.pivot.get(r.head).z) * SCALE / 16f;
                    boneL[i] = L;
                    Matrix4f f = i == r.head ? new Matrix4f(headFrame) : frame(path, L, centre, null, 0);
                    world[i] = f.scale(SCALE / 16f).translate(-CX, -CY, -z);
                }
                for (int i = 0; i < n; i++) {
                    if (r.path[i]) continue;
                    if (i == r.head2) { world[i] = new Matrix4f(world[r.head]); continue; }
                    int p = r.parent.get(i);
                    Vector3f piv = r.pivot.get(i), rot = r.rot.get(i);
                    Matrix4f local = new Matrix4f().translate(piv);
                    if (i == r.jaw) local.rotateX((float) Math.toRadians(jaw));
                    int sw = r.swing[i];
                    if (Math.abs(sw) == 1) local.rotateY((float) Math.toRadians(Math.sin(age * 0.14 + (sw > 0 ? 0 : Math.PI)) * 18 * sw))
                            .rotateZ((float) Math.toRadians(Math.sin(age * 0.11) * 10 * sw));
                    if (Math.abs(sw) == 2) local.rotateY((float) Math.toRadians(Math.sin(age * 0.2 + sw) * 10));
                    local.rotateZ((float) Math.toRadians(rot.z)).rotateY((float) Math.toRadians(rot.y)).rotateX((float) Math.toRadians(rot.x))
                            .translate(-piv.x, -piv.y, -piv.z);
                    world[i] = p >= 0 && world[p] != null ? new Matrix4f(world[p]).mul(local) : local;
                }
                lastWorld[0] = world;
                if (r.snout >= 0) lastMouth[0] = world[r.snout].transformPosition(new Vector3f(r.pivot.get(r.snout)));

                // the dissolve: a front of light running from the tail up to the head
                float front = age < DISSOLVE_AT ? -99f : -2f + (lHead + 4f) * (float) ((age - DISSOLVE_AT) / (double) DISSOLVE);

                for (int j = 0; j < pieces.size(); j++) {
                    ItemDisplay d = pieces.get(j);
                    if (!d.isValid()) continue;
                    Piece p = r.pieces.get(j);
                    float L = boneL[r.anchor[p.bone]];
                    boolean gone = L < front;
                    Matrix4f m;
                    if (L < -0.4f || gone) {
                        Vector3f where = gone ? world[p.bone].transformPosition(new Vector3f(r.pivot.get(p.bone))) : e;
                        m = new Matrix4f().translation(where).scale(1.0E-4f);
                        if (gone && !d.getTransformation().getScale().equals(new Vector3f(1.0E-4f), 1e-5f)) {
                            Location sparkle = anchor.clone().add(where.x, where.y, where.z);
                            Vector3f toBalls = new Vector3f(0, 1, 0).sub(where).normalize();
                            for (int s = 0; s < 3; s++)
                                w.spawnParticle(Particle.END_ROD, sparkle, 0, toBalls.x, toBalls.y, toBalls.z, 0.5 + s * 0.15);
                            w.spawnParticle(Particle.DUST, sparkle, 4, 0.3, 0.3, 0.3, 0, GREEN);
                        }
                    } else {
                        m = new Matrix4f(world[p.bone]).translate(r.pivot.get(p.bone))
                                .rotateZ((float) Math.toRadians(p.rot.z)).rotateY((float) Math.toRadians(p.rot.y)).rotateX((float) Math.toRadians(p.rot.x))
                                .scale(16f / p.k).scale(-1, 1, -1);
                    }
                    d.setInterpolationDelay(0);
                    d.setInterpolationDuration(gone ? 3 : 1);
                    d.setTransformationMatrix(m);
                }
                if (age == DISSOLVE_AT) {
                    KillFx.sound(anchor.clone().add(headPos.x, headPos.y, headPos.z), Sound.ENTITY_ENDER_DRAGON_GROWL, 2.0f, 1.4f);
                    KillFx.sound(feet, Sound.BLOCK_BEACON_DEACTIVATE, 1.6f, 0.7f);
                }
                if (age > DISSOLVE_AT && age < DISSOLVE_AT + DISSOLVE && age % 4 == 0)
                    KillFx.sound(feet, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.6f, 0.6f + (age - DISSOLVE_AT) / (float) DISSOLVE);
                // a green glow along him while he's here
                if (age > EMERGE_AT + 4 && age < DISSOLVE_AT && age % 3 == 0) {
                    int fx = r.fx.get(rnd.nextInt(r.fx.size()));
                    if (world[fx] != null && boneL[r.anchor[fx]] > 0) {
                        Vector3f p = world[fx].transformPosition(new Vector3f(r.pivot.get(fx)));
                        w.spawnParticle(Particle.DUST, anchor.clone().add(p.x, p.y, p.z), 3, 0.4, 0.4, 0.4, 0, GREEN);
                    }
                }
            } else if (age == DISSOLVE_AT + DISSOLVE + 3) {
                for (ItemDisplay d : pieces) d.remove();
            }

            // ---------------- the wish: a beam of light from his mouth, and they're lifted away
            if (age >= WISH && age < GRANTED) {
                Vector3f from = lastMouth[0];
                Vector3f to = new Vector3f(bodyPos).add(0, 1.2f, 0);
                Vector3f step = new Vector3f(to).sub(from);
                int count = (int) Math.max(4, step.length() * 2);
                if (age % 2 == 0) {
                    for (int s = 0; s <= count; s++) {
                        Vector3f p = new Vector3f(from).add(new Vector3f(step).mul(s / (float) count));
                        w.spawnParticle(Particle.DUST, anchor.clone().add(p.x, p.y, p.z), 1, 0.08, 0.08, 0.08, 0, GOLD);
                    }
                }
                if (age == WISH) {
                    KillFx.sound(feet, Sound.BLOCK_BEACON_POWER_SELECT, 1.8f, 1.2f);
                    KillFx.sound(feet, Sound.BLOCK_BELL_RESONATE, 1.6f, 1.0f);
                    if (text[0] != null) text[0].remove();
                    if (body.isValid()) {
                        body.setGravity(false);
                        KillFx.reach(body);
                    }
                }
                // floating up into the light, turning slowly
                if (body.isValid()) {
                    float lift = (float) smooth((age - WISH) / (double) (GRANTED - WISH)) * 3.2f;
                    bodyPos.set(0, lift, 0);
                    Location l = feet.clone().add(0, lift, 0);
                    l.setYaw(feet.getYaw() + (age - WISH) * 9f);
                    body.teleport(l);
                    w.spawnParticle(Particle.END_ROD, l.clone().add(0, 1, 0), 2, 0.3, 0.6, 0.3, 0.02);
                }
            }
            if (age == GRANTED) {
                Location l = feet.clone().add(0, bodyPos.y + 1.0, 0);
                w.spawnParticle(Particle.END_ROD, l, 80, 0.3, 0.6, 0.3, 0.3);
                w.spawnParticle(Particle.DUST, l, 40, 0.5, 0.8, 0.5, 0, GOLD);
                w.spawnParticle(Particle.FIREWORK, l, 30, 0.2, 0.4, 0.2, 0.15);
                KillFx.sound(l, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.4f, 1.0f);
                KillFx.sound(l, Sound.ENTITY_PLAYER_LEVELUP, 1.4f, 0.6f);
                if (body.isValid()) body.remove();
                text[0] = say(w, anchor.clone().add(0, 3.2, 0), Component.text("YOUR WISH HAS BEEN GRANTED", NamedTextColor.GOLD, TextDecoration.BOLD));
            }
            if (age == DISSOLVE_AT + DISSOLVE && text[0] != null) text[0].remove();

            if (age >= END) {
                for (ItemDisplay b : balls) b.remove();
                for (ItemDisplay d : pieces) d.remove();
                if (text[0] != null) text[0].remove();
                if (body.isValid()) body.remove();
                return false;
            }
            return true;
        });
    }

    /** A billboarded line of text, a touch bigger than normal. */
    private static TextDisplay say(World w, Location at, Component c) {
        Location spot = at.clone();
        spot.setYaw(0);
        spot.setPitch(0);
        return w.spawn(spot, TextDisplay.class, d -> {
            KillFx.tag(d);
            d.text(c);
            d.setBillboard(Display.Billboard.CENTER);
            d.setShadowed(true);
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(1.6f), new Quaternionf()));
        });
    }

    /** The point {@code L} blocks along the path (L = 0 at ground level; the path's samples start {@link #UNDER} below). */
    private static Vector3f pathPoint(Vector3f[] path, double L) {
        double f = (L + UNDER) / STEP;
        int i = (int) Math.floor(f);
        if (i < 0) return new Vector3f(path[0]);
        if (i >= path.length - 1) return new Vector3f(path[path.length - 1]);
        return new Vector3f(path[i]).lerp(path[i + 1], (float) (f - i));
    }

    /**
     * The frame of the path at {@code L}: origin on the path; the model's -Z (toward the head) along the path, +Y (his
     * back) as near up as it can be, leaning out from the helix's axis. {@code look} (if given) turns the forward toward
     * that direction by {@code amount}.
     */
    private static Matrix4f frame(Vector3f[] path, double L, Vector3f centre, Vector3f look, float amount) {
        Vector3f p = pathPoint(path, L);
        Vector3f fwd = pathPoint(path, L + 0.3).sub(pathPoint(path, L - 0.3));
        if (fwd.lengthSquared() < 1e-8) fwd.set(0, 1, 0);
        fwd.normalize();
        if (look != null && amount > 0) fwd.lerp(look, amount).normalize();
        Vector3f radial = new Vector3f(p.x - centre.x, 0, p.z - centre.z);
        if (radial.lengthSquared() > 1e-4) radial.normalize();
        Vector3f ref = new Vector3f(0, 1, 0).add(new Vector3f(radial).mul(0.3f));
        Vector3f up = new Vector3f(ref).sub(new Vector3f(fwd).mul(ref.dot(fwd)));
        if (up.lengthSquared() < 1e-6) up = new Vector3f(radial).sub(new Vector3f(fwd).mul(radial.dot(fwd)));
        if (up.lengthSquared() < 1e-6) up.set(1, 0, 0);
        up.normalize();
        Vector3f side = new Vector3f(fwd).cross(up).normalize(); // X = Y x Z = up x (-fwd) = fwd x up
        Vector3f back = new Vector3f(fwd).negate();
        Matrix4f basis = new Matrix4f(
                side.x, side.y, side.z, 0,
                up.x, up.y, up.z, 0,
                back.x, back.y, back.z, 0,
                0, 0, 0, 1);
        return new Matrix4f().translation(p).mul(basis);
    }

    private static double smooth(double x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * (3 - 2 * x);
    }

    private static double easeOut(double x) {
        x = Math.max(0, Math.min(1, x));
        return 1 - Math.pow(1 - x, 3);
    }
}
