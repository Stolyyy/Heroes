package me.stolyy.heroes.vfx.killeffect;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import net.kyori.adventure.key.Key;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plays a Blockbench / ModelEngine animated model without ModelEngine. The model was converted offline: each bone
 * that has cubes is its own Hero4Pack item model ({@code killeffect_<name>_<n>}, geometry around the bone's origin,
 * shrunk by {@code k}), and the bone tree + keyframes are in {@code killeffects/<name>.json}. Here every such bone is
 * an item display, and each tick its world transform is worked out from the keyframes the way Blockbench does it:
 * per bone T(origin) T(position) R(rotation, Z-Y-X) S(scale) T(-origin), parent first - with Blockbench's flips
 * (animated X position and X/Y rotation run the other way).
 */
final class BbAnimation {
    private record Key3(double t, float x, float y, float z, boolean step, boolean smooth) {}

    private record Bone(String uuid, Vector3f origin, Vector3f rotation, int parent, int model) {}

    private final String name;
    private final float k;
    private final List<Bone> bones = new ArrayList<>();
    private final List<String> names = new ArrayList<>();
    private final Map<String, Map<String, List<Key3>>> tracks = new HashMap<>(); // bone uuid -> channel -> keys
    private final double length;
    /** When the last keyframe of the clip is (seconds). */
    private final double lastKey;

    private static final Map<String, BbAnimation> CACHE = new HashMap<>();

    static BbAnimation load(String name) {
        return CACHE.computeIfAbsent(name, BbAnimation::new);
    }

    static void clearCache() {
        CACHE.clear();
    }

    private BbAnimation(String name) {
        this.name = name;
        JsonObject root;
        try (InputStream in = Heroes.getInstance().getResource("killeffects/" + name + ".json")) {
            if (in == null) throw new IllegalStateException("missing killeffects/" + name + ".json");
            root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load killeffects/" + name + ".json", e);
        }
        this.k = root.get("k").getAsFloat();
        for (JsonElement e : root.getAsJsonArray("bones")) {
            JsonObject b = e.getAsJsonObject();
            bones.add(new Bone(b.get("uuid").getAsString(), vec(b.getAsJsonArray("origin")), vec(b.getAsJsonArray("rotation")),
                    b.get("parent").getAsInt(), b.get("model").getAsInt()));
            names.add(b.has("name") && !b.get("name").isJsonNull() ? b.get("name").getAsString() : "");
        }
        JsonObject anim = root.getAsJsonObject("animations").getAsJsonObject("spawn");
        this.length = anim.get("length").getAsDouble();
        for (Map.Entry<String, JsonElement> t : anim.getAsJsonObject("tracks").entrySet()) {
            Map<String, List<Key3>> byChannel = new HashMap<>();
            for (JsonElement ke : t.getValue().getAsJsonArray()) {
                JsonObject kf = ke.getAsJsonObject();
                JsonArray v = kf.getAsJsonArray("v");
                byChannel.computeIfAbsent(kf.get("c").getAsString(), c -> new ArrayList<>())
                        .add(new Key3(kf.get("t").getAsDouble(), v.get(0).getAsFloat(), v.get(1).getAsFloat(), v.get(2).getAsFloat(),
                                "step".equals(kf.get("i").getAsString()), "catmullrom".equals(kf.get("i").getAsString())));
            }
            byChannel.values().forEach(l -> l.sort((a, b) -> Double.compare(a.t, b.t)));
            // "reverse": a join animation played backwards becomes an exit (time t -> length - t). A step key holds
            // its value until the next key, so in reverse that hold belongs to the key on the other end of the gap.
            if (root.has("reverse") && root.get("reverse").getAsBoolean()) {
                for (Map.Entry<String, List<Key3>> ch : byChannel.entrySet()) {
                    List<Key3> fwd = ch.getValue();
                    List<Key3> rev = new ArrayList<>(fwd.size());
                    for (int i = fwd.size() - 1; i >= 0; i--) {
                        Key3 key = fwd.get(i);
                        boolean step = i > 0 && fwd.get(i - 1).step;
                        rev.add(new Key3(length - key.t, key.x, key.y, key.z, step, key.smooth));
                    }
                    ch.setValue(rev);
                }
            }
            tracks.put(t.getKey(), byChannel);
        }
        double last = 0;
        for (Map<String, List<Key3>> byChannel : tracks.values()) {
            for (List<Key3> keys : byChannel.values()) if (!keys.isEmpty()) last = Math.max(last, keys.get(keys.size() - 1).t);
        }
        this.lastKey = last > 0 ? last : length;
    }

    private static Vector3f vec(JsonArray a) {
        return new Vector3f(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat());
    }

