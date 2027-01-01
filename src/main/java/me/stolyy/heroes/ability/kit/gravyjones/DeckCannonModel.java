package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.control.PlayerController;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.BlockDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * The cannon {@link DeckCannon} builds: the wearer's own hand cannon, enlarged, on a wooden carriage with two wheels
 * made of block displays. Every part sits at Jones' feet and is moved by its transformation alone, in a frame where
 * +Z is where he looks, so {@link #pose} is all it takes to build it up and to aim it.
 */
final class DeckCannonModel {
    private static final float BARREL_SCALE = 2.0f;
    /** From the hand model's pivot to its rear face, per 1.0 of scale. The barrel hinges on that face. */
    private static final double BARREL_BACK_OFFSET = 0.6875;
    private static final float HINGE_FORWARD = 0.55f;
    private static final float HINGE_HEIGHT = 0.8f;
    /** Tipped further down than this the breech would swing up in front of his eyes. */
    private static final float MAX_DIP_DEG = 30f;
    private static final int GLIDE_TICKS = 2;
    /** Spawned this small, so it grows from nothing instead of flashing up at full size first. */
    private static final float SEED_SCALE = 0.01f;

    /** One carriage block: its centre and size, and its turn around the axle. */
    private record Block(Display display, Vector3f centre, Vector3f size, float axleDeg) {}

    private final float scale;
    private final double hideBelowDeg;
    private final @Nullable Player gunner;
    private boolean hiddenFromGunner;
    private final ItemDisplay barrel;
    private final List<Block> carriage = new ArrayList<>();

    /**
     * Reads {@code scale}, {@code carriage_block}, {@code wheel_block} and {@code hide_below_deg} from the
     * {@code model:} section. Aimed further down than {@code hide_below_deg} the barrel would sit on Jones' own
     * crosshair, so he alone stops seeing the cannon.
     */
    DeckCannonModel(ConfigurationSection config, Hero hero, Location feet) {
        this.scale = (float) Configs.requireDouble(config, "scale");
        this.hideBelowDeg = Configs.requireDouble(config, "hide_below_deg");
        this.gunner = hero.getController() instanceof PlayerController player ? player.getPlayer() : null;
        Material wood = Material.valueOf(Configs.requireString(config, "carriage_block"));
        Material wheel = Material.valueOf(Configs.requireString(config, "wheel_block"));

        this.barrel = ItemDisplayBuilder.create(feet)
                .item(CosmeticManager.buildPrimaryItem(hero.getName(), hero.getSkin()))
                .scale(SEED_SCALE)
                .smooth(1, GLIDE_TICKS)
                .spawn();
        addBlock(feet, wood, new Vector3f(0f, 0.3f, 1.7f), new Vector3f(0.95f, 0.3f, 1.7f), 0f);
        for (int side = -1; side <= 1; side += 2) {
            Vector3f hub = new Vector3f(side * 0.58f, 0.45f, 1.9f);
            // Two squares an eighth of a turn apart read as a round wheel.
            addBlock(feet, wheel, hub, new Vector3f(0.16f, 0.75f, 0.75f), 0f);
            addBlock(feet, wheel, hub, new Vector3f(0.15f, 0.75f, 0.75f), 45f);
        }
    }

    private void addBlock(Location feet, Material material, Vector3f centre, Vector3f size, float axleDeg) {
        Display display = BlockDisplayBuilder.create(feet)
                .block(material)
                .scale(SEED_SCALE)
                .smooth(1, GLIDE_TICKS)
                .spawn();
        carriage.add(new Block(display, centre.mul(scale), size.mul(scale), axleDeg));
    }

    /** Stands the cannon at {@code feet}, aimed where {@code eye} looks, grown to {@code built} (0 to 1) of its size. */
    void pose(Location feet, Location eye, double built) {
        float grown = (float) built;
        Location at = AbstractDisplayBuilder.canonical(feet);
        Quaternionf heading = AbstractDisplayBuilder.yawRotation(eye.getYaw());
        showToGunner(eye.getPitch() <= hideBelowDeg);

        for (Block block : carriage) {
            Quaternionf turn = new Quaternionf(heading).rotateX((float) Math.toRadians(block.axleDeg()));
            Vector3f size = new Vector3f(block.size()).mul(grown);
            // A block display grows from its corner; step back from the centre by half its size.
            Vector3f corner = heading.transform(new Vector3f(block.centre()).mul(grown))
                    .sub(turn.transform(new Vector3f(size).mul(0.5f)));
            move(block.display(), at, new Transformation(corner, turn, size, new Quaternionf()));
        }

        Vector aim = barrelAim(eye);
        Vector3f size = new Vector3f(BARREL_SCALE * scale * grown);
        Vector3f middle = heading.transform(new Vector3f(0f, HINGE_HEIGHT * scale, HINGE_FORWARD * scale))
                .add(AbstractDisplayBuilder.backTranslation(aim, BARREL_BACK_OFFSET, size));
        move(barrel, at, new Transformation(middle, AbstractDisplayBuilder.calculateRotation(aim), size, new Quaternionf()));
    }

    private void showToGunner(boolean show) {
        if (gunner == null || hiddenFromGunner != show) return;
        hiddenFromGunner = !show;
        setShown(barrel, show);
        carriage.forEach(block -> setShown(block.display(), show));
    }

    private void setShown(Display part, boolean show) {
        if (show) gunner.showEntity(Heroes.getInstance(), part);
        else gunner.hideEntity(Heroes.getInstance(), part);
    }

    private static Vector barrelAim(Location eye) {
        Location clamped = eye.clone();
        clamped.setPitch(Math.min(eye.getPitch(), MAX_DIP_DEG));
        return clamped.getDirection();
    }

    private static void move(Display display, Location at, Transformation transformation) {
        display.teleport(at);
        display.setInterpolationDelay(0);
        display.setTransformation(transformation);
    }

    void remove() {
        barrel.remove();
        carriage.forEach(block -> block.display().remove());
    }
}
