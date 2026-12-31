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
    private boolean following, waitingForArena;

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
        following=mode==Mode.FOLLOW;
        pending=new Ticket(mode,now+delay);
    }

    void stop(){
        waitingForArena=false;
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
