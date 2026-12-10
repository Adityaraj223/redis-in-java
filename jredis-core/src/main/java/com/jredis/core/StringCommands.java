package com.jredis.core;

import com.jredis.protocol.Resp;
import java.util.*;
import static com.jredis.core.Engine.*;

final class StringCommands {
    static void register(Engine e) {
        e.register("GET", 1, 1, false, (db,s,a) -> { Entry v = db.typed(s,key(a,0),Entry.Type.STRING); return v == null ? null : v.string().bytes(); });
        e.register("SET", 2, -1, true, StringCommands::set);
        e.register("MSET", 2, -1, true, (db,s,a) -> {
            pairs(a,0);
            for(int i=0;i<a.size();i+=2) db.create(s,key(a,i),Entry.Type.STRING,key(a,i+1));
            return Resp.OK;
        });
        e.register("MGET", 1, -1, false, (db,s,a) -> {
            List<Object> result=new ArrayList<>();
            for(byte[] k:a) { Entry v=db.get(s,new Key(k)); result.add(v==null || v.type!=Entry.Type.STRING ? null : v.string().bytes()); }
            return result;
        });
        e.register("SETNX",2,2,true,(db,s,a)-> { if(db.get(s,key(a,0))!=null)return 0L; db.create(s,key(a,0),Entry.Type.STRING,key(a,1));return 1L; });
        e.register("SETEX",3,3,true,(db,s,a)-> {
            long at=expiry(db,integer(a.get(1)),1000);
            Entry v=db.create(s,key(a,0),Entry.Type.STRING,key(a,2)); db.deadline(s,key(a,0),v,at); return Resp.OK;
        });
        e.register("GETSET",2,2,true,(db,s,a)-> { Entry v=db.typed(s,key(a,0),Entry.Type.STRING); Object old=v==null?null:v.string().bytes(); db.create(s,key(a,0),Entry.Type.STRING,key(a,1));return old; });
        e.register("APPEND",2,2,true,(db,s,a)-> {
            Key k=key(a,0); Entry v=db.typed(s,k,Entry.Type.STRING);
            byte[] old=v==null?new byte[0]:v.string().bytes(), add=a.get(1);
            if((long)old.length+add.length>16*1024*1024)throw new DbException("ERR string exceeds 16 MiB limit");
            byte[] result=Arrays.copyOf(old,old.length+add.length); System.arraycopy(add,0,result,old.length,add.length);
            if(v==null)db.create(s,k,Entry.Type.STRING,new Key(result)); else {v.value=new Key(result); db.changed(s,k,v);} return (long)result.length;
        });
        e.register("STRLEN",1,1,false,(db,s,a)-> {Entry v=db.typed(s,key(a,0),Entry.Type.STRING); return v==null?0L:(long)v.string().size();});
        e.register("INCR",1,1,true,(db,s,a)->increment(db,s,a,1));
        e.register("DECR",1,1,true,(db,s,a)->increment(db,s,a,-1));
        e.register("INCRBY",2,2,true,(db,s,a)->increment(db,s,a,integer(a.get(1))));
        e.register("DECRBY",2,2,true,(db,s,a)-> {
            long delta=integer(a.get(1));
            Key k=key(a,0); Entry v=db.typed(s,k,Entry.Type.STRING); long old=v==null?0:integer(v.string().bytes());
            long next; try {next=Math.subtractExact(old,delta);}catch(ArithmeticException ex){throw new DbException("ERR increment or decrement would overflow");}
            storeNumber(db,s,k,v,next);return next;
        });
    }
    static void pairs(List<byte[]> a,int offset) {if((a.size()-offset)%2!=0)throw new DbException("ERR wrong number of arguments");}
    static long expiry(Engine db,long duration,long multiplier) {
        try { if(duration<=0)throw new ArithmeticException(); return Math.addExact(db.now(),Math.multiplyExact(duration,multiplier)); }
        catch(ArithmeticException ex){throw new DbException("ERR invalid expire time");}
    }
    private static Object set(Engine db,Session s,List<byte[]> a) {
        boolean nx=false,xx=false,keep=false; long at=0;
        for(int i=2;i<a.size();i++) {
            String option=Resp.text(a.get(i)).toUpperCase(Locale.ROOT);
            switch(option) {
                case "NX" -> { if(nx||xx)throw new DbException("ERR syntax error");nx=true; }
                case "XX" -> { if(nx||xx)throw new DbException("ERR syntax error");xx=true; }
                case "KEEPTTL" -> {if(keep||at!=0)throw new DbException("ERR syntax error");keep=true;}
                case "EX", "PX" -> {
                    if(keep||at!=0||++i>=a.size())throw new DbException("ERR syntax error");
                    at=expiry(db,integer(a.get(i)),option.equals("EX")?1000:1);
                }
                default -> throw new DbException("ERR syntax error");
            }
        }
        Key k=key(a,0); Entry old=db.get(s,k);
        if((nx&&old!=null)||(xx&&old==null))return null;
        if(keep&&old!=null)at=old.expiresAt;
        Entry v=db.create(s,k,Entry.Type.STRING,key(a,1)); if(at!=0)db.deadline(s,k,v,at);
        return Resp.OK;
    }
    private static Object increment(Engine db,Session s,List<byte[]> a,long delta) {
        Key k=key(a,0); Entry v=db.typed(s,k,Entry.Type.STRING);
        long next=add(v==null?0:integer(v.string().bytes()),delta); storeNumber(db,s,k,v,next);return next;
    }
    private static void storeNumber(Engine db,Session s,Key k,Entry v,long n) {
        Key value=new Key(Resp.bytes(Long.toString(n)));
        if(v==null)db.create(s,k,Entry.Type.STRING,value);else{v.value=value;db.changed(s,k,v);}
    }
}
