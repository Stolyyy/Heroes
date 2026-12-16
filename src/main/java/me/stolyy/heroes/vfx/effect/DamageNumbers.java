package me.stolyy.heroes.vfx.effect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Floating damage numbers: a number pops beside the enemy you hit, seen only by you. By default each
 * hit gets its own number; in cumulative mode (a Player Settings toggle) hits on the same enemy within
 * 2s of each other add into one combo total that stays up while the combo lasts. A number drifts up
 * and fades when it's done. Colour goes white, yellow, red with the size of the number. Players can
 * also turn numbers off or resize them in Player Settings.
 */
public final class DamageNumbers {
    /** Hits within this long of the last one add into the same number. */
    /** Cumulative mode: hits within this many ticks of the last one keep the combo going (2s). */
    private static final int COMBO_TICKS = 40;
    /** How long a single-hit number stays, in ticks. */
    private static final int LIFE_TICKS = 18;
    /** A number drifts up for this many ticks before it disappears. */
    private static final int DRIFT_TICKS = 14;
    private static final int FADE_TICKS = 6;
    private static final double RISE_PER_TICK = 0.035;
    private static final float POP = 1.35f;
    /** Size at the 100% setting. */
    private static final float BASE_SIZE = 1.6f;
    /** How far to the right of the enemy (as you look at them) numbers sit. */
    private static final double RIGHT_OFFSET = 0.72;   // past the edge of their body (half its width is added)

    /** The size steps offered in Player Settings. */
    public static final double[] SCALES = {0.5, 0.75, 1.0, 1.5, 2.0};

    private static final TextColor WHITE = TextColor.color(0xFFFFFF);
    private static final TextColor YELLOW = TextColor.color(0xFFD84A);
    private static final TextColor RED = TextColor.color(0xFF4B3E);

    /** Every number on screen. */
    private static final List<Popup> popups = new ArrayList<>();
    /** The live combo number per viewer and enemy (cumulative mode only). */
    private static final Map<Key, Popup> combos = new HashMap<>();
    private static BukkitTask task;

    private DamageNumbers() {}

    private record Key(UUID viewer, UUID victim) {}

    private static final class Popup {
        final Player viewer;
        final LivingEntity victim;
        final TextDisplay display;
        final double offX, offZ;
        final float scale;
        final int life;
        final Key comboKey;
        double total;
        int sinceHit;

        Popup(Player viewer, LivingEntity victim, TextDisplay display, double offX, double offZ, float scale,
              int life, Key comboKey) {
            this.viewer = viewer;
            this.victim = victim;
            this.display = display;
            this.offX = offX;
            this.offZ = offZ;
            this.scale = scale;
            this.life = life;
            this.comboKey = comboKey;
        }
    }

    public static void show(Player viewer, LivingEntity victim, double damage) {
        if (damage <= 0 || !viewer.isOnline() || victim.getWorld() != viewer.getWorld()) return;
        PlayerStats stats = PlayerStatsManager.getStats(viewer);
        if (!stats.isDamageNumbersEnabled()) return;
        float scale = (float) stats.damageNumberScale();
        boolean cumulative = stats.isDamageNumbersCumulative();

        Key key = cumulative ? new Key(viewer.getUniqueId(), victim.getUniqueId()) : null;
        if (cumulative) {
            Popup p = combos.get(key);
            if (p != null && p.display.isValid() && p.sinceHit < COMBO_TICKS && p.scale == scale) {
                p.total += damage;   // the combo keeps going
                p.sinceHit = 0;
                render(p);
                pop(p);
                return;
            }
        }

        // Single hits scatter a little more so back-to-back numbers don't sit on top of each other.
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double offX = cumulative ? r.nextDouble(-0.15, 0.15) : r.nextDouble(-0.35, 0.35);   // sideways jitter
        double offZ = cumulative ? r.nextDouble(-0.10, 0.15) : r.nextDouble(-0.25, 0.30);   // height jitter
        Location at = anchor(viewer, victim, offX, offZ, 0);
        TextDisplay display = victim.getWorld().spawn(at, TextDisplay.class, d -> {
            d.setVisibleByDefault(false);
            d.setPersistent(false);
            d.setBillboard(Display.Billboard.CENTER);
            d.setShadowed(true);
            d.setSeeThrough(true);
            d.setDefaultBackground(false);
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            d.setTeleportDuration(2);
            d.setInterpolationDuration(3);
            d.setBrightness(new Display.Brightness(15, 15));
        });
        viewer.showEntity(Heroes.getInstance(), display);
        Popup created = new Popup(viewer, victim, display, offX, offZ, scale,
                cumulative ? COMBO_TICKS : LIFE_TICKS, key);
        created.total = damage;
        popups.add(created);
        if (cumulative) {
            Popup old = combos.put(key, created);
            if (old != null) old.display.remove();   // an ended combo still fading: the new one replaces it
        }
        render(created);
        pop(created);
        ensureTask();
    }

