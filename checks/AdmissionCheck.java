package dev.rnr.ahead.kernel;

public final class AdmissionCheck {
    static void check(boolean b) {
        if (!b) throw new AssertionError("invalid admission transition");
    }
    public static void main(String[] args) {
        RegionAdmission queue = new RegionAdmission();
        int tick = Integer.MAX_VALUE - 3;
        for (RegionAdmission.Mode mode : RegionAdmission.Mode.values()) {
            queue.reset();
            queue.request(mode, tick, 2);
            check(queue.due(tick+1) == null);
            var original = queue.due(tick+2);
            for (int i=2; i<82; i++) {
                check(!queue.quiescent(queue.due(tick+i), true));
                check(queue.current(original));
            }
            check(queue.delayStatus().equals("admissionWaiting=true delayedStarts=1 delayedTicks=80"));
            check(queue.quiescent(original, false));
            // A nested stop invalidates a successful first check during the drain.
            queue.stop();
            check(!queue.quiescent(original,false) && !queue.accept(original));
        }
        queue.reset();
        queue.request(RegionAdmission.Mode.FOLLOW,tick,1);
        var old = queue.due(tick+1);
        check(!queue.quiescent(old,true));
        queue.topology(tick+2);
        check(queue.due(tick+3)==null && !queue.quiescent(old,false));
        var fresh = queue.due(tick+4);
        check(queue.quiescent(fresh,false) && !queue.accept(old));
        check(queue.accept(fresh) && !queue.pending() && queue.following());
        queue.expedition(tick+5);
        var arena = queue.due(tick+7);
        check(!queue.arenaReady(arena,tick+7,false) && !queue.current(arena));
        var next = queue.due(tick+27);
        check(queue.arenaReady(next,tick+27,true) && !queue.quiescent(next,true));
        check(queue.quiescent(next,false) && queue.accept(next));
        queue.reset();
        check(!queue.pending() && !queue.following() && !queue.waitingForArena());
        check(queue.delayStatus().equals("admissionWaiting=false delayedStarts=0 delayedTicks=0"));
        System.out.println("[admission-155] PASS");
    }
}
