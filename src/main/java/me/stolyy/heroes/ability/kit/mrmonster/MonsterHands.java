package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/** The two big floating hands of Mr. Monster's midair moves, matched to the skin he holds. The move sets every pose. */
final class MonsterHands {
    private static final float SCALE = 1.15f;

    private final int smoothTicks;
    private @Nullable ItemDisplay left;
    private @Nullable ItemDisplay right;

    /** Players see the hands reach a pose {@code smoothTicks} after it was set. */
    MonsterHands(int smoothTicks) {
        this.smoothTicks = smoothTicks;
    }

    /** Shows the hands on both sides of {@code middle}, {@code offset} away from it, fingers up. */
    void spawn(Hero hero, Location middle, Vector offset) {
        clear();
        ItemStack item = resolveItem(hero);
        left = spawnHand(middle.clone().subtract(offset), item);
        right = spawnHand(middle.clone().add(offset), item);
    }

    private ItemDisplay spawnHand(Location location, ItemStack item) {
        return ItemDisplayBuilder.create(location)
                .item(item.clone())
                .scale(SCALE)
                .oriented(new Vector(0, 1, 0), 0.0)
                .smooth(smoothTicks, smoothTicks)
                .spawn();
    }

    private static ItemStack resolveItem(Hero hero) {
        ItemStack held = hero.getController().getInventoryItem(CosmeticManager.SLOT_PRIMARY);
        if (held != null && !held.getType().isAir()) return held.clone();
        return ItemBuilder.from(Material.STICK)
                .modelData("mrmonster", "item", CosmeticManager.resolvedHeldSkin(hero))
                .build();
    }

    /** Moves the hands to both sides of {@code middle}, fingers along {@code direction}. Does nothing while they are hidden. */
    void place(Location middle, Vector offset, Vector direction) {
        if (left == null || right == null) return;
        if (!left.isDead()) AbstractDisplayBuilder.follow(left, middle.clone().subtract(offset), direction, 0.0);
        if (!right.isDead()) AbstractDisplayBuilder.follow(right, middle.clone().add(offset), direction, 0.0);
    }

    void clear() {
        if (left != null) left.remove();
        if (right != null) right.remove();
        left = null;
        right = null;
    }

    /** The unit vector to the right of {@code horizontal}. */
    static Vector rightOf(Vector horizontal) {
        Vector right = horizontal.clone().crossProduct(new Vector(0, 1, 0));
        return right.lengthSquared() < 1e-6 ? new Vector(0, 0, 1) : right.normalize();
    }

    /** Where he looks, without the up or down part. */
    static Vector horizontalAim(Hero hero) {
        Vector horizontal = hero.getController().getEyeLocation().getDirection().setY(0);
        return horizontal.lengthSquared() < 1.0E-6 ? new Vector(1, 0, 0) : horizontal.normalize();
    }
}
