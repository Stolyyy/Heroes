package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.physics.HitboxTargets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/** One powder keg (flying or placed on the ground). Owned by {@link PowderKegs}. */
final class Keg {
    enum State { FLYING, PLACED }

    final UUID id = UUID.randomUUID();
    final World world;
    Vector pos; // bottom-centre of the barrel
    Vector vel = new Vector();
    State state;
    int hp;
    int maxHp = 3;
    long nextDecayAt;
    long expiresAt;
    boolean dead;
    boolean grounded;
    int flightTicks;
    double chip;             // enemy damage below 1 HP, accumulating until a full HP is lost
    double halfHeight = 0.4; // centre height above pos, set from the model size and scale
    double radius = 0.45;    // horizontal half-width, for hit checks
    boolean contactFuse;     // flying kegs lobbed by the Kraken: blow the moment they touch an enemy

    ItemDisplay display;
    @Nullable Interaction box;     // placed kegs only — what players punch
    @Nullable TextDisplay hpLabel; // placed kegs only
    @Nullable HitboxTargets.WorldTarget worldTarget;

    Keg(World world, Vector pos, State state, int hp) {
        this.world = world;
        this.pos = pos;
        this.state = state;
        this.hp = hp;
    }

    Location location() { return pos.toLocation(world); }

    /** Centre of the barrel, for distance checks. */
    Vector center() { return pos.clone().add(new Vector(0, halfHeight, 0)); }

    double top() {
        return pos.getY() + halfHeight * 2;
    }

    BoundingBox hitBox() {
        return new BoundingBox(pos.getX() - radius, pos.getY(), pos.getZ() - radius,
                pos.getX() + radius, top(), pos.getZ() + radius);
    }

    /** Distance from {@code p} to the surface of {@link #hitBox()} (0 when inside it). */
    double distanceTo(Vector p) {
        BoundingBox b = hitBox();
        double dx = Math.max(Math.max(b.getMinX() - p.getX(), 0), p.getX() - b.getMaxX());
        double dy = Math.max(Math.max(b.getMinY() - p.getY(), 0), p.getY() - b.getMaxY());
        double dz = Math.max(Math.max(b.getMinZ() - p.getZ(), 0), p.getZ() - b.getMaxZ());
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    void updateLabel() {
        if (hpLabel == null || !hpLabel.isValid()) return;
        StringBuilder pips = new StringBuilder();
        for (int i = 0; i < maxHp; i++) pips.append(i < hp ? "■" : "□");
        NamedTextColor color = hp >= 3 ? NamedTextColor.GREEN : hp == 2 ? NamedTextColor.YELLOW : NamedTextColor.RED;
        Component text = Component.text(pips.toString(), color);
        if (chip > 0.001) text = text.append(Component.text(String.format(" -%.1f", chip), NamedTextColor.GRAY));
        hpLabel.text(text);
    }

    void removeEntities() {
        if (worldTarget != null) {
            HitboxTargets.unregister(worldTarget);
            worldTarget = null;
        }
        if (display != null && display.isValid()) display.remove();
        if (box != null) {
            GravyListener.unregister(box.getUniqueId());
            if (box.isValid()) box.remove();
            box = null;
        }
        if (hpLabel != null && hpLabel.isValid()) hpLabel.remove();
        hpLabel = null;
    }
}
