package com.jredis.core;
import java.util.*;
final class Entry {
    enum Type { STRING, LIST, HASH, SET, ZSET }
    final Type type;
    Object value;
    long expiresAt, accessed, frequency = 1, inserted;
    Entry(Type type, Object value, long sequence) { this.type = type; this.value = value; accessed = inserted = sequence; }
    @SuppressWarnings("unchecked") List<Key> list() { return (List<Key>)value; }
    @SuppressWarnings("unchecked") Map<Key, Key> hash() { return (Map<Key, Key>)value; }
    @SuppressWarnings("unchecked") Set<Key> set() { return (Set<Key>)value; }
    @SuppressWarnings("unchecked") Map<Key, Double> zset() { return (Map<Key, Double>)value; }
    Key string() { return (Key)value; }
    long payload() {
        return switch (type) {
            case STRING -> string().size();
            case LIST -> list().stream().mapToLong(Key::size).sum();
            case SET -> set().stream().mapToLong(Key::size).sum();
            case HASH -> hash().entrySet().stream().mapToLong(e -> (long)e.getKey().size() + e.getValue().size()).sum();
            case ZSET -> zset().keySet().stream().mapToLong(k -> k.size() + 8L).sum();
        };
    }
    boolean empty() { return type != Type.STRING && ((value instanceof Map<?,?> m) ? m.isEmpty() : ((Collection<?>)value).isEmpty()); }
}
