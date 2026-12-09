package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Frag Out (Skullfire): one of his grenades is lobbed at them on a perfect arc - if they're falling, it's aimed at
 * where they'll be, and it tracks them all the way in. BOOM: they're blown to pieces, and a flaming skull is left
 * behind, bouncing and rolling as it burns.
 */
class FragOutKillEffect extends AbstractKillEffect {
    private static final int FLIGHT = 16;
    private static final double ARC = 3.5;
    private static final long AIR_DELAY = 7L;
    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.6f);
    private static final Material[] GORE = {Material.NETHER_WART_BLOCK, Material.REDSTONE_BLOCK, Material.RED_CONCRETE, Material.PINK_TERRACOTTA};

    FragOutKillEffect() {
        this("fragout");
    }

    /** For skin variants of this effect, which register under their own id. */
    FragOutKillEffect(String id) {
        super(id);
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        World w = at.getWorld();
        ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
        boolean airborne = !KillFx.onSolid(at);
        if (airborne) { // killed mid-air: they keep falling, and it's thrown anyway - a beat later, to catch them lower down
            Vector v = velocity.clone();
            if (v.length() > 1.0) v.normalize().multiply(1.0);
            body.setVelocity(v);
            Player who = KillFx.owner; // keep the killer for the delayed throw (their Skullfire skin's grenade)
            Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
                if (!body.isValid()) return;
                if (!KillFx.isWorldLoaded(w)) {
                    body.remove();
                    return;
                }
                KillFx.owner = who;
                try {
                    toss(body, w);
                } finally {
                    KillFx.owner = null;
                }
            }, AIR_DELAY);
            return;
        }
        toss(body, w);
    }

    private void toss(ArmorStand body, World w) {
        Location at = body.getLocation();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double a = r.nextDouble(0, Math.PI * 2);
        Location from = at.clone().add(Math.cos(a) * 11, 2.0, Math.sin(a) * 11);
        ItemStack nade = projectile();
        ItemDisplay grenade = w.spawn(AbstractDisplayBuilder.canonical(from), ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(nade);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD);
            d.setTeleportDuration(1);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.9f), new Quaternionf()));
        });
        w.playSound(from, "skullfire.grenadethrow", 1.6f, 1.0f);
        Runnable cleanup = () -> {
            if (grenade.isValid()) grenade.remove();
            if (body.isValid()) body.remove();
        };
        KillFx.loop(w, age -> {
            if (!grenade.isValid() || !body.isValid()) {
                cleanup.run();
                return false;
            }
            // A perfect lob: a straight line from the throw to where they are NOW, plus an arch - so it always lands.
            Location target = KillFx.chest(body);
            double t = Math.min(1, age / (double) FLIGHT);
            Vector p = from.toVector().add(target.toVector().subtract(from.toVector()).multiply(t))
                    .add(new Vector(0, Math.sin(t * Math.PI) * ARC, 0));
            Location l = AbstractDisplayBuilder.canonical(p.toLocation(w));
            grenade.teleport(l);
            grenade.setInterpolationDelay(0);
            grenade.setInterpolationDuration(1);
            grenade.setTransformation(new Transformation(new Vector3f(), new Quaternionf().rotateXYZ(age * 0.6f, age * 0.4f, 0),
                    new Vector3f(0.9f), new Quaternionf()));
            inFlight(w, l, age);
            if (t >= 1) {
                grenade.remove();
                boom(body);
                return false;
            }
            return true;
        }, cleanup);
    }

    /** What's thrown (shown in HEAD mode). */
    ItemStack projectile() {
        return ItemBuilder.from(Material.STONE).modelData("skullfire", "grenade", KillFx.ownerSkin("skullfire")).build();
    }

    /** Each tick of its flight. */
    void inFlight(World w, Location l, int age) {
        w.spawnParticle(Particle.SMOKE, l, 1, 0, 0, 0, 0);
        if (age % 4 == 0) KillFx.sound(l, Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 1.8f); // the fuse ticking
    }

    void boom(ArmorStand body) {
        World w = body.getWorld();
        Location mid = KillFx.chest(body);
        EntityEquipment eq = body.getEquipment();
        List<ItemStack> gear = new ArrayList<>();
        if (eq != null) {
            gear.add(eq.getChestplate());
            gear.add(eq.getLeggings());
            gear.add(eq.getBoots());
        }
        Vector fly = body.getVelocity().clone().multiply(0.5); // a falling body's skull keeps some of its fall
        body.remove();
        w.spawnParticle(Particle.EXPLOSION_EMITTER, mid, 1, 0, 0, 0, 0);
        w.spawnParticle(Particle.FLAME, mid, 60, 0.6, 0.6, 0.6, 0.15);
        w.spawnParticle(Particle.DUST, mid, 140, 0.9, 0.9, 0.9, 0, BLOOD);
        w.spawnParticle(Particle.BLOCK, mid, 100, 0.6, 0.7, 0.6, 0.3, Material.REDSTONE_BLOCK.createBlockData());
        w.spawnParticle(Particle.LARGE_SMOKE, mid, 30, 0.6, 0.6, 0.6, 0.06);
        w.playSound(mid, "skullfire.explodegrenade", 2.5f, 1.0f);
        KillFx.sound(mid, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.9f);
        KillFx.sound(mid, Sound.ENTITY_SLIME_SQUISH, 1.6f, 0.5f);
        KillFx.chunks(mid, 7, GORE, 0.22, 0.45, 0.75);
        List<ItemStack> bits = KillFx.stacks(Material.ROTTEN_FLESH, Material.BONE, Material.BEEF, Material.BONE, Material.ROTTEN_FLESH);
        bits.addAll(gear);
        KillFx.items(mid, bits, 0.75, 45L, Material.REDSTONE_BLOCK.createBlockData());
        // What's left: a flaming skull, launched out of the blast.
        double a = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
        Vector up = new Vector(Math.cos(a) * 0.25, 0.6, Math.sin(a) * 0.25).add(fly);
        KillFx.looseHead(mid.clone().add(0, 0.5, 0), new ItemStack(Material.SKELETON_SKULL), up, 70, true);
    }
}
