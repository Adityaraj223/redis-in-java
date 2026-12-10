package com.jredis.server;
import java.util.concurrent.CountDownLatch;
public final class ServerMain {
    public static void main(String[] args)throws Exception{
        Config config=Config.fromEnvironment();TcpServer server=new TcpServer(config);
        int adminPort=Integer.parseInt(System.getenv().getOrDefault("JREDIS_ADMIN_PORT","8080"));
        AdminServer admin;
        try{admin=adminPort<0?null:new AdminServer(server,config,adminPort);}catch(Exception e){server.close();throw e;}
        Runtime.getRuntime().addShutdownHook(new Thread(()->{try{if(admin!=null)admin.close();server.close();}catch(Exception e){System.err.println("shutdown: "+e.getClass().getSimpleName());}}));
        server.start();System.out.printf("JRedis 1.0.0 ready on %s:%d | persistence=%s | policy=%s%n",config.bind(),server.port(),config.persistence(),config.eviction());
        if(admin!=null){admin.start();System.out.println("Dashboard: http://127.0.0.1:"+admin.port());}
        new CountDownLatch(1).await();
    }
}
