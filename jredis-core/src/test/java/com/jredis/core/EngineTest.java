package com.jredis.core;

import com.jredis.protocol.Resp;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

class EngineTest {
    Engine engine;Session s;
    @BeforeEach void setup(){engine=new Engine();s=new Session();}
    @AfterEach void cleanup(){engine.close();}
    Object c(String... args){return engine.execute(s,Resp.command(args));}
    String text(Object value){return value==null?null:Resp.text((byte[])value);}
    void error(String...args){assertInstanceOf(Resp.Error.class,c(args));}
    @Test void stringCommandsAndIntegerOverflow(){
        assertNull(c("GET","missing"));assertEquals(Resp.OK,c("SET","k",""));assertEquals(1L,c("EXISTS","k"));assertEquals(0L,c("STRLEN","k"));
        assertEquals(3L,c("APPEND","k","abc"));assertEquals("abc",text(c("GETSET","k","7")));
        assertEquals(8L,c("INCR","k"));assertEquals(7L,c("DECR","k"));assertEquals(12L,c("INCRBY","k","5"));assertEquals(10L,c("DECRBY","k","2"));
        c("SET","max",Long.toString(Long.MAX_VALUE));error("INCR","max");assertEquals(Long.toString(Long.MAX_VALUE),text(c("GET","max")));
        c("SET","min",Long.toString(Long.MIN_VALUE));error("DECR","min");assertEquals(0L,c("DECRBY","min",Long.toString(Long.MIN_VALUE)));
        assertEquals(0L,c("SETNX","k","no"));assertEquals(1L,c("SETNX","new","yes"));assertNull(c("SET","k","x","NX"));
        assertEquals(Resp.OK,c("MSET","a","1","b","2"));assertEquals(3,((List<?>)c("MGET","a","b","absent")).size());
        error("MSET","bad","1","orphan");assertNull(c("GET","bad"));error("SET","k","x","EX","0");error("INCRBY","k","1x");
    }
    @Test void listCommandsAndWrongTypes(){
        assertEquals(2L,c("LPUSH","l","a","b"));assertEquals(3L,c("RPUSH","l","c"));assertEquals(3L,c("LLEN","l"));
        assertEquals("c",text(c("LINDEX","l","-1")));assertEquals(Resp.OK,c("LSET","l","1","x"));
        assertEquals(3,((List<?>)c("LRANGE","l","0","-1")).size());assertEquals("b",text(c("LPOP","l")));assertEquals("c",text(c("RPOP","l")));error("GET","l");error("LSET","l","99","bad");
        c("LPOP","l");assertEquals(new Resp.Simple("none"),c("TYPE","l"));assertNull(c("LPOP","absent"));
    }
    @Test void hashCommands(){
        assertEquals(2L,c("HSET","h","a","1","b","2"));assertEquals(0L,c("HSET","h","a","3"));assertEquals("3",text(c("HGET","h","a")));
        assertEquals(5L,c("HINCRBY","h","a","2"));assertEquals(1L,c("HEXISTS","h","a"));assertEquals(2L,c("HLEN","h"));
        assertEquals(2,((List<?>)c("HKEYS","h")).size());assertEquals(2,((List<?>)c("HVALS","h")).size());assertEquals(4,((List<?>)c("HGETALL","h")).size());
        assertEquals(2L,c("HDEL","h","a","b"));assertEquals(0L,c("EXISTS","h"));assertNull(c("HGET","h","a"));
    }
    @Test void setCommands(){
        assertEquals(2L,c("SADD","s","a","b","a"));c("SADD","t","b","c");assertEquals(2L,c("SCARD","s"));assertEquals(1L,c("SISMEMBER","s","a"));
        assertEquals(2,((List<?>)c("SMEMBERS","s")).size());assertEquals(3,((List<?>)c("SUNION","s","t")).size());assertEquals(1,((List<?>)c("SINTER","s","t")).size());assertEquals(1,((List<?>)c("SDIFF","s","t")).size());
        assertEquals(2L,c("SREM","s","a","b"));assertEquals(0L,c("EXISTS","s"));
    }
    @Test void sortedSetCommands(){
        assertEquals(3L,c("ZADD","z","1","b","1","a","2","c"));assertEquals(0L,c("ZRANK","z","a"));assertEquals("1",text(c("ZSCORE","z","a")));
        assertEquals("4",text(c("ZINCRBY","z","3","b")));assertEquals(3L,c("ZCARD","z"));List<?> values=(List<?>)c("ZRANGE","z","0","-1","WITHSCORES");assertEquals("a",text(values.getFirst()));assertEquals(6,values.size());
        error("ZADD","z","NaN","bad");assertEquals(1L,c("ZREM","z","b"));assertNull(c("ZRANK","z","absent"));
    }
    @Test void keyAndServerCommands(){
        assertEquals(new Resp.Simple("PONG"),c("PING"));assertEquals("hello",text(c("ECHO","hello")));assertEquals("hello",text(c("PING","hello")));
        c("SET","a:1","v");c("SET","a:2","v");assertEquals(2L,c("DBSIZE"));assertEquals(2,((List<?>)c("KEYS","a:?")).size());
        assertEquals(Resp.OK,c("RENAME","a:1","renamed"));assertNotNull(c("RANDOMKEY"));assertEquals(new Resp.Simple("string"),c("TYPE","renamed"));
        assertEquals(2,((List<?>)((List<?>)c("SCAN","0","MATCH","*","COUNT","100")).get(1)).size());
        c("SELECT","1");assertEquals(0L,c("DBSIZE"));c("SET","other","v");c("FLUSHDB");c("SELECT","0");assertEquals(2L,c("DEL","renamed","a:2"));
        c("SET","x","1");c("FLUSHALL");assertEquals(0L,c("DBSIZE"));assertTrue(text(c("INFO")).contains("jredis_version:1.0.0"));assertFalse(((List<?>)c("COMMAND")).isEmpty());
        error("SELECT","16");error("SCAN","-1");error("BOGUS");
    }
    static final class MutableClock extends Clock {
        final AtomicLong time=new AtomicLong(100000);public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){return this;}public Instant instant(){return Instant.ofEpochMilli(time.get());}public long millis(){return time.get();}
    }
    @Test void expirationAndStaleQueueEntries(){
        MutableClock clock=new MutableClock();engine.close();engine=new Engine(clock,100000,Engine.Eviction.NOEVICTION,false);
        c("SETEX","k","1","v");assertEquals(1L,c("TTL","k"));assertEquals(1000L,c("PTTL","k"));
        c("SET","k","new");clock.time.addAndGet(1100);engine.expireDue();assertEquals("new",text(c("GET","k")));assertEquals(-1L,c("TTL","k"));
        c("PEXPIRE","k","500");assertEquals(1L,c("PERSIST","k"));clock.time.addAndGet(600);engine.expireDue();assertEquals("new",text(c("GET","k")));
        c("EXPIRE","k","1");clock.time.addAndGet(1000);assertNull(c("GET","k"));assertEquals(-2L,c("TTL","k"));
        c("SET","k","v");c("EXPIREAT","k","1");assertNull(c("GET","k"));
    }
    @Test void transactionsQueueErrorsAndWatchConflicts(){
        c("SET","n","1");c("WATCH","n");c("MULTI");assertEquals(new Resp.Simple("QUEUED"),c("INCR","n"));
        Session other=new Session();engine.execute(other,Resp.command("SET","n","9"));assertEquals(Resp.NullArray.INSTANCE,c("EXEC"));assertEquals("9",text(c("GET","n")));
        c("MULTI");c("SET","n","10");c("INCR","n");assertEquals(2,((List<?>)c("EXEC")).size());assertEquals("11",text(c("GET","n")));
        c("MULTI");error("UNKNOWN");error("EXEC");c("MULTI");c("SET","n","cancel");c("DISCARD");assertEquals("11",text(c("GET","n")));
        c("WATCH","n");c("UNWATCH");c("MULTI");c("SET","a","bad");c("LPUSH","a","x");c("SET","b","ok");List<?> results=(List<?>)c("EXEC");assertInstanceOf(Resp.Error.class,results.get(1));assertEquals("ok",text(c("GET","b")));
    }
    @Test void transactionPersistsOneAtomicFrame(){
        AtomicLong commits=new AtomicLong();engine.setCommitter(image->commits.incrementAndGet());c("MULTI");c("SET","a","1");c("SET","b","2");c("EXEC");assertEquals(1,commits.get());
    }
    @Test void failedPersistenceRestoresDataAndBlocksFurtherWrites(){
        c("SET","a","old");engine.setCommitter(image->{throw new IOException("injected disk failure");});error("SET","a","new");assertEquals("old",text(c("GET","a")));error("SET","b","x");
    }
    @Test void pubsubPatternsAndDisconnect(){
        Session listener=new Session();List<Object> messages=new ArrayList<>();listener.push=messages::add;
        engine.execute(listener,Resp.command("SUBSCRIBE","news"));engine.execute(listener,Resp.command("PSUBSCRIBE","n*"));assertEquals(2L,c("PUBLISH","news","hello"));assertEquals(4,messages.size());
        assertInstanceOf(Resp.Error.class,engine.execute(listener,Resp.command("GET","x")));
        engine.execute(listener,Resp.command("UNSUBSCRIBE","news"));engine.execute(listener,Resp.command("PUNSUBSCRIBE"));assertEquals(0,listener.subscriptions());
        engine.execute(listener,Resp.command("SUBSCRIBE","news"));engine.disconnect(listener);assertEquals(0L,c("PUBLISH","news","later"));
    }
    @ParameterizedTest @EnumSource(Engine.Eviction.class) void enforcesPayloadLimit(Engine.Eviction policy){
        engine.close();engine=new Engine(Clock.systemUTC(),6,policy,false);c("SET","a","123","PX","60000");Object result=c("SET","b","456");
        if(policy==Engine.Eviction.NOEVICTION){assertInstanceOf(Resp.Error.class,result);assertEquals("123",text(c("GET","a")));assertNull(c("GET","b"));}
        else {assertEquals(Resp.OK,result);assertTrue(engine.payloadBytes()<=6);assertEquals(1L,c("DBSIZE"));}
    }
    @Test void snapshotRestoresEveryTypeAndAbsoluteExpiry()throws Exception{
        c("SET","s","value");c("LPUSH","l","a");c("HSET","h","f","v");c("SADD","t","x");c("ZADD","z","3","a");c("PEXPIRE","s","60000");
        byte[] image=engine.snapshot();try(Engine restored=new Engine()){restored.restore(image);assertEquals(5L,restored.execute(new Session(),Resp.command("DBSIZE")));assertTrue((Long)restored.execute(new Session(),Resp.command("PTTL","s"))<=60000);}
    }
    @Test void concurrentIncrementsAreAtomic()throws Exception{
        try(ExecutorService pool=Executors.newVirtualThreadPerTaskExecutor()){
            List<Future<?>> futures=new ArrayList<>();for(int i=0;i<8;i++)futures.add(pool.submit(()->{Session client=new Session();for(int j=0;j<200;j++)assertInstanceOf(Long.class,engine.execute(client,Resp.command("INCR","counter")));}));for(Future<?> f:futures)f.get();
        }assertEquals("1600",text(c("GET","counter")));
    }
    @Test void binaryKeysAndValues(){byte[] key={0,13,(byte)255},value={0,10,13,(byte)254};assertEquals(Resp.OK,engine.execute(s,List.of(Resp.bytes("SET"),key,value)));assertArrayEquals(value,(byte[])engine.execute(s,List.of(Resp.bytes("GET"),key)));}
    @Test void readOnlyAuthorization(){s.readOnly=true;error("SET","key","value");assertNull(c("GET","key"));}
    @Test void watchDetectsExpirationEvenAfterRejectedWrite(){
        MutableClock clock=new MutableClock();engine.close();engine=new Engine(clock,5,Engine.Eviction.NOEVICTION,false);
        c("SET","a","1","PX","10");c("WATCH","a");clock.time.addAndGet(11);error("SET","large","oversize");c("MULTI");c("GET","a");assertEquals(Resp.NullArray.INSTANCE,c("EXEC"));
    }
    @Test void execDoesNotExposePartiallyUpdatedPair()throws Exception{
        c("MSET","left","0","right","0");
        try(ExecutorService pool=Executors.newVirtualThreadPerTaskExecutor()){
            Future<?> writer=pool.submit(()->{Session client=new Session();for(int i=1;i<=100;i++){engine.execute(client,Resp.command("MULTI"));engine.execute(client,Resp.command("SET","left",Integer.toString(i)));engine.execute(client,Resp.command("SET","right",Integer.toString(i)));engine.execute(client,Resp.command("EXEC"));}});
            Future<?> reader=pool.submit(()->{Session client=new Session();for(int i=0;i<200;i++){List<?> pair=(List<?>)engine.execute(client,Resp.command("MGET","left","right"));assertArrayEquals((byte[])pair.get(0),(byte[])pair.get(1));}});writer.get();reader.get();
        }
    }
    @Test void allRegisteredCommandsRejectInvalidArity(){
        Set<String> zeroArgs=Set.of("PING","QUIT","INFO","DBSIZE","FLUSHDB","FLUSHALL","COMMAND","RANDOMKEY","UNSUBSCRIBE","PUNSUBSCRIBE");
        for(String name:engine.commandNames())if(!zeroArgs.contains(name))assertInstanceOf(Resp.Error.class,c(name),name);
    }
}
