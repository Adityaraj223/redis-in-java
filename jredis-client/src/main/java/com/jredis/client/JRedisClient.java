package com.jredis.client;

import com.jredis.protocol.Resp;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Thread-safe synchronous SDK. No automatic retries after uncertain network failures. */
public final class JRedisClient implements AutoCloseable {
    private final Socket socket;
    private final OutputStream out;
    private final Resp.Reader reader;
    public JRedisClient(String host,int port) throws IOException {this(host,port,3000,5000);}
    public JRedisClient(String host,int port,int connectTimeout,int readTimeout) throws IOException {
        socket=new Socket();
        try{socket.connect(new InetSocketAddress(host,port),connectTimeout);socket.setSoTimeout(readTimeout);socket.setTcpNoDelay(true);out=new BufferedOutputStream(socket.getOutputStream());reader=new Resp.Reader(new BufferedInputStream(socket.getInputStream()),32*1024*1024);}
        catch(IOException e){socket.close();throw e;}
    }
    public Object command(String... args){return command(Resp.command(args));}
    public synchronized Object command(List<byte[]> args) {
        try{Resp.write(out,args);out.flush();return checked(reader.read());}
        catch(IOException e){try{close();}catch(IOException ignored){}throw new JRedisException("connection failed; command execution status may be unknown",e);}
    }
    /** Pipeline preserves error objects so all replies can be consumed without desynchronizing the connection. */
    public synchronized List<Object> pipeline(List<List<byte[]>> commands) {
        try{for(List<byte[]> c:commands)Resp.write(out,c);out.flush();List<Object> result=new ArrayList<>();for(int i=0;i<commands.size();i++)result.add(reader.read());return result;}
        catch(IOException e){try{close();}catch(IOException ignored){}throw new JRedisException("pipeline failed; execution status may be unknown",e);}
    }
    /** Supply an executor to control task lifetime and concurrency. */
    public CompletableFuture<Object> commandAsync(Executor executor,String... args){return CompletableFuture.supplyAsync(()->command(args),executor);}
    public void set(String key,String value){command("SET",key,value);}
    public String get(String key){Object value=command("GET",key);return value==null?null:Resp.text((byte[])value);}
    public long increment(String key){return (Long)command("INCR",key);}
    public boolean expire(String key,long seconds){return (Long)command("EXPIRE",key,Long.toString(seconds))==1;}
    public boolean isClosed(){return socket.isClosed();}
    private static Object checked(Object value){if(value instanceof Resp.Error e)throw new JRedisException(e.value());return value;}
    @Override public void close() throws IOException {socket.close();}
}
