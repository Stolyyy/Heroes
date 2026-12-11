package me.stolyy.heroes.game.map;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Strips non-vanilla namespaced game rules (e.g. {@code axiom:*}) from a copied world's
 * {@code level.dat} before Paper loads it, preventing {@code Unknown registry key in
 * ResourceKey[minecraft:root / minecraft:game_rule]} console spam on map creation.
 */
final class LevelDatCleaner {
    private static final byte TAG_END = 0;
    private static final byte TAG_BYTE = 1;
    private static final byte TAG_SHORT = 2;
    private static final byte TAG_INT = 3;
    private static final byte TAG_LONG = 4;
    private static final byte TAG_FLOAT = 5;
    private static final byte TAG_DOUBLE = 6;
    private static final byte TAG_BYTE_ARRAY = 7;
    private static final byte TAG_STRING = 8;
    private static final byte TAG_LIST = 9;
    private static final byte TAG_COMPOUND = 10;
    private static final byte TAG_INT_ARRAY = 11;
    private static final byte TAG_LONG_ARRAY = 12;

    private record Tag(byte type, Object value) {}
    private record NbtList(byte elementType, List<Object> elements) {}

    private LevelDatCleaner() {}

    /**
     * Removes any namespaced non-{@code minecraft:} entries from {@code Data.game_rules} and
     * {@code Data.GameRules} inside {@code levelDat}. Returns the number of entries stripped.
     */
    static int stripForeignGameRules(File levelDat) throws IOException {
        if (!levelDat.isFile()) return 0;

        String rootName;
        Map<String, Tag> root;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(new FileInputStream(levelDat))))) {
            byte rootType = in.readByte();
            if (rootType != TAG_COMPOUND) return 0;
            rootName = in.readUTF();
            root = readCompound(in);
        }

        Tag dataTag = root.get("Data");
        if (dataTag == null || dataTag.type() != TAG_COMPOUND) return 0;
        @SuppressWarnings("unchecked")
        Map<String, Tag> data = (Map<String, Tag>) dataTag.value();

        int removed = stripCompound(data.get("game_rules")) + stripCompound(data.get("GameRules"));
        if (removed == 0) return 0;

        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                new GZIPOutputStream(new FileOutputStream(levelDat))))) {
            out.writeByte(TAG_COMPOUND);
            out.writeUTF(rootName);
            writeCompound(out, root);
        }
        return removed;
    }

    private static int stripCompound(Tag rulesTag) {
        if (rulesTag == null || rulesTag.type() != TAG_COMPOUND) return 0;
        @SuppressWarnings("unchecked")
        Map<String, Tag> rules = (Map<String, Tag>) rulesTag.value();
        int removed = 0;
        Iterator<String> it = rules.keySet().iterator();
        while (it.hasNext()) {
            String key = it.next();
            int colon = key.indexOf(':');
            if (colon >= 0 && !key.startsWith("minecraft:")) {
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    private static Map<String, Tag> readCompound(DataInputStream in) throws IOException {
        Map<String, Tag> map = new LinkedHashMap<>();
        while (true) {
            byte type = in.readByte();
            if (type == TAG_END) return map;
            String name = in.readUTF();
            map.put(name, new Tag(type, readPayload(in, type)));
        }
    }

    private static Object readPayload(DataInputStream in, byte type) throws IOException {
        return switch (type) {
            case TAG_BYTE -> in.readByte();
            case TAG_SHORT -> in.readShort();
            case TAG_INT -> in.readInt();
            case TAG_LONG -> in.readLong();
            case TAG_FLOAT -> in.readFloat();
            case TAG_DOUBLE -> in.readDouble();
            case TAG_BYTE_ARRAY -> {
                int len = in.readInt();
                byte[] arr = new byte[len];
                in.readFully(arr);
                yield arr;
            }
            case TAG_STRING -> in.readUTF();
            case TAG_LIST -> {
                byte elemType = in.readByte();
                int len = in.readInt();
                List<Object> list = new ArrayList<>(Math.max(0, len));
                for (int i = 0; i < len; i++) {
                    list.add(readPayload(in, elemType));
                }
                yield new NbtList(elemType, list);
            }
            case TAG_COMPOUND -> readCompound(in);
            case TAG_INT_ARRAY -> {
                int len = in.readInt();
                int[] arr = new int[len];
                for (int i = 0; i < len; i++) arr[i] = in.readInt();
                yield arr;
            }
            case TAG_LONG_ARRAY -> {
                int len = in.readInt();
                long[] arr = new long[len];
                for (int i = 0; i < len; i++) arr[i] = in.readLong();
                yield arr;
            }
            default -> throw new IOException("Unknown NBT tag type: " + type);
        };
    }

    private static void writeCompound(DataOutputStream out, Map<String, Tag> map) throws IOException {
        for (Map.Entry<String, Tag> entry : map.entrySet()) {
            out.writeByte(entry.getValue().type());
            out.writeUTF(entry.getKey());
            writePayload(out, entry.getValue().type(), entry.getValue().value());
        }
        out.writeByte(TAG_END);
    }

    @SuppressWarnings("unchecked")
    private static void writePayload(DataOutputStream out, byte type, Object value) throws IOException {
        switch (type) {
            case TAG_BYTE -> out.writeByte((Byte) value);
            case TAG_SHORT -> out.writeShort((Short) value);
            case TAG_INT -> out.writeInt((Integer) value);
            case TAG_LONG -> out.writeLong((Long) value);
            case TAG_FLOAT -> out.writeFloat((Float) value);
            case TAG_DOUBLE -> out.writeDouble((Double) value);
            case TAG_BYTE_ARRAY -> {
                byte[] arr = (byte[]) value;
                out.writeInt(arr.length);
                out.write(arr);
            }
            case TAG_STRING -> out.writeUTF((String) value);
            case TAG_LIST -> {
                NbtList list = (NbtList) value;
                out.writeByte(list.elementType());
                out.writeInt(list.elements().size());
                for (Object elem : list.elements()) {
                    writePayload(out, list.elementType(), elem);
                }
            }
            case TAG_COMPOUND -> writeCompound(out, (Map<String, Tag>) value);
            case TAG_INT_ARRAY -> {
                int[] arr = (int[]) value;
                out.writeInt(arr.length);
                for (int v : arr) out.writeInt(v);
            }
            case TAG_LONG_ARRAY -> {
                long[] arr = (long[]) value;
                out.writeInt(arr.length);
                for (long v : arr) out.writeLong(v);
            }
            default -> throw new IOException("Unknown NBT tag type: " + type);
        }
    }
}
