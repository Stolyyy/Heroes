package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.vfx.effect.ItemBuilder;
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
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Webbed (Spooderman): bands of web whip round them, one after another from the feet up, spinning in and pulling
 * tight, and a real 3D silk cocoon (Hero4Pack {@code killeffect_webbed_*}) grows up over them as they struggle. It
 * wriggles a moment... then a giant Spooder Buddy abseils down out of the sky on its line, grabs it, and zips back up
 * with it, out of sight.
 *
 * <p>Everything's an item display at one spot moved by its matrix with interpolation, so it all glides; the only
 * particles are two puffs of silk, when it closes and when it's grabbed.
 */
final class WebbedKillEffect implements KillEffects.KillEffect {
    /** The hoops: how high each band wraps (from the feet), and when it starts (a beat apart, bottom first). */
    private static final double[] HOOP_Y = {0.35, 0.8, 1.25, 1.7};
    private static final int HOOP_GAP = 2, HOOP_TICKS = 10;
    /** The cocoon grows up over them from here; it's closed (and they're gone inside) at WRAP. */
    private static final int COCOON_FROM = 8, WRAP = 1 + HOOP_GAP * 3 + HOOP_TICKS + 1;
    private static final int HANG = 14, DROP = 18, GRAB = 10, ZIP = 24;
    private static final int DROP_AT = WRAP + HANG, GRAB_AT = DROP_AT + DROP, ZIP_AT = GRAB_AT + GRAB, END = ZIP_AT + ZIP;
    /** The hoop model's radius (7 of 16 units), so a scale of {@code r / HOOP_R} makes it {@code r} blocks round. */
    private static final double HOOP_R = 7 / 16.0, HOOP_FROM = 1.9, HOOP_TO = 0.36;
    /** The cocoon's size-up: its model is 10 x 17 units. */
    private static final float COCOON_W = 1.05f, COCOON_H = 2.05f;
    private static final double COCOON_TOP = 17 / 16.0 * COCOON_H;
    private static final float SPIDER_SCALE = 3.0f;
    /** Half the spider's length (18 px), hanging head-down: its middle sits this far over the cocoon top. */
    private static final double HALF = 9 / 16.0 * SPIDER_SCALE;
    private static final double DROP_HEIGHT = 24, LINE_ABOVE = 8;
    private static final Particle.DustOptions SILK = new Particle.DustOptions(Color.fromRGB(240, 240, 240), 0.8f);
    /** Spooderman skins with their own webs (Hero4Pack {@code killeffect_webbed_MODEL_SKIN}) and silk colour. */
    private static final java.util.Map<String, Particle.DustOptions> WEB_SKINS = java.util.Map.of(
            "symbiote", new Particle.DustOptions(Color.fromRGB(0x2B, 0x26, 0x3D), 0.8f),
            "comic_symbiote", new Particle.DustOptions(Color.fromRGB(0x00, 0x12, 0x39), 0.8f));

    @Override
    public String id() {
        return "webbed";
    }

    @Override
    public String displayName() {
        return "Webbed";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
        String skin = KillFx.ownerSkin("spooderman"); // read now: the owner is only set during play()
        KillFx.afterLanding(body, at, velocity, 60, b -> run(b, skin));
    }

