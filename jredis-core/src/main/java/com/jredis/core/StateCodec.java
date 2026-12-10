package com.jredis.core;

import java.io.*;
import java.util.*;

/** Explicit versioned format; never uses Java object deserialization. */
final class StateCodec {
    private static final int MAGIC = 0x4a524431;
    static byte[] encode(List<Map<Key, Entry>> databases) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(MAGIC); out.writeInt(1); out.writeInt(databases.size());
        for (Map<Key, Entry> db : databases) {
            out.writeInt(db.size());
            for (var kv : db.entrySet()) {
                write(out, kv.getKey()); Entry e = kv.getValue();
                out.writeByte(e.type.ordinal()); out.writeLong(e.expiresAt);
                out.writeLong(e.accessed); out.writeLong(e.frequency); out.writeLong(e.inserted);
                switch (e.type) {
                    case STRING -> write(out, e.string());
                    case LIST -> { out.writeInt(e.list().size()); for (Key k : e.list()) write(out, k); }
                    case SET -> { out.writeInt(e.set().size()); for (Key k : e.set()) write(out, k); }
                    case HASH -> { out.writeInt(e.hash().size()); for (var h : e.hash().entrySet()) { write(out, h.getKey()); write(out, h.getValue()); } }
                    case ZSET -> { out.writeInt(e.zset().size()); for (var z : e.zset().entrySet()) { write(out, z.getKey()); out.writeDouble(z.getValue()); } }
                }
            }
        }
        return bytes.toByteArray();
    }
    private static void write(DataOutputStream out, Key key) throws IOException { out.writeInt(key.size()); out.write(key.bytes()); }
    private static int count(DataInputStream in) throws IOException {
        int count = in.readInt(); if (count < 0 || count > in.available()) throw new IOException("invalid state length"); return count;
    }
    private static Key read(DataInputStream in) throws IOException { return new Key(in.readNBytes(count(in))); }
    static List<Map<Key, Entry>> decode(byte[] image, long now) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(image));
        if (in.readInt() != MAGIC || in.readInt() != 1 || in.readInt() != 16) throw new IOException("unsupported state format");
        List<Map<Key, Entry>> databases = new ArrayList<>();
        for (int d = 0; d < 16; d++) {
            Map<Key, Entry> db = new HashMap<>(); databases.add(db);
            int n = count(in);
            for (int i = 0; i < n; i++) {
                Key key = read(in); int t = in.readUnsignedByte();
                if (t >= Entry.Type.values().length) throw new IOException("invalid value type");
                Entry.Type type = Entry.Type.values()[t];
                long expiry = in.readLong(), accessed = in.readLong(), frequency = in.readLong(), inserted = in.readLong();
                Object value;
                if (type == Entry.Type.STRING) value = read(in);
                else {
                    int size = count(in);
                    switch (type) {
                        case LIST -> { List<Key> list = new ArrayList<>(); for (int j = 0; j < size; j++) list.add(read(in)); value = list; }
                        case SET -> { Set<Key> set = new HashSet<>(); for (int j = 0; j < size; j++) set.add(read(in)); value = set; }
                        case HASH -> { Map<Key, Key> map = new HashMap<>(); for (int j = 0; j < size; j++) map.put(read(in), read(in)); value = map; }
                        case ZSET -> { Map<Key, Double> map = new HashMap<>(); for (int j = 0; j < size; j++) { Key member = read(in); double score = in.readDouble(); if (Double.isNaN(score)) throw new IOException("NaN score"); map.put(member, score); } value = map; }
                        default -> throw new IOException("invalid type");
                    }
                }
                Entry e = new Entry(type, value, inserted); e.expiresAt = expiry; e.accessed = accessed; e.frequency = frequency;
                if (expiry == 0 || expiry > now) db.put(key, e);
            }
        }
        if (in.available() != 0) throw new IOException("trailing state bytes");
        return databases;
    }
}
