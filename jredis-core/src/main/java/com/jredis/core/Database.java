package com.jredis.core;
import java.io.IOException;
import java.util.List;
/** Transport-independent database boundary. */
public interface Database {
    Object execute(Session session, List<byte[]> request);
    byte[] snapshot() throws IOException;
    void restore(byte[] image) throws IOException;
}
