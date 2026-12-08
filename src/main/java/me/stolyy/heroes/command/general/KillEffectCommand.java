package me.stolyy.heroes.command.general;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.killeffect.KillEffects;
import me.stolyy.heroes.vfx.ui.gui.GUIManager;
import me.stolyy.heroes.vfx.ui.gui.KillEffectGUI;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /killeffect} - pick or preview the cosmetic effect that plays on your eliminations.
 * <ul>
 *   <li>{@code /killeffect} - opens the picker menu</li>
 *   <li>{@code /killeffect <effect>} - equips an unlocked effect; {@code /killeffect none} turns it off</li>
 *   <li>{@code /killeffect preview [effect] [air]} - previews an effect in front of you (lobby only)</li>
 *   <li>{@code /killeffect all [on|off]} - ops only: counts every effect as unlocked for testing, saved per player</li>
 * </ul>
 */
public class KillEffectCommand extends HeroesCommand {
    private static final String ALL = "all";

    public KillEffectCommand() {
        super("killeffect", "Pick the effect that plays on people you kill",
                "/killeffect [effect|none|preview [effect] [air]]", List.of("killeffects", "ke"));
    }

    @Override
    protected void execute(Player player, String[] args) {
        String current = KillEffects.selectedId(player);
        if (args.length == 0) {
            GUIManager.open(player, new KillEffectGUI(player));
            return;
        }
        String arg = args[0].toLowerCase(Locale.ROOT);
        if (arg.equals("preview")) {
            String id = args.length >= 2 && !args[1].equalsIgnoreCase("air") ? args[1] : current;
            if (id == null) id = "shatteredice";
            KillEffects.KillEffect effect = KillEffects.AUTO.equals(id) ? KillEffects.autoPick(player) : KillEffects.get(id);
            if (effect == null || !KillEffects.isVisibleTo(player, effect)) {
                player.sendMessage(GameConfigManager.getMessage("killeffect.unknown", Map.of("effect", id)));
                return;
            }
            boolean air = args[args.length - 1].equalsIgnoreCase("air");
            String hero = KillEffects.tryPreviewInFront(player, effect, air);
            if (hero != null) {
                player.sendActionBar(GameConfigManager.getMessage("kill-effects.preview.playing",
                        Map.of("effect", effect.displayName(), "hero", hero)));
            }
            return;
        }
        if (arg.equals(ALL) && player.isOp()) {
            boolean on = args.length >= 2
                    ? args[1].equalsIgnoreCase("on")
                    : !KillEffects.hasAllForTesting(player);
            if (args.length >= 2 && !on && !args[1].equalsIgnoreCase("off")) {
                player.sendMessage(GameConfigManager.getMessage("killeffect.all-usage"));
                return;
            }
            PlayerStatsManager.getStats(player).setAllKillEffects(on);
            player.sendMessage(GameConfigManager.getMessage(on ? "killeffect.all-on" : "killeffect.all-off"));
            return;
        }
        if (arg.equals("none") || arg.equals("off")) {
            KillEffects.select(player, null);
            player.sendMessage(GameConfigManager.getMessage("killeffect.off"));
            return;
        }
        KillEffects.KillEffect effect = KillEffects.get(arg);
        if (effect == null || !KillEffects.isVisibleTo(player, effect)) {
            List<String> visible = KillEffects.all().stream()
                    .filter(e -> KillEffects.isVisibleTo(player, e))
                    .map(KillEffects.KillEffect::id)
                    .toList();
            player.sendMessage(GameConfigManager.getMessage("killeffect.unknown-options",
                    Map.of("effect", arg, "options", String.join(", ", visible))));
            return;
        }
        if (!KillEffects.isUnlocked(player, effect)) {
            player.sendMessage(GameConfigManager.getMessage("kill-effects.locked",
                    Map.of("effect", effect.displayName(), "requirement", KillEffects.requirement(effect))));
            return;
        }
        KillEffects.select(player, effect.id());
        player.sendMessage(GameConfigManager.getMessage("killeffect.set", Map.of("effect", effect.displayName())));
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        List<String> visible = sender instanceof Player p
                ? KillEffects.all().stream().filter(e -> KillEffects.isVisibleTo(p, e)).map(KillEffects.KillEffect::id).toList()
                : List.copyOf(KillEffects.ids());
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(visible);
            out.add("none");
            out.add("preview");
            if (sender.isOp()) out.add(ALL);
        } else if (args.length == 2 && args[0].equalsIgnoreCase(ALL) && sender.isOp()) {
            out.add("on");
            out.add("off");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("preview")) {
            out.addAll(visible);
            out.add("air");
        } else if (args.length == 3 && args[0].equalsIgnoreCase("preview")) {
            out.add("air");
        }
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.startsWith(last));
        return out;
    }
}
