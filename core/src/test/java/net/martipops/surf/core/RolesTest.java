package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RolesTest {
    private static final UUID ALEX = UUID.fromString("00000000-0000-0000-0000-0000000000a1"),
        SAM = UUID.fromString("00000000-0000-0000-0000-0000000000b2");

    @Test
    void addRemoveAndReadBack() {
        Roles r = new Roles();
        assertTrue(r.add(Roles.Role.BUILDER, ALEX, "Alex"));
        assertFalse(r.add(Roles.Role.BUILDER, ALEX, "Alex2"), "already on it (the name follows)");
        assertTrue(r.add(Roles.Role.MAP_LOADER, SAM, "Sam"));
        assertTrue(r.has(Roles.Role.BUILDER, ALEX) && !r.has(Roles.Role.MAP_LOADER, ALEX));
        assertEquals(ALEX, r.byName(Roles.Role.BUILDER, "alex2"));
        assertNull(r.byName(Roles.Role.BUILDER, "Sam"));
        List<String> problems = new ArrayList<>();
        Roles back = Roles.parse(r.encode(), problems);
        assertTrue(problems.isEmpty(), problems.toString());
        assertEquals(List.of("Alex2"), back.names(Roles.Role.BUILDER));
        assertEquals(List.of("Sam"), back.names(Roles.Role.MAP_LOADER));
        assertTrue(back.remove(Roles.Role.BUILDER, ALEX));
        assertFalse(back.remove(Roles.Role.BUILDER, ALEX));
    }

    @Test
    void badLinesAreReportedAndLeftOut() {
        List<String> problems = new ArrayList<>();
        Roles r = Roles.parse("# a comment\nbuilder not-a-uuid Alex\nwizard " + ALEX + " Alex\nbuilder\nmaploader " + SAM + "\n", problems);
        assertEquals(3, problems.size(), problems.toString());
        assertTrue(r.has(Roles.Role.MAP_LOADER, SAM), "a line without a name keeps the UUID");
        assertEquals(Roles.Role.MAP_LOADER, Roles.Role.byId("MapLoader"));
    }
}