    /** Beside the enemy's upper body, off to their right as the viewer sees them, plus a little jitter. */
    private static Location anchor(Player viewer, LivingEntity victim, double side, double up, double rise) {
        Location base = victim.getLocation();
        double dx = base.getX() - viewer.getLocation().getX();
        double dz = base.getZ() - viewer.getLocation().getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0e-3) {   // standing inside them: use the viewer's facing instead
            org.bukkit.util.Vector f = viewer.getLocation().getDirection();
            dx = f.getX(); dz = f.getZ(); len = Math.max(1.0e-3, Math.sqrt(dx * dx + dz * dz));
        }
        double rx = -dz / len, rz = dx / len;   // the viewer's right, across their line of sight
        double out = victim.getWidth() / 2 + RIGHT_OFFSET + side;
        return base.add(rx * out, victim.getHeight() * 0.85 + up + rise, rz * out);
    }

    private static void render(Popup p) {
        TextColor color = p.total >= 10 ? RED : p.total >= 5 ? YELLOW : WHITE;
        p.display.text(Component.text(format(p.total), color).decorate(TextDecoration.BOLD));
    }

    private static String format(double v) {
        double r = Math.round(v * 10) / 10.0;
        return r == Math.rint(r) ? String.valueOf((long) r) : String.valueOf(r);
    }

    /** A quick bump in size on each hit, easing back to the player's chosen scale. */
    private static void pop(Popup p) {
        setScale(p.display, p.scale * BASE_SIZE * POP, 0);
        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            if (p.display.isValid()) setScale(p.display, p.scale * BASE_SIZE, 3);
        }, 2L);
    }

    private static void setScale(TextDisplay d, float s, int interpolation) {
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(interpolation);
        d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(s, s, s), new AxisAngle4f()));
    }

    private static void ensureTask() {
        if (task != null) return;
        task = Bukkit.getScheduler().runTaskTimer(Heroes.getInstance(), DamageNumbers::tick, 1L, 1L);
    }

    private static void tick() {
        Iterator<Popup> it = popups.iterator();
        while (it.hasNext()) {
            Popup p = it.next();
            p.sinceHit++;
            boolean gone = !p.display.isValid() || !p.viewer.isOnline() || !p.victim.isValid()
                    || p.victim.getWorld() != p.display.getWorld() || p.sinceHit >= p.life;
            if (gone) {
                p.display.remove();
                it.remove();
                if (p.comboKey != null) combos.remove(p.comboKey, p);
                continue;
            }
            // Stays on the enemy (a combo for its whole window), then drifts up as it fades.
            int drifting = Math.max(0, p.sinceHit - (p.life - DRIFT_TICKS));
            p.display.teleport(anchor(p.viewer, p.victim, p.offX, p.offZ, drifting * RISE_PER_TICK));
            int left = p.life - p.sinceHit;
            if (left <= FADE_TICKS) {
                int alpha = Math.max(26, (int) (255.0 * left / FADE_TICKS));
                p.display.setTextOpacity((byte) alpha);
            } else {
                p.display.setTextOpacity((byte) -1);
            }
        }
        if (popups.isEmpty() && task != null) {
            task.cancel();
            task = null;
        }
    }

    /** Removes every number (plugin shutdown). */
    public static void clearAll() {
        for (Popup p : popups) p.display.remove();
        popups.clear();
        combos.clear();
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** The next size step after {@code current}, wrapping round to the smallest. */
    public static double nextScale(double current) {
        for (double s : SCALES) if (s > current + 1e-6) return s;
        return SCALES[0];
    }

}
