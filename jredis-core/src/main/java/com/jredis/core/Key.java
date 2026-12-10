package com.jredis.core;
import java.util.Arrays;
import com.jredis.protocol.Resp;
/** Immutable byte sequence with unsigned byte ordering. */
public final class Key implements Comparable<Key> {
    private final byte[] bytes;
    private final int hash;
    public Key(byte[] bytes) { this.bytes = bytes.clone(); hash = Arrays.hashCode(this.bytes); }
    public byte[] bytes() { return bytes.clone(); }
    public int size() { return bytes.length; }
    @Override public int hashCode() { return hash; }
    @Override public boolean equals(Object o) { return o instanceof Key k && Arrays.equals(bytes, k.bytes); }
    @Override public int compareTo(Key other) { return Arrays.compareUnsigned(bytes, other.bytes); }
    @Override public String toString() { return Resp.text(bytes); }
}
