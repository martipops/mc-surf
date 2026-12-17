package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The room a placement reserves: what the dimension has plus the whole new map (it goes in before the map it
 * replaces comes out), against what the world's own files read back.
 */
class PlacementBudgetTest {
    private static final PlacementBudget.Count NONE = PlacementBudget.Count.NONE;

    @Test
    void aMapThatFitsBesideWhatsThereIsAllowed() {
        assertNull(PlacementBudget.refusal(new PlacementBudget.Count(1000, 50, 2, 10_000), new PlacementBudget.Count(5000, 80, 3, 20_000)));
        // Exactly at each limit is still in.
        assertNull(PlacementBudget.refusal(NONE, new PlacementBudget.Count(PlacementBudget.MAX_BRUSHES, PlacementBudget.MAX_ZONES,
            PlacementBudget.MAX_SIGNS, PlacementBudget.MAX_TRIANGLES)));
    }

    @Test
    void theOldMapCountsUntilTheNewOneIsIn() {
        // A reload of a map over 60% of the limit: old and new together are past it, so it's refused (nothing changes).
        long big = PlacementBudget.MAX_BRUSHES * 6 / 10;
        String why = PlacementBudget.refusal(new PlacementBudget.Count(big, 0, 0, 0), new PlacementBudget.Count(big, 0, 0, 0));
        assertNotNull(why);
        assertTrue(why.contains("brushes") && why.contains("Nothing was changed"), why);
    }

    @Test
    void eachKindIsItsOwnLimit() {
        assertTrue(PlacementBudget.refusal(NONE, new PlacementBudget.Count(0, PlacementBudget.MAX_ZONES + 1, 0, 0)).contains("zones"));
        assertTrue(PlacementBudget.refusal(NONE, new PlacementBudget.Count(0, 0, PlacementBudget.MAX_SIGNS + 1, 0)).contains("signs"));
        assertTrue(PlacementBudget.refusal(NONE, new PlacementBudget.Count(0, 0, 0, PlacementBudget.MAX_TRIANGLES + 1)).contains("decor"));
    }

    @Test
    void theLimitsAreTheFilesOwn() {
        // A dimension within the budget always saves into files that read back.
        assertTrue(PlacementBudget.MAX_BRUSHES <= BrushSet.MAX_BRUSHES);
        assertTrue(PlacementBudget.MAX_ZONES <= Zone.MAX_ZONES);
    }
}
