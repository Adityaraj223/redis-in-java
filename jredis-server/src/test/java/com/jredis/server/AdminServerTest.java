package com.jredis.server;
import com.jredis.core.Engine;
import com.jredis.protocol.Resp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;
class AdminServerTest {
    @TempDir Path data;
    @Test void servesLiveMetricsAndCommandsWithOriginProtection()throws Exception{
        Config config=new Config("127.0.0.1",0,10,4096,10,1000,10000,Engine.Eviction.NOEVICTION,data,false,true,"");
        try(TcpServer tcp=new TcpServer(config);AdminServer admin=new AdminServer(tcp,config,0);HttpClient client=HttpClient.newHttpClient()){
            tcp.start();admin.start();String base="http://127.0.0.1:"+admin.port();
            HttpResponse<String> page=client.send(HttpRequest.newBuilder(URI.create(base)).GET().build(),HttpResponse.BodyHandlers.ofString());assertEquals(200,page.statusCode());assertTrue(page.body().contains("Database Studio"));
            ByteArrayOutputStream body=new ByteArrayOutputStream();Resp.write(body,Resp.command("SET","admin:test","real"));
            HttpRequest write=HttpRequest.newBuilder(URI.create(base+"/api/command?db=0")).header("Content-Type","application/octet-stream").POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
            assertTrue(client.send(write,HttpResponse.BodyHandlers.ofString()).body().contains("OK"));
            HttpResponse<String> status=client.send(HttpRequest.newBuilder(URI.create(base+"/api/status")).GET().build(),HttpResponse.BodyHandlers.ofString());assertTrue(status.body().contains("\"keys\":\"1\""));
            HttpRequest evil=HttpRequest.newBuilder(URI.create(base+"/api/command?db=0")).header("Content-Type","application/octet-stream").header("Origin","https://evil.example").POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();assertEquals(403,client.send(evil,HttpResponse.BodyHandlers.discarding()).statusCode());
        }
    }
}
