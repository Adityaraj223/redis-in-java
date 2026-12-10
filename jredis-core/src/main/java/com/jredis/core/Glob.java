package com.jredis.core;

final class Glob {
    private Glob() {}
    static boolean matches(byte[] p, byte[] v) {
        int pi = 0, vi = 0, star = -1, retry = 0;
        while (vi < v.length) {
            if (pi < p.length && p[pi] == '*') { star = pi++; retry = vi; continue; }
            int next = token(p, pi, v[vi] & 255);
            if (next >= 0) { pi = next; vi++; continue; }
            if (star >= 0) { pi = star + 1; vi = ++retry; continue; }
            return false;
        }
        while (pi < p.length && p[pi] == '*') pi++;
        return pi == p.length;
    }
    private static int token(byte[] p, int i, int c) {
        if (i >= p.length) return -1;
        int b = p[i++] & 255;
        if (b == '?') return i;
        if (b == '\\' && i < p.length) return (p[i++] & 255) == c ? i : -1;
        if (b != '[') return b == c ? i : -1;
        boolean negate = i < p.length && (p[i] == '^' || p[i] == '!');
        if (negate) i++;
        boolean match = false;
        while (i < p.length && p[i] != ']') {
            int lo = p[i++] & 255;
            if (lo == '\\' && i < p.length) lo = p[i++] & 255;
            if (i + 1 < p.length && p[i] == '-' && p[i+1] != ']') {
                i++; int hi = p[i++] & 255; match |= c >= Math.min(lo, hi) && c <= Math.max(lo, hi);
            } else match |= c == lo;
        }
        if (i == p.length) return c == '[' ? i : -1;
        return match != negate ? i + 1 : -1;
    }
}
