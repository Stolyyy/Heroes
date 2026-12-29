package me.stolyy.heroes.command.admin;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * {@code /addskin <hero> <rare|legendary> <name...>}: makes a skin out of what you're wearing, live, with no plugin
 * update. Put the new models in the resource pack, put the items on (helmet = the head, chest/legs/boots = the armor,
 * main hand = the weapon), and run it. The exact items are saved into the server's {@code heroes/<hero>.yml} as a new
 * skin, which joins the skin picker, gallery, museum and shard pools straight away. Anything you aren't wearing comes
 * from the hero's default skin, and every other model the hero uses (ability models, projectiles...) uses the default
 * skin's ({@code model_skin: default}).
 * <p>{@code /addskin remove <hero> <skin>} takes one back out (only skins made with this command).
 * Every write keeps a copy of the old file in {@code backups/addskin/}.
 */
public class AddSkinCommand extends HeroesCommand {
    public AddSkinCommand() {
        super("addskin", "Save what you're wearing as a new hero skin",
                "/addskin <hero> <rare|legendary> <name...>  |  /addskin remove <hero> <skin>",
                List.of(), "heroes.addskin", true);
    }

    @Override
    protected void execute(Player player, String[] args) {
        if (args.length >= 3 && args[0].equalsIgnoreCase("remove")) {
            remove(player, HeroConfig.resolve(args[1]), args[2].toLowerCase(Locale.ROOT));
            return;
        }
        if (args.length < 3) {
            sendUsage(player);
            return;
        }
        String hero = HeroConfig.resolve(args[0]);
        if (!HeroConfig.exists(hero) || hero.equals("default")) {
            fail(player, "No hero called '" + args[0] + "'.");
            return;
        }
        String rarity = args[1].toLowerCase(Locale.ROOT);
        if (!rarity.equals("rare") && !rarity.equals("legendary")) {
            fail(player, "Rarity must be rare or legendary.");
            return;
        }
        String name = String.join(" ", Arrays.copyOfRange(args, 2, args.length)).trim();
        String base = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty()) {
            fail(player, "Give the skin a name with some letters or numbers in it.");
            return;
        }
        YamlConfiguration live = HeroConfig.getConfig(hero);
        String id = base;
        for (int n = 2; live.isConfigurationSection("skins." + id); n++) id = base + "_" + n;

        PlayerInventory inv = player.getInventory();
        ItemStack head = one(inv.getHelmet()), chest = one(inv.getChestplate()), legs = one(inv.getLeggings()),
                boots = one(inv.getBoots()), hand = one(inv.getItemInMainHand());
        if (head == null && chest == null && legs == null && boots == null && hand == null) {
            fail(player, "You're not wearing or holding anything to save.");
            return;
        }

        // the new skin's entry, built on its own and then slotted into the file as text (keeps the file's comments)
        YamlConfiguration entry = new YamlConfiguration();
        ConfigurationSection s = entry.createSection(id);
        s.set("name", name);
        s.set("rarity", rarity);
        s.set("model_skin", "default"); // every model it doesn't bring itself: the default skin's
        s.set("added_by_command", true);
        if (head != null) s.set("head.item", head);
        ConfigurationSection defaults = live.getConfigurationSection("skins.default");
        ConfigurationSection defArmor = defaults != null ? defaults.getConfigurationSection("armor") : null;
        String[] pieces = {"chest", "legs", "boots"};
        ItemStack[] worn = {chest, legs, boots};
        for (int i = 0; i < pieces.length; i++) {
            if (worn[i] != null) s.set("armor." + pieces[i] + ".item", worn[i]);
            else if (defArmor != null && defArmor.contains(pieces[i])) copy(defArmor, pieces[i], s, "armor." + pieces[i]);
        }
        if (hand != null) {
            ConfigurationSection defHand = defaults != null ? defaults.getConfigurationSection("hand") : null;
            if (defHand != null) copy(defaults, "hand", s, "hand"); // keeps the hero's weapon material (bows)
            s.set("hand.item", hand);
        }

        try {
            new HeroSkin(id, s); // the same checks the plugin runs on load
        } catch (RuntimeException e) {
            fail(player, "That skin wouldn't load: " + e.getMessage());
            return;
        }

