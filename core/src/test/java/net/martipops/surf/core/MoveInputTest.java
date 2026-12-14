package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MoveInputTest {
    private static final double KEY = 450;

    @Test
    void keysLineShowsWhatThePhysicsGot() {
        assertEquals("_ _ _ _", MoveInput.NONE.keys());
        assertEquals("W _ _ D", new MoveInput(KEY, KEY, 0, 0, false, false).keys());
        assertEquals("_ A S _  jump", new MoveInput(-KEY, -KEY, 0, 0, true, false).keys());
        assertEquals("_ _ _ D  jump  duck", new MoveInput(0, KEY, 0, 0, true, true).keys());
        // W and S together cancel: neither shows.
        assertEquals("_ A _ _", new MoveInput(0, -KEY, 0, 0, false, false).keys());
    }
}
