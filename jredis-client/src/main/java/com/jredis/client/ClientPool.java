package com.jredis.client;
import java.io.*;
import java.util.concurrent.*;
import java.util.function.Function;
/** Fixed bounded pool. A failed connection is replaced on the next borrow, without retrying the command. */
public final class ClientPool implements AutoCloseable {
    private final BlockingQueue<JRedisClient> clients;
    private volatile boolean closed;
    private final String host;
    private final int port;
    public ClientPool(String host,int port,int size)throws IOException {
        if(size<1)throw new IllegalArgumentException("pool size must be positive");this.host=host;this.port=port;clients=new ArrayBlockingQueue<>(size);
        try{for(int i=0;i<size;i++)clients.add(new JRedisClient(host,port));}catch(IOException e){close();throw e;}
    }
    public <T>T use(Function<JRedisClient,T> action) {
        if(closed)throw new IllegalStateException("pool closed");JRedisClient c;
        try{c=clients.poll(5,TimeUnit.SECONDS);if(c==null)throw new JRedisException("pool borrow timed out");}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new JRedisException("interrupted",e);}
        try{
            if(c.isClosed()){try{c=new JRedisClient(host,port);}catch(IOException e){throw new JRedisException("cannot replace closed pooled connection",e);}}
            return action.apply(c);
        }finally{if(closed){try{c.close();}catch(IOException ignored){}}else clients.offer(c);}
    }
    public void close(){closed=true;JRedisClient c;while((c=clients.poll())!=null)try{c.close();}catch(IOException ignored){}}
}
