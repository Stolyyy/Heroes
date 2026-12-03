package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.type.Candle;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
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
 * Party's Over (Cake Monster): a giant cake slams down over them like a cage. Candles pop up on top one by one as a
 * music box plays "Happy Birthday" - then the whole cake EXPLODES in frosting and confetti, and their head goes
 * flying out of the top.
 */
final class PartysOverKillEffect extends AbstractKillEffect {
    private static final float W = 2.6f, H = 4.4f; // the cake block is 14/16 wide, 8/16 tall: this makes ~2.3 x 2.2
    private static final int DROP = 10;
    /** Happy Birthday: (tick, note-block step). Steps from F#: G=1, A=3, B=5, C=6, D=8. */
    private static final int[][] SONG = {{0, 1}, {3, 1}, {6, 3}, {11, 1}, {16, 6}, {21, 5}, {30, 1}, {33, 1}, {36, 3}, {41, 1}, {46, 8}, {51, 6}};
    private static final float[][] CANDLES = {{0, 0}, {0.6f, 0.3f}, {-0.6f, 0.3f}, {0.35f, -0.6f}, {-0.35f, -0.6f}, {0f, 0.7f}};
    private static final int SONG_START = DROP + 6, BOOM = SONG_START + 58;

    PartysOverKillEffect() {
        super("partysover", "Party's Over");
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, as -> {
            KillFx.stiff(as);
            as.setHeadPose(new EulerAngle(Math.toRadians(-50), 0, 0)); // looking up
        });
        KillFx.afterLanding(body, at, velocity, 60, this::party);
    }

    private void party(ArmorStand body) {
        World w = body.getWorld();
        Location feet = body.getLocation();
        Location top = feet.clone().add(0, H * 0.5f, 0); // the cake's top surface
        BlockDisplay cake = w.spawn(AbstractDisplayBuilder.canonical(feet.clone().add(0, 16, 0)), BlockDisplay.class, d -> {
            KillFx.tag(d);
            d.setBlock(Material.CAKE.createBlockData());
            d.setTeleportDuration(1);
            d.setBrightness(new Display.Brightness(13, 15));
            d.setTransformation(new Transformation(new Vector3f(-W / 2, 0, -W / 2), new Quaternionf(), new Vector3f(W, H, W), new Quaternionf()));
        });
        List<BlockDisplay> candles = new ArrayList<>();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        KillFx.sound(feet, Sound.ENTITY_ARROW_SHOOT, 1.2f, 0.5f);
        Runnable cleanup = () -> {
            if (cake.isValid()) cake.remove();
            candles.forEach(Entity::remove);
            if (body.isValid()) body.remove();
        };
        KillFx.loop(w, age -> {
            if (!cake.isValid()) {
                cleanup.run();
                return false;
            }
            if (age <= DROP) { // SLAM - down over them
                double t = age / (double) DROP;
                cake.teleport(AbstractDisplayBuilder.canonical(feet.clone().add(0, 16 * (1 - t * t), 0)));
                if (age == DROP) {
                    w.spawnParticle(Particle.BLOCK, feet, 50, 1.2, 0.2, 1.2, 0.2, Material.CAKE.createBlockData());
                    w.spawnParticle(Particle.CLOUD, feet.clone().add(0, 0.2, 0), 20, 1.2, 0.1, 1.2, 0.05);
                    KillFx.sound(feet, Sound.BLOCK_WOOL_PLACE, 2.0f, 0.5f);
                    KillFx.sound(feet, Sound.ENTITY_GENERIC_EAT, 1.6f, 0.6f);
                    w.playSound(feet, "cakemonster.reguricake.activation", 1.4f, 1.0f);
                }
                return true;
            }
            int s = age - SONG_START;
            for (int i = 0; i < SONG.length; i++) {
                if (SONG[i][0] != s) continue;
                float pitch = (float) Math.pow(2, (SONG[i][1] - 12) / 12.0) * 2; // up an octave: music-box high
                KillFx.sound(top, Sound.BLOCK_NOTE_BLOCK_BELL, 1.4f, Math.min(2f, pitch));
                KillFx.sound(top, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.6f, Math.min(2f, pitch));
                if (i < CANDLES.length) candles.add(candle(top, CANDLES[i]));
            }
            for (BlockDisplay c : candles) { // the flames
                if (c.isValid() && age % 2 == 0) w.spawnParticle(Particle.SMALL_FLAME, c.getLocation().add(0, 0.85, 0), 1, 0.01, 0.01, 0.01, 0.002);
            }
            if (age > SONG_START + 54 && age < BOOM) { // it starts to shake...
                Location jiggle = feet.clone().add(r.nextGaussian() * 0.05, 0, r.nextGaussian() * 0.05);
                cake.teleport(AbstractDisplayBuilder.canonical(jiggle));
            }
            if (age == BOOM) {
                boom(feet, body);
                cleanup.run();
                return false;
            }
            return true;
        }, cleanup);
    }

    /** A lit candle that pops up on the cake. */
    private static BlockDisplay candle(Location top, float[] at) {
        World w = top.getWorld();
        Material[] colours = {Material.RED_CANDLE, Material.YELLOW_CANDLE, Material.LIGHT_BLUE_CANDLE, Material.LIME_CANDLE, Material.PINK_CANDLE, Material.ORANGE_CANDLE};
        Candle c = (Candle) colours[ThreadLocalRandom.current().nextInt(colours.length)].createBlockData();
        c.setLit(true);
        Location l = top.clone().add(at[0], 0, at[1]);
        BlockDisplay d = w.spawn(AbstractDisplayBuilder.canonical(l), BlockDisplay.class, e -> {
            KillFx.tag(e);
            e.setBlock(c);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setTransformation(new Transformation(new Vector3f(-0.75f, 0, -0.75f), new Quaternionf(), new Vector3f(0.01f), new Quaternionf()));
        });
        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            if (!d.isValid()) return;
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(3);
            d.setTransformation(new Transformation(new Vector3f(-0.75f, 0, -0.75f), new Quaternionf(), new Vector3f(1.5f), new Quaternionf()));
        }, 1L);
        w.spawnParticle(Particle.FLAME, l.clone().add(0, 0.9, 0), 4, 0.05, 0.05, 0.05, 0.02);
        KillFx.sound(l, Sound.ITEM_FLINTANDSTEEL_USE, 0.8f, 1.6f);
        return d;
    }

    /** BOOM - frosting, cake and confetti everywhere; the head shoots out of the top. */
    private static void boom(Location feet, ArmorStand body) {
        World w = feet.getWorld();
        Location mid = feet.clone().add(0, 1.2, 0);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        w.spawnParticle(Particle.EXPLOSION, mid, 3, 0.8, 0.6, 0.8, 0);
        w.spawnParticle(Particle.BLOCK, mid, 220, 1.3, 1.1, 1.3, 0.4, Material.CAKE.createBlockData());
        w.spawnParticle(Particle.BLOCK, mid, 100, 1.2, 1.0, 1.2, 0.4, Material.WHITE_WOOL.createBlockData());
        w.spawnParticle(Particle.ITEM_SNOWBALL, mid, 60, 1.0, 1.0, 1.0, 0.4);
        for (int i = 0; i < 180; i++) { // confetti
            Color c = Color.fromRGB(r.nextInt(90, 256), r.nextInt(90, 256), r.nextInt(90, 256));
            w.spawnParticle(Particle.DUST, mid.clone().add(r.nextGaussian() * 1.4, r.nextGaussian() * 1.2, r.nextGaussian() * 1.4),
                    1, 0, 0, 0, 0, new Particle.DustOptions(c, 1.3f));
        }
        KillFx.sound(mid, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 1.5f);
        KillFx.sound(mid, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 2.0f, 1.0f);
        KillFx.sound(mid, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 1.6f, 1.2f);
        KillFx.sound(mid, Sound.ENTITY_PLAYER_BURP, 1.4f, 0.7f);
        KillFx.chunks(mid, 9, new Material[]{Material.CAKE, Material.WHITE_WOOL, Material.PINK_WOOL, Material.BROWN_WOOL}, 0.3, 0.6, 0.7);
        // Their head, out of the top - and their gear, flung with the cake.
        if (body.isValid()) {
            EntityEquipment eq = body.getEquipment();
            if (eq != null) {
                KillFx.looseHead(feet.clone().add(0, 2.4, 0), eq.getHelmet(), new Vector(r.nextGaussian() * 0.12, 0.85, r.nextGaussian() * 0.12), 70);
                List<ItemStack> gear = new ArrayList<>();
                gear.add(eq.getChestplate());
                gear.add(eq.getLeggings());
                gear.add(eq.getBoots());
                KillFx.items(mid, gear, 0.6, 45L, null);
            }
            body.remove(); // it was hidden inside the cake all along
        }
    }
}