        File file = HeroConfig.getFile(hero);
        try {
            List<String> lines = new ArrayList<>(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
            int skins = -1;
            for (int i = 0; i < lines.size(); i++) if (lines.get(i).matches("skins:\\s*(#.*)?")) { skins = i; break; }
            List<String> block = new ArrayList<>();
            for (String l : entry.saveToString().split("\\r?\\n")) if (!l.isEmpty()) block.add("  " + l);
            if (skins < 0) { // no skins section yet
                lines.add("");
                lines.add("skins:");
                lines.addAll(block);
            } else {
                int end = skins + 1;
                while (end < lines.size() && (lines.get(end).isEmpty() || Character.isWhitespace(lines.get(end).charAt(0)))) end++;
                while (end > skins + 1 && lines.get(end - 1).isBlank()) end--; // after the last skin, before the gap
                lines.addAll(end, block);
            }
            String text = String.join("\n", lines) + "\n";
            YamlConfiguration check = new YamlConfiguration();
            check.loadFromString(text); // never write a file that won't parse
            if (!check.isConfigurationSection("skins." + id)) throw new IOException("the new skin didn't land under skins:");
            backup(file, hero);
            Files.writeString(file.toPath(), text, StandardCharsets.UTF_8);
        } catch (Exception e) {
            fail(player, "Couldn't save the skin: " + e.getMessage());
            return;
        }
        HeroConfig.reload(hero);
        player.sendMessage(Component.text("Added " + rarity + " skin '" + name + "' (" + id + ") to "
                + HeroConfig.formatName(hero) + ".", NamedTextColor.GREEN));
        List<String> took = new ArrayList<>();
        if (head != null) took.add("head");
        if (chest != null) took.add("chest");
        if (legs != null) took.add("legs");
        if (boots != null) took.add("boots");
        if (hand != null) took.add("weapon");
        player.sendMessage(Component.text("Saved: " + String.join(", ", took)
                + ". The rest is the default skin's. It's in the skin picker and shard pools now.", NamedTextColor.GRAY));
        player.sendMessage(Component.text("Wear it in games: /skin " + HeroConfig.commandName(hero) + " " + id
                + " (or shift + right-click it in the skin menu; /skin preview clear to stop)"
                + "   Undo: /addskin remove " + HeroConfig.commandName(hero) + " " + id, NamedTextColor.GRAY));
    }

    private void remove(Player player, String hero, String id) {
        YamlConfiguration live = HeroConfig.getConfig(hero);
        if (live == null || !live.isConfigurationSection("skins." + id)) {
            fail(player, "No skin '" + id + "' on " + HeroConfig.formatName(hero) + ".");
            return;
        }
        if (!live.getBoolean("skins." + id + ".added_by_command", false)) {
            fail(player, "'" + id + "' wasn't made with /addskin - edit heroes/" + hero + ".yml to remove it.");
            return;
        }
        File file = HeroConfig.getFile(hero);
        try {
            List<String> lines = new ArrayList<>(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
            int at = lines.indexOf("  " + id + ":");
            if (at < 0) throw new IOException("couldn't find '  " + id + ":' in the file");
            int end = at + 1;
            while (end < lines.size() && (lines.get(end).isBlank() || lines.get(end).startsWith("   "))) end++;
            while (end > at + 1 && lines.get(end - 1).isBlank()) end--;
            lines.subList(at, end).clear();
            String text = String.join("\n", lines) + "\n";
            new YamlConfiguration().loadFromString(text);
            backup(file, hero);
            Files.writeString(file.toPath(), text, StandardCharsets.UTF_8);
        } catch (Exception e) {
            fail(player, "Couldn't remove it: " + e.getMessage());
            return;
        }
        HeroConfig.reload(hero);
        player.sendMessage(Component.text("Removed skin '" + id + "' from " + HeroConfig.formatName(hero)
                + ". (Players who owned it go back to default.)", NamedTextColor.GREEN));
    }

    /** A copy of the item, one of it, or null for nothing. */
    private static ItemStack one(ItemStack item) {
        if (item == null || item.getType().isAir()) return null;
        ItemStack c = item.clone();
        c.setAmount(1);
        return c;
    }

    /** Copies {@code from.key} (a value or a whole section) to {@code to.path}. */
    private static void copy(ConfigurationSection from, String key, ConfigurationSection to, String path) {
        if (from.isConfigurationSection(key)) {
            ConfigurationSection src = from.getConfigurationSection(key);
            for (String k : src.getKeys(false)) copy(src, k, to, path + "." + k);
        } else {
            to.set(path, from.get(key));
        }
    }

    private static void backup(File file, String hero) throws IOException {
        File dir = new File(Heroes.getInstance().getDataFolder(), "backups/addskin");
        dir.mkdirs();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
        Files.copy(file.toPath(), new File(dir, hero + "-" + stamp + ".yml").toPath());
    }

    private static void fail(Player player, String msg) {
        player.sendMessage(Component.text(msg, NamedTextColor.RED));
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        List<String> heroes = HeroConfig.getAvailableNames().stream().filter(h -> !h.equals("default")).map(HeroConfig::commandName).sorted().toList();
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> out;
        if (args.length == 1) {
            out = new ArrayList<>(heroes);
            out.add("remove");
        } else if (args.length == 2) {
            out = args[0].equalsIgnoreCase("remove") ? heroes : List.of("rare", "legendary");
        } else if (args.length == 3 && args[0].equalsIgnoreCase("remove")) {
            out = new ArrayList<>();
            YamlConfiguration c = HeroConfig.getConfig(HeroConfig.resolve(args[1]));
            ConfigurationSection skins = c != null ? c.getConfigurationSection("skins") : null;
            if (skins != null) for (String k : skins.getKeys(false)) if (skins.getBoolean(k + ".added_by_command")) out.add(k);
        } else if (args.length == 3) {
            out = List.of("<name>");
        } else {
            out = List.of();
        }
        return out.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(last)).toList();
    }
}
