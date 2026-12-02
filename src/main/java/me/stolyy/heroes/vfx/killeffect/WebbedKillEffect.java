package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import org.joml.Matrix4f;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Webbed (Spooderman): they're spun up into a silk cocoon. Then a giant spooder buddy drops down from the sky,
 * hanging upside down on its line, grabs the cocoon, and zips back up with it.
 *
 * <p>The spider is Spooderman's own Spooder Buddy model, blown up and hung head-down.
 */
final class WebbedKillEffect implements KillEffects.KillEffect {
    /** The cocoon: a tapered wool core with cobwebs wrapped over it (x, y, z from the feet, size). */
    private static final float[][] LAYOUT = {
            {0.00f, 0.25f, 0.00f, 0.55f},
            {0.00f, 0.75f, 0.00f, 0.80f},
            {0.00f, 1.25f, 0.00f, 0.80f},
            {0.00f, 1.70f, 0.00f, 0.60f},
            {0.05f, 0.55f, 0.05f, 0.95f},
            {-0.05f, 1.05f, -0.05f, 1.00f},
            {0.00f, 1.55f, 0.00f, 0.85f},
    };
    private static final Material[] MATERIALS = {
            Material.WHITE_WOOL, Material.WHITE_WOOL, Material.WHITE_WOOL, Material.WHITE_WOOL,
            Material.COBWEB, Material.COBWEB, Material.COBWEB,
    };
    private static final Particle.DustOptions SILK = new Particle.DustOptions(Color.fromRGB(240, 240, 240), 0.8f);
    private static final int WRAP_TICKS = 8, HANG_TICKS = 14, DROP_TICKS = 18, GRAB_TICKS = 10, ZIP_TICKS = 24, MAX_FALL_TICKS = 60;
    private static final float SPIDER_SCALE = 3.0f;
    /** Half the spider's length (18 px), hanging head-down: its middle sits this far over the cocoon top. */
    private static final double HALF = 9 / 16.0 * SPIDER_SCALE;
    private static final double DROP_HEIGHT = 24, COCOON_TOP = 2.0;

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
        World world = at.getWorld();
        ArmorStand body = KillFx.body(victim, at, KillFx::stiff);
        boolean startedOnGround = KillFx.onSolid(at);
        if (!startedOnGround) {
            Vector v = velocity.clone();
            if (v.length() > 1.0) v.normalize().multiply(1.0);
            body.setVelocity(v);
        }
        List<BlockDisplay> cocoon = KillFx.encase(body, LAYOUT, MATERIALS, WRAP_TICKS, 12);
        Location mid = KillFx.chest(body);
        KillFx.sound(mid, Sound.ENTITY_SPIDER_AMBIENT, 1.2f, 1.2f);
        KillFx.sound(mid, Sound.BLOCK_WOOL_PLACE, 1.2f, 0.8f);
        KillFx.sound(mid, Sound.ENTITY_SLIME_SQUISH_SMALL, 1.0f, 1.4f);
        world.spawnParticle(Particle.DUST, mid, 40, 0.4, 0.8, 0.4, 0, SILK);

