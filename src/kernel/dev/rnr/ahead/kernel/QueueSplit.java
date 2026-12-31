package dev.rnr.ahead.kernel;

import java.util.AbstractList;
import java.util.List;

/** Only the coordinator walks this view. Unclassifiable contacts reject the entire pass. */
final class QueueSplit<T> extends AbstractList<T> {
    private List<T> source;
    private int cursor,local;
    private boolean invalid;

    void begin(List<T> list){
        if(source!=null)throw new IllegalStateException("recursive queue observation");
        source=list;
        cursor=local=0;
        invalid=false;
    }

    @Override public T get(int index){
        if(index!=cursor)invalid=true;
        cursor=index+1;
        return source.get(index);
    }
    @Override public int size(){return source.size();}

    void contact(){
        if(cursor<=0)invalid=true;
        local=Math.max(local,cursor);
    }

    int finish(){
        int size=source.size();
        source=null;
        return invalid || cursor!=size ? size : local;
    }
}
