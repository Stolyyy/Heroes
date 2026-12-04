package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.util.GameConfigManager;

/** Shared id/displayName base for kill effects; the name is {@code kill-effects.effects.<id>.name} in messages.yml. */
abstract class AbstractKillEffect implements KillEffects.KillEffect {
    private final String id;

    AbstractKillEffect(String id) {
        this.id = id;
    }

    @Override
    public final String id() {
        return id;
    }

    @Override
    public final String displayName() {
        return GameConfigManager.getMessageString("kill-effects.effects." + id + ".name");
    }
}
