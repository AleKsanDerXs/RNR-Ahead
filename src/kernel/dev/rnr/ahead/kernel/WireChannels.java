package dev.rnr.ahead.kernel;

import java.util.AbstractMap;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentMap;

/** Short-lived view for Drive By Wire's three computeIfAbsent write sites. */
public final class WireChannels extends AbstractMap<String,Integer> {
    private final ConcurrentMap<Long,Map<String,Integer>> sources;
    private final Long key;

    public WireChannels(ConcurrentMap<Long,Map<String,Integer>> sources,Long key){
        this.sources=sources;
        this.key=key;
    }

    private Map<String,Integer> snapshot(){return sources.getOrDefault(key,Map.of());}
    @Override public Set<Entry<String,Integer>> entrySet(){return snapshot().entrySet();}
    @Override public boolean isEmpty(){return !sources.containsKey(key);}

    @Override public Integer put(String channel,Integer value){
        for(;;){
            Map<String,Integer> old=sources.get(key);
            if(old==null){
                if(sources.putIfAbsent(key,Collections.singletonMap(channel,value))==null)return null;
                continue;
            }
            Integer previous=old.get(channel);
            if(value.equals(previous))return previous;
            var next=new HashMap<>(old);
            next.put(channel,value);
            if(sources.replace(key,old,Collections.unmodifiableMap(next)))return previous;
        }
    }

    @Override public Integer remove(Object channel){
        for(;;){
            var old=sources.get(key);
            if(old==null)return null;
            Integer previous=old.get(channel);
            if(previous==null)return null;
            if(old.size()==1){
                if(sources.remove(key,old))return previous;
            }else{
                var next=new HashMap<>(old);
                next.remove(channel);
                if(sources.replace(key,old,Collections.unmodifiableMap(next)))return previous;
            }
        }
    }

    @Override public void putAll(Map<? extends String,? extends Integer> values){
        if(values.isEmpty())return;
        sources.compute(key,(unused,old)->{
            var next=old==null?new HashMap<String,Integer>():new HashMap<>(old);
            next.putAll(values);
            return Collections.unmodifiableMap(next);
        });
    }
}
