package me.stolyy.heroes.command.general;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.vfx.killeffect.KillEffects;
import me.stolyy.heroes.vfx.ui.gui.GUIManager;
import me.stolyy.heroes.vfx.ui.gui.KillEffectGUI;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /killeffect} - pick or preview the cosmetic effect that plays on your eliminations.
 * <ul>
 *   <li>{@code /killeffect} - opens the picker menu</li>
 *   <li>{@code /killeffect <effect>} - equips an unlocked effect; {@code /killeffect none} turns it off</li>
 *   <li>{@code /killeffect preview [effect] [air]} - previews an effect in front of you (lobby only)</li>
 * </ul>
 */
public class KillEffectCommand extends HeroesCommand {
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
            if (id == null) id = "freeze";
            KillEffects.KillEffect effect = KillEffects.get(id);
            if (effect == null || !KillEffects.isVisibleTo(player, effect)) {
                player.sendMessage(Component.text("No kill effect called '" + id + "'.", NamedTextColor.RED));
                return;
            }
            boolean air = args[args.length - 1].equalsIgnoreCase("air");
            String hero = KillEffects.tryPreviewInFront(player, effect, air);
            if (hero != null) {
                player.sendActionBar(Component.text(effect.displayName() + " on " + hero, NamedTextColor.GRAY));
            }
            return;
        }
        if (arg.equals("none") || arg.equals("off")) {
            KillEffects.select(player, null);
            player.sendMessage(Component.text("Kill effect turned off.", NamedTextColor.GRAY));
            return;
        }
        KillEffects.KillEffect effect = KillEffects.get(arg);
        if (effect == null || !KillEffects.isVisibleTo(player, effect)) {
            List<String> visible = KillEffects.all().stream()
                    .filter(e -> KillEffects.isVisibleTo(player, e))
                    .map(KillEffects.KillEffect::id)
                    .toList();
            player.sendMessage(Component.text("No kill effect called '" + arg + "'. Options: "
                    + String.join(", ", visible) + ", none", NamedTextColor.RED));
            return;
        }
        if (!KillEffects.isUnlocked(player, effect)) {
            player.sendMessage(Component.text(effect.displayName() + " unlocks at "
                    + KillEffects.requirement(effect) + ".", NamedTextColor.RED));
            return;
        }
        KillEffects.select(player, effect.id());
        player.sendMessage(Component.text("Kill effect set to ", NamedTextColor.GRAY)
                .append(Component.text(effect.displayName(), NamedTextColor.AQUA)));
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