        new BukkitRunnable() {
            int age, settled = -1;
            ItemDisplay spider;
            double skyY;
            float yaw;

            @Override
            public void run() {
                age++;
                if (!body.isValid()) {
                    end();
                    return;
                }
                if (settled < 0) { // wait for a falling body to land (or give up and do it mid-air)
                    if (body.isOnGround() || startedOnGround || age >= MAX_FALL_TICKS) {
                        settled = age;
                        body.setGravity(false);
                        body.setVelocity(new Vector());
                    }
                    return;
                }
                int t = age - settled - HANG_TICKS;
                if (t < 0) { // a little wriggle inside the cocoon
                    if (t % 5 == 0) KillFx.sound(body.getLocation(), Sound.BLOCK_WOOL_STEP, 0.6f, 1.4f);
                    return;
                }
                Location feet = body.getLocation();
                double grabY = feet.getY() + COCOON_TOP + HALF; // the spider's middle: fangs just on the cocoon
                if (t == 0) {
                    skyY = grabY + DROP_HEIGHT;
                    yaw = (float) ThreadLocalRandom.current().nextDouble(360);
                    spider = spawnSpider(at(feet, skyY), yaw);
                    KillFx.sound(feet.clone().add(0, 6, 0), Sound.ENTITY_SPIDER_AMBIENT, 2.0f, 0.5f);
                    KillFx.sound(feet.clone().add(0, 6, 0), Sound.ENTITY_FISHING_BOBBER_THROW, 1.5f, 0.5f);
                }
                if (spider == null || !spider.isValid()) {
                    end();
                    return;
                }
                if (t <= DROP_TICKS) { // it abseils down, easing in
                    double k = t / (double) DROP_TICKS;
                    double ease = 1 - Math.pow(1 - k, 3);
                    spider.teleport(at(feet, skyY + (grabY - skyY) * ease));
                    if (t == DROP_TICKS) {
                        KillFx.sound(feet, Sound.ENTITY_SPIDER_STEP, 1.6f, 0.6f);
                        KillFx.sound(feet, Sound.BLOCK_WOOL_HIT, 1.4f, 0.7f);
                    }
                } else if (t <= DROP_TICKS + GRAB_TICKS) { // grabs it: a bounce on the line
                    int g = t - DROP_TICKS;
                    spider.teleport(at(feet, grabY + Math.sin(g / (double) GRAB_TICKS * Math.PI) * 0.25));
                    if (g == 3) {
                        KillFx.sound(feet, Sound.ENTITY_SPIDER_HURT, 1.2f, 0.6f);
                        KillFx.sound(feet, Sound.BLOCK_WOOL_PLACE, 1.2f, 0.6f);
                        world.spawnParticle(Particle.DUST, KillFx.chest(body).add(0, 0.6, 0), 20, 0.4, 0.3, 0.4, 0, SILK);
                    }
                } else { // and zips back up with it
                    int z = t - DROP_TICKS - GRAB_TICKS;
                    if (z == 1) {
                        body.setGravity(true); // velocity drives it again (and the riding cocoon with it)
                        KillFx.sound(feet, Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1.8f, 0.6f);
                        KillFx.sound(feet, Sound.ENTITY_SPIDER_AMBIENT, 1.4f, 0.8f);
                    }
                    double speed = Math.min(2.2, 0.2 + z * 0.12);
                    body.setVelocity(new Vector(0, speed, 0)); // velocity, so the cocoon riding it comes along
                    spider.teleport(at(feet, grabY + speed));
                    if (z % 5 == 0) KillFx.sound(feet, Sound.BLOCK_WOOL_STEP, 0.8f, 1.6f);
                    if (z >= ZIP_TICKS) {
                        end();
                        return;
                    }
                }
                // the line, from the spider's spinnerets up into the sky
                double top = spider.getLocation().getY() + HALF;
                for (double y = top; y < skyY + 6; y += 0.5) {
                    world.spawnParticle(Particle.DUST, new Location(world, feet.getX(), y, feet.getZ()), 1, 0, 0, 0, 0, SILK);
                }
            }

            private Location at(Location feet, double y) {
                return new Location(feet.getWorld(), feet.getX(), y, feet.getZ()); // turned by its matrix, not its yaw
            }

            private void end() {
                if (body.isValid()) {
                    world.spawnParticle(Particle.CLOUD, KillFx.chest(body), 10, 0.3, 0.5, 0.3, 0.02);
                    body.remove();
                }
                cocoon.forEach(Entity::remove);
                if (spider != null) spider.remove();
                cancel();
            }
        }.runTaskTimer(Heroes.getInstance(), 1L, 1L);
    }

    /**
     * The Spooder Buddy model, hanging head-down: the display's location is the middle of the spider. The model
     * (pixels x 2..14, y -13..-8, z -1..17) draws its middle at (0, -18.5/16, 0) in NONE mode, faces -Z after the
     * display's flip; so lift it to the origin, tip the face down (X -90), then turn it to {@code yaw}.
     */
    private static ItemDisplay spawnSpider(Location at, float yaw) {
        ItemStack model = ItemBuilder.from(Material.SPONGE).modelData("spooderman", "spooderbuddy", "default").build();
        Matrix4f m = new Matrix4f()
                .rotateY((float) Math.toRadians(-yaw))
                .rotateX((float) Math.toRadians(-90))
                .scale(SPIDER_SCALE)
                .translate(0, 18.5f / 16f, 0);
        return at.getWorld().spawn(canon(at), ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(model);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setTeleportDuration(1);
            d.setTransformationMatrix(m);
        });
    }

    private static Location canon(Location l) {
        Location c = l.clone();
        c.setYaw(0);
        c.setPitch(0);
        return c;
    }
}
