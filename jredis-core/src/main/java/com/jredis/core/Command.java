package com.jredis.core;
import java.util.List;
/** Metadata drives arity checks, authorization and transaction queueing. */
public record Command(String name, int minimum, int maximum, boolean write, Handler handler) {
    @FunctionalInterface public interface Handler { Object apply(Engine engine, Session session, List<byte[]> arguments); }
    void validate(List<byte[]> args) {
        if (args.size() < minimum || (maximum >= 0 && args.size() > maximum))
            throw new DbException("ERR wrong number of arguments for '" + name.toLowerCase() + "' command");
    }
}