    private void run(ArmorStand body, String skin) {
        String webs = WEB_SKINS.containsKey(skin) ? "_" + skin : "";
        Particle.DustOptions silk = WEB_SKINS.getOrDefault(skin, SILK);
        body.setGravity(false);
        body.setVelocity(new Vector());
        Location feet = body.getLocation();
        World w = feet.getWorld();
        Location spot = feet.clone();
        spot.setYaw(0);
        spot.setPitch(0);
        float bodyYaw = feet.getYaw();
        float spiderYaw = (float) ThreadLocalRandom.current().nextDouble(360);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        float[] spinStart = new float[HOOP_Y.length];
        for (int i = 0; i < spinStart.length; i++) spinStart[i] = (float) rnd.nextDouble(360);

        ItemDisplay[] hoops = new ItemDisplay[HOOP_Y.length];
        ItemDisplay[] cocoon = {null}, spider = {null}, line = {null};
        double skyY = COCOON_TOP + HALF + DROP_HEIGHT; // the spider's middle, up top (from the feet)
        double lineTop = skyY + LINE_ABOVE;
        double[] rise = {0}, speed = {0};

        KillFx.sound(spot, Sound.ENTITY_SPIDER_AMBIENT, 1.2f, 1.2f);
        KillFx.loop(t -> {
            // ---- the hoops whip in, one after another, spinning and pulling tight
            for (int i = 0; i < hoops.length; i++) {
                int from = 1 + HOOP_GAP * i, s = t - from;
                if (s == 0) {
                    hoops[i] = display(w, spot, "hoop" + webs);
                    hoops[i].setTransformationMatrix(hoop(i, spinStart[i], HOOP_FROM * 1.15, 0.4f));
                    KillFx.sound(spot, Sound.ENTITY_FISHING_BOBBER_THROW, 1.2f, 1.1f + i * 0.15f);
                } else if (s > 0 && s <= HOOP_TICKS && hoops[i] != null) {
                    double k = s / (double) HOOP_TICKS;
                    double r = HOOP_FROM + (HOOP_TO - HOOP_FROM) * (1 - Math.pow(1 - k, 2));
                    float spin = spinStart[i] + (i % 2 == 0 ? 1 : -1) * 52f * s;
                    place(hoops[i], hoop(i, spin, r, (float) (1 - k) * 0.4f), 1);
                    if (s == HOOP_TICKS) KillFx.sound(spot, Sound.BLOCK_WOOL_PLACE, 1.0f, 0.8f + i * 0.1f);
                }
            }
            // ---- they struggle as it goes round them
            if (t < WRAP && body.isValid()) {
                double a = Math.sin(t * 1.3), b = Math.cos(t * 1.1);
                body.setRightArmPose(new EulerAngle(Math.toRadians(-60 + 40 * a), 0, Math.toRadians(20 + 15 * b)));
                body.setLeftArmPose(new EulerAngle(Math.toRadians(-60 - 40 * a), 0, Math.toRadians(-20 - 15 * b)));
                body.setHeadPose(new EulerAngle(Math.toRadians(10 * b), Math.toRadians(25 * a), 0));
                body.setRotation(bodyYaw + (float) (8 * a), 0);
            }
            // ---- the cocoon grows up over them
            if (t == COCOON_FROM) {
                cocoon[0] = display(w, spot, "cocoon" + webs);
                cocoon[0].setTransformationMatrix(cocoon(0, 0.05, 1.2, 0));
                KillFx.sound(spot, Sound.ENTITY_SLIME_SQUISH_SMALL, 1.0f, 1.4f);
            } else if (t > COCOON_FROM && t <= WRAP) {
                double k = (t - COCOON_FROM) / (double) (WRAP - COCOON_FROM);
                double grow = 1 - Math.pow(1 - k, 2);
                place(cocoon[0], cocoon(0, 0.05 + 0.95 * grow, 1.2 - 0.2 * grow, 0), 1);
                for (int i = 0; i < hoops.length; i++) // a hoop's gone into the silk once it's grown past it
                    if (hoops[i] != null && COCOON_TOP * grow > HOOP_Y[i] + 0.1
                            && t >= 1 + HOOP_GAP * i + HOOP_TICKS) {
                        hoops[i].remove();
                        hoops[i] = null;
                    }
            }
            if (t == WRAP) { // closed - they're in there
                for (int i = 0; i < hoops.length; i++) if (hoops[i] != null) hoops[i].remove();
                if (body.isValid()) body.remove();
                place(cocoon[0], cocoon(0, 1.08, 1.04, 0), 1);
                w.spawnParticle(Particle.DUST, spot.clone().add(0, 1.1, 0), 24, 0.35, 0.7, 0.35, 0, silk);
                KillFx.sound(spot, Sound.BLOCK_WOOL_PLACE, 1.4f, 0.6f);
                KillFx.sound(spot, Sound.ENTITY_SLIME_SQUISH, 1.0f, 1.2f);
            }
            if (cocoon[0] == null) return t < WRAP + 2;
            if (!cocoon[0].isValid()) return cleanup(hoops, cocoon, spider, line);

            // ---- it wriggles; they're still kicking in there
            if (t > WRAP && t < GRAB_AT) {
                int s = t - WRAP;
                double tilt = s < 3 ? 0 : 5 * Math.sin(s * 0.9) * Math.exp(-((s + 6) % 9) / 4.0);
                double bulge = (s % 9 == 4) ? 1.06 : 1.0;
                place(cocoon[0], cocoon(0, bulge, 1.0 / Math.sqrt(bulge), tilt), 2);
                if (s % 9 == 4) KillFx.sound(spot, Sound.BLOCK_WOOL_STEP, 0.8f, 1.3f);
            }

            // ---- the spider comes down on its line
            if (t == DROP_AT) {
                spider[0] = w.spawn(spot, ItemDisplay.class, d -> {
                    KillFx.tag(d);
                    d.setItemStack(ItemBuilder.from(Material.SPONGE).modelData("spooderman", "spooderbuddy", skin).build());
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                    d.setViewRange(2f);
                    d.setTransformationMatrix(spider(skyY, spiderYaw));
                });
                line[0] = display(w, spot, "strand" + webs);
                line[0].setTransformationMatrix(line(skyY + HALF, lineTop));
                Location up = spot.clone().add(0, 6, 0);
                KillFx.sound(up, Sound.ENTITY_SPIDER_AMBIENT, 2.0f, 0.5f);
                KillFx.sound(up, Sound.ENTITY_FISHING_BOBBER_THROW, 1.5f, 0.5f);
            }
            if (spider[0] == null) return true;
            if (!spider[0].isValid() || !line[0].isValid()) return cleanup(hoops, cocoon, spider, line);
            double grabY = COCOON_TOP + HALF; // fangs just on the cocoon's top

            if (t > DROP_AT && t <= GRAB_AT) { // abseiling, slowing as it arrives
                double k = (t - DROP_AT) / (double) DROP;
                double y = skyY + (grabY - skyY) * (1 - Math.pow(1 - k, 3));
                place(spider[0], spider(y, spiderYaw), 1);
                place(line[0], line(y + HALF, lineTop), 1);
                if (t == GRAB_AT) {
                    KillFx.sound(spot, Sound.ENTITY_SPIDER_STEP, 1.6f, 0.6f);
                    KillFx.sound(spot, Sound.BLOCK_WOOL_HIT, 1.4f, 0.7f);
                }
            } else if (t > GRAB_AT && t <= ZIP_AT) { // grabs it: a bounce on the line, and the cocoon jolts
                int g = t - GRAB_AT;
                double bob = Math.sin(g / (double) GRAB * Math.PI) * 0.25;
                place(spider[0], spider(grabY + bob, spiderYaw), 1);
                place(line[0], line(grabY + bob + HALF, lineTop), 1);
                if (g == 3) {
                    place(cocoon[0], cocoon(0.12, 0.96, 1.04, -6), 1);
                    KillFx.sound(spot, Sound.ENTITY_SPIDER_HURT, 1.2f, 0.6f);
                    KillFx.sound(spot, Sound.BLOCK_WOOL_PLACE, 1.2f, 0.6f);
                    w.spawnParticle(Particle.DUST, spot.clone().add(0, COCOON_TOP, 0), 14, 0.3, 0.2, 0.3, 0, silk);
                } else if (g == 5) {
                    place(cocoon[0], cocoon(0.08, 1.0, 1.0, 3), 2);
                }
            } else if (t > ZIP_AT) { // and zips back up with it, faster and faster
                int z = t - ZIP_AT;
                if (z == 1) {
                    KillFx.sound(spot, Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1.8f, 0.6f);
                    KillFx.sound(spot, Sound.ENTITY_SPIDER_AMBIENT, 1.4f, 0.8f);
                }
                speed[0] = Math.min(2.2, 0.15 + z * 0.12);
                rise[0] += speed[0];
                double swing = 7 * Math.sin(z * 0.6) * Math.max(0, 1 - z / 14.0);
                place(spider[0], spider(grabY + rise[0], spiderYaw), 1);
                place(cocoon[0], cocoon(rise[0], 1.0, 1.0, swing), 1);
                place(line[0], line(grabY + rise[0] + HALF, lineTop), 1);
                if (z % 5 == 0) KillFx.sound(spot, Sound.BLOCK_WOOL_STEP, 0.8f, 1.6f);
                if (t >= END) return cleanup(hoops, cocoon, spider, line);
            }
            return true;
        });
    }