    /** The value of one channel at time {@code t} (linear between keys; {@code def} with no keys). */
    private Vector3f sample(String bone, String channel, double t, float def) {
        Map<String, List<Key3>> byChannel = tracks.get(bone);
        List<Key3> keys = byChannel != null ? byChannel.get(channel) : null;
        if (keys == null || keys.isEmpty()) return new Vector3f(def);
        if (t <= keys.get(0).t) return new Vector3f(keys.get(0).x, keys.get(0).y, keys.get(0).z);
        for (int i = 0; i < keys.size() - 1; i++) {
            Key3 a = keys.get(i), b = keys.get(i + 1);
            if (t <= b.t) {
                if (a.step || b.t - a.t < 1.0E-6) return new Vector3f(a.x, a.y, a.z);
                float s = (float) ((t - a.t) / (b.t - a.t));
                if (a.smooth || b.smooth) { // Blockbench's smooth keyframes: a Catmull-Rom curve through the neighbours
                    Key3 p0 = i > 0 ? keys.get(i - 1) : a, p3 = i + 2 < keys.size() ? keys.get(i + 2) : b;
                    return new Vector3f(cr(p0.x, a.x, b.x, p3.x, s), cr(p0.y, a.y, b.y, p3.y, s), cr(p0.z, a.z, b.z, p3.z, s));
                }
                return new Vector3f(a.x + (b.x - a.x) * s, a.y + (b.y - a.y) * s, a.z + (b.z - a.z) * s);
            }
        }
        Key3 last = keys.get(keys.size() - 1);
        return new Vector3f(last.x, last.y, last.z);
    }

    /** Whether bone {@code i} or any bone above it has a name containing one of {@code skip}. */
    private boolean skipped(int i, Set<String> skip) {
        if (skip.isEmpty()) return false;
        for (int b = i; b >= 0; b = bones.get(b).parent) {
            String n = names.get(b);
            for (String s : skip) if (n.contains(s)) return true;
        }
        return false;
    }

    private static float cr(float p0, float p1, float p2, float p3, float s) {
        float s2 = s * s, s3 = s2 * s;
        return 0.5f * ((2 * p1) + (-p0 + p2) * s + (2 * p0 - 5 * p1 + 4 * p2 - p3) * s2 + (-p0 + 3 * p1 - 3 * p2 + p3) * s3);
    }

    private static float nonZero(float v) {
        return Math.abs(v) < 0.001f ? (v < 0 ? -0.001f : 0.001f) : v;
    }

    /** Every bone's model-space transform (pixels) at time {@code t}. */
    private Matrix4f[] pose(double t) {
        Matrix4f[] world = new Matrix4f[bones.size()];
        for (int i = 0; i < bones.size(); i++) {
            Bone b = bones.get(i);
            Vector3f pos = sample(b.uuid, "position", t, 0);
            Vector3f rot = sample(b.uuid, "rotation", t, 0);
            Vector3f scl = sample(b.uuid, "scale", t, 1);
            // A bone at scale 0 (hidden) would make a matrix with nothing to decompose - keep it just above 0.
            scl.set(nonZero(scl.x), nonZero(scl.y), nonZero(scl.z));
            Matrix4f local = new Matrix4f()
                    .translate(b.origin)
                    .translate(-pos.x, pos.y, pos.z)
                    .rotateZ((float) Math.toRadians(b.rotation.z + rot.z))
                    .rotateY((float) Math.toRadians(b.rotation.y - rot.y))
                    .rotateX((float) Math.toRadians(b.rotation.x - rot.x))
                    .scale(scl)
                    .translate(-b.origin.x, -b.origin.y, -b.origin.z);
            world[i] = b.parent >= 0 ? new Matrix4f(world[b.parent]).mul(local) : local;
        }
        return world;
    }

    /**
     * Plays it once at {@code at} (the model's origin), turned to {@code yaw}, {@code scale}x its built size
     * (16 model pixels = a block). Removes itself when it's done.
     */
    Playback play(Location at, float yaw, float scale) {
        return play(at, yaw, scale, Set.of());
    }

    /** A model that's playing: where its parts are right now (for effects that fire from a moving part). */
    final class Playback {
        private final Location at;
        private final float yaw, scale;
        int age;

        private Playback(Location at, float yaw, float scale) {
            this.at = at;
            this.yaw = yaw;
            this.scale = scale;
        }

        /** Where bone {@code name}'s pivot is now (or the model's origin if there's no such bone). */
        Location part(String name) {
            int i = names.indexOf(name);
            if (i < 0) return at.clone();
            Matrix4f world = pose(age / 20.0)[i];
            Vector3f p = world.transformPosition(new Vector3f(bones.get(i).origin));
            new Matrix4f().rotateY((float) Math.toRadians(-yaw)).scale(scale / 16f).transformPosition(p);
            return at.clone().add(p.x, p.y, p.z);
        }
    }

    /** As above, leaving out any bone whose name contains one of {@code skip} (and so everything under it). */
    Playback play(Location at, float yaw, float scale, Set<String> skip) {
        return play(at, yaw, scale, skip, 0);
    }

