package me.stolyy.heroes.hero.mechanics;

import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Applies the default hero speed, jump height and single mid-air double jump to lobby players,
 * reading live parameters from {@code heroes/default.yml}.
 */
public final class LobbyMobility {
    private static final double VANILLA_MOVEMENT_SPEED = 0.1;
    private static final float VANILLA_WALK_SPEED = 0.2f;
    private static final float VANILLA_FLY_SPEED = 0.1f;
    // Brief cooldown before ground-contact checks re-arm flight so client ground-lag right after
    // taking off from a standing double-tap does not immediately grant a second mid-air jump.
    private static final int LAND_REARM_DELAY_TICKS = 4;

    private static final Map<UUID, Integer> lastJumpTick = new HashMap<>();

    private LobbyMobility() {}

    private static YamlConfiguration defaultConfig() {
        YamlConfiguration config = HeroConfig.getConfig("default");
        if (config == null) {
            throw new IllegalStateException("heroes/default.yml is not loaded");
        }
        return config;
    }

    /** True when {@code player} is free in the lobby (not in a game, practice, or non-ADVENTURE mode). */
    public static boolean isInLobby(Player player) {
        return player.getGameMode() == GameMode.ADVENTURE
                && HeroManager.getHero(player) == null
                && !GameManager.isPlayerInGame(player)
                && !PracticeManager.isPracticing(player);
    }

    /** Applies lobby speed and jump height and arms the single mid-air double jump. */
    public static void apply(Player player) {
        lastJumpTick.remove(player.getUniqueId());
        // A walk lock (stun, pin) scales the client walk speed and normally restores it on release. A crash
        // while locked would leave it in the saved player data with nothing to undo it, so the lobby resets
        // it. Before the speed write below: CraftPlayer.setWalkSpeed also overwrites the MOVEMENT_SPEED base.
        player.setWalkSpeed(VANILLA_WALK_SPEED);
        // Saved player data keeps the fly speed too, so a crash during a flight ultimate needs the same reset.
        player.setFlySpeed(VANILLA_FLY_SPEED);
        double speed = Configs.requireDouble(defaultConfig(), "stats.speed");
        AttributeInstance speedAttr = Objects.requireNonNull(player.getAttribute(Attribute.MOVEMENT_SPEED));
        speedAttr.setBaseValue(speed);
        double jumpHeight = Configs.requireDouble(defaultConfig(), "stats.jump_height");
        Objects.requireNonNull(player.getAttribute(Attribute.JUMP_STRENGTH)).setBaseValue(jumpHeight);
        player.setFlying(false);
        player.setAllowFlight(true);
    }

    /** Restores vanilla movement speed and jump height and strips lobby double-jump flight permission. */
    public static void reset(Player player) {
        lastJumpTick.remove(player.getUniqueId());
        AttributeInstance speedAttr = Objects.requireNonNull(player.getAttribute(Attribute.MOVEMENT_SPEED));
        speedAttr.setBaseValue(VANILLA_MOVEMENT_SPEED);
        AttributeInstance jumpAttr = Objects.requireNonNull(player.getAttribute(Attribute.JUMP_STRENGTH));
        jumpAttr.setBaseValue(jumpAttr.getDefaultValue());
        player.setFlying(false);
        player.setAllowFlight(false);
    }

    /** Fires the single lobby double jump if armed; returns false if already used in this airtime. */
    public static boolean performJump(Player player) {
        if (lastJumpTick.containsKey(player.getUniqueId())) return false;

        YamlConfiguration config = defaultConfig();
        double xStrength = Configs.requireDouble(config, "mobility.x_strength");
        double yStrength = Configs.requireDouble(config, "mobility.y_strength");
        SoundEffect sound = new SoundEffect(Configs.requireSection(config, "mobility.sound"));
        VisualEffect effect = new VisualEffect(Configs.requireSection(config, "mobility.effect"));

        lastJumpTick.put(player.getUniqueId(), Bukkit.getCurrentTick());
        Vector velocity = player.getLocation().getDirection().multiply(xStrength);
        velocity.setY(yStrength);
        player.setVelocity(velocity);
        sound.play(player.getLocation(), player);
        effect.play(player.getLocation());
        player.setAllowFlight(false);
        return true;
    }

    /** Re-arms lobby double jump once the player touches down after taking off. */
    public static void onLand(Player player) {
        Integer jumpedAt = lastJumpTick.get(player.getUniqueId());
        if (jumpedAt != null) {
            if (Bukkit.getCurrentTick() - jumpedAt < LAND_REARM_DELAY_TICKS) return;
            lastJumpTick.remove(player.getUniqueId());
        }
        if (!player.getAllowFlight()) {
            player.setAllowFlight(true);
        }
    }

    public static void clear() {
        lastJumpTick.clear();
    }
}
