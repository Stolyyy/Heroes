package me.stolyy.heroes.vfx.killeffect;

/** Shared id/displayName base for kill effects. */
abstract class AbstractKillEffect implements KillEffects.KillEffect {
    private final String id;
    private final String displayName;

    AbstractKillEffect(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    @Override
    public final String id() {
        return id;
    }

    @Override
    public final String displayName() {
        return displayName;
    }
}
