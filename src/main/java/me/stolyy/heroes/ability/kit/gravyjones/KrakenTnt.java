package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * The TNT {@link Kraken}'s tentacles throw (its {@code tnt:} section): lobbed to land on its target, it explodes on the
 * first enemy it hits, or {@code fuse_ticks} after the throw. Until then it lies where it landed.
 */
final class KrakenTnt extends Projectile {
    private static final double MIN_FLIGHT_TICKS = 8;
    private static final double WALL_GAP = 0.2;

    private final int fuseTicks;
    private final float scale;

    KrakenTnt(ConfigurationSection config, HeroSkin skin, AbilityType type) {
        super(config, skin, type);
        this.fuseTicks = Configs.requireInt(this.config, "fuse_ticks");
        if (fuseTicks <= 0 || fuseTicks >= maxLifetimeTicks) {
            throw new IllegalStateException("Kraken tnt fuse_ticks must be between 1 and " + (maxLifetimeTicks - 1) + ", got " + fuseTicks);
        }
        this.scale = (float) Configs.requireDouble(this.config, "visuals.scale");
    }

    /** Throws one from {@code from} so that it comes down on {@code at}. */
    void lob(Hero hero, Location from, Location at) {
        if (!PracticeManager.isWithinPracticeBounds(hero, from)) return;
        Vector way = at.toVector().subtract(from.toVector());
        double ticks = Math.max(MIN_FLIGHT_TICKS, Math.hypot(way.getX(), way.getZ()) / speed);
        Vector launch = way.multiply(1 / ticks);
        launch.setY(launch.getY() + gravity * ticks / 2);
        ShotParams shot = shotParamsFor(hero);
        shot.fireSound().play(from);
        activeProjectiles.add(new Tnt(hero, from, launch, shot));
    }

    ItemDisplay spawnDisplay(Location at) {
        return ItemDisplayBuilder.create(AbstractDisplayBuilder.canonical(at))
                .item(new ItemStack(Material.TNT))
                .transformType(ItemDisplay.ItemDisplayTransform.NONE)
                .scale(scale)
                .teleportDuration(1)
                .spawn();
    }

    private final class Tnt extends ProjectileInstance {
        private boolean landed;

        Tnt(Hero hero, Location from, Vector launch, ShotParams shot) {
            super(hero, from, launch, shot);
            velocity.copy(launch);
        }

        @Override
        public boolean tick() {
            if (!expired && ticksAlive >= fuseTicks) {
                withActiveShot(shot, hitbox.hitHistory(), () -> onExpire(hero, currentLoc));
                cleanup();
                return true;
            }
            return super.tick();
        }

        @Override
        protected boolean move() {
            return landed || super.move();
        }

        /** Stays where it lands; off a wall or ceiling it drops straight down. */
        @Override
        protected boolean onBounce(@Nullable BlockFace face, Location wallLoc) {
            if (face == null || face == BlockFace.UP) {
                landed = true;
                velocity.zero();
                wallLoc.add(0, scale / 2, 0);
            } else {
                wallLoc.add(face.getDirection().multiply(WALL_GAP));
                velocity.setX(0).setY(Math.min(0, velocity.getY())).setZ(0);
            }
            return true;
        }

        @Override
        protected void displayVisuals(Location prevLoc) {
            if (displayEntity == null) displayEntity = spawnDisplay(currentLoc);
            else displayEntity.teleport(AbstractDisplayBuilder.canonical(currentLoc));
            if (++trailTickCounter >= trailSpacing) {
                trailTickCounter = 0;
                emitTrail(currentLoc.clone().add(0, scale / 2, 0));
            }
        }
    }
}
