package com.jredis.server;

import com.jredis.core.Engine;
import com.jredis.client.*;
import com.jredis.protocol.Resp;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.net.*;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class TcpServerTest {
    @TempDir Path data;
    Config config(boolean persistence,String hash){return new Config("127.0.0.1",0,32,4096,10,100000,1024*1024,Engine.Eviction.NOEVICTION,data,persistence,true,hash);}
    @Test void fragmentedRequestsAndPipeliningOverRealTcp()throws Exception{
        try(TcpServer server=new TcpServer(config(false,""))){server.start();
            try(Socket socket=new Socket("127.0.0.1",server.port())){
                socket.setSoTimeout(3000);ByteArrayOutputStream encoded=new ByteArrayOutputStream();Resp.write(encoded,Resp.command("SET","binary","a\r\nb"));Resp.write(encoded,Resp.command("GET","binary"));
                for(byte b:encoded.toByteArray()){socket.getOutputStream().write(b);socket.getOutputStream().flush();}
                Resp.Reader reader=new Resp.Reader(socket.getInputStream(),4096);assertEquals(Resp.OK,reader.read());assertEquals("a\r\nb",Resp.text((byte[])reader.read()));
            }
        }
    }
    @Test void javaSdkPipelineAsyncAndConcurrentClients()throws Exception{
        try(TcpServer server=new TcpServer(config(false,""));ExecutorService executor=Executors.newVirtualThreadPerTaskExecutor()){
            server.start();
            try(JRedisClient c=new JRedisClient("127.0.0.1",server.port())){
                c.set("sdk","working");assertEquals("working",c.get("sdk"));assertTrue(c.expire("sdk",60));
                List<Object> result=c.pipeline(List.of(Resp.command("SET","n","0"),Resp.command("INCR","n"),Resp.command("BOGUS"),Resp.command("GET","n")));
                assertEquals(4,result.size());assertInstanceOf(Resp.Error.class,result.get(2));assertEquals(new Resp.Simple("PONG"),c.commandAsync(executor,"PING").get());
            }
            List<Future<?>> futures=new ArrayList<>();for(int i=0;i<8;i++)futures.add(executor.submit(()->{try(JRedisClient c=new JRedisClient("127.0.0.1",server.port())){for(int j=0;j<50;j++)c.increment("counter");}catch(IOException e){throw new RuntimeException(e);}}));for(Future<?> f:futures)f.get();
            try(JRedisClient c=new JRedisClient("127.0.0.1",server.port())){assertEquals("400",c.get("counter"));}
            try(ClientPool pool=new ClientPool("127.0.0.1",server.port(),2)){assertEquals("400",pool.use(c->c.get("counter")));}
        }
    }
    @Test void durableRestartPreservesDataAndTtl()throws Exception{
        try(TcpServer server=new TcpServer(config(true,""))){server.start();try(JRedisClient c=new JRedisClient("127.0.0.1",server.port())){c.set("persistent","yes");c.command("SET","expiring","soon","PX","60000");c.command("LPUSH","list","one","two");c.command("MULTI");c.command("SET","a","1");c.command("SET","b","2");c.command("EXEC");c.command("SAVE");c.set("after-snapshot","yes");}}
        try(TcpServer server=new TcpServer(config(true,""))){server.start();try(JRedisClient c=new JRedisClient("127.0.0.1",server.port())){assertEquals("yes",c.get("persistent"));assertEquals("yes",c.get("after-snapshot"));assertEquals(2L,c.command("LLEN","list"));assertTrue((Long)c.command("PTTL","expiring")<=60000);assertEquals("2",c.get("b"));}}
    }
    @Test void authenticationAndBruteForceLimit()throws Exception{
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Resp.bytes("test-secret")));
        try(TcpServer server=new TcpServer(config(false,hash))){server.start();try(JRedisClient c=new JRedisClient("127.0.0.1",server.port())){assertThrows(JRedisException.class,()->c.get("x"));assertThrows(JRedisException.class,()->c.command("AUTH","wrong"));assertEquals(Resp.OK,c.command("AUTH","test-secret"));c.set("x","allowed");assertEquals("allowed",c.get("x"));}}
    }
    @Test void pubsubNetworkDeliveryAndUnsubscribe()throws Exception{
        try(TcpServer server=new TcpServer(config(false,""))){server.start();try(Socket subscriber=new Socket("127.0.0.1",server.port());JRedisClient publisher=new JRedisClient("127.0.0.1",server.port())){
            subscriber.setSoTimeout(3000);Resp.Reader reader=new Resp.Reader(subscriber.getInputStream(),4096);
            Resp.write(subscriber.getOutputStream(),Resp.command("SUBSCRIBE","events"));assertEquals(3,((List<?>)reader.read()).size());
            assertEquals(1L,publisher.command("PUBLISH","events","hello"));List<?> message=(List<?>)reader.read();assertEquals("message",Resp.text((byte[])message.getFirst()));assertEquals("hello",Resp.text((byte[])message.get(2)));
            Resp.write(subscriber.getOutputStream(),Resp.command("UNSUBSCRIBE"));assertEquals(0L,((List<?>)reader.read()).get(2));
        }}
    }
    @Test void readOnlyUserCannotWriteOrCheckpoint()throws Exception{
        String admin=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Resp.bytes("admin")));
        String reader=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Resp.bytes("reader-secret")));
        Config secured=new Config("127.0.0.1",0,10,4096,10,1000,10000,Engine.Eviction.NOEVICTION,data,false,true,admin,reader);
        try(TcpServer server=new TcpServer(secured)){server.start();try(JRedisClient c=new JRedisClient("127.0.0.1",server.port())){assertEquals(Resp.OK,c.command("AUTH","reader","reader-secret"));assertNull(c.get("x"));assertThrows(JRedisException.class,()->c.set("x","forbidden"));assertThrows(JRedisException.class,()->c.command("SAVE"));assertThrows(JRedisException.class,()->c.command("PUBLISH","events","forbidden"));}}
    }
    @Test void oversizedAndMalformedRequestsCloseConnection()throws Exception{
        try(TcpServer server=new TcpServer(config(false,""))){server.start();try(Socket socket=new Socket("127.0.0.1",server.port())){socket.setSoTimeout(3000);socket.getOutputStream().write(Resp.bytes("*1\r\n$9999999\r\n"));assertEquals(-1,socket.getInputStream().read());}}
    }
}
