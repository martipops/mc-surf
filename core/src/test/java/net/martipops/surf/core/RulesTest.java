package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RulesTest {
    private static final Physics MINE = new Physics(128, 200, 900, 700, 4000, false);

    @Test
    void aPhysicsTagReadsBackToItsSettings() {
        Physics p = new Physics(100, 1000, 1000, 600.5, 5000, false);
        Physics back = Physics.parse(Physics.withScale(p.tag(true), 20));
        assertEquals(p, back);
        assertEquals(Physics.parse(Physics.withScale(p.tag(true), 20)).tickRate(), 100);
        // The standard tag rounds 66.666... to 66.67, within the rounding allowed.
        Physics std = Physics.parse(new Physics(1000.0 / 15, 150, 1000, 800, 3500, true).tag(false));
        assertTrue(Math.abs(std.tickRate() - 1000.0 / 15) <= Physics.TAG_ROUNDING);
        assertTrue(std.autoBhop());
        assertNull(Physics.parse("t66.67-a150"));
        assertNull(Physics.parse("t5-a150-g800-v3500-auto"), "tick rate below the rules' range");
        assertNull(Physics.parse("t66.67-a150-g800-v3500-auto-x"));
        assertNull(Physics.parse(null));
    }

    @Test
    void aTagSetWithCssRampbugsSaysSoAndStillReads() {
        Physics p = new Physics(100, 1000, 1000, 600.5, 5000, false);
        String tag = Physics.withCssRampbugs(Physics.withScale(p.tag(true), 20), true);
        assertEquals(p, Physics.parse(tag));
        assertEquals(20, Physics.unitsPerBlock(tag));
        assertTrue(Physics.cssRampbugs(tag));
        assertTrue(Physics.isTag(tag));
        assertFalse(Physics.cssRampbugs(p.tag(true)));
        assertEquals(p.tag(true), Physics.withCssRampbugs(p.tag(true), false));
    }

    @Test
    void anEmptyFileIsFree() {
        List<String> problems = new ArrayList<>();
        Rules r = Rules.parse("# nothing\npreset=\ntickRate=\n", problems);
        assertTrue(problems.isEmpty(), problems.toString());
        assertEquals(Rules.FREE, r);
        assertEquals(MINE, r.over(MINE));
        assertFalse(r.fixesPhysics());
        for (Style s : Style.values()) assertTrue(r.allows(s));
        assertEquals("", r.encode());
    }

    @Test
    void aPresetFixesEveryValueAndKeysAfterItChangeOne() {
        List<String> problems = new ArrayList<>();
        Rules r = Rules.parse("preset=momentum\ngravity=600\nstyles=normal, sw\nloadMaps=everyone\nsurvival=false\n", problems);
        assertTrue(problems.isEmpty(), problems.toString());
        Physics p = r.over(MINE);
        assertEquals(100, p.tickRate(), 1e-9);
        assertEquals(150, p.surfAirAccelerate(), 1e-9);
        assertEquals(600, p.gravity(), 1e-9);
        assertTrue(p.autoBhop());
        assertTrue(r.allows(Style.SIDEWAYS) && !r.allows(Style.W_ONLY));
        assertTrue(r.everyoneLoadsMaps() && !r.survival());
        assertEquals(r, Rules.parse(r.encode(), new ArrayList<>()), "what clients get reads back the same");
    }

    @Test
    void finishesAreCheckedUnlessTurnedOff() {
        assertTrue(Rules.FREE.checkRuns());
        List<String> problems = new ArrayList<>();
        Rules off = Rules.parse("checkRuns=false", problems);
        assertTrue(problems.isEmpty(), problems.toString());
        assertFalse(off.checkRuns());
        assertFalse(Rules.parse(off.encode(), new ArrayList<>()).checkRuns(), "survives the trip to clients");
        Rules.parse("checkRuns=maybe", problems);
        assertEquals(1, problems.size());
    }

    @Test
    void oneFixedValueLeavesTheRestToThePlayer() {
        Rules r = Rules.parse("tickRate=100", new ArrayList<>());
        Physics p = r.over(MINE);
        assertEquals(100, p.tickRate(), 1e-9);
        assertEquals(MINE.surfAirAccelerate(), p.surfAirAccelerate(), 1e-9);
        assertFalse(p.autoBhop());
        assertEquals(100.0, r.fixed(Rules.TICK_RATE));
        assertNull(r.fixed(Rules.GRAVITY));
    }

    @Test
    void standardPhysicsTimesGoOnTheMainBoardOthersOnTheirOwn() {
        String css = Preset.CSS.physics.tag(false);
        assertEquals("", Rules.FREE.board(css, false), "CS:S defaults are a free server's standard");
        assertEquals(MINE.tag(false), Rules.FREE.board(MINE.tag(false), false));
        Rules momentum = Rules.parse("preset=momentum", new ArrayList<>());
        assertEquals("", momentum.board(Preset.MOMENTUM.physics.tag(true), true));
        assertEquals(css, momentum.board(css, false), "CS:S times on a 100 tick server are custom");
        // Surf and bhop mode tag the air acceleration they use.
        assertEquals("", Rules.FREE.board(Preset.CSS.physics.tag(true), true));
        assertTrue(Physics.isTag(css) && Physics.isTag(MINE.tag(true)));
        assertFalse(Physics.isTag("../x") || Physics.isTag("") || Physics.isTag("t".repeat(Physics.MAX_TAG_CHARS + 1)));
    }

    @Test
    void whoBuildsAndWhoLoadsMapsAndTheLoadTest() {
        assertEquals(Access.EVERYONE, Rules.FREE.build(), "everyone builds by default (points are placed with items)");
        assertEquals(Access.OPS, Rules.FREE.loadMaps());
        assertFalse(Rules.FREE.loadTest(), "no load test unless the file says");
        List<String> problems = new ArrayList<>();
        Rules r = Rules.parse("build=listed\nloadMaps=LISTED\nloadTest=true\n", problems);
        assertTrue(problems.isEmpty(), problems.toString());
        assertEquals(Access.LISTED, r.build());
        assertEquals(Access.LISTED, r.loadMaps());
        assertFalse(r.everyoneLoadsMaps());
        assertTrue(r.loadTest());
        assertEquals(r, Rules.parse(r.encode(), new ArrayList<>()), "survives the trip to clients");
        Rules.parse("build=friends\nloadTest=yes\n", problems);
        assertEquals(2, problems.size(), problems.toString());
        // Listed: ops and the list; ops: only ops; everyone: all.
        assertTrue(Access.LISTED.allows(true, false) && Access.LISTED.allows(false, true) && !Access.LISTED.allows(false, false));
        assertTrue(Access.OPS.allows(true, false) && !Access.OPS.allows(false, true));
        assertTrue(Access.EVERYONE.allows(false, false));
    }

    @Test
    void badAccessFailsClosed() {
        // A typo must never open building or map loading: the bad value means ops only (not the default, everyone).
        List<String> problems = new ArrayList<>();
        Rules r = Rules.parse("build=friends\nloadMaps=all\nloadTest=yes\n", problems);
        assertEquals(3, problems.size(), problems.toString());
        assertEquals(Access.OPS, r.build());
        assertEquals(Access.OPS, r.loadMaps());
        assertFalse(r.loadTest(), "a bad loadTest value leaves it off");
        // An unreadable file at start: only ops build and load maps, nothing else fixed.
        assertEquals(Access.OPS, Rules.LOCKED.build());
        assertEquals(Access.OPS, Rules.LOCKED.loadMaps());
        assertFalse(Rules.LOCKED.loadTest());
        assertEquals(Rules.FREE.withGates(Access.OPS, Access.OPS, false, Access.OPS), Rules.LOCKED);
        assertEquals(Access.OPS, Rules.LOCKED.saveDrafts());
        // Saving drafts: ops by default, and a typo is ops too.
        assertEquals(Access.OPS, Rules.FREE.saveDrafts());
        List<String> saving = new ArrayList<>();
        assertEquals(Access.OPS, Rules.parse("saveDrafts=builders\n", saving).saveDrafts());
        assertEquals(1, saving.size(), saving.toString());
        Rules listed = Rules.parse("saveDrafts=listed\n", new ArrayList<>());
        assertEquals(Access.LISTED, listed.saveDrafts());
        assertEquals(listed, Rules.parse(listed.encode(), new ArrayList<>()), "it round-trips");
        // A broken file keeps the saving gate where it was.
        assertEquals(Access.LISTED, Rules.afterProblems(Rules.parse("saveDrafts=everyone\nbad\n", new ArrayList<>()), List.of("bad"), listed, true)
            .saveDrafts());
        assertNull(Rules.LOCKED.tickRate());
        // A read error on reload keeps the rules read before (a shut server stays shut); at start, LOCKED.
        Rules shut = Rules.parse("build=ops\n", new ArrayList<>());
        assertEquals(shut, Rules.afterReadError(shut, true));
        assertEquals(Rules.LOCKED, Rules.afterReadError(Rules.FREE, false));
    }

    @Test
    void aBrokenFileNeverMovesTheGates() {
        Rules shut = Rules.parse("build=ops\nloadMaps=listed\n", new ArrayList<>());
        // Lines that may have been meant as build= (a missing '=', a misspelt key): parsed alone they'd give the
        // default, everyone. After a broken file the gates stay as they were (a reload) or are shut (the first read).
        for (String broken : new String[] {"build everyone\n", "buld=ops\n", "Build=ops\n", "tickRate=fast\n"}) {
            List<String> problems = new ArrayList<>();
            Rules parsed = Rules.parse(broken + "gravity=600\n", problems);
            assertFalse(problems.isEmpty(), broken);
            Rules reload = Rules.afterProblems(parsed, problems, shut, true);
            assertEquals(Access.OPS, reload.build(), broken);
            assertEquals(Access.LISTED, reload.loadMaps(), broken);
            assertEquals(600.0, reload.gravity(), "the rest of what parsed applies: " + broken);
            Rules first = Rules.afterProblems(parsed, problems, Rules.FREE, false);
            assertEquals(Access.OPS, first.build(), broken);
            assertEquals(Access.OPS, first.loadMaps(), broken);
            assertFalse(first.loadTest(), broken);
        }
        // A broken file can't turn the load test on either, nor off by accident on a reload.
        Rules testing = Rules.parse("loadTest=true\n", new ArrayList<>());
        List<String> problems = new ArrayList<>();
        Rules parsed = Rules.parse("loadTest=true\nnonsense\n", problems);
        assertFalse(Rules.afterProblems(parsed, problems, Rules.FREE, false).loadTest());
        assertTrue(Rules.afterProblems(Rules.parse("x\n", problems), problems, testing, true).loadTest());
        // A good file applies as it is, blanks meaning the defaults (everyone builds).
        List<String> none = new ArrayList<>();
        Rules blank = Rules.parse("build=\nloadMaps=\n", none);
        assertTrue(none.isEmpty());
        assertEquals(Access.EVERYONE, Rules.afterProblems(blank, none, shut, true).build());
    }

    @Test
    void badLinesAreReportedAndLeftOut() {
        List<String> problems = new ArrayList<>();
        Rules r = Rules.parse("tickRate=5\nautoBhop=maybe\nstyles=sw,nope\nwhat=1\nnoequals\npreset=quake\nloadMaps=some\n", problems);
        assertEquals(7, problems.size(), problems.toString());
        assertNull(r.tickRate());
        assertNull(r.autoBhop());
        assertTrue(r.allows(Style.SIDEWAYS) && !r.allows(Style.NORMAL));
        assertFalse(r.everyoneLoadsMaps());
    }
}
