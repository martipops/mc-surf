package net.martipops.surf.core.replay;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.martipops.surf.core.Marks;
import net.martipops.surf.core.RunTimer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Run history (docs/practice-plan.md): format 2 round-trips, attempts are cut right, and the folder is pruned. */
class HistoryTest {
    private static final int PRE = 5, MAX = 100, MIN_FRAMES = 10;
    private static final double MIN_MOVE = 3;
    private static final double RATE = 200.0 / 3;

    private static RunReplay.Frame frame(int i) {
        return new RunReplay.Frame(i, 64, -i * 0.5f, i % 360, -10, i % 2 == 0 ? RunReplay.Frame.FORWARD : RunReplay.Frame.JUMP);
    }

    private static RunReplay.Extra extra(int i) {
        float[] c = i % 3 == 0 ? new float[] {0, 0.6f, 0.8f} : i % 3 == 1 ? new float[] {0, 0.6f, 0.8f, 1, 0, 0} : new float[0];
        return new RunReplay.Extra(i * 10, -i, 0.25f, i % 4, i == 7 ? Marks.RAMPBUG_FIX | Marks.DETECTOR | 8 : 0, c);
    }

    private static RunReplay history(int n, String result, long when) {
        List<RunReplay.Frame> fs = new ArrayList<>();
        List<RunReplay.Extra> xs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            fs.add(frame(i));
            xs.add(extra(i));
        }
        var h = new RunReplay.Header("", "", "Surfer", new UUID(1, 2), when, "surf", RunReplay.STYLE_NORMAL, RATE, 150, n - 2, 2);
        return new RunReplay(h, fs, List.of(new RunReplay.Split(1, 3)),
            new RunReplay.Info(RunReplay.SPACE_WORLD, 1 / 40.0, result, "free-minecraft_overworld"), xs);
    }

    @Test
    void formatTwoRoundTrips() throws IOException {
        RunReplay r = history(30, AttemptRecorder.ABANDONED, 1_700_000_000_000L);
        RunReplay back = RunReplay.decode(r.encode());
        assertEquals(r.header(), back.header());
        assertEquals(r.frames(), back.frames());
        assertEquals(r.splits(), back.splits());
        assertEquals(r.info(), back.info());
        for (int i = 0; i < 30; i++) {
            RunReplay.Extra a = r.extras().get(i), b = back.extras().get(i);
            assertEquals(a.vx(), b.vx());
            assertEquals(a.vy(), b.vy());
            assertEquals(a.vz(), b.vz());
            assertEquals(a.state(), b.state());
            assertEquals(a.marks(), b.marks());
            assertArrayEquals(a.contacts(), b.contacts());
        }
    }

    /** The version a replay's bytes say they are. */
    private static int version(byte[] gz) throws IOException {
        try (var in = new java.io.DataInputStream(new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(gz)))) {
            in.readInt();
            return in.readUnsignedShort();
        }
    }

    @Test
    void formatThreeKeepsTheTrackAndClipAndFormatTwoStillReads() throws IOException {
        RunReplay v2 = history(30, AttemptRecorder.FINISHED, 0);
        RunReplay.Info i = v2.info();
        RunReplay v3 = new RunReplay(v2.header(), v2.frames(), v2.splits(),
            new RunReplay.Info(i.space(), i.blocksPerUnit(), i.result(), i.course(), 2, 600), v2.extras());
        byte[] bytes = v3.encode();
        assertEquals(RunReplay.VERSION_TRACK, version(bytes));
        RunReplay back = RunReplay.decode(bytes);
        assertEquals(v3.info(), back.info());
        assertEquals(2, back.info().track());
        assertEquals(600, back.info().clipped());
        // An old file: the track is unknown, and saving it again keeps it format 2 (nothing is made up).
        byte[] old = v2.encode();
        assertEquals(RunReplay.VERSION_EXTRAS, version(old));
        RunReplay oldBack = RunReplay.decode(old);
        assertFalse(oldBack.info().placed());
        assertEquals(RunReplay.Info.UNKNOWN, oldBack.info().track());
        assertEquals(RunReplay.VERSION_EXTRAS, version(oldBack.encode()));
        // History of either format is never an upload.
        assertThrows(IOException.class, () -> RunReplay.decodeUpload(bytes));
    }

    @Test
    void anUploadIsFormatOneOnlyWithinItsBudget() throws IOException {
        // History (format 2) is never sent: the upload decoder refuses it before reading any frame.
        byte[] v2 = history(30, AttemptRecorder.FINISHED, 0).encode();
        IOException e = assertThrows(IOException.class, () -> RunReplay.decodeUpload(v2));
        assertTrue(e.getMessage().contains("format 2"), e.getMessage());
        var h = new RunReplay.Header("m", "", "p", new UUID(0, 0), 0, "surf", "normal", RATE, 150, 3, 0);
        byte[] v1 = new RunReplay(h, List.of(frame(0), frame(1), frame(2)), List.of()).encode();
        assertEquals(3, RunReplay.decodeUpload(v1).frames().size());
        // An hour of steps at its rate (plus run-up) is the cap, whatever the header claims.
        assertEquals((int) Math.ceil(3600 * RATE) + RunReplay.MAX_RUN_UP_FRAMES, RunReplay.uploadFrames(RATE));
        assertEquals(RunReplay.uploadFrames(RunReplay.MAX_UPLOAD_TICK_RATE), RunReplay.uploadFrames(1000), "a high rate counts at the cap's");
    }

    /** A v1 upload's header and frame count, without the frames (the decoder must refuse before reading them). */
    private static byte[] uploadHead(double rate, long ticks, int frames) throws IOException {
        var bytes = new java.io.ByteArrayOutputStream();
        try (var out = new java.io.DataOutputStream(new java.util.zip.GZIPOutputStream(bytes))) {
            out.writeInt(RunReplay.MAGIC);
            out.writeShort(RunReplay.VERSION);
            for (String s : new String[] {"m", "", "p"}) out.writeUTF(s);
            out.writeLong(0);
            out.writeLong(0);
            out.writeLong(0);
            out.writeUTF("surf");
            out.writeUTF("normal");
            out.writeDouble(rate);
            out.writeDouble(150);
            out.writeLong(ticks);
            out.writeInt(0);
            out.writeInt(0);
            out.writeInt(frames);
        }
        return bytes.toByteArray();
    }

    @Test
    void anUploadLongerThanAnHourIsRefusedBeforeItsFrames() throws IOException {
        long hour = (long) (3600 * RATE);
        // Over the hour of steps: refused on the header.
        IOException tooLong = assertThrows(IOException.class, () -> RunReplay.decodeUpload(uploadHead(RATE, hour + 1, (int) hour + 1)));
        assertTrue(tooLong.getMessage().contains("longer"), tooLong.getMessage());
        // More frames than the cap: refused on the count, before any frame is read (there are none in the file).
        IOException tooMany = assertThrows(IOException.class, () -> RunReplay.decodeUpload(uploadHead(RATE, 10, RunReplay.uploadFrames(RATE) + 1)));
        assertTrue(tooMany.getMessage().contains("frame count"), tooMany.getMessage());
        // Within both: it goes on to read frames (and finds the file ends).
        IOException ends = assertThrows(IOException.class, () -> RunReplay.decodeUpload(uploadHead(RATE, 10, 20)));
        String why = String.valueOf(ends.getMessage());
        assertTrue(!why.contains("frame count") && !why.contains("longer"), why);
    }

    @Test
    void thePbRecorderStopsPastTheHour() {
        double rate = 2; // two steps a second: the hour is 7200 steps
        long hour = (long) (3600 * rate);
        RunTimer timer = new RunTimer();
        RunRecorder rec = new RunRecorder(PRE);
        timer.step(true, false, List.of());
        rec.step(frame(0), timer, null, rate);
        RunTimer.Event start = timer.step(false, false, List.of());
        rec.step(frame(1), timer, start, rate);
        for (long t = 2; t < hour; t++) rec.step(frame((int) t), timer, timer.step(false, false, List.of()), rate);
        // The finish on the hour's last step is recorded.
        RunTimer.Event end = timer.step(false, true, List.of());
        rec.step(frame((int) hour), timer, end, rate);
        var run = rec.takeFinished();
        assertNotNull(run, "a run of exactly the hour is kept");
        assertEquals(hour, run.ticks());
        // One step more and it isn't.
        RunTimer t2 = new RunTimer();
        RunRecorder rec2 = new RunRecorder(PRE);
        t2.step(true, false, List.of());
        rec2.step(frame(0), t2, t2.step(false, false, List.of()), rate);
        for (long t = 2; t <= hour; t++) rec2.step(frame((int) t), t2, t2.step(false, false, List.of()), rate);
        rec2.step(frame((int) hour + 1), t2, t2.step(false, true, List.of()), rate);
        assertNull(rec2.takeFinished(), "past the hour: no recording");
    }

    @Test
    void aCutOrPaddedFileIsRefused() throws IOException {
        byte[] data = history(30, AttemptRecorder.FINISHED, 0).encode();
        // Without the gzip trailer (CRC and length, 8 bytes) every record is still there, but the file is cut.
        assertThrows(IOException.class, () -> RunReplay.decode(java.util.Arrays.copyOf(data, data.length - 8)));
        // Bytes after the last record, inside the stream.
        var bytes = new java.io.ByteArrayOutputStream();
        try (var out = new java.util.zip.GZIPOutputStream(bytes)) {
            out.write(new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data)).readAllBytes());
            out.write(0);
        }
        assertThrows(IOException.class, () -> RunReplay.decode(bytes.toByteArray()));
    }

    @Test
    void nonFiniteNumbersAndOverflowingRangesAreRefused() throws IOException {
        RunReplay ok = history(30, AttemptRecorder.FINISHED, 0);
        List<RunReplay.Frame> fs = new ArrayList<>(ok.frames());
        fs.set(5, new RunReplay.Frame(Float.NaN, 0, 0, 0, 0, 0));
        byte[] nanPos = new RunReplay(ok.header(), fs, ok.splits(), ok.info(), ok.extras()).encode();
        assertThrows(IOException.class, () -> RunReplay.decode(nanPos));
        List<RunReplay.Extra> xs = new ArrayList<>(ok.extras());
        xs.set(5, new RunReplay.Extra(0, 0, 0, 0, 0, new float[] {0, Float.POSITIVE_INFINITY, 0}));
        byte[] infNormal = new RunReplay(ok.header(), ok.frames(), ok.splits(), ok.info(), xs).encode();
        assertThrows(IOException.class, () -> RunReplay.decode(infNormal));
        RunReplay.Info badScale = new RunReplay.Info(RunReplay.SPACE_WORLD, Double.NaN, "finished", "c");
        byte[] nanScale = new RunReplay(ok.header(), ok.frames(), ok.splits(), badScale, ok.extras()).encode();
        assertThrows(IOException.class, () -> RunReplay.decode(nanScale));
        // startFrame + ticks would overflow a long past the frame count.
        RunReplay.Header h = ok.header();
        var huge = new RunReplay.Header(h.mapName(), h.mapSha1(), h.playerName(), h.player(), h.timestampMs(), h.mode(), h.style(),
            h.tickRate(), h.airAccelerate(), Long.MAX_VALUE, 2);
        byte[] overflow = new RunReplay(huge, ok.frames(), ok.splits(), ok.info(), ok.extras()).encode();
        assertThrows(IOException.class, () -> RunReplay.decode(overflow));
    }

    @Test
    void withoutExtrasItStaysFormatOne() throws IOException {
        var h = new RunReplay.Header("m", "", "p", new UUID(0, 0), 0, "surf", "normal", RATE, 150, 3, 0);
        byte[] data = new RunReplay(h, List.of(frame(0), frame(1), frame(2)), List.of()).encode();
        // The version is the u16 after the magic, inside the gzip stream.
        try (var in = new java.io.DataInputStream(new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data)))) {
            assertEquals(RunReplay.MAGIC, in.readInt());
            assertEquals(RunReplay.VERSION, in.readUnsignedShort(), "the server's PB recordings don't change");
        }
        RunReplay back = RunReplay.decode(data);
        assertNull(back.info());
        assertNull(back.extras());
    }

    private static void steps(AttemptRecorder rec, int from, int n) {
        for (int i = from; i < from + n; i++) rec.step(frame(i), extra(i));
    }

    @Test
    void anAttemptKeepsItsRunUpAndItsSteps() {
        AttemptRecorder rec = new AttemptRecorder(PRE, MAX, MIN_FRAMES, MIN_MOVE);
        steps(rec, 0, 20);
        rec.open(AttemptRecorder.Kind.TIMED);
        steps(rec, 20, 30);
        var a = rec.close(true, List.of());
        assertNotNull(a);
        assertEquals(AttemptRecorder.FINISHED, a.result());
        assertEquals(PRE, a.startFrame(), "the run-up before it");
        assertEquals(30, a.ticks());
        assertEquals(frame(20), a.frames().get(a.startFrame()));
        assertEquals(frame(49), a.frames().get(a.frames().size() - 1));
        assertNull(rec.close(false, List.of()), "closed once");
    }

    @Test
    void shortOrStillAttemptsAreNotKept() {
        AttemptRecorder rec = new AttemptRecorder(PRE, MAX, MIN_FRAMES, MIN_MOVE);
        rec.open(AttemptRecorder.Kind.FREE);
        steps(rec, 0, MIN_FRAMES - 1);
        assertNull(rec.close(false, List.of()), "too short");
        rec.open(AttemptRecorder.Kind.FREE);
        for (int i = 0; i < 50; i++) rec.step(frame(0), extra(0));
        assertNull(rec.close(false, List.of()), "never moved");
        rec.open(AttemptRecorder.Kind.PRACTICE);
        steps(rec, 0, 50);
        assertEquals(AttemptRecorder.PRACTICE, rec.close(false, List.of()).result());
    }

    @Test
    void aLongAttemptKeepsItsLastFrames() {
        AttemptRecorder rec = new AttemptRecorder(PRE, MAX, MIN_FRAMES, MIN_MOVE);
        steps(rec, 0, PRE);
        rec.open(AttemptRecorder.Kind.TIMED);
        steps(rec, PRE, MAX * 3);
        var a = rec.close(false, List.of());
        assertEquals(AttemptRecorder.ABANDONED, a.result());
        assertEquals(MAX, a.frames().size());
        assertEquals(0, a.startFrame(), "the run-up went first");
        assertEquals(frame(PRE + MAX * 3 - 1), a.frames().get(MAX - 1));
    }

    @Test
    void closingWithNothingOpenKeepsTheRunUp() {
        // The client closes on every timer start, open attempt or not: standing in the start, nothing is open.
        AttemptRecorder rec = new AttemptRecorder(PRE, MAX, MIN_FRAMES, MIN_MOVE);
        steps(rec, 0, 20);
        assertNull(rec.close(false, List.of()));
        rec.open(AttemptRecorder.Kind.TIMED);
        steps(rec, 20, 30);
        var a = rec.close(true, List.of());
        assertEquals(PRE, a.startFrame(), "the run-up survived the empty close");
        assertEquals(frame(20 - PRE), a.frames().get(0));
    }

    @Test
    void aClippedAttemptsSplitsCountFromWhatIsKept() {
        AttemptRecorder rec = new AttemptRecorder(PRE, MAX, MIN_FRAMES, MIN_MOVE);
        steps(rec, 0, PRE);
        rec.open(AttemptRecorder.Kind.TIMED);
        int run = MAX * 3;
        steps(rec, PRE, run);
        // Split 1 fell off the front with the steps before it; split 2 was 10 steps before the end.
        var a = rec.close(true, List.of(new RunReplay.Split(1, 50), new RunReplay.Split(2, run - 10)));
        assertEquals(MAX, a.ticks());
        assertEquals(List.of(new RunReplay.Split(2, MAX - 10)), a.splits(), "within the kept run, at the same step");
    }

    @Test
    void historyPrunesTheOldestButNeverTheKept(@TempDir Path dir) throws IOException {
        History h = new History(dir);
        String course = "surf_utopia_v3";
        List<Path> saved = new ArrayList<>();
        for (int i = 0; i < 8; i++) saved.add(h.save(course, history(30, AttemptRecorder.ABANDONED, 1_700_000_000_000L + i * 1000L), 100));
        Path kept = h.keep(saved.get(0));
        assertTrue(Files.exists(kept));
        assertEquals(History.KEPT, kept.getParent().getFileName().toString());
        h.save(course, history(30, AttemptRecorder.FINISHED, 1_700_000_100_000L), 3);
        List<History.Entry> left = h.list(course);
        assertEquals(4, left.size(), "3 newest + the kept one");
        assertEquals(AttemptRecorder.FINISHED, left.get(0).result(), "newest first");
        assertTrue(left.stream().anyMatch(History.Entry::kept));
        assertTrue(Files.exists(kept));
        assertEquals(List.of(course), h.courses());
        assertEquals("free-minecraft_the_nether", History.folder("free-minecraft:the_nether"));
        assertEquals("_..", History.folder(".."), "no climbing out of the history folder");
    }

    @Test
    void aLinkedCourseFolderIsNeverFollowed(@TempDir Path tmp) throws IOException {
        // A course folder that links to other recordings: saving there must not prune them.
        Path outside = Files.createDirectories(tmp.resolve("elsewhere"));
        Path theirs = outside.resolve("20200101-000000-000-finished.mcsr");
        Files.write(theirs, history(30, AttemptRecorder.FINISHED, 0).encode());
        Path theirPartial = Files.write(outside.resolve("20200101-000000-000-finished.mcsr.partial"), new byte[] {1});
        Path root = Files.createDirectories(tmp.resolve("history"));
        History h = new History(root);
        try {
            Files.createSymbolicLink(root.resolve("linked"), outside);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("no symbolic links here: " + e);
        }
        assertThrows(IOException.class, () -> h.save("linked", history(30, AttemptRecorder.FINISHED, 1_700_000_000_000L), 0));
        assertThrows(IOException.class, () -> h.list("linked"));
        assertThrows(IOException.class, () -> h.prune("linked", 0));
        assertTrue(Files.exists(theirs) && Files.exists(theirPartial), "the linked folder's files are untouched");
        assertEquals(List.of(), h.courses(), "a link isn't listed as a course");
        // A kept/ that links to another course's kept files: those would look loose and prunable.
        Path other = h.save("other", history(30, AttemptRecorder.FINISHED, 1_700_000_000_000L), 10);
        Path otherKept = h.keep(other);
        Files.createDirectories(root.resolve("mine"));
        Files.createSymbolicLink(root.resolve("mine").resolve(History.KEPT), otherKept.getParent());
        assertThrows(IOException.class, () -> h.save("mine", history(30, AttemptRecorder.FINISHED, 1_700_000_001_000L), 0));
        assertTrue(Files.exists(otherKept));
        // Keep only moves this history's own recordings.
        assertThrows(IOException.class, () -> h.keep(theirs));
        // A history root that is itself a link is refused too: history stays under the game folder.
        Path linkedRoot = tmp.resolve("linked-root");
        Files.createSymbolicLink(linkedRoot, outside);
        History viaLink = new History(linkedRoot);
        assertThrows(IOException.class, () -> viaLink.save("c", history(30, AttemptRecorder.FINISHED, 1_700_000_000_000L), 0));
        assertThrows(IOException.class, viaLink::courses);
        assertTrue(Files.exists(theirs), "still untouched");
    }

    @Test
    void onlyTheWritersOwnFilesArePruned(@TempDir Path root) throws IOException {
        History h = new History(root);
        Path dir = Files.createDirectories(root.resolve("c"));
        Path notes = Files.write(dir.resolve("notes.txt.partial"), new byte[] {1});
        Path odd = Files.write(dir.resolve("my-best-run-ever.mcsr"), new byte[] {1});
        Path crashed = Files.write(dir.resolve("20200101-000000-000-finished.mcsr.partial"), new byte[] {1});
        for (int i = 0; i < 3; i++) h.save("c", history(30, AttemptRecorder.ABANDONED, 1_700_000_000_000L + i * 1000L), 1);
        assertEquals(1, h.list("c").size(), "one kept of the three");
        assertTrue(Files.exists(notes) && Files.exists(odd), "files history didn't name are left alone");
        assertTrue(!Files.exists(crashed), "a crash's .partial is cleaned up");
        RunReplay odd2 = history(30, "../x", 0);
        assertThrows(IOException.class, () -> h.save("c", odd2, 10), "a result is a plain word");
    }

    @Test
    void aSaveNeverReusesAKeptName(@TempDir Path root) throws IOException {
        History h = new History(root);
        RunReplay r = history(30, AttemptRecorder.FINISHED, 1_700_000_000_000L);
        Path first = h.keep(h.save("c", r, 10));
        Path second = h.save("c", r, 10);
        assertTrue(!second.getFileName().equals(first.getFileName()), "the same moment gets a -2, the kept one counts");
        Path secondKept = h.keep(second);
        assertTrue(Files.exists(first) && Files.exists(secondKept));
    }

    @Test
    void theAgentToolReadsWhatJavaWrites(@TempDir Path dir) throws Exception {
        Path script = Path.of("..", "scripts", "mcsr.py").toAbsolutePath().normalize();
        Assumptions.assumeTrue(Files.exists(script), "scripts/mcsr.py not found");
        Path file = dir.resolve("run.mcsr");
        Files.write(file, history(30, AttemptRecorder.ABANDONED, 1_700_000_000_000L).encode());
        String out;
        try {
            out = run(script, "around", file.toString(), "--event", "1", "--window", "2");
        } catch (IOException e) {
            Assumptions.abort("python3 not available: " + e.getMessage());
            return;
        }
        assertTrue(out.contains(">     7"), "the flagged tick is marked:\n" + out);
        assertTrue(out.contains("rampbug fix, rampbug detector, all solid"), out); // cause bit 3: the first, ALL_SOLID
        assertTrue(out.contains("n=(0.000 0.600 0.800)  n=(1.000 0.000 0.000)"), out);
        assertTrue(run(script, "info", file.toString()).contains("format    2   result abandoned"));
        // Format 3: the track and clip read back.
        RunReplay two = history(30, AttemptRecorder.FINISHED, 1_700_000_000_000L);
        RunReplay.Info ti = two.info();
        Path v3 = file.resolveSibling("v3.mcsr");
        Files.write(v3, new RunReplay(two.header(), two.frames(), two.splits(),
            new RunReplay.Info(ti.space(), ti.blocksPerUnit(), ti.result(), ti.course(), 2, 600), two.extras()).encode());
        String info3 = run(script, "info", v3.toString());
        assertTrue(info3.contains("format    3") && info3.contains("track     bonus 2   600 step(s) clipped"), info3);
    }

    private static String run(Path script, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("python3", "-I", script.toString()));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(30, TimeUnit.SECONDS));
        assertEquals(0, p.exitValue(), out);
        return out;
    }
}
