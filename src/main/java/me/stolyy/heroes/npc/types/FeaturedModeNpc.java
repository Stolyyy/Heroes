package me.stolyy.heroes.npc.types;

import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.GameMode;
import me.stolyy.heroes.game.GameState;
import me.stolyy.heroes.game.rules.GameModePreset;
import me.stolyy.heroes.npc.Npc;
import me.stolyy.heroes.npc.NpcConfig;
import me.stolyy.heroes.npc.NpcService;
import me.stolyy.heroes.npc.NpcServiceProvider;
import me.stolyy.heroes.npc.NpcTextLines;
import me.stolyy.heroes.vfx.effect.DisplayTags;
import me.stolyy.heroes.vfx.ui.GuiText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Lobby NPC that recommends one custom gamemode at a time and opens a lobby in it when clicked. */
public class FeaturedModeNpc extends Npc {
    /**
     * The row of the title, the mode, its description and the player counts. The description wraps, because the next
     * NPC stands two blocks away, and its extra lines go up into the free rows above it.
     */
    private static final int[] ROWS = {-2, -1, 2, 3};
    private static final int DESCRIPTION = 2;
    private static final int DESCRIPTION_WIDTH = 100;
    private static final int TEXT_WIDTH = 200;
    /** Spreads consecutive cycle numbers apart; {@link Random} starts out alike for neighbouring seeds. */
    private static final long SEED_MIX = 0x9E3779B97F4A7C15L;

    private final NpcConfig.FeaturedModeData data;
    private final List<TextDisplay> lines = new ArrayList<>();

    public FeaturedModeNpc(NpcConfig.FeaturedModeData data) {
        super("featured_mode", data.location());
        this.data = data;
    }

    @Override
    public void spawn() {
        NpcService service = NpcServiceProvider.get();
        if (!service.isAvailable()) return;

        handle = service.create(id, location);
        if (handle == null) return;

        service.setSkin(handle, data.skin(), null);
        service.setShowInTab(handle, false);
        service.setNameplateVisible(handle, false);
        service.setTurnToPlayer(handle, true);
        service.spawn(handle);

        for (int line = 0; line < ROWS.length; line++) {
            lines.add(NpcTextLines.spawn(location, ROWS[line], Component.empty(), DisplayTags.QUEUE_NPC_TEXT,
                    line == DESCRIPTION ? DESCRIPTION_WIDTH : TEXT_WIDTH));
        }
        lines.getFirst().text(MiniMessage.miniMessage().deserialize(data.name()));
        updateText();
    }

    /** Shows the current mode, what it is, and how many players are in it. */
    @Override
    public void updateText() {
        if (lines.size() < ROWS.length || !lines.getLast().isValid()) return;
        GameModePreset mode = current();
        int playing = 0;
        int waiting = 0;
        for (Game game : GameManager.getLiveGames()) {
            if (game.gameMode() != GameMode.CUSTOM || game.gameModePreset() != mode) continue;
            if (game.gameState() == GameState.WAITING) waiting += game.onlinePlayers(true).size();
            else if (game.gameState() != GameState.ENDED) playing += game.onlinePlayers(false).size();
        }
        lines.get(1).text(GuiText.component("visual.featured-mode.mode", "mode", mode.displayName()));
        lines.get(DESCRIPTION).text(GuiText.component("visual.featured-mode.descriptions." + mode.name().toLowerCase(Locale.ROOT)));
        lines.get(3).text(GuiText.component("visual.featured-mode.counts", "playing", playing, "waiting", waiting));
    }

    @Override
    public void handleInteraction(Player player) {
        GameManager.joinWithPreset(player, GameMode.CUSTOM, current(), null);
    }

    private GameModePreset current() {
        return modeAt(data.modes(), System.currentTimeMillis() / data.rotationMs());
    }

    /**
     * The mode for the {@code period}-th rotation since the epoch. Every mode gets one turn per cycle, each cycle in
     * its own order, and a cycle never opens with the mode the last one closed with. The period alone decides it, so a
     * restart keeps the current mode without anything being saved.
     */
    static GameModePreset modeAt(List<GameModePreset> modes, long period) {
        int size = modes.size();
        long cycle = period / size;
        List<GameModePreset> order = cycleOrder(modes, cycle);
        // With two modes, avoiding a repeat would leave one fixed order anyway, so cycleOrder never shuffles them.
        if (size > 2 && order.getFirst() == cycleOrder(modes, cycle - 1).getLast()) Collections.swap(order, 0, 1);
        return order.get((int) (period % size));
    }

    private static List<GameModePreset> cycleOrder(List<GameModePreset> modes, long cycle) {
        List<GameModePreset> order = new ArrayList<>(modes);
        if (order.size() > 2) Collections.shuffle(order, new Random(cycle * SEED_MIX));
        return order;
    }

    @Override
    public void despawn() {
        for (TextDisplay line : lines) {
            if (line.isValid()) line.remove();
        }
        lines.clear();
        super.despawn();
    }
}
