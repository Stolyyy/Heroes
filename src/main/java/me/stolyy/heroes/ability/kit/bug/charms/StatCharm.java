package me.stolyy.heroes.ability.kit.bug.charms;

import me.stolyy.heroes.ability.StatTarget;
import me.stolyy.heroes.hero.Hero;

import java.util.List;

/**
 * Data-driven Bug charm whose effects are declared as {@code modifiers:} entries in {@code bug.yml}.
 */
public class StatCharm extends Charm {
    private final Object key;
    private final List<StatTarget.Modifier> entries;

    public StatCharm(Object key, List<StatTarget.Modifier> entries) {
        this.key = key;
        this.entries = List.copyOf(entries);
    }

    @Override
    protected void onActivate(Hero hero) {
        for (StatTarget.Modifier entry : entries) {
            entry.apply(hero, key);
        }
    }

    @Override
    protected void onDeactivate(Hero hero) {
        for (StatTarget.Modifier entry : entries) {
            entry.remove(hero, key);
        }
    }
}
