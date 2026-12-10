package com.jredis.core;
import java.util.*;
import com.jredis.protocol.Resp;
import static com.jredis.core.Engine.*;
final class PubSubCommands {
    static void register(Engine e) {
        for(String name:List.of("SUBSCRIBE","PSUBSCRIBE","UNSUBSCRIBE","PUNSUBSCRIBE")) {
            boolean remove=name.contains("UNSUBSCRIBE"),pattern=name.startsWith("P");
            e.register(name,remove?0:1,-1,false,(db,s,a)->{
                Set<Key> set=pattern?s.patterns:s.channels;
                List<Key> keys=a.isEmpty()?new ArrayList<>(set):a.stream().map(Key::new).toList();
                if(keys.isEmpty())s.push.accept(Arrays.asList(name.toLowerCase(Locale.ROOT),null,0L));
                for(Key k:keys){if(remove)set.remove(k);else set.add(k);s.push.accept(List.of(name.toLowerCase(Locale.ROOT),k.bytes(),(long)s.subscriptions()));}
                if(s.subscriptions()==0)db.subscribers.remove(s);else db.subscribers.add(s);
                return NoReply.INSTANCE;
            });
        }
        e.register("PUBLISH",2,2,false,(db,s,a)->{
            Key channel=key(a,0);long delivered=0;
            for(Session target:new ArrayList<>(db.subscribers)) {
                if(target.channels.contains(channel)){target.push.accept(List.of("message",a.get(0),a.get(1)));delivered++;}
                for(Key pattern:target.patterns)if(glob(pattern.bytes(),a.get(0))){target.push.accept(List.of("pmessage",pattern.bytes(),a.get(0),a.get(1)));delivered++;}
            }return delivered;
        });
    }
    public enum NoReply { INSTANCE }
}
