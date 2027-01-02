package me.stolyy.heroes.hero;

import me.stolyy.heroes.util.TemplateConfig;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.kit.bug.CharmConfig;
import me.stolyy.heroes.ability.kit.bug.Charms;
import me.stolyy.heroes.ability.kit.greenhood.GreenHoodListener;
import me.stolyy.heroes.ability.kit.mrmonster.MonsterGrab;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.GameState;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.mechanics.JabListener;
import me.stolyy.heroes.hero.mechanics.LobbyMobility;
import me.stolyy.heroes.hero.mechanics.MovementListener;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.util.GameConfigManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import me.stolyy.heroes.vfx.ui.visual.LobbyScoreboard;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Registry of live {@link Hero} instances, hero construction and cleanup, lobby selection, and
 * equipped Bug charm persistence.
 */
public class HeroManager {
    private static final Map<UUID, Hero> activeHeroes = new HashMap<>();
    private static final Map<UUID, Set<Charms>> equippedCharms = new HashMap<>();

    public static void initialize() {
        Heroes plugin = Heroes.getInstance();
        Bukkit.getPluginManager().registerEvents(new AbilityListener(), plugin);
        Bukkit.getPluginManager().registerEvents(new MovementListener(), plugin);
        Bukkit.getPluginManager().registerEvents(new JabListener(), plugin);
    }

    public static Set<Charms> getEquippedCharms(UUID uuid) {
        if (!equippedCharms.containsKey(uuid)) {
            // Load from persistent stats if not in memory
            Set<Charms> loaded = savedCharms(PlayerStatsManager.getStats(uuid));
            if (!loaded.isEmpty()) {
                equippedCharms.put(uuid, loaded);
                return loaded;
            }
            return new HashSet<>();
        }
        return equippedCharms.get(uuid);
    }

    /** The charms saved on {@code stats}, which may belong to an offline player. */
    public static Set<Charms> savedCharms(PlayerStats stats) {
        Set<Charms> loaded = EnumSet.noneOf(Charms.class);
        for (String name : stats.equippedCharms()) {
            try {
                loaded.add(Charms.valueOf(name));
            } catch (IllegalArgumentException e) {
                Heroes.getInstance().getLogger().warning(
                        "Ignoring unknown saved charm '" + name + "' for player " + stats.playerId());
            }
        }
        return loaded;
    }

    /** Bot-only: registers equipped charms in memory WITHOUT touching PlayerStats — an NPC uuid
     * reaching getStats mints a ghost stats file . getEquippedCharms hits this map
     *  first, so the stats fallback is never consulted for the bot. */
    public static void setEquippedCharmsTransient(UUID uuid, Set<Charms> charms) {
        equippedCharms.put(uuid, charms);
    }

    public static void setEquippedCharms(UUID uuid, Set<Charms> charms) {
        equippedCharms.put(uuid, charms);
        // Persist to player stats
        Set<String> charmNames = new HashSet<>();
        for (Charms charm : charms) {
            charmNames.add(charm.name());
        }
        PlayerStatsManager.getStats(uuid).setEquippedCharms(charmNames);
    }

    /**
     * Creates a new Hero instance for the given controller and registers it.
     */
    public static Hero createHero(String heroName, Controller controller) {
        // Load charm configuration on first use if needed
        CharmConfig.load();

        YamlConfiguration config = HeroConfig.getConfig(heroName);
        // Build with the player's chosen skin so its ability_visuals overrides (e.g. Pyromancer's fire) apply -
        // building with the default and swapping the skin on afterwards only changed the worn models.
        String skinId = "default";
        if (controller instanceof me.stolyy.heroes.control.PlayerController pc) {
            me.stolyy.heroes.vfx.cosmetic.HeroSkin chosen = me.stolyy.heroes.vfx.cosmetic.CosmeticManager.resolveEffectiveSkin(
                    pc.getPlayer(), me.stolyy.heroes.vfx.cosmetic.CosmeticManager.heroConfigKey(heroName));
            if (chosen != null) skinId = chosen.getId();
        }
        Hero hero = HeroBuilder.buildHero(config, skinId);
        hero.setSource(new Hero.Source(heroName.toLowerCase(Locale.ROOT), config, TemplateConfig.loaded()));
        hero.setController(controller);
        hero.resetStats(controller);
        hero.applyAttributes(controller);
        activeHeroes.put(controller.getUniqueId(), hero);
        return hero;
    }

