package com.jredis.core;

import com.jredis.protocol.Resp;
import java.io.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;

/** Single command execution lock; socket I/O never takes place inside this engine. */
public final class Engine implements Database, AutoCloseable {
    public enum Eviction { NOEVICTION, LRU, LFU, RANDOM, TTL, FIFO }
    @FunctionalInterface public interface Committer { void commit(byte[] image) throws IOException; }
    public record WatchedKey(int database, Key key) {}
    private record Expiry(long at, int db, Key key, Entry entry) implements Comparable<Expiry> {
        public int compareTo(Expiry e) { return Long.compare(at, e.at); }
    }
    final List<Map<Key, Entry>> databases = new ArrayList<>();
    final Map<String, Command> commands = new TreeMap<>();
    private final PriorityQueue<Expiry> expirations = new PriorityQueue<>();
    private final Map<WatchedKey, Long> versions = new HashMap<>();
    private final Map<WatchedKey, Integer> watchers = new HashMap<>();
    final Set<Session> subscribers = new HashSet<>();
    private final Clock clock;
    private final long started;
    private final ScheduledExecutorService cleaner;
    private long sequence, revision;
    public long hits, misses, expired, evicted, totalCommands;
    private long maxPayload;
    private final Eviction eviction;
    private Committer committer;
    private boolean persistenceFailed;
    public Engine() { this(Clock.systemUTC(), 64L * 1024 * 1024, Eviction.NOEVICTION, true); }
    public Engine(Clock clock, long maxPayload, Eviction eviction, boolean activeExpiration) {
        this.clock = clock; this.maxPayload = maxPayload; this.eviction = eviction; started = clock.millis();
        for (int i = 0; i < 16; i++) databases.add(new HashMap<>());
        StringCommands.register(this); KeyCommands.register(this); CollectionCommands.register(this);
        ServerCommands.register(this); PubSubCommands.register(this);
        cleaner = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "jredis-expiration"); t.setDaemon(true); return t; });
        if (activeExpiration) cleaner.scheduleWithFixedDelay(this::expireDue, 25, 25, TimeUnit.MILLISECONDS);
    }
    public synchronized void setCommitter(Committer value) { committer = value; }
    public synchronized boolean inTransaction(Session s) { return s.multi; }
    public boolean isNoReply(Object response) { return response == PubSubCommands.NoReply.INSTANCE; }
    void register(String name, int min, int max, boolean write, Command.Handler handler) {
        commands.put(name, new Command(name, min, max, write, handler));
    }
    public Set<String> commandNames() { return Collections.unmodifiableSet(commands.keySet()); }
    public long now() { return clock.millis(); }
    Map<Key, Entry> db(Session s) { return databases.get(s.database); }
    void touch(int database, Key key) {
        revision++;
        WatchedKey watched = new WatchedKey(database, key);
        if (versions.containsKey(watched)) versions.put(watched, revision);
    }
    Entry get(Session s, Key key) {
        Entry e = db(s).get(key);
        if (e != null && e.expiresAt != 0 && e.expiresAt <= now()) {
            db(s).remove(key); touch(s.database, key); expired++; e = null;
        }
        if (e == null) misses++;
        else { hits++; e.accessed = ++sequence; if (e.frequency < Long.MAX_VALUE) e.frequency++; }
        return e;
    }
    Entry typed(Session s, Key key, Entry.Type type) {
        Entry e = get(s, key);
        if (e != null && e.type != type) throw DbException.wrongType();
        return e;
    }
    Entry create(Session s, Key key, Entry.Type type, Object value) {
        Entry e = new Entry(type, value, ++sequence); db(s).put(key, e); touch(s.database, key); return e;
    }
    void changed(Session s, Key key, Entry e) { if (e.empty()) db(s).remove(key); touch(s.database, key); }
    void deadline(Session s, Key key, Entry e, long at) {
        e.expiresAt = at;
        if (at != 0) expirations.add(new Expiry(at, s.database, key, e));
        touch(s.database, key);
        if (at != 0 && at <= now()) { db(s).remove(key); expired++; }
        compactExpiryQueue();
    }
    private void compactExpiryQueue() {
        int size = databases.stream().mapToInt(Map::size).sum();
        if (expirations.size() > size * 2L + 1024) rebuildExpirations();
    }
    private void rebuildExpirations() {
        expirations.clear();
        for (int d = 0; d < databases.size(); d++)
            for (var kv : databases.get(d).entrySet())
                if (kv.getValue().expiresAt != 0) expirations.add(new Expiry(kv.getValue().expiresAt, d, kv.getKey(), kv.getValue()));
    }
    public synchronized void expireDue() {
        while (!expirations.isEmpty() && expirations.peek().at <= now()) {
            Expiry x = expirations.poll();
            Entry current = databases.get(x.db).get(x.key);
            if (current == x.entry && current.expiresAt == x.at) {
                databases.get(x.db).remove(x.key); touch(x.db, x.key); expired++;
            }
        }
    }
    public synchronized long payloadBytes() {
        return databases.stream().flatMap(m -> m.entrySet().stream()).mapToLong(e -> e.getKey().size() + e.getValue().payload()).sum();
    }
    private void enforceLimit() {
        if (maxPayload <= 0) return;
        while (payloadBytes() > maxPayload) {
            if (eviction == Eviction.NOEVICTION) throw new DbException("OOM command exceeds configured payload limit");
            int chosenDb = -1; Key chosen = null; long best = Long.MAX_VALUE;
            for (int d = 0; d < databases.size(); d++) for (var kv : databases.get(d).entrySet()) {
                Entry e = kv.getValue();
                if (eviction == Eviction.TTL && e.expiresAt == 0) continue;
                long score = switch (eviction) {
                    case LRU -> e.accessed; case LFU -> e.frequency; case FIFO -> e.inserted;
                    case TTL -> e.expiresAt; case RANDOM -> ThreadLocalRandom.current().nextLong(); default -> 0;
                };
                if (chosen == null || score < best) { best = score; chosen = kv.getKey(); chosenDb = d; }
            }
            if (chosen == null) throw new DbException("OOM no keys eligible for eviction");
            databases.get(chosenDb).remove(chosen); touch(chosenDb, chosen); evicted++;
        }
    }
    @Override public synchronized Object execute(Session s, List<byte[]> request) {
        expireDue();
        totalCommands++;
        try {
            if (request.isEmpty()) throw new DbException("ERR empty command");
            String name = Resp.text(request.getFirst()).toUpperCase(Locale.ROOT);
            List<byte[]> a = request.subList(1, request.size());
            if (s.subscriptions() > 0 && !Set.of("SUBSCRIBE", "UNSUBSCRIBE", "PSUBSCRIBE", "PUNSUBSCRIBE", "PING", "QUIT").contains(name))
                throw new DbException("ERR command not allowed in subscribed mode");
            if (Set.of("MULTI", "EXEC", "DISCARD", "WATCH", "UNWATCH").contains(name)) return transaction(s, name, a);
            Command c = commands.get(name);
            if (c == null) throw new DbException("ERR unknown command '" + name + "'");
            c.validate(a);
            if (s.readOnly && c.write()) throw new DbException("NOPERM read-only user cannot execute writes");
            if (s.readOnly && name.equals("PUBLISH")) throw new DbException("NOPERM read-only user cannot publish");
            if (s.subscriptions() > 0 && !Set.of("SUBSCRIBE", "UNSUBSCRIBE", "PSUBSCRIBE", "PUNSUBSCRIBE", "PING", "QUIT").contains(name))
                throw new DbException("ERR only (P)SUBSCRIBE / (P)UNSUBSCRIBE / PING / QUIT allowed in subscribed mode");
            if (s.multi) {
                if (name.contains("SUBSCRIBE") || name.equals("PUBLISH")) throw new DbException("ERR Pub/Sub commands are not supported inside MULTI");
                if (s.queued.size() >= 1024) throw new DbException("ERR transaction queue limit exceeded");
                long queuedBytes = s.queued.stream().flatMap(List::stream).mapToLong(b -> b.length).sum();
                if (queuedBytes + request.stream().mapToLong(b -> b.length).sum() > 4 * 1024 * 1024)
                    throw new DbException("ERR transaction byte limit exceeded");
                s.queued.add(request.stream().map(byte[]::clone).toList()); return new Resp.Simple("QUEUED");
            }
            return run(s, c, a);
        } catch (DbException e) {
            if (s.multi) s.dirty = true;
            return new Resp.Error(e.getMessage());
        }
    }
    private Object run(Session s, Command c, List<byte[]> a) {
        if (c.write() && persistenceFailed) throw new DbException("MISCONF persistence failed; restart after repairing storage");
        byte[] before = null;
        Map<WatchedKey, Long> oldVersions = null;
        long oldRevision = revision, oldEvicted = evicted;
        try {
            // Full-state undo provides atomic OOM rejection and durable write failure rollback.
            if (c.write()) { before = snapshot(); oldVersions = new HashMap<>(versions); }
            Object result = c.handler().apply(this, s, a);
            if (c.write()) {
                enforceLimit();
                if (committer != null && revision != oldRevision) committer.commit(snapshot());
            }
            return result;
        } catch (IOException | DbException e) {
            if (before != null) {
                try { restoreState(before, Long.MIN_VALUE); versions.clear(); versions.putAll(oldVersions); revision = oldRevision; evicted = oldEvicted; }
                catch (IOException impossible) { throw new IllegalStateException(impossible); }
            }
            if (e instanceof IOException) { persistenceFailed = true; throw new DbException("MISCONF persistence write failed"); }
            throw (DbException)e;
        }
    }
    private Object transaction(Session s, String name, List<byte[]> a) {
        if (!name.equals("WATCH") && !a.isEmpty()) throw new DbException("ERR wrong number of arguments");
        switch (name) {
            case "MULTI":
                if (s.multi) throw new DbException("ERR MULTI calls can not be nested");
                s.multi = true; s.dirty = false; return Resp.OK;
            case "DISCARD":
                if (!s.multi) throw new DbException("ERR DISCARD without MULTI");
                reset(s); return Resp.OK;
            case "UNWATCH": releaseWatches(s); return Resp.OK;
            case "WATCH":
                if (a.isEmpty()) throw new DbException("ERR wrong number of arguments");
                if (s.multi) throw new DbException("ERR WATCH inside MULTI is not allowed");
                for (byte[] b : a) {
                    Key k = new Key(b); get(s, k);
                    WatchedKey w = new WatchedKey(s.database, k);
                    if (!s.watched.containsKey(w)) { watchers.merge(w, 1, Integer::sum); versions.putIfAbsent(w, revision); s.watched.put(w, versions.get(w)); }
                }
                return Resp.OK;
            case "EXEC":
                if (!s.multi) throw new DbException("ERR EXEC without MULTI");
                expireDue();
                if (s.dirty) { reset(s); throw new DbException("EXECABORT Transaction discarded because of previous errors"); }
                if (s.watched.entrySet().stream().anyMatch(e -> !Objects.equals(versions.get(e.getKey()), e.getValue()))) { reset(s); return Resp.NullArray.INSTANCE; }
                List<List<byte[]>> queue = new ArrayList<>(s.queued);
                reset(s);
                return executeTransaction(s, queue);
            default: throw new AssertionError(name);
        }
    }
    private Object executeTransaction(Session s, List<List<byte[]>> queue) {
        byte[] before;
        try { before = snapshot(); } catch (IOException e) { throw new DbException("ERR cannot create transaction undo image"); }
        Committer durable = committer;
        Map<WatchedKey, Long> oldVersions = new HashMap<>(versions);
        long oldRevision = revision;
        try {
            committer = null;
            List<Object> results = new ArrayList<>();
            // Outer synchronized execute holds the lock; one durable frame represents the entire EXEC.
            for (List<byte[]> request : queue) results.add(execute(s, request));
            if (durable != null && oldRevision != revision) durable.commit(snapshot());
            return results;
        } catch (IOException e) {
            try { restoreState(before, Long.MIN_VALUE); versions.clear(); versions.putAll(oldVersions); revision = oldRevision; }
            catch (IOException impossible) { throw new IllegalStateException(impossible); }
            persistenceFailed = true;
            throw new DbException("MISCONF transaction persistence failed");
        } finally { committer = durable; }
    }
    private void releaseWatches(Session s) {
        for (WatchedKey w : s.watched.keySet()) {
            int count = watchers.get(w) - 1;
            if (count == 0) { watchers.remove(w); versions.remove(w); } else watchers.put(w, count);
        }
        s.watched.clear();
    }
    private void reset(Session s) { s.multi = false; s.dirty = false; s.queued.clear(); releaseWatches(s); }
    public synchronized void disconnect(Session s) { reset(s); subscribers.remove(s); s.channels.clear(); s.patterns.clear(); }
    public synchronized String info() {
        expireDue();
        long heap = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        return "# Server\r\njredis_version:1.0.0\r\nuptime_in_seconds:" + (now() - started) / 1000 +
            "\r\n# Memory\r\nstored_payload_bytes:" + payloadBytes() + "\r\njvm_heap_used_bytes:" + heap +
            "\r\nmax_payload_bytes:" + maxPayload + "\r\neviction_policy:" + eviction +
            "\r\n# Stats\r\ntotal_commands_processed:" + totalCommands + "\r\nkeyspace_hits:" + hits +
            "\r\nkeyspace_misses:" + misses + "\r\nexpired_keys:" + expired + "\r\nevicted_keys:" + evicted +
            "\r\npersistence_healthy:" + !persistenceFailed + "\r\n# Keyspace\r\nkeys:" + databases.stream().mapToLong(Map::size).sum() + "\r\n";
    }
    static long integer(byte[] b) {
        try { String s = Resp.text(b); if (!s.matches("-?(0|[1-9][0-9]*)")) throw new NumberFormatException(); return Long.parseLong(s); }
        catch (NumberFormatException e) { throw new DbException("ERR value is not an integer or out of range"); }
    }
    static long add(long a, long b) { try { return Math.addExact(a, b); } catch (ArithmeticException e) { throw new DbException("ERR increment or decrement would overflow"); } }
    static Key key(List<byte[]> a, int i) { return new Key(a.get(i)); }
    static List<Object> bulk(Collection<Key> keys) { List<Object> result = new ArrayList<>(); for (Key k : keys) result.add(k.bytes()); return result; }
    static boolean glob(byte[] pattern, byte[] value) {
        // Byte-oriented glob: *, ?, character classes, ranges, negation and escaping.
        return Glob.matches(pattern, value);
    }
    @Override public synchronized byte[] snapshot() throws IOException { return StateCodec.encode(databases); }
    @Override public synchronized void restore(byte[] image) throws IOException {
        restoreState(image, now());
    }
    private void restoreState(byte[] image, long cutoff) throws IOException {
        List<Map<Key, Entry>> decoded = StateCodec.decode(image, cutoff);
        databases.clear(); databases.addAll(decoded); rebuildExpirations();
        sequence = Math.max(sequence, decoded.stream().flatMap(m -> m.values().stream()).mapToLong(e -> e.accessed).max().orElse(0));
    }
    @Override public void close() { cleaner.shutdownNow(); }
}
