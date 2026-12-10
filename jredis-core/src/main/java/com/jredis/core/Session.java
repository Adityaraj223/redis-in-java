package com.jredis.core;
import java.util.*;
import java.util.function.Consumer;
public final class Session {
    public int database;
    public boolean authenticated;
    public boolean readOnly;
    boolean multi, dirty;
    final List<List<byte[]>> queued = new ArrayList<>();
    final Map<Engine.WatchedKey, Long> watched = new HashMap<>();
    final Set<Key> channels = new HashSet<>(), patterns = new HashSet<>();
    public Consumer<Object> push = ignored -> {};
    public int subscriptions() { return channels.size() + patterns.size(); }
}
