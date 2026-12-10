package com.jredis.server;

import com.jredis.core.*;
import com.jredis.persistence.Journal;
import com.jredis.protocol.Resp;
import java.io.*;
import java.net.*;
import java.security.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Virtual thread per reader/writer; bounded output queues disconnect slow consumers. */
public final class TcpServer implements AutoCloseable {
    private final Config config;
    private final Engine engine;
    private final Journal journal;
    private final ServerSocket listener;
    private final ExecutorService tasks=Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService checkpoints=Executors.newSingleThreadScheduledExecutor();
    private final Set<Socket> sockets=ConcurrentHashMap.newKeySet();
    private final Semaphore permits;
    private final AtomicBoolean closed=new AtomicBoolean();
    private final AtomicLong accepted=new AtomicLong();
    public TcpServer(Config config)throws IOException {
        this.config=config;permits=new Semaphore(config.maxClients());
        engine=new Engine(Clock.systemUTC(),config.maxPayload(),config.eviction(),true);
        Journal opened=null;ServerSocket bound=null;
        try {
            if(config.persistence()){
                opened=new Journal(config.data(),config.sync());byte[] recovered=opened.recover();if(recovered!=null)engine.restore(recovered);
                Journal target=opened;engine.setCommitter(target::append);
            }
            bound=new ServerSocket();bound.setReuseAddress(true);bound.bind(new InetSocketAddress(config.bind(),config.port()),128);
        }catch(IOException|RuntimeException e){if(bound!=null)bound.close();if(opened!=null)opened.close();engine.close();throw e;}
        journal=opened;listener=bound;
    }
    public int port(){return listener.getLocalPort();}
    public Engine engine(){return engine;}
    public int connectedClients(){return sockets.size();}
    public void start(){
        tasks.submit(this::accept);
        if(journal!=null)checkpoints.scheduleWithFixedDelay(()->{try{checkpoint();}catch(IOException e){System.err.println("checkpoint failed: "+e.getClass().getSimpleName());}},60,60,TimeUnit.SECONDS);
    }
    public void checkpoint()throws IOException{if(journal!=null)synchronized(engine){journal.checkpoint(engine.snapshot());}}
    private void accept(){
        while(!closed.get())try{
            Socket socket=listener.accept();socket.setTcpNoDelay(true);socket.setSoTimeout(config.idleSeconds()*1000);
            if(!permits.tryAcquire()){socket.close();continue;}
            sockets.add(socket);accepted.incrementAndGet();tasks.submit(()->serve(socket));
        }catch(IOException e){if(!closed.get())System.err.println("accept failed: "+e.getClass().getSimpleName());}
    }
    private void serve(Socket socket){
        Session session=new Session();session.authenticated=config.passwordHash().isEmpty();
        BlockingQueue<byte[]> outbound=new ArrayBlockingQueue<>(256);AtomicInteger queuedBytes=new AtomicInteger();
        session.push=response->{
            try{
                ByteArrayOutputStream buffer=new ByteArrayOutputStream();Resp.write(buffer,response);byte[] encoded=buffer.toByteArray();
                if(queuedBytes.addAndGet(encoded.length)>4*1024*1024||!outbound.offer(encoded))socket.close();
            }catch(IOException e){try{socket.close();}catch(IOException ignored){}}
        };
        Future<?> writer=tasks.submit(()->{
            try{OutputStream out=new BufferedOutputStream(socket.getOutputStream());while(!socket.isClosed()){byte[] response=outbound.take();out.write(response);out.flush();queuedBytes.addAndGet(-response.length);}}
            catch(IOException ignored){try{socket.close();}catch(IOException ignoredAgain){}}catch(InterruptedException e){Thread.currentThread().interrupt();}
        });
        int authFailures=0,windowCount=0;long window=System.nanoTime();
        try(socket){
            Resp.Reader reader=new Resp.Reader(new BufferedInputStream(socket.getInputStream()),config.maxRequestBytes());
            while(!closed.get()&&!socket.isClosed()){
                List<byte[]> request=Resp.request(reader.read());String name=Resp.text(request.getFirst()).toUpperCase(Locale.ROOT);
                long now=System.nanoTime();if(now-window>=1_000_000_000L){window=now;windowCount=0;}
                if(++windowCount>config.requestsPerSecond()){session.push.accept(new Resp.Error("ERR rate limit exceeded"));break;}
                Object response;
                if(name.equals("AUTH")){
                    String user=request.size()==3?Resp.text(request.get(1)):"default";
                    boolean valid=(request.size()==2||request.size()==3)&&authenticate(user,request.getLast());
                    session.authenticated=valid;
                    session.readOnly=valid&&user.equals("reader");
                    response=valid?Resp.OK:new Resp.Error("WRONGPASS invalid credentials");
                    if(!valid&&++authFailures>=5){session.push.accept(response);break;}
                }else if(!session.authenticated)response=new Resp.Error("NOAUTH Authentication required");
                else if(name.equals("SAVE")||name.equals("BGREWRITEAOF")){
                    if(session.readOnly)response=new Resp.Error("NOPERM persistence commands require administrator access");
                    else if(request.size()!=1)response=new Resp.Error("ERR wrong number of arguments");
                    else if(journal==null)response=new Resp.Error("ERR persistence is disabled");
                    else if(engine.inTransaction(session))response=new Resp.Error("ERR persistence commands are not supported inside MULTI");
                    else {checkpoint();response=Resp.OK;}
                }else if(name.equals("INFO")){
                    Object result=engine.execute(session,request);
                    response=result instanceof byte[] bytes?Resp.bytes(Resp.text(bytes)+"\r\n# Clients\r\nconnected_clients:"+sockets.size()+"\r\ntotal_connections_received:"+accepted.get()+"\r\n"):result;
                }else response=engine.execute(session,request);
                if(!engine.isNoReply(response))session.push.accept(response);
                if(name.equals("QUIT")&&Resp.OK.equals(response)){
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(1);while(queuedBytes.get()>0&&System.nanoTime()<deadline)Thread.sleep(1);break;
                }
            }
        }catch(EOFException|SocketException|SocketTimeoutException ignored){}
        catch(IOException e){session.push.accept(new Resp.Error("ERR Protocol error"));}
        catch(InterruptedException e){Thread.currentThread().interrupt();}
        finally{writer.cancel(true);engine.disconnect(session);sockets.remove(socket);permits.release();}
    }
    private boolean authenticate(String user,byte[] credential){
        String hash=user.equals("default")?config.passwordHash():user.equals("reader")?config.readerHash():"";
        if(hash.isEmpty())return false;
        try{return MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(credential),HexFormat.of().parseHex(hash));}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    @Override public void close()throws IOException{
        if(!closed.compareAndSet(false,true))return;
        listener.close();checkpoints.shutdownNow();for(Socket socket:sockets)try{socket.close();}catch(IOException ignored){}
        tasks.shutdownNow();
        try{tasks.awaitTermination(5,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}
        engine.close();if(journal!=null)journal.close();
    }
}
