package me.stolyy.heroes.vfx.ui.visual;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.vfx.effect.TextDisplayBuilder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Nametags for players in a {@code hide_body} skin. The client draws no nametag over an invisible player, except for
 * their teammates and for spectators, so everyone else gets a text display over the wearer's head with what the
 * nametag would say: the name in its team colour, and the below-name score.
 */
public final class HiddenBodyNametags {
    /** Clients ease other players' movement over this many ticks, so the tag does too and stays on the head. */
    private static final int FOLLOW_TICKS = 3;
    private static final double ABOVE_HEAD = 0.25;

    private static final Map<UUID, Tag> tags = new HashMap<>();

    private HiddenBodyNametags() {}

    public static void initialize() {
        Bukkit.getScheduler().runTaskTimer(Heroes.getInstance(), HiddenBodyNametags::tick, 1L, 1L);
    }

    public static void shutdown() {
        tags.values().forEach(Tag::remove);
        tags.clear();
    }

    /** Gives {@code wearer} a tag for as long as they stay invisible. */
    public static void track(Player wearer) {
        Tag previous = tags.put(wearer.getUniqueId(), new Tag(wearer));
        if (previous != null) previous.remove();
    }

    static void tick() {
        tags.values().removeIf(tag -> {
            if (tag.wearer.isValid() && tag.wearer.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
                tag.update();
                return false;
            }
            tag.remove();
            return true;
        });
    }

    private static boolean needsTag(Player viewer, Player wearer) {
        return !viewer.equals(wearer)
                && Interactions.isRealPlayer(viewer)
                && wearer.getGameMode() != GameMode.SPECTATOR
                && viewer.canSee(wearer)
                && !seesInvisible(viewer, wearer);
    }

    /** Whether {@code viewer}'s client draws {@code wearer}, and so the real nametag, despite the invisibility. */
    private static boolean seesInvisible(Player viewer, Player wearer) {
        if (viewer.getGameMode() == GameMode.SPECTATOR) return true;
        Team team = viewer.getScoreboard().getEntryTeam(wearer.getName());
        return team != null && team.canSeeFriendlyInvisibles() && team.hasEntry(viewer.getName());
    }

    /** What the nametag says on {@code board}. Everyone who can see the wearer has the same values on their board. */
    private static Component text(Scoreboard board, String name) {
        Team team = board.getEntryTeam(name);
        Component text = Component.text(name, team != null && team.hasColor() ? team.color() : NamedTextColor.WHITE);
        Objective belowName = board.getObjective(DisplaySlot.BELOW_NAME);
        if (belowName == null) return text;
        Score score = belowName.getScore(name);
        if (!score.isScoreSet()) return text;
        return Component.empty().append(text).appendNewline()
                .append(Component.text(score.getScore() + " ", NamedTextColor.WHITE)).append(belowName.displayName());
    }

    private static final class Tag {
        private final Player wearer;
        private @Nullable TextDisplay display;
        private @Nullable Component shown;

        private Tag(Player wearer) {
            this.wearer = wearer;
        }

        private void update() {
            Location at = wearer.getLocation().add(0, wearer.getHeight() + ABOVE_HEAD, 0);
            if (display == null || !display.isValid() || !display.getWorld().equals(at.getWorld())) spawn(at);
            else display.teleport(TextDisplayBuilder.canonical(at));

            Player reader = null;
            for (Player viewer : at.getWorld().getPlayers()) {
                boolean needed = needsTag(viewer, wearer);
                if (needed) reader = viewer;
                if (needed == viewer.canSee(display)) continue;
                if (needed) viewer.showEntity(Heroes.getInstance(), display);
                else viewer.hideEntity(Heroes.getInstance(), display);
            }
            if (reader == null) return;
            Component text = text(reader.getScoreboard(), wearer.getName());
            if (text.equals(shown)) return;
            shown = text;
            display.text(text);
        }

        private void spawn(Location at) {
            remove();
            display = TextDisplayBuilder.create(at)
                    .billboard(Display.Billboard.CENTER)
                    .defaultBackground(true)
                    .seeThrough(true)
                    .teleportDuration(FOLLOW_TICKS)
                    .spawn();
            display.setVisibleByDefault(false);
        }

        private void remove() {
            if (display != null) display.remove();
            display = null;
            shown = null;
        }
    }
}
