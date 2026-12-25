package me.stolyy.heroes.vfx.ui.visual;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.util.DiscordWebhook;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * One Discord message that is posted once and then edited in place through a webhook. Its id is kept in
 * {@code discord-state.yml}, so a restart carries on with the same message; a deleted message is posted again.
 */
final class LiveDiscordMessage {
    private static final String STATE_FILE_NAME = "discord-state.yml";
    /** Shared by every message, since they all keep their id in the same file. */
    private static final Object STATE_LOCK = new Object();

    private final String stateKey;
    private final Supplier<String> content;
    private final AtomicBoolean inFlight = new AtomicBoolean(false);
    private volatile String messageId;
    private volatile String lastSentContent;
    private String webhook = "";
    private BukkitTask task;

    /** {@code content} is read on the main thread before each update; an update with unchanged text is skipped. */
    LiveDiscordMessage(String stateKey, Supplier<String> content) {
        this.stateKey = stateKey;
        this.content = content;
    }

    void start(String webhook, int updateSeconds) {
        if (updateSeconds <= 0) {
            throw new IllegalStateException("Update interval of Discord message '" + stateKey
                    + "' must be positive, got: " + updateSeconds);
        }
        stopTask();
        this.webhook = webhook;
        lastSentContent = null;
        inFlight.set(false);
        loadState();
        task = Bukkit.getScheduler().runTaskTimer(Heroes.getInstance(), this::tick, 20L, updateSeconds * 20L);
    }

    /** Stops updating and leaves {@code offlineText} in the message. Does nothing if it was never started. */
    void shutdown(String offlineText) {
        if (task == null) return;
        stopTask();
        String id = messageId;
        if (id != null) DiscordWebhook.editSync(webhook, id, DiscordWebhook.contentPayload(offlineText));
    }

    private void tick() {
        if (!inFlight.compareAndSet(false, true)) return;

        String text = content.get();
        if (text.equals(lastSentContent)) {
            inFlight.set(false);
            return;
        }

        String json = DiscordWebhook.contentPayload(text);
        String id = messageId;
        if (id == null) {
            DiscordWebhook.postForId(webhook, json, newId -> {
                saveMessageId(newId);
                lastSentContent = text;
                inFlight.set(false);
            }, () -> inFlight.set(false));
            return;
        }
        DiscordWebhook.edit(webhook, id, json, result -> {
            switch (result) {
                case OK -> lastSentContent = text;
                case NOT_FOUND -> {
                    saveMessageId(null);
                    lastSentContent = null;
                }
                case FAILED -> {}
            }
            inFlight.set(false);
        });
    }

    private void stopTask() {
        if (task == null) return;
        task.cancel();
        task = null;
    }

    private static File stateFile() {
        return new File(Heroes.getInstance().getDataFolder(), STATE_FILE_NAME);
    }

    private void loadState() {
        synchronized (STATE_LOCK) {
            String saved = YamlConfiguration.loadConfiguration(stateFile()).getString(stateKey, "");
            messageId = saved.isEmpty() ? null : saved;
        }
    }

    private void saveMessageId(String newId) {
        synchronized (STATE_LOCK) {
            messageId = newId;
            File file = stateFile();
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            yaml.set(stateKey, newId);
            try {
                yaml.save(file);
            } catch (IOException e) {
                Heroes.getInstance().getLogger().warning("Failed to save " + STATE_FILE_NAME + ": " + e);
            }
        }
    }
}
