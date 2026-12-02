package me.stolyy.heroes.vfx.effect;

import net.kyori.adventure.key.Key;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.function.DoubleFunction;

/**
 * The textured tentacle (the Tentacle Grasp tentacle): its five segments, Hero4Pack
 * {@code killeffect_tentaclegrasp_0..4}, laid along any curve. Each segment spans exactly from its base to the next
 * one's (placed by real length along the curve, stretched to fit, with a little overlap so bends don't open gaps),
 * turned to follow it, suckers toward {@code facing}. Used by Gravy Jones's ult and the Kraken kill effect.
 */
public final class TentacleSkin {
    /** Each segment's base height (pixels) up the model's 74px; geometry built at k = 0.5, 7px behind the axis. */
    private static final double[] SEG_BASE = {0.1, 16.96, 32.01, 46.95, 61.97};
    private static final double TOTAL_PX = 74, K = 0.5, AXIS_Z = 7, OVERLAP = 1.12;

    private final ItemDisplay[] segs = new ItemDisplay[SEG_BASE.length];

    public TentacleSkin(Location at, int brightness) {
        Location spot = at.clone();
        spot.setYaw(0);
        spot.setPitch(0);
        for (int i = 0; i < segs.length; i++) {
            ItemStack item = new ItemStack(Material.STICK);
            item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL, Key.key("minecraft", "killeffect_tentaclegrasp_" + i));
            segs[i] = at.getWorld().spawn(spot, ItemDisplay.class, d -> {
                d.setPersistent(false);
                d.setItemStack(item);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setTeleportDuration(1);
                if (brightness >= 0) d.setBrightness(new Display.Brightness(brightness, 15));
                d.setTransformationMatrix(new Matrix4f().scale(0.001f));
            });
        }
    }

    /** The displays, so callers can tag them (cleanup) or check they're still there. */
    public ItemDisplay[] displays() {
        return segs;
    }

    public boolean valid() {
        return segs[0] != null && segs[0].isValid();
    }

    /**
     * Lays the segments along {@code curve} (t = 0 base .. 1 tip), suckers turned toward {@code facing} (horizontal),
     * scaled so their width matches the curve's length.
     */
    public void lay(World w, DoubleFunction<Vector> curve, Vector facing) {
        int samples = 48;
        Vector[] pts = new Vector[samples + 1];
        double[] len = new double[samples + 1];
        for (int k = 0; k <= samples; k++) {
            pts[k] = curve.apply(k / (double) samples);
            len[k] = k == 0 ? 0 : len[k - 1] + pts[k].distance(pts[k - 1]);
        }
        double total = Math.max(1e-3, len[samples]);
        Vector[] at = new Vector[segs.length + 1];
        for (int i = 0; i <= segs.length; i++) {
            double want = (i < segs.length ? SEG_BASE[i] / TOTAL_PX : 1) * total;
            int k = 1;
            while (k < samples && len[k] < want) k++;
            double span = len[k] - len[k - 1];
            double f = span < 1e-9 ? 0 : (want - len[k - 1]) / span;
            at[i] = pts[k - 1].clone().add(pts[k].clone().subtract(pts[k - 1]).multiply(f));
        }
        float thick = (float) (total / (TOTAL_PX / 16));
        Vector face = facing.clone().setY(0);
        float yaw = face.lengthSquared() < 1e-6 ? 0 : (float) Math.atan2(-face.getX(), -face.getZ()); // suckers (model -Z) toward it
        for (int i = 0; i < segs.length; i++) {
            ItemDisplay d = segs[i];
            if (d == null || !d.isValid()) continue;
            Vector ahead = at[i + 1].clone().subtract(at[i]);
            double dist = ahead.length();
            if (dist < 1.0E-6) ahead = new Vector(0, 1, 0);
            double hPx = (i + 1 < segs.length ? SEG_BASE[i + 1] : TOTAL_PX) - SEG_BASE[i];
            float along = (float) (Math.max(dist, 1e-3) * 16 / hPx * OVERLAP);
            Vector3f dir = new Vector3f((float) ahead.getX(), (float) ahead.getY(), (float) ahead.getZ()).normalize();
            Quaternionf rot = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), dir).mul(new Quaternionf().rotationY(yaw));
            Matrix4f m = new Matrix4f().rotate(rot).scale(thick / 16f, along / 16f, thick / 16f)
                    .translate(0, 0, (float) AXIS_Z).scale((float) (16 / K)).scale(-1, 1, -1);
            Location spot = at[i].toLocation(w);
            spot.setYaw(0);
            spot.setPitch(0);
            d.teleport(spot);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(1);
            d.setTransformationMatrix(m);
        }
    }

    public void remove() {
        for (ItemDisplay d : segs) if (d != null && d.isValid()) d.remove();
    }
}
