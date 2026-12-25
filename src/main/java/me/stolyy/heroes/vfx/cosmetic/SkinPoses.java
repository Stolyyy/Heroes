package me.stolyy.heroes.vfx.cosmetic;

import org.bukkit.entity.ArmorStand;
import org.bukkit.util.EulerAngle;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Each skin's statue pose, copied from the Armour Display Room (HeroPack4 save) statues that wear it. Degrees, in
 * armor-stand order: head, body, left arm, right arm, left leg, right leg. Skins with no statue get {@link #FALLBACK},
 * the room's most common stance. Statues were matched to skins by head model geometry and texture.
 */
public final class SkinPoses {
    private static final Map<String, float[][]> POSES = new HashMap<>();
    private static final float[][] FALLBACK = {{-5f, 0f, 0f}, {0f, 0f, 2f}, {10f, 0f, -5f}, {-60f, 20f, -10f}, {-3f, -3f, -3f}, {3f, 3f, 3f}};

    private SkinPoses() {}

    private static void put(String key, float[][] pose) {
        POSES.put(key, pose);
    }

    static {
        put("marauder/maul", new float[][]{{-3.1f, -3.1f, 0f}, {0f, 0f, 0f}, {0f, -12.1f, -24.6f}, {-80.8f, -19f, 83.1f}, {-14f, -18f, -16f}, {8f, 20f, 15.4f}});
        put("pug/shiba", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-10f, 0f, -10f}, {-15f, 0f, 10f}, {-1f, 0f, -1f}, {1f, 0f, 1f}});
        put("cryomancer/subzero", new float[][]{{-5f, 0f, 0f}, {0f, 0f, 2f}, {-22.5f, -65.8f, -5f}, {-60f, 20f, -10f}, {-3f, -3f, -3f}, {3f, 3f, 3f}});
        put("karakot/boo", new float[][]{{-15f, -20f, 9.2f}, {0f, 0f, -2f}, {20f, 0f, -10f}, {-45f, 77.9f, 0f}, {5f, -3f, -3f}, {-5f, 3f, 3f}});
        put("cryomancer/iceman", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-10f, 0f, -10f}, {-15f, 0f, 10f}, {-1f, 0f, -1f}, {1f, 0f, 1f}});
        put("cryomancer/aurora", new float[][]{{9.2f, -21.5f, 0f}, {0f, 8f, 0f}, {16f, 32f, -8f}, {-99f, 63f, 0f}, {0f, -75f, -8f}, {4f, 63f, 8f}});
        put("botmon/beyond", new float[][]{{-12.3f, -7.7f, 0f}, {0f, 0f, 2f}, {10f, 0f, -5f}, {-27.7f, 45f, 3.1f}, {-3f, -3f, -3f}, {3f, 3f, 3f}});
        put("railgunner/pheasant", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-50f, 50f, 0f}, {-20f, -20f, 0f}, {20f, 0f, 0f}, {-20f, 0f, 0f}});
        put("marauder/nihlus", new float[][]{{-5f, 0f, 0f}, {0f, 0f, 2f}, {10f, 0f, -5f}, {-60f, 20f, -10f}, {-3f, -3f, -3f}, {3f, 3f, 3f}});
        put("karakot/beerus", new float[][]{{3.1f, -1.5f, 0f}, {-2f, 0f, 0f}, {-2.3f, -1.7f, -15.4f}, {-4.6f, 5.6f, 15.4f}, {0f, -10f, 0f}, {16f, 2f, 9.2f}});
        put("sgt/sergeant_america", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-50f, 50f, 0f}, {-20f, -20f, 0f}, {20f, 0f, 0f}, {-20f, 0f, 0f}});
        put("sgt/multitasker", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-10f, 0f, -10f}, {-15f, 0f, 10f}, {-1f, 0f, -1f}, {1f, 0f, 1f}});
        put("marauder/opress", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-50f, 50f, 0f}, {-20f, -20f, 0f}, {20f, 0f, 0f}, {-20f, 0f, 0f}});
        put("cakemonster/donut", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-10f, 0f, -10f}, {-15f, 0f, 10f}, {-1f, 0f, -1f}, {1f, 0f, 1f}});
        put("spooderman/coornege", new float[][]{{-16.9f, 1.5f, 0f}, {0f, 0f, 0f}, {-25.4f, -60.6f, -10f}, {-41.5f, 60.6f, 10f}, {-1f, 0f, -21.5f}, {0f, 0f, 18.5f}});
        put("pug/mob_boss", new float[][]{{4.6f, 21.5f, 1f}, {10f, 0f, 0f}, {-72f, 24f, 47f}, {-2.3f, 56.3f, 0f}, {-4f, -6f, -2f}, {25f, -2f, 0f}});
        put("bulk/gold", new float[][]{{-5f, 0f, 0f}, {0f, 0f, 2f}, {10f, 0f, -5f}, {-60f, 20f, -10f}, {-3f, -3f, -3f}, {3f, 3f, 3f}});
        put("spooderman/zombie", new float[][]{{14f, -12f, 6f}, {5f, 0f, 0f}, {-4f, -20f, -10f}, {-40f, 20f, 0f}, {-18.5f, 0f, 0f}, {-12.3f, 80.8f, 0f}});
        put("sgt/peasant", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-50f, 50f, 0f}, {-20f, -20f, 0f}, {20f, 0f, 0f}, {-20f, 0f, 0f}});
        put("spooderman/2099_alt", new float[][]{{-10f, 20f, 0f}, {-2f, 0f, 0f}, {5f, 0f, 0f}, {5f, 0f, 0f}, {0f, -10f, -4f}, {16f, 2f, 10f}});
        put("spooderman/noir", new float[][]{{4f, 0f, 0f}, {4f, 0f, 0f}, {-124.6f, 43.3f, 46.2f}, {0f, 50.2f, 12.3f}, {0f, 0f, -5f}, {0f, 0f, 5f}});
        put("skullfire/cosmic", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-10f, 0f, -10f}, {-15f, 0f, 10f}, {-1f, 0f, -1f}, {1f, 0f, 1f}});
        put("bulk/theguy", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-10f, 0f, -10f}, {-15f, 0f, 10f}, {-1f, 0f, -1f}, {1f, 0f, 1f}});
        put("tinman/superior", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-10f, 0f, -10f}, {-15f, 0f, 10f}, {-1f, 0f, -1f}, {1f, 0f, 1f}});
        put("tinman/bulkbuster_mk2", new float[][]{{0f, 20f, 0f}, {0f, 0f, 0f}, {0f, 0f, -10f}, {-90f, 18f, 0f}, {0f, 0f, 0f}, {0f, 0f, 0f}});
        put("marauder/sion", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-41.5f, 31.2f, -3.1f}, {-45f, -55.4f, 18.5f}, {-40f, 0f, 0f}, {40f, 0f, 0f}});
        put("spooderman/symbiote", new float[][]{{27.7f, 15f, 0f}, {0f, 0f, -2f}, {-25.4f, -48.5f, -10f}, {-64.6f, 84.8f, -6.2f}, {36.9f, 0f, 3.1f}, {-30f, 0f, 40f}});
        put("spooderman/scarlet", new float[][]{{12.3f, 3.1f, 0f}, {0f, 0f, 0f}, {-10f, 0f, -10f}, {0f, -45f, 0f}, {-1f, 0f, -9.2f}, {0f, 0f, 9.2f}});
        put("spooderman/2099_classic", new float[][]{{-15f, 0f, 0f}, {0f, 0f, -2f}, {20f, 0f, -10f}, {-110f, 50f, 0f}, {5f, -3f, -3f}, {-5f, 3f, 3f}});
        put("spooderman/iron_spider", new float[][]{{-5f, 0f, 0f}, {0f, 0f, 2f}, {10f, 0f, -5f}, {-60f, 20f, -10f}, {-3f, -3f, -3f}, {3f, 3f, 3f}});
        put("spooderman/2099", new float[][]{{-3.1f, 15f, 0f}, {0f, 0f, 2f}, {10f, 0f, -5f}, {-55.4f, 90f, -10f}, {-3f, -3f, -3f}, {3f, 3f, 3f}});
        put("spooderman/comic_symbiote", new float[][]{{0f, 0f, 0f}, {0f, 0f, 0f}, {-20f, 0f, -10f}, {20f, 0f, 10f}, {20f, 0f, 0f}, {-20f, 0f, 0f}});
        put("skullfire/terminator", new float[][]{{20f, 35.4f, 0f}, {0f, 13f, 0f}, {0f, 0f, -12.3f}, {-32.3f, 20.8f, 40f}, {-6f, 0f, 0f}, {0f, 0f, 0f}});

    }

    /** Poses {@code stand} the way {@code heroId}'s {@code skinId} statue stands (or the common stance). */
    public static void apply(ArmorStand stand, String heroId, String skinId) {
        float[][] p = POSES.getOrDefault((heroId + "/" + skinId).toLowerCase(Locale.ROOT), FALLBACK);
        stand.setHeadPose(angle(p[0]));
        stand.setBodyPose(angle(p[1]));
        stand.setLeftArmPose(angle(p[2]));
        stand.setRightArmPose(angle(p[3]));
        stand.setLeftLegPose(angle(p[4]));
        stand.setRightLegPose(angle(p[5]));
    }

    private static EulerAngle angle(float[] d) {
        return new EulerAngle(Math.toRadians(d[0]), Math.toRadians(d[1]), Math.toRadians(d[2]));
    }
}