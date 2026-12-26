package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.hero.Hero;
import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Who wants to know where a {@link ShotSource}'s shots land. A shot takes its {@link #snapshot()}
 * when it is fired, so one fired just before a buff runs out still counts and one fired just before
 * it starts does not.
 */
public final class ShotLandings {
    /** {@code direction} is the way the shot was travelling. */
    @FunctionalInterface
    public interface Listener {
        void onLanding(Hero hero, Location location, Vector direction);
    }

    private final Map<Object, Listener> listeners = new LinkedHashMap<>();

    public void listen(Object key, Listener listener) { listeners.put(key, listener); }

    public void stop(Object key) { listeners.remove(key); }

    public List<Listener> snapshot() { return List.copyOf(listeners.values()); }
}
