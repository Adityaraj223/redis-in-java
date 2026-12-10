package com.jredis.core;
public final class DbException extends RuntimeException {
    public DbException(String message) { super(message); }
    public static DbException wrongType() { return new DbException("WRONGTYPE Operation against a key holding the wrong kind of value"); }
}
