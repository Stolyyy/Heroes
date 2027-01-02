package me.stolyy.heroes.util;

import me.stolyy.heroes.hero.mechanics.StatusDisplay;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.GameMode;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Central loader and typed accessor for {@code game-config.yml} and {@code messages/*.yml}.
 */
public class GameConfigManager {
    private static final List<String> MESSAGE_FILES = List.of(
            "messages/core.yml",
            "messages/gui.yml",
            "messages/abilities.yml",
            "messages/cosmetics.yml"
    );

    public record AnnouncerCue(int delayMs, SoundEffect sound) {
        public static final AnnouncerCue SILENT = new AnnouncerCue(0, SoundEffect.NONE);
    }

    private static volatile FileConfiguration gameConfig;
    private static volatile FileConfiguration messagesConfig;
    private static List<PracticeArena> practiceArenas;
    private static SoundEffect chatPingSound;
    private static Map<String, AnnouncerCue> announcerCues = Map.of();

    /** Loads (or extracts defaults for) {@code game-config.yml}, {@code messages/*.yml}, and {@code templates.yml}. */
    public static void reload() {
        Heroes plugin = Heroes.getInstance();
        gameConfig = loadOrCreateConfig(plugin, "game-config.yml");
        messagesConfig = loadMessages(plugin);
        practiceArenas = null;
        chatPingSound = null;
        TemplateConfig.reload();
        announcerCues = loadAnnouncerCues(gameConfig);
    }

    private static FileConfiguration loadMessages(Heroes plugin) {
        YamlConfiguration merged = new YamlConfiguration();
        for (String resource : MESSAGE_FILES) {
            FileConfiguration part = loadOrCreateConfig(plugin, resource);
            for (String key : part.getKeys(true)) {
                if (part.isConfigurationSection(key)) continue;
                if (merged.contains(key)) {
                    throw new IllegalStateException("Duplicate message key '" + key + "' in " + resource);
                }
                merged.set(key, part.get(key));
            }
        }
        return merged;
    }

    private static Map<String, AnnouncerCue> loadAnnouncerCues(FileConfiguration cfg) {
        ConfigurationSection root = cfg.getConfigurationSection("announcer");
        if (root == null) return Map.of();
        Map<String, AnnouncerCue> parsed = new HashMap<>();
        for (String eventKey : root.getKeys(false)) {
            ConfigurationSection eventSec = Configs.requireSection(root, eventKey);
            int delayMs = Configs.requireInt(eventSec, "delay-ms");
            if (delayMs < 0) {
                throw new IllegalStateException("announcer." + eventKey + ".delay-ms must be >= 0, got " + delayMs);
            }
            SoundEffect sound = SoundEffect.optional(eventSec, "sound");
            parsed.put(eventKey.toLowerCase(Locale.ROOT), new AnnouncerCue(delayMs, sound));
        }
        return parsed;
    }

    /** Returns the parsed announcer cue for {@code eventKey}, or {@link AnnouncerCue#SILENT} when unconfigured. */
    public static AnnouncerCue getAnnouncerCue(String eventKey) {
        return announcerCues.getOrDefault(eventKey.toLowerCase(Locale.ROOT), AnnouncerCue.SILENT);
    }

    private static FileConfiguration loadOrCreateConfig(Heroes plugin, String fileName) {
        File file = new File(plugin.getDataFolder(), fileName);
        if (!file.exists()) {
            plugin.saveResource(fileName, false);
        }
        return YamlConfiguration.loadConfiguration(file);
    }

    public static FileConfiguration getGameConfig() { return gameConfig; }
    public static FileConfiguration getMessagesConfig() { return messagesConfig; }

    /** Weight of the map picked last; 1.0 makes map picks plain uniform random. */
    public static double getMapRotationRecentWeight() { return Configs.requireDouble(gameConfig, "map-rotation.recent-weight"); }
    /** Picks it takes a just-picked map to climb back to full weight. */
    public static int getMapRotationRecoveryPicks() { return Configs.requireInt(gameConfig, "map-rotation.recovery-picks"); }
    /** Visible characters per item lore line before it wraps at a space. */
    public static int getLoreWrapWidth() { return Configs.requireInt(gameConfig, "lore.wrap-width"); }
    /** Status-effect display for players who never chose one: ACTION_BAR, SUBTITLE or CHAT. */
    public static StatusDisplay getStatusDisplayDefault() {
        return StatusDisplay.valueOf(Configs.requireString(gameConfig, "status-display.default"));
    }
    /** Ticks one send of the status-effect subtitle stays up; it is re-sent every half of this. */
    public static int getStatusSubtitleStayTicks() { return Configs.requireInt(gameConfig, "status-display.subtitle-stay-ticks"); }
    /** A source whose effect lands again on the same victim inside this many ms is not announced in chat again. */
    public static long getStatusAnnounceQuietMs() {
        return Math.round(Configs.requireDouble(gameConfig, "status-display.announce-quiet-seconds") * 1000.0);
    }
    public static int getCountdownTime() { return Configs.requireInt(gameConfig, "timing.countdown"); }
    /** Which column (0-8) of the custom game GUI holds the utility buttons. 8 = rightmost, 4 = middle. */
    public static int getCustomGuiUtilityColumn() { return Configs.requireInt(gameConfig, "custom-gui.utility-column"); }
    public static int getQueueTitleCycleInterval() { return Configs.requireInt(gameConfig, "queue.title-cycle-interval"); }
    public static int getRespawnTime() { return Configs.requireInt(gameConfig, "timing.respawn"); }
    public static int getCleanupDelay() { return Configs.requireInt(gameConfig, "timing.cleanup-delay"); }
    public static int getDefaultGameDuration() { return Configs.requireInt(gameConfig, "timing.default-game-duration"); }

    public static List<Vector> getSpawnOffsets() {
        List<Vector> offsets = new ArrayList<>();
        List<?> rawOffsets = gameConfig.getList("spawn-offsets");
        if (rawOffsets != null) {
            for (Object obj : rawOffsets) {
                if (obj instanceof List<?> coords && coords.size() >= 3) {
                    double x = ((Number) coords.get(0)).doubleValue();
                    double y = ((Number) coords.get(1)).doubleValue();
                    double z = ((Number) coords.get(2)).doubleValue();
                    offsets.add(new Vector(x, y, z));
                }
            }
        }
        return offsets;
    }

    // --- Practice arenas ---

    /** Every {@code practice-arenas} entry in yml order; the first is the default arena. */
    public static List<PracticeArena> getPracticeArenas() {
        if (practiceArenas == null) {
            if (!gameConfig.contains("practice-arenas")) {
                throw new IllegalStateException("Missing required config key 'practice-arenas'");
            }
            List<PracticeArena> parsed = new ArrayList<>();
            for (Map<?, ?> entry : gameConfig.getMapList("practice-arenas")) {
                parsed.add(PracticeArena.parse(new MemoryConfiguration().createSection("arena", entry)));
            }
            practiceArenas = parsed;
        }
        return practiceArenas;
    }

    /** The arena containing a location, or null when it is inside none of them. */
    public static PracticeArena arenaAt(Location loc) {
        for (PracticeArena arena : getPracticeArenas()) {
            if (arena.contains(loc)) return arena;
        }
        return null;
    }

    public static double getCrystalWidth() { return Configs.requireDouble(gameConfig, "crystals.width"); }
    public static double getCrystalHeight() { return Configs.requireDouble(gameConfig, "crystals.height"); }
    public static double getCrystalYOffset() { return Configs.requireDouble(gameConfig, "crystals.y-offset"); }
    public static int getCrystalSpawnDelayTicks() { return Configs.requireInt(gameConfig, "crystals.spawn-delay-ticks"); }
    public static int getCrystalDefaultInterval() { return Configs.requireInt(gameConfig, "crystals.default-interval"); }
    public static float getCrystalSpinSpeed() { return (float) Configs.requireDouble(gameConfig, "crystals.spin-speed"); }
    public static double getCrystalBobAmplitude() { return Configs.requireDouble(gameConfig, "crystals.bob-amplitude"); }
    public static double getCrystalBobSpeed() { return Configs.requireDouble(gameConfig, "crystals.bob-speed"); }

    // --- Bots ---

    /** Cap on bots addable via the custom game GUI's Add Bot button (map-change carryover ignores this). */
    public static int getMaxBotsPerGame() { return Configs.requireInt(gameConfig, "bots.max-per-game"); }

    // --- Team Balance ---

    /** Rolling window (in hours) of recent Custom matches used for auto-balance session scores. */
    public static double getTeamBalanceSessionWindowHours() {
        return Configs.requireDouble(gameConfig, "team-balance.session-window-hours");
    }

    // --- Rating (see EloCalculator) ---

    public static int getStartingElo() { return Configs.requireInt(gameConfig, "elo.starting-elo"); }
    public static int getMinElo() { return Configs.requireInt(gameConfig, "elo.min-elo"); }

    /** A 2v2 result is roughly half as much information about any one player, so its K is lower. */
    public static int getKFactor(GameMode mode) {
        return switch (mode) {
            case ONE_V_ONE -> Configs.requireInt(gameConfig, "elo.k-factor-1v1");
            case TWO_V_TWO -> Configs.requireInt(gameConfig, "elo.k-factor-2v2");
            case CUSTOM -> throw new IllegalArgumentException("CUSTOM games are unrated; they have no k-factor");
        };
    }

    /** Intra-team rating gap at which K reaches its maximum reduction. */
    public static double getEloGapCap() { return Configs.requireDouble(gameConfig, "elo.team-gap-damping.gap-cap"); }

    /** Fraction of K removed at (or beyond) the gap cap. */
    public static double getEloMaxGapReduction() {
        return Configs.requireDouble(gameConfig, "elo.team-gap-damping.max-reduction");
    }

    // --- Chat pings ---

    public static String getChatPingHighlightColor() {
        return Configs.requireString(gameConfig, "chat.pings.highlight-color");
    }

    public static SoundEffect getChatPingSound() {
        if (chatPingSound == null) {
            chatPingSound = new SoundEffect(Configs.requireSection(gameConfig, "chat.pings.sound"));
        }
        return chatPingSound;
    }

    // --- Discord webhooks ---

    // --- Resource pack ---

    /** Where the newest pack's {@code pack.json} is; empty when the plugin sends no pack. */
    public static String getResourcePackManifestUrl() {
        return gameConfig.getString("resource-pack.manifest-url", "");
    }

    public static boolean isResourcePackRequired() {
        return Configs.requireBoolean(gameConfig, "resource-pack.required");
    }

    public static String getResourcePackPrompt() {
        return Configs.requireString(gameConfig, "resource-pack.prompt");
    }

    public static String getDiscordStatusWebhook() {
        return gameConfig.getString("discord.status.webhook", "");
    }

    public static int getDiscordStatusUpdateSeconds() {
        return Configs.requireInt(gameConfig, "discord.status.update-seconds");
    }

    public static String getDiscordHealthWebhook() {
        return gameConfig.getString("discord.health.webhook", "");
    }

    public static int getDiscordHealthUpdateSeconds() {
        return Configs.requireInt(gameConfig, "discord.health.update-seconds");
    }

    /** What the live status and health messages say after a clean shutdown. */
    public static String getDiscordStatusOfflineText() {
        return Configs.requireString(gameConfig, "discord.status.offline-text");
    }

    public static String getDiscordMasteryWebhook() {
        return gameConfig.getString("discord.mastery-webhook", "");
    }

    // --- Discord bot ---

    public static String getDiscordBotToken() {
        return gameConfig.getString("discord.bot.token", "");
    }

    public static String getDiscordBotGuildId() {
        return gameConfig.getString("discord.bot.guild-id", "");
    }

    public static String getDiscordBotChannelId() {
        return gameConfig.getString("discord.bot.channel-id", "");
    }

    public static int getDiscordBotCommandCooldownSeconds() {
        return Configs.requireInt(gameConfig, "discord.bot.command-cooldown-seconds");
    }

    public static int getDiscordBotGamesLookbackMonths() {
        return Configs.requireInt(gameConfig, "discord.bot.games-lookback-months");
    }

    /** Formats a required message from {@code messages/*.yml} using legacy {@code &} color codes. */
    public static Component getMessage(String path) {
        return getMessage(path, Map.of());
    }

    /** Formats a required message from {@code messages/*.yml}, substituting {@code {key}} placeholders. */
    public static Component getMessage(String path, Map<String, String> placeholders) {
        String raw = Configs.requireString(messagesConfig, path);
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            raw = raw.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return LegacyComponentSerializer.legacyAmpersand().deserialize(raw);
    }

    /** Formats a required message list from {@code messages/*.yml}, substituting {@code {key}} placeholders. */
    public static List<Component> getMessageList(String path, Map<String, String> placeholders) {
        if (!messagesConfig.contains(path)) {
            throw new IllegalStateException("Missing required message list '" + path + "' in messages/*.yml");
        }
        List<String> rawList = messagesConfig.getStringList(path);
        List<Component> result = new ArrayList<>();
        for (String raw : rawList) {
            for (Map.Entry<String, String> entry : placeholders.entrySet()) {
                raw = raw.replace("{" + entry.getKey() + "}", entry.getValue());
            }
            result.add(LegacyComponentSerializer.legacyAmpersand().deserialize(raw));
        }
        return result;
    }

    /** Returns a required raw string from {@code messages/*.yml} without color deserialization. */
    public static String getMessageString(String path) {
        return Configs.requireString(messagesConfig, path);
    }

    /** Returns a required, non-empty raw string list from {@code messages/*.yml} without color deserialization. */
    public static List<String> getMessageStringList(String path) {
        List<String> list = messagesConfig.getStringList(path);
        if (list.isEmpty()) {
            throw new IllegalStateException("Missing or empty required message list '" + path + "' in messages/*.yml");
        }
        return list;
    }
}
