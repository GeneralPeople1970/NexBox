package com.nexbox.core.core.system.am;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Scheduling state, guarded by BroadcastManager. The final receiver survives aborts. */
final class BroadcastQueueState {
    static final int FINAL = -1;
    private final int count;
    private final boolean ordered;
    private final boolean hasFinal;
    private final Set<Integer> active = new HashSet<>();
    private int next;
    private boolean finalDispatched;
    private boolean closed;

    BroadcastQueueState(int count, boolean ordered, boolean hasFinal) {
        if (count < 0) throw new IllegalArgumentException("Invalid broadcast receiver count");
        this.count = count;
        this.ordered = ordered;
        this.hasFinal = hasFinal;
    }

    List<Integer> take(boolean abort) {
        ArrayList<Integer> ready = new ArrayList<>();
        if (closed || !active.isEmpty()) return ready;
        if (ordered && abort) next = count;
        while (next < count) {
            int index = next++;
            active.add(index);
            ready.add(index);
            if (ordered) return ready;
        }
        if (active.isEmpty() && hasFinal && !finalDispatched) {
            finalDispatched = true;
            active.add(FINAL);
            ready.add(FINAL);
        }
        return ready;
    }

    boolean complete(int index) { return !closed && active.remove(index); }

    boolean finished() {
        return closed || active.isEmpty() && next == count && (!hasFinal || finalDispatched);
    }

    void close() {
        closed = true;
        active.clear();
    }
}
