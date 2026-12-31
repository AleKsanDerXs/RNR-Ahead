package dev.rnr.ahead.kernel;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Private to one region index on the server thread. Published lists never alias a cached page. */
public abstract class OwnerPages<T,P> {
    static final int WIDTH=64, SKIP=-2;
    private final ArrayList<Page> pages=new ArrayList<>();
    private final IdentityHashMap<T,Boolean> retired=new IdentityHashMap<>();
    private final HashMap<Integer,Integer> sizes=new HashMap<>();
    public int reused, rebuilt;

    protected abstract T[] array(int n);
    protected abstract P position(T ticker);
    protected abstract boolean immutable(P pos);
    protected abstract boolean sameChunk(P a,P b);
    protected abstract int route(T ticker,P pos);
    protected abstract boolean current(P pos,int owner);

    public final void removed(T ticker){ retired.put(ticker,Boolean.TRUE); }

    private final class Page {
        final T[] entries=array(WIDTH);
        final Object[] positions=new Object[WIDTH];
        final int[] owner=new int[WIDTH], ends=new int[WIDTH], anchors=new int[WIDTH];
        int chunks;
        boolean ready;

        @SuppressWarnings("unchecked")
        P saved(int slot){ return (P)positions[slot]; }

        void update(List<T> input,int base,int count){
            boolean clean=ready && count==WIDTH;
            ready=false;
            if(clean){
                for(int j=0;j<chunks;j++){
                    int i=anchors[j];
                    if(!current(saved(i),owner[i])){ clean=false; break; }
                }
            }
            boolean retain=count==WIDTH;
            for(int i=0;i<count;i++){
                T ticker=input.get(base+i);
                P pos=position(ticker);
                if(clean && ticker==entries[i] && pos==positions[i] &&
                        (retired.isEmpty() || !retired.containsKey(ticker))){
                    continue;
                }
                // Any earlier prefix has already passed both identity and live owner checks.
                clean=false;
                entries[i]=ticker;
                positions[i]=pos;
                int id=owner[i]=route(ticker,pos);
                retain &= id!=SKIP && pos!=null && immutable(pos);
            }
            if(clean){
                ready=true;
                reused++;
                return;
            }
            rebuilt++;
            if(count<WIDTH){
                java.util.Arrays.fill(entries,count,WIDTH,null);
                java.util.Arrays.fill(positions,count,WIDTH,null);
            }
            chunks=0;
            int start=0;
            for(int i=0;i<count;i++){
                if(retain && (i==0 || !sameChunk(saved(i-1),saved(i))))anchors[chunks++]=i;
                if(owner[i]!=owner[start]){
                    ends[start]=i;
                    start=i;
                }
            }
            ends[start]=count;
            ready=retain;
        }
    }

    // The reference pass itself repairs absent positions. Check before it runs.
    public final void checkPositions(Map<T,P> positions){
        for(Page page:pages)for(int i=0;i<WIDTH;i++)
            if(page.positions[i]!=null && positions.get(page.entries[i])==null)
                throw new IllegalStateException("page lost a fallback position");
    }

    public final int group(List<T> input,Map<Integer,List<T>> output){
        if(!output.isEmpty())throw new IllegalArgumentException("nonempty grouping target");
        reused=rebuilt=0;
        int n=input.size(), blocks=(n+WIDTH-1)/WIDTH;
        while(pages.size()>blocks)pages.remove(pages.size()-1);
        while(pages.size()<blocks)pages.add(new Page());
        ObjectArrayList<T> dest=null;
        int last=SKIP,missing=0;
        for(int p=0;p<blocks;p++){
            Page page=pages.get(p);
            int base=p*WIDTH, count=Math.min(WIDTH,n-base);
            page.update(input,base,count);
            for(int i=0;i<count;i=page.ends[i]){
                int id=page.owner[i];
                if(id==SKIP)continue;
                if(id!=last){
                    dest=(ObjectArrayList<T>)output.get(id);
                    if(dest==null){
                        dest=new ObjectArrayList<>(sizes.getOrDefault(id,WIDTH));
                        output.put(id,dest);
                    }
                    last=id;
                }
                int length=page.ends[i]-i;
                dest.addElements(dest.size(),page.entries,i,length);
                if(id==-1)missing+=length;
            }
        }
        retired.clear();
        sizes.clear();
        for(var e:output.entrySet())sizes.put(e.getKey(),e.getValue().size());
        return missing;
    }
}
