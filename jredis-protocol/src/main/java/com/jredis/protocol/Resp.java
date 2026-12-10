package com.jredis.protocol;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Bounded binary-safe RESP2 codec. Stream reads handle fragmented TCP frames. */
public final class Resp {
    private Resp() {}
    public record Simple(String value) {}
    public record Error(String value) {}
    public enum NullArray { INSTANCE }
    public static final Simple OK = new Simple("OK");
    public static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    public static String text(byte[] value) { return new String(value, StandardCharsets.UTF_8); }
    public static List<byte[]> command(String... parts) { return Arrays.stream(parts).map(Resp::bytes).toList(); }
    public static final class Reader {
        private final InputStream in;
        private final int limit;
        private int remaining;
        public Reader(InputStream in, int limit) { this.in = in; this.limit = limit; }
        public Object read() throws IOException { remaining = limit; return readValue(0); }
        private int next() throws IOException {
            if (--remaining < 0) throw new IOException("RESP request exceeds configured limit");
            int b = in.read();
            if (b < 0) throw new EOFException();
            return b;
        }
        private String line() throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int c;
            while ((c = next()) != '\r') {
                if (c == '\n' || b.size() >= 8192) throw new IOException("invalid RESP line");
                b.write(c);
            }
            if (next() != '\n') throw new IOException("expected CRLF");
            return b.toString(StandardCharsets.UTF_8);
        }
        private long number() throws IOException {
            try { return Long.parseLong(line()); }
            catch (NumberFormatException e) { throw new IOException("invalid RESP integer"); }
        }
        private Object readValue(int depth) throws IOException {
            if (depth > 32) throw new IOException("RESP nesting too deep");
            switch (next()) {
                case '+': return new Simple(line());
                case '-': return new Error(line());
                case ':': return number();
                case '$': {
                    long n = number();
                    if (n == -1) return null;
                    if (n < 0 || n > remaining - 2) throw new IOException("invalid bulk length");
                    byte[] value = in.readNBytes((int)n);
                    remaining -= (int)n;
                    if (value.length != n) throw new EOFException("truncated bulk");
                    if (next() != '\r' || next() != '\n') throw new IOException("expected CRLF");
                    return value;
                }
                case '*': {
                    long n = number();
                    if (n == -1) return NullArray.INSTANCE;
                    if (n < 0 || n > 65536 || n > remaining / 3) throw new IOException("invalid array length");
                    List<Object> values = new ArrayList<>((int)n);
                    for (int i = 0; i < n; i++) values.add(readValue(depth + 1));
                    return values;
                }
                default: throw new IOException("expected a RESP2 frame");
            }
        }
    }
    public static void write(OutputStream out, Object value) throws IOException {
        if (value == null) { out.write(bytes("$-1\r\n")); return; }
        if (value == NullArray.INSTANCE) { out.write(bytes("*-1\r\n")); return; }
        if (value instanceof Simple s) { out.write(bytes("+" + clean(s.value) + "\r\n")); return; }
        if (value instanceof Error e) { out.write(bytes("-" + clean(e.value) + "\r\n")); return; }
        if (value instanceof Number n) { out.write(bytes(":" + n.longValue() + "\r\n")); return; }
        if (value instanceof String s) { write(out, bytes(s)); return; }
        if (value instanceof byte[] b) { out.write(bytes("$" + b.length + "\r\n")); out.write(b); out.write(bytes("\r\n")); return; }
        if (value instanceof Collection<?> list) {
            out.write(bytes("*" + list.size() + "\r\n"));
            for (Object item : list) write(out, item);
            return;
        }
        throw new IllegalArgumentException("unsupported RESP value " + value.getClass());
    }
    private static String clean(String s) { return s.replace('\r', ' ').replace('\n', ' '); }
    public static List<byte[]> request(Object value) throws IOException {
        if (!(value instanceof List<?> list) || list.isEmpty()) throw new IOException("expected nonempty command array");
        List<byte[]> command = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof byte[] b)) throw new IOException("command arguments must be bulk strings");
            command.add(b);
        }
        return command;
    }
}
