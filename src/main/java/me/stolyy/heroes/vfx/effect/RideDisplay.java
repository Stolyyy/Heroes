package me.stolyy.heroes.vfx.effect;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.util.Vector;

/** Wraps a steerable or ballistic {@link ItemDisplay} vehicle mounted by a {@link Hero}. */
public final class RideDisplay {
    // Paper rejects display teleport durations above this.
    private static final int MAX_INTERPOLATION_TICKS = 59;

    private ItemDisplay display;

    private RideDisplay(ItemDisplay display) {
        this.display = display;
    }

    /** Mounts {@code rider} onto {@code display} with one tick of smoothing. */
    public static RideDisplay mount(Hero rider, ItemDisplay display) {
        return mount(rider, display, 1);
    }

    /**
     * Mounts {@code rider} onto {@code display}, which clients smooth over {@code interpolationTicks}
     * for both its teleports and its transformation changes. More ticks hide uneven packet arrival;
     * the price is that everyone, the rider included, sees the ride about
     * {@code interpolationTicks - 1} ticks of travel behind its server position.
     */
    public static RideDisplay mount(Hero rider, ItemDisplay display, int interpolationTicks) {
        display.setTeleportDuration(interpolationTicks);
        display.setInterpolationDuration(interpolationTicks);
        display.setInterpolationDelay(0);
        rider.getController().mount(display);
        return new RideDisplay(display);
    }

    /** Reads a ride's smoothing in ticks for {@link #mount(Hero, ItemDisplay, int)}, failing on a value Paper rejects. */
    public static int requireInterpolationTicks(ConfigurationSection config, String key) {
        int ticks = Configs.requireInt(config, key);
        if (ticks < 0 || ticks > MAX_INTERPOLATION_TICKS) {
            throw new IllegalStateException("'" + config.getCurrentPath() + "." + key
                    + "' must be 0 to " + MAX_INTERPOLATION_TICKS + ", got " + ticks);
        }
        return ticks;
    }

    public boolean isValid() {
        return display != null && display.isValid() && !display.isDead();
    }

    public boolean isRiderGone(Hero rider) {
        return rider.getController() == null || rider.getController().getEntity() == null
                || rider.getController().getEntity().isDead() || rider.isRespawning();
    }

    /** True while {@code rider} is still seated on this display. */
    public boolean carries(Entity rider) {
        return display.getPassengers().contains(rider);
    }

    public Location location() {
        return display.getLocation();
    }

    public void moveTo(Location loc) {
        display.teleport(AbstractDisplayBuilder.canonical(loc));
    }

    public void moveTo(Location loc, Vector heading) {
        moveTo(loc);
        display.setInterpolationDelay(0);
        AbstractDisplayBuilder.orient(display, heading);
    }

    public void orient(Vector heading) {
        AbstractDisplayBuilder.orient(display, heading);
    }

    public void dismountAndRemove(Hero rider) {
        if (rider.getController() != null) {
            rider.getController().leaveVehicle();
        }
        if (display != null) {
            display.eject();
            display.remove();
            display = null;
        }
    }
}
