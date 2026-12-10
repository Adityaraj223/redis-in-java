package com.jredis.core;
import com.jredis.protocol.Resp;
import java.util.*;
final class ServerCommands {
    static void register(Engine e) {
        e.register("PING",0,1,false,(db,s,a)->s.subscriptions()>0?List.of("pong",a.isEmpty()?new byte[0]:a.getFirst()):a.isEmpty()?new Resp.Simple("PONG"):a.getFirst());
        e.register("ECHO",1,1,false,(db,s,a)->a.getFirst());
        e.register("QUIT",0,0,false,(db,s,a)->Resp.OK);
        e.register("INFO",0,1,false,(db,s,a)->Resp.bytes(db.info()));
        e.register("SELECT",1,1,false,(db,s,a)->{long n=Engine.integer(a.getFirst());if(n<0||n>=16)throw new DbException("ERR DB index is out of range");s.database=(int)n;return Resp.OK;});
        e.register("DBSIZE",0,0,false,(db,s,a)->{db.expireDue();return (long)db.db(s).size();});
        e.register("FLUSHDB",0,0,true,(db,s,a)->{for(Key k:new ArrayList<>(db.db(s).keySet()))db.touch(s.database,k);db.db(s).clear();return Resp.OK;});
        e.register("FLUSHALL",0,0,true,(db,s,a)->{for(int d=0;d<16;d++){for(Key k:db.databases.get(d).keySet())db.touch(d,k);db.databases.get(d).clear();}return Resp.OK;});
        // Metadata subset sufficient for inspection, not Redis 7 command-doc introspection.
        e.register("COMMAND",0,0,false,(db,s,a)->db.commands.values().stream().map(c->List.of(c.name().toLowerCase(Locale.ROOT),(long)(c.maximum()==c.minimum()?c.minimum()+1:-(c.minimum()+1)),List.of(c.write()?"write":"readonly"),0L,0L,0L)).toList());
    }
}
