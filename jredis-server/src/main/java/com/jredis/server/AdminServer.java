package com.jredis.server;

import com.jredis.core.*;
import com.jredis.protocol.Resp;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;

/** Optional loopback-only administration UI. Commands use the same engine and limits. */
public final class AdminServer implements AutoCloseable {
    private final HttpServer http;
    private final TcpServer database;
    private final Config config;
    private final ExecutorService executor=Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore requests=new Semaphore(16);
    public AdminServer(TcpServer database,Config config,int port)throws IOException{
        this.database=database;this.config=config;
        http=HttpServer.create(new InetSocketAddress("127.0.0.1",port),32);http.setExecutor(executor);http.createContext("/",this::handle);
    }
    public int port(){return http.getAddress().getPort();}
    public void start(){http.start();}
    private void handle(HttpExchange x)throws IOException{
        boolean permit=false;
        try{
            String host=x.getRequestHeaders().getFirst("Host");
            if(!Set.of("127.0.0.1:"+port(),"localhost:"+port()).contains(host==null?"":host)){send(x,403,"text/plain","Invalid host");return;}
            x.getResponseHeaders().set("X-Content-Type-Options","nosniff");
            x.getResponseHeaders().set("Content-Security-Policy","default-src 'self'; style-src 'self'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'");
            x.getResponseHeaders().set("Cache-Control","no-store");
            String path=x.getRequestURI().getPath();
            if(!path.startsWith("/api/")){
                if(!x.getRequestMethod().equals("GET")){send(x,405,"text/plain","GET required");return;}
                String resource=switch(path){case "/","/index.html"->"/web/index.html";case "/app.js"->"/web/app.js";case "/style.css"->"/web/style.css";default->null;};
                if(resource==null){send(x,404,"text/plain","Not found");return;}
                try(InputStream in=getClass().getResourceAsStream(resource)){if(in==null){send(x,404,"text/plain","Not found");return;}send(x,200,path.endsWith(".js")?"application/javascript":path.endsWith(".css")?"text/css":"text/html",new String(in.readAllBytes(),StandardCharsets.UTF_8));}return;
            }
            if(!authorized(x)){send(x,401,"application/json","{\"error\":\"Authentication required\"}");return;}
            permit=requests.tryAcquire();if(!permit){send(x,429,"text/plain","Too many requests");return;}
            if(path.equals("/api/status")&&x.getRequestMethod().equals("GET")){
                String info=database.engine().info()+"\r\nconnected_clients:"+database.connectedClients()+"\r\ntcp_port:"+database.port()+"\r\npersistence_enabled:"+config.persistence()+"\r\n";
                Map<String,Object> metrics=new LinkedHashMap<>();for(String line:info.split("\r\n")){int i=line.indexOf(':');if(i>0)metrics.put(line.substring(0,i),line.substring(i+1));}
                send(x,200,"application/json",json(metrics));return;
            }
            if(path.equals("/api/command")&&x.getRequestMethod().equals("POST")){
                String origin=x.getRequestHeaders().getFirst("Origin");
                if(origin!=null&&!origin.equals("http://"+host)){send(x,403,"text/plain","Invalid origin");return;}
                if(!"application/octet-stream".equals(x.getRequestHeaders().getFirst("Content-Type"))){send(x,415,"text/plain","RESP body required");return;}
                byte[] body=x.getRequestBody().readNBytes(config.maxRequestBytes()+1);if(body.length>config.maxRequestBytes()){send(x,413,"text/plain","Request too large");return;}
                ByteArrayInputStream input=new ByteArrayInputStream(body);List<byte[]> command=Resp.request(new Resp.Reader(input,config.maxRequestBytes()).read());if(input.available()!=0)throw new IOException("trailing command data");
                String name=Resp.text(command.getFirst()).toUpperCase(Locale.ROOT);
                if(Set.of("MULTI","EXEC","DISCARD","WATCH","UNWATCH","AUTH","QUIT","SUBSCRIBE","PSUBSCRIBE","UNSUBSCRIBE","PUNSUBSCRIBE").contains(name)){
                    send(x,400,"application/json",json(Map.of("error","Use a persistent TCP connection for session commands")));return;
                }
                int db=0;String query=x.getRequestURI().getRawQuery();if(query!=null&&query.startsWith("db="))db=Integer.parseInt(query.substring(3));if(db<0||db>15)throw new IllegalArgumentException("invalid database");
                Session session=new Session();session.database=db;Object result;
                if(name.equals("SAVE")||name.equals("BGREWRITEAOF")){
                    if(command.size()!=1||!config.persistence())result=new Resp.Error("ERR persistence disabled or wrong arity");else{database.checkpoint();result=Resp.OK;}
                }else result=database.engine().execute(session,command);
                send(x,200,"application/json",json(Map.of("result",result==null?Null.VALUE:result)));return;
            }
            send(x,404,"text/plain","Not found");
        }catch(IllegalArgumentException|IOException e){send(x,400,"application/json",json(Map.of("error","Invalid request or persistence failure")));}
        finally{if(permit)requests.release();x.close();}
    }
    private boolean authorized(HttpExchange x){
        if(config.passwordHash().isEmpty())return true;
        String header=x.getRequestHeaders().getFirst("Authorization");if(header==null||!header.startsWith("Bearer "))return false;
        try{return MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(Resp.bytes(header.substring(7))),HexFormat.of().parseHex(config.passwordHash()));}
        catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private enum Null{VALUE}
    static String json(Object value){
        if(value==null||value==Null.VALUE||value==Resp.NullArray.INSTANCE)return "null";
        if(value instanceof byte[] b)return quote(Resp.text(b));
        if(value instanceof Resp.Simple s)return quote(s.value());
        if(value instanceof Resp.Error e)return "{\"error\":"+quote(e.value())+"}";
        if(value instanceof Number||value instanceof Boolean)return value.toString();
        if(value instanceof Map<?,?> map){StringJoiner j=new StringJoiner(",","{","}");map.forEach((k,v)->j.add(quote(k.toString())+":"+json(v)));return j.toString();}
        if(value instanceof Collection<?> list){StringJoiner j=new StringJoiner(",","[","]");for(Object v:list)j.add(json(v));return j.toString();}
        return quote(value.toString());
    }
    private static String quote(String s){StringBuilder b=new StringBuilder("\"");for(char c:s.toCharArray())switch(c){case '"'->b.append("\\\"");case '\\'->b.append("\\\\");case '\n'->b.append("\\n");case '\r'->b.append("\\r");case '\t'->b.append("\\t");default->{if(c<32)b.append(String.format("\\u%04x",(int)c));else b.append(c);}}return b.append('"').toString();}
    private static void send(HttpExchange x,int status,String type,String content)throws IOException{byte[] bytes=content.getBytes(StandardCharsets.UTF_8);x.getResponseHeaders().set("Content-Type",type+"; charset=utf-8");x.sendResponseHeaders(status,bytes.length);x.getResponseBody().write(bytes);}
    @Override public void close(){http.stop(0);executor.shutdownNow();}
}
