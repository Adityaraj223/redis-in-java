package com.jredis.benchmarks;
import org.openjdk.jmh.annotations.*;
import java.util.*;
import java.util.concurrent.*;

/** Isolates collection lookup cost; it does not measure database or TCP throughput. */
@State(Scope.Thread)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations=3,time=1)
@Measurement(iterations=5,time=1)
@Fork(2)
public class MapBenchmark {
    @Param({"1000","10000","100000"}) public int keys;
    private Map<Integer,String> hash,concurrent;
    private int cursor;
    @Setup public void setup(){hash=new HashMap<>();concurrent=new ConcurrentHashMap<>();for(int i=0;i<keys;i++){hash.put(i,"value");concurrent.put(i,"value");}}
    @Benchmark public String hashMapRead(){return hash.get((cursor++&Integer.MAX_VALUE)%keys);}
    @Benchmark public String concurrentHashMapRead(){return concurrent.get((cursor++&Integer.MAX_VALUE)%keys);}
}
