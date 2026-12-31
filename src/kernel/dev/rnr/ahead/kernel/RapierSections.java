package dev.rnr.ahead.kernel;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

// One mirror per Rapier scene. A false positive only costs a normal Sable update.
public final class RapierSections {
    public interface View {
        boolean ahead$untouchedScene();
        boolean ahead$unusedVoxel(int x,int y,int z);
    }

    private final LongOpenHashSet sections=new LongOpenHashSet();
    private long handle;
    private Thread owner;
    private volatile boolean uncertain;
    private static long uploads,removals,skipped,kept;
    private static volatile boolean fault;

    static void reset(){
        uploads=removals=skipped=kept=0;
        fault=false;
    }

    static boolean invalid(){return fault;}
    public static long skipped(){return skipped;}
    public static long kept(){return kept;}
    static String status(){
        return "uploads="+uploads+" removals="+removals+" skipped="+skipped+" kept="+kept+" fault="+(fault?1:0);
    }

    public void start(long scene,Thread server){
        if(server!=Thread.currentThread()){fault=uncertain=true;return;}
        handle=scene;
        owner=server;
        sections.clear();
    }

    // Same signed coordinate packing as Rapier's pack_section_pos and SectionPos.asLong.
    private static long key(int x,int y,int z){
        return ((long)x<<42) | ((long)(z&0x3fffff)<<20) | (y&0xfffff);
    }

    private boolean matches(long scene){
        if(fault || uncertain)return false;
        if(owner!=Thread.currentThread() || handle!=scene){fault=uncertain=true;return false;}
        return true;
    }

    // Even an upload followed by removal invalidates this shortcut for the rest of the session.
    public boolean untouched(long scene){
        return matches(scene) && uploads==0 && removals==0 && sections.isEmpty();
    }

    public void upload(long scene,int x,int y,int z){
        if(!matches(scene))return;
        sections.add(key(x,y,z));
        uploads++;
    }

    public void remove(long scene,int x,int y,int z){
        if(!matches(scene))return;
        sections.remove(key(x,y,z));
        removals++;
    }

    public boolean unused(long scene,int x,int y,int z,int dx,int dy,int dz){
        if(!matches(scene) || ((dx|dy|dz)&~15)!=0)return false;
        // Only a face at 0/15 can put one of the six writes in a different section.
        if(sections.contains(key(x,y,z))
                || dx==0 && sections.contains(key(x-1,y,z)) || dx==15 && sections.contains(key(x+1,y,z))
                || dy==0 && sections.contains(key(x,y-1,z)) || dy==15 && sections.contains(key(x,y+1,z))
                || dz==0 && sections.contains(key(x,y,z-1)) || dz==15 && sections.contains(key(x,y,z+1))){
            kept++;
            return false;
        }
        skipped++;
        return true;
    }
}
