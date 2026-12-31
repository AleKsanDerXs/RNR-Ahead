package dev.rnr.ahead.kernel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** One region pass. Each position is checked against its final state before replaying its transitions. */
public final class GroundBatch<C,S> {
    public record Change<C,S>(long pos,C chunk,S before,S after,int generation){}
    private final ArrayList<Change<C,S>> events=new ArrayList<>();
    private final HashMap<Long,Change<C,S>> latest=new HashMap<>();
    private boolean sealed;
    private int breaks;

    public void add(long pos,C chunk,S before,S after){
        if(sealed)throw new IllegalStateException("closed terrain batch");
        var previous=latest.get(pos);
        int generation=previous==null?0:previous.generation();
        if(previous!=null && (previous.chunk()!=chunk || previous.after()!=before)){
            breaks++;
            generation++;
        }
        var change=new Change<>(pos,chunk,before,after,generation);
        latest.put(pos,change);
        events.add(change);
    }

    public int size(){return events.size();}
    public int breaks(){return breaks;}

    /** current returns null on unload or replacement. Never retry a partially applied batch. */
    public int apply(Function<Change<C,S>,S> current,Consumer<Change<C,S>> write){
        return apply(current,write,change->false);
    }

    /** The alternative may handle a superseded state only on the exact same live chunk. */
    public int apply(Function<Change<C,S>,S> current,Consumer<Change<C,S>> write,
                     Predicate<Change<C,S>> superseded){
        if(sealed)throw new IllegalStateException("duplicate terrain replay");
        sealed=true;
        int delivered=0;
        for(var change:events){
            var last=latest.get(change.pos());
            if(last.generation()!=change.generation())continue;
            S live=current.apply(change);
            if(live==null)continue;
            if(live==last.after())write.accept(change);
            else if(last.generation()!=0 || !superseded.test(change))continue;
            delivered++;
        }
        return delivered;
    }
}
