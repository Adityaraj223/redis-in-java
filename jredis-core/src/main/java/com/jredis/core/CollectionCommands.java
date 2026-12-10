package com.jredis.core;

import com.jredis.protocol.Resp;
import java.util.*;
import static com.jredis.core.Engine.*;

/** Handlers grouped by value type; validation precedes mutation. */
final class CollectionCommands {
    static void register(Engine e) { lists(e);hashes(e);sets(e);sortedSets(e); }
    private static Entry collection(Engine db,Session s,Key k,Entry.Type type) {
        Entry v=db.typed(s,k,type);
        if(v==null){Object value=switch(type){case LIST->new ArrayList<Key>();case HASH->new HashMap<Key,Key>();case SET->new HashSet<Key>();case ZSET->new HashMap<Key,Double>();default->throw new AssertionError();};v=db.create(s,k,type,value);}return v;
    }
    private static int index(long index,int size){long i=index<0?size+index:index;return i<0||i>=size?-1:(int)i;}
    private static int[] range(long from,long to,int size){long start=from<0?Math.max(0,size+from):from,end=to<0?size+to:to;return new int[]{(int)Math.min(size,start),(int)Math.max(-1,Math.min(size-1L,end))};}
    private static void lists(Engine e) {
        for(String name:List.of("LPUSH","RPUSH")) e.register(name,2,-1,true,(db,s,a)->{
            Key k=key(a,0);Entry v=collection(db,s,k,Entry.Type.LIST);
            for(int i=1;i<a.size();i++)if(name.equals("LPUSH"))v.list().add(0,key(a,i));else v.list().add(key(a,i));db.changed(s,k,v);return (long)v.list().size();
        });
        for(String name:List.of("LPOP","RPOP")) e.register(name,1,1,true,(db,s,a)->{Key k=key(a,0);Entry v=db.typed(s,k,Entry.Type.LIST);if(v==null)return null;Key result=v.list().remove(name.equals("LPOP")?0:v.list().size()-1);db.changed(s,k,v);return result.bytes();});
        e.register("LLEN",1,1,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.LIST);return v==null?0L:(long)v.list().size();});
        e.register("LRANGE",3,3,false,(db,s,a)->{long from=integer(a.get(1)),to=integer(a.get(2));Entry v=db.typed(s,key(a,0),Entry.Type.LIST);if(v==null)return List.of();int[] r=range(from,to,v.list().size());return r[0]>r[1]?List.of():bulk(v.list().subList(r[0],r[1]+1));});
        e.register("LINDEX",2,2,false,(db,s,a)->{long idx=integer(a.get(1));Entry v=db.typed(s,key(a,0),Entry.Type.LIST);int i=v==null?-1:index(idx,v.list().size());return i<0?null:v.list().get(i).bytes();});
        e.register("LSET",3,3,true,(db,s,a)->{long idx=integer(a.get(1));Key k=key(a,0);Entry v=db.typed(s,k,Entry.Type.LIST);if(v==null)throw new DbException("ERR no such key");int i=index(idx,v.list().size());if(i<0)throw new DbException("ERR index out of range");v.list().set(i,key(a,2));db.changed(s,k,v);return Resp.OK;});
    }
    private static void hashes(Engine e) {
        e.register("HSET",3,-1,true,(db,s,a)->{StringCommands.pairs(a,1);Key k=key(a,0);Entry v=collection(db,s,k,Entry.Type.HASH);long n=0;for(int i=1;i<a.size();i+=2)if(v.hash().put(key(a,i),key(a,i+1))==null)n++;db.changed(s,k,v);return n;});
        e.register("HGET",2,2,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.HASH);Key value=v==null?null:v.hash().get(key(a,1));return value==null?null:value.bytes();});
        e.register("HEXISTS",2,2,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.HASH);return v!=null&&v.hash().containsKey(key(a,1))?1L:0L;});
        e.register("HLEN",1,1,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.HASH);return v==null?0L:(long)v.hash().size();});
        e.register("HKEYS",1,1,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.HASH);return v==null?List.of():bulk(v.hash().keySet());});
        e.register("HVALS",1,1,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.HASH);return v==null?List.of():bulk(v.hash().values());});
        e.register("HGETALL",1,1,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.HASH);List<Object> result=new ArrayList<>();if(v!=null)for(var pair:v.hash().entrySet()){result.add(pair.getKey().bytes());result.add(pair.getValue().bytes());}return result;});
        e.register("HDEL",2,-1,true,(db,s,a)->{Key k=key(a,0);Entry v=db.typed(s,k,Entry.Type.HASH);if(v==null)return 0L;long n=0;for(int i=1;i<a.size();i++)if(v.hash().remove(key(a,i))!=null)n++;if(n>0)db.changed(s,k,v);return n;});
        e.register("HINCRBY",3,3,true,(db,s,a)->{long delta=integer(a.get(2));Key k=key(a,0);Entry v=db.typed(s,k,Entry.Type.HASH);Key old=v==null?null:v.hash().get(key(a,1));long next=add(old==null?0:integer(old.bytes()),delta);if(v==null)v=collection(db,s,k,Entry.Type.HASH);v.hash().put(key(a,1),new Key(Resp.bytes(Long.toString(next))));db.changed(s,k,v);return next;});
    }
    private static void sets(Engine e) {
        e.register("SADD",2,-1,true,(db,s,a)->{Key k=key(a,0);Entry v=collection(db,s,k,Entry.Type.SET);long n=0;for(int i=1;i<a.size();i++)if(v.set().add(key(a,i)))n++;if(n>0)db.changed(s,k,v);return n;});
        e.register("SREM",2,-1,true,(db,s,a)->{Key k=key(a,0);Entry v=db.typed(s,k,Entry.Type.SET);if(v==null)return 0L;long n=0;for(int i=1;i<a.size();i++)if(v.set().remove(key(a,i)))n++;if(n>0)db.changed(s,k,v);return n;});
        e.register("SMEMBERS",1,1,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.SET);return v==null?List.of():bulk(v.set());});
        e.register("SISMEMBER",2,2,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.SET);return v!=null&&v.set().contains(key(a,1))?1L:0L;});
        e.register("SCARD",1,1,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.SET);return v==null?0L:(long)v.set().size();});
        for(String name:List.of("SUNION","SINTER","SDIFF"))e.register(name,1,-1,false,(db,s,a)->{
            Set<Key> result=new HashSet<>();for(int i=0;i<a.size();i++){Entry v=db.typed(s,key(a,i),Entry.Type.SET);Set<Key> current=v==null?Set.of():v.set();if(i==0||name.equals("SUNION"))result.addAll(current);else if(name.equals("SINTER"))result.retainAll(current);else result.removeAll(current);}return bulk(result);
        });
    }
    private static double score(byte[] value) {
        try{String text=Resp.text(value);double n=text.equalsIgnoreCase("+inf")||text.equalsIgnoreCase("inf")?Double.POSITIVE_INFINITY:text.equalsIgnoreCase("-inf")?Double.NEGATIVE_INFINITY:Double.parseDouble(text);if(Double.isNaN(n))throw new NumberFormatException();return n==0?0:n;}
        catch(NumberFormatException ex){throw new DbException("ERR value is not a valid float");}
    }
    private static byte[] format(double n){return Resp.bytes(n==Double.POSITIVE_INFINITY?"inf":n==Double.NEGATIVE_INFINITY?"-inf":n==Math.rint(n)&&Math.abs(n)<1e18?Long.toString((long)n):Double.toString(n));}
    private static List<Key> ordered(Entry v){return v.zset().keySet().stream().sorted(Comparator.<Key>comparingDouble(k->v.zset().get(k)).thenComparing(Comparator.naturalOrder())).toList();}
    private static void sortedSets(Engine e) {
        e.register("ZADD",3,-1,true,(db,s,a)->{StringCommands.pairs(a,1);List<Double> scores=new ArrayList<>();for(int i=1;i<a.size();i+=2)scores.add(score(a.get(i)));Key k=key(a,0);Entry v=collection(db,s,k,Entry.Type.ZSET);long n=0;for(int i=1;i<a.size();i+=2)if(v.zset().put(key(a,i+1),scores.get((i-1)/2))==null)n++;db.changed(s,k,v);return n;});
        e.register("ZREM",2,-1,true,(db,s,a)->{Key k=key(a,0);Entry v=db.typed(s,k,Entry.Type.ZSET);if(v==null)return 0L;long n=0;for(int i=1;i<a.size();i++)if(v.zset().remove(key(a,i))!=null)n++;if(n>0)db.changed(s,k,v);return n;});
        e.register("ZSCORE",2,2,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.ZSET);Double n=v==null?null:v.zset().get(key(a,1));return n==null?null:format(n);});
        e.register("ZCARD",1,1,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.ZSET);return v==null?0L:(long)v.zset().size();});
        e.register("ZRANK",2,2,false,(db,s,a)->{Entry v=db.typed(s,key(a,0),Entry.Type.ZSET);if(v==null)return null;int rank=ordered(v).indexOf(key(a,1));return rank<0?null:(long)rank;});
        e.register("ZRANGE",3,4,false,(db,s,a)->{long from=integer(a.get(1)),to=integer(a.get(2));boolean scores=a.size()==4;if(scores&&!Resp.text(a.get(3)).equalsIgnoreCase("WITHSCORES"))throw new DbException("ERR syntax error");Entry v=db.typed(s,key(a,0),Entry.Type.ZSET);if(v==null)return List.of();List<Key> keys=ordered(v);int[] r=range(from,to,keys.size());List<Object> result=new ArrayList<>();for(int i=r[0];i<=r[1];i++){Key k=keys.get(i);result.add(k.bytes());if(scores)result.add(format(v.zset().get(k)));}return result;});
        e.register("ZINCRBY",3,3,true,(db,s,a)->{double delta=score(a.get(1));Key k=key(a,0);Entry v=db.typed(s,k,Entry.Type.ZSET);double next=(v==null?0:v.zset().getOrDefault(key(a,2),0.0))+delta;if(Double.isNaN(next))throw new DbException("ERR resulting score is not a number (NaN)");if(v==null)v=collection(db,s,k,Entry.Type.ZSET);v.zset().put(key(a,2),next);db.changed(s,k,v);return format(next);});
    }
}
