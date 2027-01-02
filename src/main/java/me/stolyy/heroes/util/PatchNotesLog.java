package me.stolyy.heroes.util;

import me.stolyy.heroes.Heroes;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Appends live {@code /balance} mutations to {@code plugins/Heroes/patch-notes.yml} grouped under
 * {@code YYYY-MM-DD} headers, collapsing repeated same-day edits on the same key and dropping
 * reverted net-zero changes. Each line ends with who made the change: {@code (by Name)}, or every
 * name in order when several people edited the same key that day.
 */
public final class PatchNotesLog {
    private static final String ARROW = " -> ";
    private static final String BY = " (by ";

    private PatchNotesLog() {}

    /** One logged change. {@code editors} is empty on lines from before names were kept. */
    public record Entry(String date, String target, String path, String before, String now, List<String> editors) {}

    /** Every logged change, the newest day first. */
    public static List<Entry> entries() {
        File f = file();
        if (!f.exists()) return List.of();
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(f);
        List<Entry> entries = new ArrayList<>();
        for (String date : yaml.getKeys(false).stream().sorted(Comparator.reverseOrder()).toList()) {
            for (String line : yaml.getStringList(date).reversed()) {
                int pathStart = line.indexOf(' ') + 1;
                int pathEnd = line.indexOf(' ', pathStart);
                int arrow = line.indexOf(ARROW, pathEnd);
                if (pathStart == 0 || pathEnd < 0 || arrow < 0) {
                    throw new IllegalStateException("Unreadable line in patch-notes.yml under " + date + ": " + line);
                }
                List<String> editors = editorsOf(line, arrow);
                int end = editors.isEmpty() ? line.length() : line.lastIndexOf(BY);
                entries.add(new Entry(date, line.substring(0, pathStart - 1), line.substring(pathStart, pathEnd),
                        line.substring(pathEnd + 1, arrow), line.substring(arrow + ARROW.length(), end), editors));
            }
        }
        return entries;
    }

    private static File file() {
        return new File(Heroes.getInstance().getDataFolder(), "patch-notes.yml");
    }

    /** Records an applied {@code /balance} change by {@code editor} for today's date. */
    public static void record(String target, String path, String oldValue, String newValue, String editor) {
        if (oldValue.equalsIgnoreCase(newValue)) return;

        String today = LocalDate.now().toString();
        File f = file();
        YamlConfiguration yaml = f.exists() ? YamlConfiguration.loadConfiguration(f) : new YamlConfiguration();
        List<String> entries = new ArrayList<>(yaml.getStringList(today));

        String prefix = target + " " + path + " ";
        int existingIndex = -1;
        for (int i = 0; i < entries.size(); i++) {
            String line = entries.get(i);
            if (line.startsWith(prefix) && line.indexOf(ARROW, prefix.length()) >= 0) {
                existingIndex = i;
                break;
            }
        }

        if (existingIndex >= 0) {
            String existing = entries.get(existingIndex);
            int arrow = existing.indexOf(ARROW, prefix.length());
            String originalOld = existing.substring(prefix.length(), arrow);
            if (originalOld.equalsIgnoreCase(newValue)) {
                entries.remove(existingIndex);
            } else {
                entries.set(existingIndex, prefix + originalOld + ARROW + newValue
                        + by(editorsOf(existing, arrow), editor));
            }
        } else {
            entries.add(prefix + oldValue + ARROW + newValue + by(List.of(), editor));
        }

        yaml.set(today, entries.isEmpty() ? null : entries);
        try {
            yaml.save(f);
        } catch (IOException e) {
            throw new IllegalStateException("Could not save patch-notes.yml", e);
        }
    }

    /** The names already on a line, in order. A line written before names were kept has none. */
    private static List<String> editorsOf(String line, int arrow) {
        int by = line.lastIndexOf(BY);
        if (by < arrow || !line.endsWith(")")) return List.of();
        return List.of(line.substring(by + BY.length(), line.length() - 1).split(", "));
    }

    private static String by(List<String> earlier, String editor) {
        List<String> names = new ArrayList<>(earlier);
        if (!names.contains(editor)) names.add(editor);
        return BY + String.join(", ", names) + ")";
    }
}
