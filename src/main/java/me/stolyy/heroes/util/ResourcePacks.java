package me.stolyy.heroes.util;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.GameManager;
import net.kyori.adventure.resource.ResourcePackCallback;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * Sends players the server resource pack. Which pack that is comes from {@code pack.json}, published with each release
 * of the pack repository and read at startup and on {@code /pack reload}. Players get it while they connect; those
 * already online get a new version straight away, or on their return to the lobby if they are in a game.
 */
public final class ResourcePacks {
    /** One id for every version, so the client swaps the old pack for the new one instead of stacking them. */
    private static final UUID PACK_ID = UUID.nameUUIDFromBytes("heroes:resource-pack".getBytes(StandardCharsets.UTF_8));
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /** A published pack. The client keeps a downloaded pack and fetches it again only when {@code sha1} changes. */
    public record Pack(String version, URI url, String sha1) {
        static Pack parse(String json) {
            JsonObject object = JsonParser.parseString(json).getAsJsonObject();
            String sha1 = object.get("sha1").getAsString();
            if (!sha1.matches("[0-9a-f]{40}")) throw new IllegalArgumentException("Not a SHA-1 hash: '" + sha1 + "'");
            return new Pack(object.get("version").getAsString(), URI.create(object.get("url").getAsString()), sha1);
        }
    }

    private static volatile @Nullable Pack current;
    /** SHA-1 of the pack each connected player was last sent. */
    private static final Map<UUID, String> sent = new ConcurrentHashMap<>();

    private ResourcePacks() {}

    public static void initialize() {
        Bukkit.getPluginManager().registerEvents(new ConnectionListener(), Heroes.getInstance());
        if (isEnabled()) reload(error -> {});
    }

    public static boolean isEnabled() {
        return !GameConfigManager.getResourcePackManifestUrl().isEmpty();
    }

    /** The pack players are being sent, or null while none has been read. */
    public static @Nullable Pack current() {
        return current;
    }

    /**
     * Reads the newest published pack off the main thread and sends it to online players who don't have it.
     * {@code onDone} runs on the main thread with the error, or null when it worked. A failed read keeps the pack
     * already in use: GitHub being unreachable must not stop the server or take the pack away.
     */
    public static void reload(Consumer<@Nullable String> onDone) {
        String manifestUrl = GameConfigManager.getResourcePackManifestUrl();
        Bukkit.getScheduler().runTaskAsynchronously(Heroes.getInstance(), () -> {
            String error = null;
            try {
                current = Pack.parse(download(manifestUrl));
            } catch (IOException | RuntimeException e) {
                error = e.toString();
                Heroes.getInstance().getLogger().warning("Could not read the resource pack manifest at "
                        + manifestUrl + ": " + error);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            String result = error;
            Bukkit.getScheduler().runTask(Heroes.getInstance(), () -> {
                if (result == null) Bukkit.getOnlinePlayers().forEach(ResourcePacks::update);
                onDone.accept(result);
            });
        });
    }

    private static String download(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).build();
        HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
        return response.body();
    }

    /** Sends {@code player} the current pack if they lack it. Loading one freezes the screen, so never mid-game. */
    public static void update(Player player) {
        if (!GameManager.isPlayerInGame(player)) sendIfMissing(player);
    }

    /** Sends {@code player} the current pack if they lack it, in a game or not. */
    public static void sendIfMissing(Player player) {
        Pack pack = current;
        if (pack == null || pack.sha1().equals(sent.put(player.getUniqueId(), pack.sha1()))) return;
        player.sendResourcePacks(request(pack, player.getName(), () -> {}));
    }

    private static ResourcePackRequest request(Pack pack, String playerName, Runnable onFinished) {
        ResourcePackCallback callback = (id, status, audience) -> {
            if (status.intermediate()) return;
            if (status != ResourcePackStatus.SUCCESSFULLY_LOADED && status != ResourcePackStatus.DECLINED) {
                Heroes.getInstance().getLogger().warning(playerName + " could not load resource pack "
                        + pack.version() + ": " + status);
            }
            onFinished.run();
        };
        return ResourcePackRequest.resourcePackRequest()
                .packs(ResourcePackInfo.resourcePackInfo(PACK_ID, pack.url(), pack.sha1()))
                .required(GameConfigManager.isResourcePackRequired())
                .prompt(MiniMessage.miniMessage().deserialize(GameConfigManager.getResourcePackPrompt()))
                .callback(callback)
                .build();
    }

    private static final class ConnectionListener implements Listener {
        /** Runs off the main thread and may block: the player stays on the loading screen until their client answers. */
        @EventHandler
        public void onConfigure(AsyncPlayerConnectionConfigureEvent event) {
            Pack pack = current;
            if (pack == null) return;
            PlayerConfigurationConnection connection = event.getConnection();
            UUID playerId = connection.getProfile().getId();
            sent.put(playerId, pack.sha1());
            CompletableFuture<Void> finished = new CompletableFuture<>();
            connection.getAudience().sendResourcePacks(
                    request(pack, connection.getProfile().getName(), () -> finished.complete(null)));
            awaitAnswer(connection, finished);
            if (!connection.isConnected()) sent.remove(playerId);
        }

        /** No time limit, as for a pack from server.properties; someone who leaves meanwhile never answers. */
        private static void awaitAnswer(PlayerConfigurationConnection connection, CompletableFuture<Void> finished) {
            while (connection.isConnected()) {
                try {
                    finished.get(1, TimeUnit.SECONDS);
                    return;
                } catch (TimeoutException stillLoading) {
                    // Look at the connection again.
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (ExecutionException e) {
                    throw new IllegalStateException("Resource pack answer failed", e);
                }
            }
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            sent.remove(event.getPlayer().getUniqueId());
        }
    }
}