    /** As above, starting {@code fromSec} seconds into the clip (to borrow just the end of one). */
    Playback play(Location at, float yaw, float scale, Set<String> skip, double fromSec) {
        final int from = (int) Math.round(fromSec * 20);
        Playback playback = new Playback(at.clone(), yaw, scale);
        playback.age = from;
        World w = at.getWorld();
        if (!KillFx.isWorldLoaded(w)) return playback;
        Location spot = AbstractDisplayBuilder.canonical(at);
        List<ItemDisplay> displays = new ArrayList<>();
        List<Integer> boneOf = new ArrayList<>();
        Matrix4f[] start = pose(from / 20.0);
        for (int i = 0; i < bones.size(); i++) {
            Bone b = bones.get(i);
            if (b.model < 0 || skipped(i, skip)) continue;
            ItemStack item = new ItemStack(Material.STICK);
            item.setData(DataComponentTypes.ITEM_MODEL, Key.key("minecraft", "killeffect_" + name + "_" + b.model));
            Matrix4f m = matrix(start[i], b, yaw, scale);
            displays.add(w.spawn(spot, ItemDisplay.class, d -> {
                KillFx.tag(d);
                d.setItemStack(item);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setTransformationMatrix(m);
            }));
            boneOf.add(i);
        }
        Matrix4f[] last = new Matrix4f[displays.size()];
        for (int j = 0; j < last.length; j++) last[j] = matrix(start[boneOf.get(j)], bones.get(boneOf.get(j)), yaw, scale);
        // Tick each piece's animation ends (its own keys and its parents'); -1 for a piece that's never animated.
        int[] doneAt = new int[displays.size()];
        for (int j = 0; j < doneAt.length; j++) {
            double end = -1;
            for (int i = boneOf.get(j); i >= 0; i = bones.get(i).parent) {
                Map<String, List<Key3>> byChannel = tracks.get(bones.get(i).uuid);
                if (byChannel == null) continue;
                for (List<Key3> keys : byChannel.values()) if (keys.size() > 1) end = Math.max(end, keys.get(keys.size() - 1).t);
            }
            doneAt[j] = end < 0 ? -1 : (int) Math.ceil(end * 20) + 1;
        }
        int ticks = Math.min((int) Math.ceil(length * 20), (int) Math.ceil(lastKey * 20) + 2);
        Runnable cleanup = () -> {
            for (ItemDisplay d : displays) {
                if (!d.isValid()) continue;
                d.setInterpolationDuration(0);
                d.setViewRange(0f);
                d.remove();
            }
        };
        KillFx.loop(w, tick -> {
            int age = tick + from; // where in the clip we are
            if (age > ticks) {
                // Snap them away: interpolating a sheared bone matrix toward a tiny scale makes the client
                // decompose it badly, and pieces stretch and jitter on their way out.
                cleanup.run();
                return false;
            }
            playback.age = age;
            Matrix4f[] now = pose(age / 20.0);
            boolean anyValid = false;
            for (int j = 0; j < displays.size(); j++) {
                ItemDisplay d = displays.get(j);
                if (!d.isValid()) continue;
                int i = boneOf.get(j);
                // Its animation is over: the client garbles a frozen, warped piece, so it goes.
                if (doneAt[j] >= 0 && age > doneAt[j] && doneAt[j] < ticks) {
                    d.remove();
                    continue;
                }
                anyValid = true;
                Matrix4f m = matrix(now[i], bones.get(i), yaw, scale);
                if (m.equals(last[j], 1.0E-5f)) continue; // never resend an unchanged matrix
                last[j] = m;
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(1);
                d.setTransformationMatrix(m);
            }
            return anyValid;
        }, cleanup);
        return playback;
    }

    /**
     * The display's matrix: an item display draws model pixel p at (flip(p - 8) / 16), flipped 180 about Y. The
     * bone's model was built as (q * k + 8) with q = pixels from the bone origin. So undo all that, apply the bone's
     * world transform (pixels), then turn to {@code yaw} and scale pixels to blocks.
     */
    private Matrix4f matrix(Matrix4f boneWorld, Bone b, float yaw, float scale) {
        Matrix4f m = new Matrix4f()
                .rotateY((float) Math.toRadians(-yaw))
                .scale(scale / 16f)
                .mul(boneWorld)
                .translate(b.origin)
                .scale(16f / k)
                .scale(-1, 1, -1);
        // A piece squashed flat on one axis (their splats end like that) is invisible anyway - but the client can't
        // decompose a near-flat matrix cleanly and it jitters/stretches between ticks. Collapse it to nothing instead.
        Vector3f s = m.getScale(new Vector3f());
        float max = Math.max(s.x, Math.max(s.y, s.z)), min = Math.min(s.x, Math.min(s.y, s.z));
        if (max < 1.0E-3f || min < max * 0.04f) {
            Vector3f t = m.getTranslation(new Vector3f());
            return new Matrix4f().translation(t).scale(1.0E-4f);
        }
        return m;
    }
}