    /**
     * Registers an already-built Hero (used for minions, which are constructed via
     * {@link HeroBuilder#buildMinion} and wired up via {@code MinionHero.spawn} rather than
     * through {@link #createHero}). Subsequent {@link #getHero} lookups by entity UUID will
     * resolve to this hero instance.
     */
    public static void register(UUID uuid, Hero hero) {
        activeHeroes.put(uuid, hero);
    }

    /**
     * Removes a hero from the registry without invoking {@link Hero#cleanup()}. Use when the
     * caller is performing its own teardown (e.g. {@code MinionHero.despawn}).
     */
    public static void unregister(UUID uuid) {
        activeHeroes.remove(uuid);
    }

    public static Hero getHero(LivingEntity entity) {
        return activeHeroes.get(entity.getUniqueId());
    }

    public static Hero getHero(UUID uuid) {
        return activeHeroes.get(uuid);
    }

    /**
     * Gets the selected hero name for a player from their stats file.
     */
    public static String getHeroName(Player player) {
        return PlayerStatsManager.getStats(player).selectedHero();
    }

    public static void removePlayer(Player player) {
        Hero hero = activeHeroes.get(player.getUniqueId());
        if (hero != null) {
            hero.cleanup();
        }
        activeHeroes.remove(player.getUniqueId());
    }

    /**
     * Removes a hero by UUID only (for bots that have no Player object).
     */
    public static void removeHero(UUID uuid) {
        Hero hero = activeHeroes.get(uuid);
        if (hero != null) {
            hero.cleanup();
        }
        activeHeroes.remove(uuid);
    }

    public static void clear() {
        for (Hero hero : new ArrayList<>(activeHeroes.values())) {
            hero.cleanup();
        }
        activeHeroes.clear();
        equippedCharms.clear();
        AbilityListener.clear();
        GreenHoodListener.clear();
        MonsterGrab.clear();
        LobbyMobility.clear();
    }

    /** Unlock check: default-unlocked in the YML, purchased/granted on the player's stats, or an admin-only hero for an op. */
    public static boolean isHeroUnlockedFor(Player player, String heroName) {
        return HeroConfig.isDefaultUnlocked(heroName)
                || (HeroConfig.isAdminOnly(heroName) && player.isOp())
                || PlayerStatsManager.getStats(player).isHeroUnlocked(heroName);
    }

    /**
     * Selects a hero for the player without creating an instance.
     * Just saves the selection to PlayerStats.
     */
    public static void selectHero(Player player, String heroName) {
        if (!HeroConfig.exists(heroName)) {
            player.sendMessage(Component.text("Hero not found: " + heroName, NamedTextColor.RED));
            return;
        }

        if (HeroConfig.isAdminOnly(heroName) && !player.isOp()) {
            player.sendMessage(Component.text("Hero not found: " + heroName, NamedTextColor.RED));
            return;
        }

        // The /hero command shares this path with the GUI, so the unlock gate lives here.
        if (!isHeroUnlockedFor(player, heroName)) {
            player.sendMessage(Component.text("You haven't unlocked " + HeroConfig.formatName(heroName)
                    + " yet!", NamedTextColor.RED));
            return;
        }

        applySelection(player, heroName);
    }

