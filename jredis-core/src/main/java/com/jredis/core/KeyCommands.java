package com.jredis.core;

import com.jredis.protocol.Resp;
import java.util.*;
import static com.jredis.core.Engine.*;

final class KeyCommands {
    static void register(Engine e) {
        e.register("DEL",1,-1,true,(db,s,a)-> {long n=0;for(byte[] b:a){Key k=new Key(b);if(db.get(s,k)!=null){db.db(s).remove(k);db.touch(s.database,k);n++;}}return n;});
        e.register("EXISTS",1,-1,false,(db,s,a)->a.stream().filter(b->db.get(s,new Key(b))!=null).count());
        e.register("TYPE",1,1,false,(db,s,a)->{Entry v=db.get(s,key(a,0));return new Resp.Simple(v==null?"none":v.type.name().toLowerCase(Locale.ROOT));});
        e.register("KEYS",1,1,false,(db,s,a)->{db.expireDue();return bulk(db.db(s).keySet().stream().filter(k->glob(a.getFirst(),k.bytes())).sorted().toList());});
        e.register("RANDOMKEY",0,0,false,(db,s,a)->{db.expireDue();List<Key> keys=new ArrayList<>(db.db(s).keySet());return keys.isEmpty()?null:keys.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(keys.size())).bytes();});
        e.register("RENAME",2,2,true,(db,s,a)->{
            Key old=key(a,0),next=key(a,1);Entry v=db.get(s,old);if(v==null)throw new DbException("ERR no such key");
            if(!old.equals(next)){db.db(s).remove(old);db.db(s).put(next,v);db.touch(s.database,old);db.touch(s.database,next);if(v.expiresAt!=0)db.deadline(s,next,v,v.expiresAt);}return Resp.OK;
        });
        e.register("SCAN",1,-1,false,KeyCommands::scan);
        e.register("EXPIRE",2,2,true,(db,s,a)->expire(db,s,a,1000,false));
        e.register("PEXPIRE",2,2,true,(db,s,a)->expire(db,s,a,1,false));
        e.register("EXPIREAT",2,2,true,(db,s,a)->expire(db,s,a,1000,true));
        e.register("TTL",1,1,false,(db,s,a)->ttl(db,s,a,1000));
        e.register("PTTL",1,1,false,(db,s,a)->ttl(db,s,a,1));
        e.register("PERSIST",1,1,true,(db,s,a)->{Key k=key(a,0);Entry v=db.get(s,k);if(v==null||v.expiresAt==0)return 0L;db.deadline(s,k,v,0);return 1L;});
    }
    private static Object expire(Engine db,Session s,List<byte[]> a,long scale,boolean absolute) {
        long at;try{at=Math.multiplyExact(integer(a.get(1)),scale);if(!absolute)at=Math.addExact(db.now(),at);}
        catch(ArithmeticException ex){throw new DbException("ERR invalid expire time");}
        Key k=key(a,0);Entry v=db.get(s,k);if(v==null)return 0L;
        // Timestamp zero denotes persistent internally, so expired timestamps are removed directly.
        if(at<=db.now()){db.db(s).remove(k);db.touch(s.database,k);}else db.deadline(s,k,v,at);return 1L;
    }
    private static Object ttl(Engine db,Session s,List<byte[]> a,long scale) {
        Entry v=db.get(s,key(a,0));if(v==null)return -2L;if(v.expiresAt==0)return -1L;return Math.max(0,(v.expiresAt-db.now())/scale);
    }
    private static Object scan(Engine db,Session s,List<byte[]> a) {
        long cursor=integer(a.getFirst());if(cursor<0)throw new DbException("ERR invalid cursor");
        byte[] pattern=Resp.bytes("*");long count=10;
        for(int i=1;i<a.size();i+=2){if(i+1>=a.size())throw new DbException("ERR syntax error");String option=Resp.text(a.get(i)).toUpperCase(Locale.ROOT);
            if(option.equals("MATCH"))pattern=a.get(i+1);else if(option.equals("COUNT")){count=integer(a.get(i+1));if(count<=0||count>100000)throw new DbException("ERR COUNT must be 1..100000");}else throw new DbException("ERR syntax error");}
        db.expireDue();List<Key> keys=db.db(s).keySet().stream().sorted().toList();
        int start=(int)Math.min(cursor,keys.size()),end=(int)Math.min((long)keys.size(),start+count);List<Object> result=new ArrayList<>();
        for(int i=start;i<end;i++)if(glob(pattern,keys.get(i).bytes()))result.add(keys.get(i).bytes());
        return List.of(Resp.bytes(end==keys.size()?"0":Integer.toString(end)),result);
    }
}
