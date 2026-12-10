package com.jredis.client;
public final class JRedisException extends RuntimeException {
    public JRedisException(String message){super(message);}
    public JRedisException(String message,Throwable cause){super(message,cause);}
}