    /** Pool for random picks: never admin-only, and unlocked when a real player is given. */
    public static List<String> eligibleRandomHeroes(@Nullable Player player) {
        return HeroConfig.getAvailableNames().stream()
                .filter(name -> !HeroConfig.isAdminOnly(name))
                .filter(name -> player == null || isHeroUnlockedFor(player, name))
                .toList();
    }

    /**
     * The heroes Random Hero can give {@code player}: what they have unlocked, minus what they turned off. With
     * everything turned off there would be nothing to roll, so that counts as nothing turned off.
     */
    public static List<String> randomHeroPool(Player player) {
        List<String> eligible = eligibleRandomHeroes(player);
        Set<String> excluded = PlayerStatsManager.getStats(player).randomExcludedHeroes();
        List<String> pool = eligible.stream().filter(name -> !excluded.contains(name.toLowerCase(Locale.ROOT))).toList();
        return pool.isEmpty() ? eligible : pool;
    }

    /** A random hero from {@link #randomHeroPool}, never the one they are on unless it is the only one. */
    public static String randomHeroFor(Player player) {
        List<String> pool = new ArrayList<>(randomHeroPool(player));
        if (pool.isEmpty()) {
            throw new IllegalStateException("Player " + player.getName() + " has no unlocked hero to roll");
        }
        if (pool.size() > 1) pool.remove(getHeroName(player));
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    /** The hero {@code player} brings into a game that starts now: their pick, or a fresh roll in random mode. */
    public static @Nullable String heroForNewGame(Player player) {
        PlayerStats stats = PlayerStatsManager.getStats(player);
        if (stats.isRandomHero()) stats.setSelectedHero(randomHeroFor(player));
        return stats.selectedHero();
    }

    /** Turns random mode on or off. While on, every game rolls a new hero; picking one by hand also ends it. */
    public static void setRandomMode(Player player, boolean on) {
        PlayerStatsManager.getStats(player).setRandomHero(on);
        player.sendMessage(GameConfigManager.getMessage(on ? "hero.random-on" : "hero.random-off"));
        if (!GameManager.isPlayerInGame(player)) LobbyScoreboard.apply(player);
    }

    /**
     * Forcibly selects a hero for the player, bypassing admin-only and unlock gates.
     */
    public static void forceSelectHero(Player player, String heroName) {
        if (!HeroConfig.exists(heroName) || heroName.equalsIgnoreCase("default")) {
            throw new IllegalArgumentException("Unknown hero: " + heroName);
        }
        applySelection(player, heroName);
    }

    private static void applySelection(Player player, String heroName) {
        PlayerStats stats = PlayerStatsManager.getStats(player);
        stats.setSelectedHero(heroName.toLowerCase(Locale.ROOT));
        stats.setRandomHero(false);

        // Selection is pure preference — the live hero is built once in Game.start() from
        // resolveHeroName — so a selection made while attached to a game only takes effect next
        // game. Say so, and DON'T touch the scoreboard: LobbyScoreboard.apply would replace the
        // player's match sidebar with the lobby one until their next death rebuilt it.
        Game game = GameManager.getPlayerGame(player);
        String forced = game != null && game.gameState() == GameState.WAITING
                ? game.getGamePlayer(player.getUniqueId()).heroOverride() : null;
        if (forced != null) {
            player.sendMessage(GameConfigManager.getMessage("hero.selected-overridden", Map.of(
                    "hero", HeroConfig.formatName(heroName), "forced", HeroConfig.formatName(forced))));
        } else if (game != null) {
            player.sendMessage(Component.text("Next game's hero: " + HeroConfig.formatName(heroName)
                    + " — your current match is unchanged.", NamedTextColor.GREEN));
        } else {
            player.sendMessage(Component.text("Selected hero: " + HeroConfig.formatName(heroName), NamedTextColor.GREEN));
            LobbyScoreboard.apply(player);
            if (PracticeManager.isPracticing(player)) {
                PracticeManager.swapHero(player, heroName.toLowerCase(Locale.ROOT));
            }
        }
    }
}
