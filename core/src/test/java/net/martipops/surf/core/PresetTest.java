package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

class PresetTest {
    @Test
    void cssIsTheMovementDefault() {
        MoveConfig surf = MoveConfig.surf(), bhop = MoveConfig.bhop();
        Physics css = Preset.CSS.physics;
        assertEquals(surf.tickRate, css.tickRate(), 1e-9);
        assertEquals(surf.airAccelerate, css.surfAirAccelerate(), 1e-9);
        assertEquals(bhop.airAccelerate, css.bhopAirAccelerate(), 1e-9);
        assertEquals(surf.gravity, css.gravity(), 1e-9);
        assertEquals(surf.maxVelocity, css.maxVelocity(), 1e-9);
    }

    @Test
    void presetsAreFoundByIdAndBySettings() {
        for (Preset p : Preset.values()) {
            assertSame(p, Preset.byId(p.id));
            assertSame(p, Preset.matching(p.physics));
        }
        assertSame(Preset.KSF, Preset.byId("KSF"));
        assertNull(Preset.byId("nope"));
        Physics mine = new Physics(100, 151, 1000, 800, 3500, true);
        assertNull(Preset.matching(mine), "the player's own mix");
    }

    @Test
    void tagsSayWhatChangesATime() {
        // Every tag ends with the movement code's version (Physics.MOVEMENT, 3 since the tracer's leave fix).
        assertEquals("t66.67-a150-g800-v3500-auto-m3", Preset.CSS.physics.tag(false));
        assertEquals("t66.67-a1000-g800-v3500-auto-m3", Preset.CSS.physics.tag(true));
        assertEquals("t100-a150-g800-v3500-auto-m3", Preset.MOMENTUM.physics.tag(false));
        assertNotEquals(Preset.CSS.physics.tag(false), Preset.FUN.physics.tag(false));
        MoveConfig c = Preset.FUN.physics.apply(MoveConfig.surf(), false);
        assertEquals(400, c.airAccelerate, 1e-9);
        assertEquals(600, c.gravity, 1e-9);
    }
}
