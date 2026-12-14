package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class HandshakeTest {
    @Test
    void theSameProtocolJoins() {
        assertNull(Handshake.refusal("21", "21"));
    }

    @Test
    void anotherProtocolIsRefusedEitherWay() {
        assertEquals("mc-surf versions differ: network protocol 21 on the server, 20 here. Use the same mc-surf on both", Handshake.refusal("21", "20"));
        assertEquals("mc-surf versions differ: network protocol 20 on the server, 21 here. Use the same mc-surf on both", Handshake.refusal("20", "21"));
    }

    @Test
    void anEndThatNeverSaidIsRefused() {
        assertEquals("This server needs mc-surf (network protocol 21)", Handshake.refusal("21", null));
        assertEquals("This server's mc-surf is older than yours (network protocol 21). Use the same mc-surf on both", Handshake.refusal(null, "21"));
    }
}
