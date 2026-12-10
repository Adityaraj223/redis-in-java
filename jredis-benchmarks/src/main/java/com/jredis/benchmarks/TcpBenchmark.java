package com.jredis.benchmarks;
import com.jredis.client.JRedisClient;
import java.lang.management.ManagementFactory;
import java.util.*;
import java.util.concurrent.*;

/** Reproducible end-to-end synchronous workload; reports actual measured samples. */
public final class TcpBenchmark {
    public static void main(String[] args)throws Exception{
        int port=args.length>0?Integer.parseInt(args[0]):6380;
        int operations=args.length>1?Integer.parseInt(args[1]):10000;
        int concurrency=args.length>2?Integer.parseInt(args[2]):4;
        if(operations<1||concurrency<1)throw new IllegalArgumentException("positive operations and concurrency required");
        try(JRedisClient warmup=new JRedisClient("127.0.0.1",port)){
            for(int i=0;i<1000;i++){warmup.set("benchmark:"+i,"payload-0123456789");warmup.get("benchmark:"+i);}
        }
        long[] latency=new long[operations];long start=System.nanoTime();
        try(ExecutorService executor=Executors.newVirtualThreadPerTaskExecutor()){
            List<Future<?>> futures=new ArrayList<>();
            for(int worker=0;worker<concurrency;worker++){final int id=worker;
                futures.add(executor.submit(()->{try(JRedisClient client=new JRedisClient("127.0.0.1",port)){
                    for(int i=id;i<operations;i+=concurrency){long before=System.nanoTime();if(i%5==0)client.set("benchmark:"+(i%1000),"payload-0123456789");else client.get("benchmark:"+(i%1000));latency[i]=System.nanoTime()-before;}
                }catch(Exception e){throw new RuntimeException(e);}}));
            }for(Future<?> future:futures)future.get();
        }
        double seconds=(System.nanoTime()-start)/1e9;Arrays.sort(latency);
        System.out.printf(Locale.ROOT,"JVM: %s %s%nOS: %s %s | logical CPUs: %d%nJVM args: %s%nWorkload: 1000 keys, 80%% GET / 20%% SET, 1000 warm-up pairs, %d measured operations, %d clients%nElapsed: %.3f s%nThroughput: %.1f ops/s%nLatency mean: %.3f ms | p50: %.3f ms | p95: %.3f ms | p99: %.3f ms%n",System.getProperty("java.vm.name"),System.getProperty("java.version"),System.getProperty("os.name"),System.getProperty("os.arch"),Runtime.getRuntime().availableProcessors(),ManagementFactory.getRuntimeMXBean().getInputArguments(),operations,concurrency,seconds,operations/seconds,Arrays.stream(latency).average().orElse(0)/1e6,percentile(latency,.50)/1e6,percentile(latency,.95)/1e6,percentile(latency,.99)/1e6);
    }
    private static long percentile(long[] values,double p){return values[Math.min(values.length-1,(int)Math.ceil(values.length*p)-1)];}
}
