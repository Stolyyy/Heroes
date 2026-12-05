package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import net.kyori.adventure.text.Component;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;

/**
 * Shield Guillotine (Sgt): they topple forward onto their face. A shadow grows at their neck - and his shield drops
 * out of the sky, spinning, and slams in edge-first like a guillotine blade. The head rolls away; the shield stands
 * there quivering.
 *
 * <p>Armor stands can't tip over, so this body is a {@link Mannequin}. The topple is the crawl (SWIMMING) pose: the
 * client eases a body into it from standing over ~11 ticks, so it's a real fall, face-down in the direction it
 * faces. It's made invisible and wears the victim's gear - every hero is fully armored, so it still looks like
 * them, and taking the head item off leaves it truly headless.
 */
final class ShieldGuillotineKillEffect implements KillEffects.KillEffect {
    /** The killer's (or previewer's) equipped Sgt skin's shield - the one they throw. */
    private static ItemStack shield(String skin) {
        return ItemBuilder.from(Material.STONE).modelData("sgt", "shield", skin).build();
    }
    /** The shield model is a flat disc, 12px across, lying in the XZ plane at y 0..2 - its centre is (8, 1, 8). */
    private static final float SCALE = 2.2f;
    /** The default shield model's head display scale. */
    private static final float HEAD_SCALE = 3f;
    private static final float RADIUS = 6f / 16f * SCALE;
    /** The topple starts at FALL_START; the crawl pose takes ~11 ticks to go flat, landing at FALL_OVER. */
    private static final int FALL_START = 6, FALL_OVER = FALL_START + 11, SHADOW = 14, DROP = 12, QUIVER = 14, LINGER = 26;
    /** How far in front of their feet the neck ends up once they're flat on their face. */
    private static final double NECK_AHEAD = 0.85; // tuned in game (was 1.35 - half a block too far forward)
    private static final double DROP_HEIGHT = 18;
    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.5f);
    private static final Particle.DustOptions SHADE = new Particle.DustOptions(Color.fromRGB(20, 20, 20), 1.4f);

    @Override
    public String id() {
        return "shieldguillotine";
    }

    @Override
    public String displayName() {
        return "Shield Guillotine";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        Location spawn = at.clone();
        spawn.setPitch(0);
        Mannequin body = at.getWorld().spawn(spawn, Mannequin.class, m -> {
            KillFx.tag(m);
            m.setInvulnerable(true);
            m.setSilent(true);
            m.setImmovable(false);
            m.setInvisible(true); // the gear shows, the skin doesn't - so pulling the head leaves nothing
            m.setDescription(Component.empty());
            m.setCustomNameVisible(false);
            KillFx.dress(m, victim);
        });
        // Killed in the air: they go prone on the way down, so they land already flat.
        boolean airborne = !KillFx.onSolid(at);
        if (airborne) {
            body.setBodyYaw(spawn.getYaw());
            body.setPose(Pose.SWIMMING, true);
            KillFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.4f, 0.7f);
        }
        ItemStack shieldItem = shield(KillFx.ownerSkin("sgt")); // read now: the owner is only set during play()
        KillFx.afterLanding(body, at, velocity, 60, b -> execute(b, airborne, shieldItem));
    }

    private void execute(Mannequin body, boolean alreadyProne, ItemStack shieldItem) {
        World w = body.getWorld();
        Location feet = body.getLocation();
        Vector fwd = feet.getDirection().setY(0);
        if (fwd.lengthSquared() < 1.0E-6) fwd = new Vector(0, 0, 1);
        fwd.normalize();
        Vector f = fwd;
        // They topple forward, face-down, from where they stand: the head ends up out in front.
        Location neck = feet.clone().add(f.clone().multiply(NECK_AHEAD)).add(0, 0.25, 0);
        Location upright0 = feet.clone();
        upright0.setPitch(0);
        upright0.setDirection(f);
        body.setGravity(false); // held exactly on its spot while it topples
        body.teleport(upright0);
        body.setBodyYaw(upright0.getYaw());
        BlockData ground = feet.clone().subtract(0, 0.5, 0).getBlock().getBlockData();
        // The blade's face points along the body (so its edge cuts across the neck), spinning about that axis.
        Quaternionf upright = AbstractDisplayBuilder.calculateRotation(f).rotateX((float) Math.toRadians(90));
        ItemDisplay[] shield = {null};
        int dropStart = FALL_OVER + SHADOW, hit = dropStart + DROP;
        int skip = alreadyProne ? FALL_OVER - 1 : 0; // fell prone: straight to the thud
        KillFx.loop(tick -> {
            int age = tick + skip;
            if (!body.isValid()) {
                if (shield[0] != null) shield[0].remove();
                return false;
            }
            if (age == FALL_START) { // the crawl pose: the game itself tips the body smoothly from standing to flat
                body.setPose(Pose.SWIMMING, true);
                KillFx.sound(feet, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.4f, 0.7f);
                KillFx.sound(feet, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 0.6f);
                return true;
            }
            if (age == FALL_OVER) { // THUD - face-down on the ground
                w.spawnParticle(Particle.BLOCK, feet.clone().add(f.clone().multiply(0.8)), 30, 0.7, 0.1, 0.7, 0.1, ground);
                KillFx.sound(feet, Sound.ENTITY_ARMOR_STAND_FALL, 1.6f, 0.6f);
                KillFx.sound(feet, Sound.BLOCK_GRAVEL_FALL, 1.4f, 0.6f);
                return true;
            }
            if (age > FALL_OVER && age <= dropStart) { // the shadow grows at the neck
                double t = (age - FALL_OVER) / (double) SHADOW;
                double r = RADIUS * (0.3 + 0.7 * t);
                for (int i = 0; i < 10; i++) {
                    double a = i * Math.PI / 5 + age * 0.1;
                    w.spawnParticle(Particle.DUST, neck.clone().add(Math.cos(a) * r, -0.15, Math.sin(a) * r), 1, 0, 0, 0, 0, SHADE);
                }
                if (age == dropStart - 6) KillFx.sound(neck, Sound.ENTITY_ARROW_SHOOT, 1.4f, 0.5f); // the whistle
                return true;
            }
            if (age > dropStart && age <= hit) { // the drop
                double t = (age - dropStart) / (double) DROP;
                double y = DROP_HEIGHT * (1 - t * t);
                Location c = neck.clone().add(0, RADIUS * 0.55 + y, 0);
                Quaternionf spin = new Quaternionf(upright).rotateY((float) (age * 0.8));
                if (shield[0] == null) shield[0] = spawnShield(c, spin, shieldItem);
                else move(shield[0], c, spin, 1);
                w.spawnParticle(Particle.CRIT, c, 2, 0.2, 0.2, 0.2, 0.02);
                if (age == hit) chop(body, neck, ground, f);
                return true;
            }
            int since = age - hit;
            if (since <= QUIVER && shield[0] != null) { // it quivers in the ground
                double wobble = Math.sin(since * 2.2) * 9 * (1 - since / (double) QUIVER);
                Quaternionf q = new Quaternionf(upright).rotateZ((float) Math.toRadians(wobble));
                move(shield[0], neck.clone().add(0, RADIUS * 0.55, 0), q, 1);
            }
            if (since > 0 && since < 20 && since % 2 == 0) w.spawnParticle(Particle.DUST, neck, 4, 0.1, 0.1, 0.1, 0, BLOOD);
            if (since >= QUIVER + LINGER) {
                if (shield[0] != null) {
                    ItemDisplay s = shield[0];
                    Transformation tr = s.getTransformation();
                    s.setInterpolationDelay(0);
                    s.setInterpolationDuration(6);
                    s.setTransformation(new Transformation(tr.getTranslation(), tr.getLeftRotation(), new Vector3f(0.01f), tr.getRightRotation()));
                    org.bukkit.Bukkit.getScheduler().runTaskLater(me.stolyy.heroes.Heroes.getInstance(), s::remove, 7L);
                }
                w.spawnParticle(Particle.CLOUD, feet.clone().add(0, 0.3, 0), 14, 0.6, 0.15, 0.6, 0.02);
                body.remove();
                return false;
            }
            return true;
        });
    }

    private static ItemDisplay spawnShield(Location centre, Quaternionf rot, ItemStack item) {
        Location spot = centre.clone();
        spot.setYaw(0);
        spot.setPitch(0);
        return centre.getWorld().spawn(spot, ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(item);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD); // as thrown: every skin's shield lines up there
            d.setTeleportDuration(1);
            d.setBrightness(new org.bukkit.entity.Display.Brightness(13, 15));
            d.setTransformation(at(rot));
        });
    }

    private static void move(ItemDisplay d, Location centre, Quaternionf rot, int ticks) {
        if (!d.isValid()) return;
        Location spot = centre.clone();
        spot.setYaw(0);
        spot.setPitch(0);
        d.teleport(spot);
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(at(rot));
    }

    /**
     * The shield in HEAD mode, the way Sgt throws it: each skin's model has its own head display that lays its shield
     * flat and centred like the default one's (default: scale 3, lifted 21px, which puts the disc's centre right on
     * the display's spot). So no offset is needed, and dividing by that 3 keeps the default shield at SCALE.
     */
    private static Transformation at(Quaternionf rot) {
        return new Transformation(new Vector3f(), new Quaternionf(rot), new Vector3f(SCALE / HEAD_SCALE), new Quaternionf());
    }

    /** CLANG - the head's off. */
    private static void chop(Mannequin body, Location neck, BlockData ground, Vector f) {
        World w = neck.getWorld();
        EntityEquipment eq = body.getEquipment();
        ItemStack head = eq != null ? eq.getHelmet() : null;
        if (eq != null) eq.setHelmet(null);
        w.spawnParticle(Particle.BLOCK, neck, 50, 0.5, 0.1, 0.5, 0.2, ground);
        w.spawnParticle(Particle.ELECTRIC_SPARK, neck.clone().add(0, 0.4, 0), 30, 0.3, 0.3, 0.3, 0.3);
        w.spawnParticle(Particle.DUST, neck, 50, 0.3, 0.2, 0.3, 0, BLOOD);
        KillFx.sound(neck, Sound.BLOCK_ANVIL_LAND, 2.0f, 0.8f);
        KillFx.sound(neck, Sound.ITEM_SHIELD_BLOCK, 2.0f, 0.6f);
        KillFx.sound(neck, Sound.ENTITY_IRON_GOLEM_ATTACK, 1.6f, 0.7f);
        KillFx.sound(neck, Sound.ENTITY_SLIME_SQUISH, 1.4f, 0.7f);
        // The head pops off to one side and rolls away.
        double side = java.util.concurrent.ThreadLocalRandom.current().nextBoolean() ? 1 : -1;
        Vector across = new Vector(-f.getZ(), 0, f.getX()).multiply(0.22 * side).add(f.clone().multiply(0.1)).setY(0.32);
        KillFx.looseHead(neck.clone().add(f.clone().multiply(0.3)).add(0, 0.3, 0), head, across, 60);
    }
}
