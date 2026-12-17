package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The section screen's undo steps and corner drags (SectionEdits): an edit during a drag ends the drag. */
class SectionEditsTest {
    private static final Section BOX = SectionDraft.Preset.BOX.section();
    /** Box edge 1 is its right side; a corner added halfway up it. */
    private static final int RIGHT_EDGE = 1;
    private static final Section.Corner RIGHT_MIDDLE = new Section.Corner(0.5, 0);
    /** Where the box's bottom left (last in its list) is dragged: a little in. */
    private static final Section.Corner IN_A_LITTLE = new Section.Corner(-0.45, 0.45);
    /** A dragged corner moves this share of the way to the middle (stays a good section, mirrored or not). */
    private static final double TOWARD_MIDDLE = 0.9;

    private static SectionEdits withAddedCorner(boolean mirror) {
        SectionEdits e = new SectionEdits(BOX);
        assertTrue(e.take(SectionDraft.added(BOX, RIGHT_EDGE, RIGHT_MIDDLE, mirror)));
        return e;
    }

    private static int last(SectionEdits e) {
        return e.section().points().size() - 1;
    }

    /** The last corner a little toward the middle (with Mirror on, the last is the added corner's mirror image). */
    private static Section.Corner lastInALittle(SectionEdits e) {
        Section.Corner c = e.section().points().get(last(e));
        return new Section.Corner(c.x() * TOWARD_MIDDLE, c.y() * TOWARD_MIDDLE);
    }

    /** Add a corner, hold the last corner, undo, then move and let go: the drag is gone, not past the list's end. */
    @ParameterizedTest(name = "mirror {0}")
    @ValueSource(booleans = {false, true})
    void undoWhileHoldingTheLastCornerEndsTheDrag(boolean mirror) {
        SectionEdits e = withAddedCorner(mirror);
        e.startDrag(last(e));
        assertTrue(e.undo());
        assertEquals(BOX, e.section());
        assertEquals(SectionEdits.NONE, e.dragging());
        assertFalse(e.dragTo(lastInALittle(e), mirror), "motion after the undo moves nothing");
        assertFalse(e.endDrag(), "the release after the undo ends nothing");
        assertEquals(BOX, e.section());
        assertFalse(e.canUndo());
    }

    /** A drag that has moved is its own undo step: undo mid-drag goes back to before it, then to before the add. */
    @ParameterizedTest(name = "mirror {0}")
    @ValueSource(booleans = {false, true})
    void undoMidDragUndoesTheDragSoFar(boolean mirror) {
        SectionEdits e = withAddedCorner(mirror);
        Section added = e.section();
        Section.Corner to = lastInALittle(e);
        e.startDrag(last(e));
        assertTrue(e.dragTo(to, mirror));
        assertTrue(e.canUndo());
        assertTrue(e.undo());
        assertEquals(added, e.section());
        assertFalse(e.dragTo(to, mirror));
        assertTrue(e.undo());
        assertEquals(BOX, e.section());
    }

    /** Another section taken mid-drag (a preset, an added or removed corner) ends the drag, kept as a step. */
    @Test
    void takingASectionMidDragEndsTheDrag() {
        SectionEdits e = withAddedCorner(false);
        Section.Corner to = lastInALittle(e);
        e.startDrag(last(e));
        assertTrue(e.dragTo(to, false));
        Section dragged = e.section();
        Section v = SectionDraft.Preset.V.section();
        assertTrue(e.take(v));
        assertEquals(SectionEdits.NONE, e.dragging());
        assertFalse(e.dragTo(to, false), "the V's corners are not the box's");
        assertEquals(v, e.section());
        assertTrue(e.undo());
        assertEquals(dragged, e.section());
    }

    /** Letting go is one undo step for the whole drag; a drag that went nowhere is none. */
    @Test
    void aDragIsOneStep() {
        SectionEdits e = new SectionEdits(BOX);
        e.startDrag(last(e));
        assertTrue(e.endDrag());
        assertFalse(e.canUndo());
        e.startDrag(last(e));
        assertTrue(e.dragTo(new Section.Corner(-0.48, 0.5), false));
        assertTrue(e.dragTo(IN_A_LITTLE, false));
        assertTrue(e.endDrag());
        assertTrue(e.undo());
        assertEquals(BOX, e.section());
        assertFalse(e.canUndo());
    }
}
