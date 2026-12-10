package com.jredis.server;
import com.jredis.core.Engine;
import java.nio.file.Path;
import java.util.*;
public record Config(String bind,int port,int maxClients,int maxRequestBytes,int idleSeconds,int requestsPerSecond,
                     long maxPayload,Engine.Eviction eviction,Path data,boolean persistence,boolean sync,String passwordHash,String readerHash) {
    public Config(String bind,int port,int maxClients,int maxRequestBytes,int idleSeconds,int requestsPerSecond,long maxPayload,Engine.Eviction eviction,Path data,boolean persistence,boolean sync,String passwordHash){
        this(bind,port,maxClients,maxRequestBytes,idleSeconds,requestsPerSecond,maxPayload,eviction,data,persistence,sync,passwordHash,"");
    }
    public static Config fromEnvironment(){
        Map<String,String> env=System.getenv();
        return new Config(env.getOrDefault("JREDIS_BIND","127.0.0.1"),number(env,"JREDIS_PORT",6380),number(env,"JREDIS_MAX_CLIENTS",256),
            number(env,"JREDIS_MAX_REQUEST_BYTES",1024*1024),number(env,"JREDIS_IDLE_SECONDS",300),number(env,"JREDIS_RATE_LIMIT",10000),
            Long.parseLong(env.getOrDefault("JREDIS_MAX_PAYLOAD_BYTES","67108864")),Engine.Eviction.valueOf(env.getOrDefault("JREDIS_EVICTION","NOEVICTION").toUpperCase(Locale.ROOT)),
            Path.of(env.getOrDefault("JREDIS_DATA","data")),Boolean.parseBoolean(env.getOrDefault("JREDIS_PERSISTENCE","true")),!env.getOrDefault("JREDIS_FSYNC","always").equals("os"),env.getOrDefault("JREDIS_PASSWORD_SHA256",""),env.getOrDefault("JREDIS_READER_PASSWORD_SHA256",""));
    }
    private static int number(Map<String,String> env,String key,int fallback){return Integer.parseInt(env.getOrDefault(key,Integer.toString(fallback)));}
    public Config {
        if(port<0||port>65535||maxClients<1||maxRequestBytes<64||idleSeconds<1||requestsPerSecond<1||maxPayload<0)throw new IllegalArgumentException("invalid server limits");
        if(!passwordHash.isEmpty()&&!passwordHash.matches("[0-9a-fA-F]{64}"))throw new IllegalArgumentException("JREDIS_PASSWORD_SHA256 must contain 64 hex characters");
        if(!readerHash.isEmpty()&&(!readerHash.matches("[0-9a-fA-F]{64}")||passwordHash.isEmpty()))throw new IllegalArgumentException("reader hash requires a valid administrator hash");
    }
}
