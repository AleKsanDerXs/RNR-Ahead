package dev.rnr.ahead.kernel;

/** Only the server thread may issue or consume a ticket. Never retain a world across a drain. */
final class RegionAdmission {
    enum Mode { START, SHIPS, FOLLOW }
    record Ticket(Mode mode,int due){
        boolean discover(boolean present){
            return mode==Mode.SHIPS || (mode==Mode.FOLLOW && present);
        }
    }

    private Ticket pending;
    private Ticket deferred;
    private long delayedStarts, delayedTicks;

    // A pending start never owns a region. Keep the ticket revocable until a clean tick boundary.
    boolean quiescent(Ticket ticket, boolean backlog){
        if(!current(ticket))return false;
        if(!backlog)return true;
        if(deferred!=ticket){
            deferred=ticket;
            delayedStarts++;
        }
        delayedTicks++;
        return false;
    }

    String delayStatus(){
        return "admissionWaiting="+(pending!=null && pending==deferred)
            +" delayedStarts="+delayedStarts+" delayedTicks="+delayedTicks;
    }

    void reset(){
        stop();
        deferred=null;
        delayedStarts=delayedTicks=0;
    }

    private boolean following, waitingForArena;
    private int lastMotion, retries;

    // A burst of teleports must not keep rebuilding and discarding the worker pool.
    void motion(int now){
        if(!following){stop();return;}
        retries=retries==0 || Integer.compareUnsigned(now-lastMotion,80)>=0 ? 1 : Math.min(6,retries+1);
        lastMotion=now;
        int delay=1<<retries;
        if(pending!=null)delay=Math.max(delay,pending.due()-now);
        pending=new Ticket(Mode.FOLLOW,now+delay);
    }

    boolean waitingForArena(){return waitingForArena;}

    // Preserve an existing FOLLOW request, including its initial startup delay.
    // Only the explicit lifecycle fence can opt into this pause.
    void expedition(int now){
        if(!following){stop();return;}
        waitingForArena=true;
        topology(now);
    }

    boolean arenaReady(Ticket ticket,int now,boolean idle){
        if(!waitingForArena || !current(ticket))return false;
        if(idle)return true;
        pending=new Ticket(Mode.FOLLOW,now+20);
        return false;
    }

    void request(Mode mode,int now,int delay){
        waitingForArena=false;
        retries=0;
        following=mode==Mode.FOLLOW;
        pending=new Ticket(mode,now+delay);
    }

    void stop(){
        waitingForArena=false;
        retries=0;
        following=false;
        pending=null;
    }

    boolean following(){return following;}
    boolean pending(){return pending!=null;}

    // Give Sable one whole serial tick to publish a new roster. Replace stale tickets
    // without clearing a simultaneous expedition pause.
    void topology(int now){
        // Loading an existing ship during boot must never shorten the startup delay.
        if(following)pending=new Ticket(Mode.FOLLOW,now+(pending==null?2:Math.max(2,pending.due()-now)));
        else stop();
    }

    Ticket due(int tick){
        return pending!=null && tick-pending.due()>=0?pending:null;
    }

    boolean current(Ticket ticket){
        return ticket!=null && pending==ticket;
    }

    boolean accept(Ticket ticket){
        if(!current(ticket))return false;
        waitingForArena=false;
        pending=null;
        return true;
    }
}
