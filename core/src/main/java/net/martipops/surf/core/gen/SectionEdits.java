package net.martipops.surf.core.gen;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * The section screen's section and its undo steps, with a corner drag in progress. A drag holds an index into the
 * section, so anything else that replaces the section (undo, a preset, an added or removed corner) ends the drag
 * first: the corner dragged so far is one undo step, and later motion and the release do nothing.
 */
public final class SectionEdits {
    /** Undo steps kept; the oldest go first. */
    public static final int UNDO_DEPTH = 64;
    /** No corner being dragged. */
    public static final int NONE = -1;

    private Section section;
    private final Deque<Section> undo = new ArrayDeque<>();
    private int dragging = NONE;
    private Section beforeDrag;

    public SectionEdits(Section start) {
        section = start;
    }

    public Section section() {
        return section;
    }

    /** The corner being dragged, or NONE. */
    public int dragging() {
        return dragging;
    }

    public boolean canUndo() {
        return !undo.isEmpty() || dragMoved();
    }

    /** Takes a section as the new one (ending a drag first), the old one an undo step. False if it is the same. */
    public boolean take(Section s) {
        endDrag();
        if (s.equals(section)) return false;
        push(section);
        section = s;
        return true;
    }

    /** Back one step (a drag in progress is a step of its own). False if there was nothing to undo. */
    public boolean undo() {
        endDrag();
        if (undo.isEmpty()) return false;
        section = undo.pop();
        return true;
    }

    /** Starts dragging corner i (ending any other drag). */
    public void startDrag(int i) {
        endDrag();
        if (i < 0 || i >= section.points().size()) throw new IndexOutOfBoundsException("no corner " + i);
        dragging = i;
        beforeDrag = section;
    }

    /**
     * The dragged corner to a new place (its mirror image too, when mirroring). False if no drag is going on (it was
     * ended by another edit); an IllegalArgumentException if the place breaks a section rule (the section stays).
     */
    public boolean dragTo(Section.Corner at, boolean mirror) {
        if (dragging == NONE) return false;
        section = SectionDraft.moved(section, dragging, at, mirror);
        return true;
    }

    /** Ends a drag in progress: the whole drag is one undo step. False if none was going on. */
    public boolean endDrag() {
        if (dragging == NONE) return false;
        if (dragMoved()) push(beforeDrag);
        dragging = NONE;
        beforeDrag = null;
        return true;
    }

    private boolean dragMoved() {
        return dragging != NONE && !section.equals(beforeDrag);
    }

    private void push(Section s) {
        undo.push(s);
        while (undo.size() > UNDO_DEPTH) undo.removeLast();
    }
}