    private static boolean cleanup(ItemDisplay[] hoops, ItemDisplay[]... rest) {
        for (ItemDisplay d : hoops) if (d != null) d.remove();
        for (ItemDisplay[] r : rest) if (r[0] != null) r[0].remove();
        return false;
    }

    /** Hoop {@code i}: {@code r} blocks round, spun {@code spin} degrees, tipped a little while it's still wide. */
    private static Matrix4f hoop(int i, float spin, double r, float tipRad) {
        float s = (float) (r / HOOP_R);
        return new Matrix4f().translate(0, (float) HOOP_Y[i], 0)
                .rotateY((float) Math.toRadians(spin))
                .rotateX(tipRad * (i % 2 == 0 ? 1 : -1))
                .scale(s, 1.6f, s);
    }

    /** The cocoon, its bottom {@code y} over the feet, {@code h}/{@code wide} times its size, swung {@code tilt} degrees. */
    private static Matrix4f cocoon(double y, double h, double wide, double tilt) {
        return new Matrix4f().translate(0, (float) y, 0)
                .rotateZ((float) Math.toRadians(tilt))
                .scale((float) (COCOON_W * wide), (float) (COCOON_H * h), (float) (COCOON_W * wide))
                .translate(0, 0.5f, 0);
    }

    /**
     * The Spooder Buddy, hanging head-down with its middle {@code y} over the feet. The model (pixels x 2..14,
     * y -13..-8, z -1..17) draws its middle at (0, -18.5/16, 0) in NONE mode; so lift it to the origin, tip the face
     * down (X -90), then turn it to {@code yaw}.
     */
    private static Matrix4f spider(double y, float yaw) {
        return new Matrix4f().translate(0, (float) y, 0)
                .rotateY((float) Math.toRadians(-yaw))
                .rotateX((float) Math.toRadians(-90))
                .scale(SPIDER_SCALE)
                .translate(0, 18.5f / 16f, 0);
    }

    /** The line, from {@code bottom} up to {@code top} (over the feet); gone once the spider's past the top. */
    private static Matrix4f line(double bottom, double top) {
        float len = (float) Math.max(0.001, top - bottom);
        return new Matrix4f().translate(0, (float) bottom, 0).scale(1, len, 1).translate(0, 0.5f, 0);
    }

    private static ItemDisplay display(World w, Location spot, String model) {
        ItemStack it = new ItemStack(Material.STICK);
        it.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                net.kyori.adventure.key.Key.key("minecraft", "killeffect_webbed_" + model));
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
