package net.martipops.surf.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.martipops.surf.core.Marks;
import net.martipops.surf.core.RunTimer;
import net.martipops.surf.core.replay.AttemptRecorder;
import net.martipops.surf.core.replay.History;
import net.martipops.surf.core.replay.RunReplay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Run history (H, docs/practice-plan.md): this course's saved attempts, newest first, filtered (all, flagged,
 * finished, kept), with the selected one's flagged steps; Watch opens it in the replay viewer, Keep stars it
 * (never pruned), Copy path puts the file's path on the clipboard for scripts/mcsr.py.
 */
public final class HistoryScreen extends Screen {
    private static final int ROW_WIDTH = 380, ROW_HEIGHT = 18, GAP = 2, TOP = 46, DETAIL_LINES = 5, BUTTON_HEIGHT = 20;
    private static final int TEXT_COLOUR = 0xFFFFFFFF, NOTE_COLOUR = 0xFFA0A0A0, FLAG_COLOUR = 0xFFFFD34D, PANEL_COLOUR = 0xC0101018;
    private static final int FILTER_WIDTH = 70, ACTION_WIDTH = 74;
    /** Flagged steps listed under the selected run. */
    private static final int FLAGS_SHOWN = 3;

    enum Filter { ALL("All"), FLAGGED("Flagged"), FINISHED("Finished"), KEPT("Kept");
        final String label;
        Filter(String label) {
            this.label = label;
        }
    }

    /** What the list shows of a file (read once, off the render thread; loading until then). */
    record Summary(History.Entry entry, double seconds, double topSpeed, int flags, List<String> flagLines, String problem, boolean loading) {
        static Summary reading(History.Entry e) {
            return new Summary(e, 0, 0, 0, List.of(), null, true);
        }

        boolean ready() {
            return !loading && problem == null;
        }
    }

    private static final Map<Path, Summary> cache = new ConcurrentHashMap<>();
    /** Files being read for the list: one background thread, so opening H never decodes on the render thread. */
    private static final Set<Path> reading = ConcurrentHashMap.newKeySet();
    private static final ExecutorService reader = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mcsurf-history-list");
        t.setDaemon(true);
        return t;
    });
    /** A refresh of the open list is queued on the render thread (summaries arrived). */
    private static final java.util.concurrent.atomic.AtomicBoolean refreshQueued = new java.util.concurrent.atomic.AtomicBoolean();
    private static Filter filter = Filter.ALL;

    private String course;
    private List<Summary> all = List.of();
    private int page, selected = -1;
    private String status = "";
    /** The run picked first for Compare (the one to watch), until the second is picked; or null. */
    private Path comparing;
    /** A run is being opened in the background: the buttons wait. */
    private boolean loading;

    private HistoryScreen(String course) {
        super(Component.literal("Run history"));
        this.course = course;
    }

    /** The history key: this course's runs. */
    static void open(Minecraft mc) {
        if (mc.player == null) return;
        ClientHistory.flush();
        mc.setScreen(new HistoryScreen(ClientHistory.course()));
    }

    private List<Summary> shown() {
        List<Summary> out = new ArrayList<>();
        for (Summary s : all) {
            boolean ok = switch (filter) {
                case ALL -> true;
                case FLAGGED -> s.flags() > 0;
                case FINISHED -> s.entry().result().equals("finished");
                case KEPT -> s.entry().kept();
            };
            if (ok) out.add(s);
        }
        return out;
    }

    private int perPage() {
        return Math.max(1, (height - TOP - (DETAIL_LINES + 1) * (font.lineHeight + 2) - 3 * BUTTON_HEIGHT) / (ROW_HEIGHT + GAP));
    }

    @Override
    protected void init() {
        reload();
        int x = (width - ROW_WIDTH) / 2;
        int fx = x;
        for (Filter f : Filter.values()) {
            Button b = Button.builder(Component.literal(f.label), btn -> {
                filter = f;
                page = 0;
                selected = -1;
                rebuildWidgets();
            }).bounds(fx, TOP - BUTTON_HEIGHT - GAP * 2, FILTER_WIDTH, BUTTON_HEIGHT).build();
            b.active = filter != f;
            addRenderableWidget(b);
            fx += FILTER_WIDTH + GAP;
        }
        addRenderableWidget(Button.builder(Component.literal("Course >"), btn -> nextCourse())
            .bounds(x + ROW_WIDTH - FILTER_WIDTH, TOP - BUTTON_HEIGHT - GAP * 2, FILTER_WIDTH, BUTTON_HEIGHT).build());
        List<Summary> list = shown();
        int pages = Math.max(1, (list.size() + perPage() - 1) / perPage());
        page = Math.min(page, pages - 1);
        int from = page * perPage();
        for (int i = from; i < Math.min(list.size(), from + perPage()); i++) {
            int idx = i;
            String label = (list.get(i).entry().file().equals(comparing) ? "[compare] " : "") + row(list.get(i));
            Button b = Button.builder(Component.literal(label), btn -> {
                selected = idx;
                rebuildWidgets();
            }).bounds(x, TOP + (i - from) * (ROW_HEIGHT + GAP), ROW_WIDTH, ROW_HEIGHT).build();
            b.active = idx != selected;
            addRenderableWidget(b);
        }
        // Two rows at the bottom: what to do with the selected run, then paging and Done.
        int by = height - BUTTON_HEIGHT - GAP * 3, ay = actionsTop();
        Summary sel = selected >= 0 && selected < list.size() ? list.get(selected) : null;
        Button watch = Button.builder(Component.literal("Watch"), btn -> watch(sel)).bounds(x, ay, ACTION_WIDTH, BUTTON_HEIGHT).build();
        Button compare = Button.builder(Component.literal(comparing == null ? "Compare" : "Compare to it"), btn -> compare(sel))
            .bounds(x + ACTION_WIDTH + GAP, ay, ACTION_WIDTH, BUTTON_HEIGHT).build();
        Button keep = Button.builder(Component.literal(sel != null && sel.entry().kept() ? "Kept" : "Keep"), btn -> keep(sel))
            .bounds(x + 2 * (ACTION_WIDTH + GAP), ay, ACTION_WIDTH, BUTTON_HEIGHT).build();
        Button copy = Button.builder(Component.literal("Copy path"), btn -> {
            minecraft.keyboardHandler.setClipboard(sel.entry().file().toAbsolutePath().toString());
            status = "Path copied: scripts/mcsr.py info <path>";
        }).bounds(x + 3 * (ACTION_WIDTH + GAP), ay, ACTION_WIDTH, BUTTON_HEIGHT).build();
        boolean racing = sel != null && sel.entry().file().equals(HistoryGhost.file());
        Button race = Button.builder(Component.literal(racing ? "Stop racing" : "Race"), btn -> race(sel))
            .bounds(x + 4 * (ACTION_WIDTH + GAP), ay, ACTION_WIDTH, BUTTON_HEIGHT).build();
        race.active = sel != null && (racing || sel.ready() && sel.entry().result().equals(AttemptRecorder.FINISHED));
        addRenderableWidget(race);
        watch.active = sel != null && sel.ready() && !loading;
        compare.active = sel != null && sel.ready() && !loading;
        keep.active = sel != null && !sel.entry().kept();
        copy.active = sel != null;
        addRenderableWidget(watch);
        addRenderableWidget(compare);
        addRenderableWidget(keep);
        addRenderableWidget(copy);
        Button prev = Button.builder(Component.literal("<"), btn -> {
            page--;
            rebuildWidgets();
        }).bounds(x, by, BUTTON_HEIGHT, BUTTON_HEIGHT).build();
        Button next = Button.builder(Component.literal(">"), btn -> {
            page++;
            rebuildWidgets();
        }).bounds(x + BUTTON_HEIGHT + GAP, by, BUTTON_HEIGHT, BUTTON_HEIGHT).build();
        prev.active = page > 0;
        next.active = page < pages - 1;
        addRenderableWidget(prev);
        addRenderableWidget(next);
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), btn -> onClose())
            .bounds(x + ROW_WIDTH - ACTION_WIDTH, by, ACTION_WIDTH, BUTTON_HEIGHT).build());
    }

    /** Lists the course (names only) and reads summaries not yet known in the background; the list fills in. */
    private void reload() {
        List<Summary> out = new ArrayList<>();
        try {
            for (History.Entry e : ClientHistory.history().list(course)) {
                Summary s = cache.get(e.file());
                if (s == null) {
                    s = Summary.reading(e);
                    if (reading.add(e.file())) reader.execute(() -> {
                        cache.put(e.file(), summarize(e));
                        reading.remove(e.file());
                        refreshSoon();
                    });
                }
                out.add(s);
            }
        } catch (IOException ex) {
            status = "Can't list " + course + ": " + ex.getMessage();
        }
        all = out;
    }

    /** From the reader thread: redraw the open list on the render thread, once for a burst of summaries. */
    private static void refreshSoon() {
        if (!refreshQueued.compareAndSet(false, true)) return;
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            refreshQueued.set(false);
            if (mc.screen instanceof HistoryScreen h) h.rebuildWidgets();
        });
    }

    private void nextCourse() {
        try {
            List<String> cs = ClientHistory.history().courses();
            if (cs.isEmpty()) return;
            int i = cs.indexOf(History.folder(course));
            course = cs.get((i + 1) % cs.size());
        } catch (IOException ex) {
            status = ex.getMessage();
        }
        page = 0;
        selected = -1;
        comparing = null;
        rebuildWidgets();
    }

    private void watch(Summary s) {
        if (s == null) return;
        load(s.entry().file(), null);
    }

    /**
     * Reads a run (and lines up the one to compare, if any) on the reader thread, then opens the viewer on the render
     * thread, if this list is still up; meanwhile the list says it's loading. Nothing heavy runs in a button's click.
     */
    private void load(Path f, Path other) {
        status = other == null ? "Opening " + f.getFileName() + "..." : "Lining up the two runs...";
        loading = true;
        rebuildWidgets();
        reader.execute(() -> {
            ReplayView.Prepared p = null;
            String why = null;
            try {
                p = ReplayView.prepare(f, other);
            } catch (IOException | RuntimeException e) {
                why = e.getMessage();
            }
            ReplayView.Prepared done = p;
            String fail = why;
            minecraft.execute(() -> {
                loading = false;
                if (Minecraft.getInstance().screen != this) return;
                if (done == null) {
                    status = fail;
                    rebuildWidgets();
                    return;
                }
                ReplayView.open(done);
                minecraft.setScreen(new ReplayScreen());
            });
        });
    }

    /**
     * Compare, in two clicks: the first picks the run to watch, the second the run to hold it against (your best,
     * say); the viewer then opens on the first with the second drawn alongside. The same run twice cancels.
     */
    private void compare(Summary s) {
        if (s == null) return;
        Path f = s.entry().file();
        if (comparing == null) {
            comparing = f;
            status = "Watching " + f.getFileName() + ": now pick the run to compare it to, and press Compare to it";
        } else if (comparing.equals(f)) {
            comparing = null;
            status = "Compare cancelled";
        } else {
            Path first = comparing;
            comparing = null;
            load(first, f);
            return;
        }
        rebuildWidgets();
    }

    /** Race: the selected finished run becomes a ghost on the live timer (or stops being one). */
    private void race(Summary s) {
        if (s == null) return;
        if (s.entry().file().equals(HistoryGhost.file())) {
            HistoryGhost.clear();
            status = "Ghost gone";
        } else {
            String why = HistoryGhost.set(s.entry().file());
            status = why != null ? why : "Ghost ready (" + RunTimer.format(s.seconds()) + "): leave the start to race it";
        }
        rebuildWidgets();
    }

    /** The top of the selected run's actions (the upper of the two button rows). */
    private int actionsTop() {
        return height - 2 * BUTTON_HEIGHT - GAP * 4;
    }

    private void keep(Summary s) {
        if (s == null) return;
        try {
            Path k = ClientHistory.history().keep(s.entry().file());
            cache.remove(s.entry().file());
            status = "Kept: " + k.getFileName() + " (never pruned)";
        } catch (IOException ex) {
            status = "Could not keep it: " + ex.getMessage();
        }
        rebuildWidgets();
    }

    /** One list row: time of day, result, length, top speed, flags. */
    private static String row(Summary s) {
        String stamp = s.entry().stamp();
        String clock = stamp.length() >= 15 ? stamp.substring(9, 11) + ":" + stamp.substring(11, 13) + ":" + stamp.substring(13, 15) : stamp;
        if (s.loading()) return clock + "  " + s.entry().result() + "  reading...";
        if (s.problem() != null) return clock + "  unreadable";
        return String.format(Locale.ROOT, "%s  %-9s %s  %5.0f u/s  %s%s", clock, s.entry().result(), RunTimer.format(s.seconds()),
            s.topSpeed(), s.flags() == 0 ? "" : "flags " + s.flags(), s.entry().kept() ? "  (kept)" : "");
    }

    static Summary summarize(History.Entry e) {
        try {
            RunReplay r = ClientHistory.read(e.file());
            double top = 0;
            int flags = 0;
            List<String> lines = new ArrayList<>();
            boolean extras = r.extras() != null;
            for (int i = 0; i < r.frames().size(); i++) {
                if (!extras) break;
                RunReplay.Extra x = r.extras().get(i);
                double sp = x.horizontalSpeed(r.info().space() == RunReplay.SPACE_MAP);
                top = Math.max(top, sp);
                if ((x.marks() & Marks.FLAGGED) == 0) continue;
                flags++;
                if (lines.size() < FLAGS_SHOWN) {
                    double before = i > 0 ? r.extras().get(i - 1).horizontalSpeed(r.info().space() == RunReplay.SPACE_MAP) : sp;
                    String normal = x.contactCount() == 0 ? "no contact" : String.format(Locale.ROOT, "normal (%.2f, %.2f, %.2f)",
                        x.contacts()[0], x.contacts()[1], x.contacts()[2]);
                    lines.add(String.format(Locale.ROOT, "tick %d  %s  %.0f -> %.0f u/s  %s", i, Marks.describe(x.marks() & Marks.FLAGGED),
                        before, sp, normal));
                }
            }
            return new Summary(e, r.header().runTime(), top, flags, lines, null, false);
        } catch (IOException | RuntimeException ex) {
            return new Summary(e, 0, 0, 0, List.of(), ex.getMessage(), false);
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        int x = (width - ROW_WIDTH) / 2;
        g.fill(x - GAP * 3, GAP * 2, x + ROW_WIDTH + GAP * 3, height - GAP * 2, PANEL_COLOUR);
        super.extractRenderState(g, mouseX, mouseY, a);
        g.text(font, "Run history: " + course + "  (" + all.size() + " saved, newest " + ClientConfig.historyKeep + " kept)", x,
            GAP * 3, TEXT_COLOUR, true);
        List<Summary> list = shown();
        int lh = font.lineHeight + 2;
        int y = actionsTop() - GAP * 2 - (DETAIL_LINES + 1) * lh;
        if (list.isEmpty()) {
            g.text(font, all.isEmpty() ? "No runs saved here yet: surf, and every attempt lands here." : "None match this filter.", x, TOP, NOTE_COLOUR, true);
        }
        Summary sel = selected >= 0 && selected < list.size() ? list.get(selected) : null;
        if (sel != null) {
            g.text(font, sel.entry().file().getFileName().toString(), x, y, NOTE_COLOUR, true);
            y += lh;
            if (sel.problem() != null) g.text(font, "Unreadable: " + sel.problem(), x, y, FLAG_COLOUR, true);
            if (sel.loading()) g.text(font, "Reading...", x, y, NOTE_COLOUR, true);
            else if (sel.flags() == 0 && sel.problem() == null) g.text(font, "No flagged steps", x, y, NOTE_COLOUR, true);
            for (String l : sel.flagLines()) {
                g.text(font, l, x, y, FLAG_COLOUR, true);
                y += lh;
            }
            if (sel.flags() > sel.flagLines().size()) g.text(font, "... " + (sel.flags() - sel.flagLines().size()) + " more", x, y, FLAG_COLOUR, true);
        }
        if (!status.isEmpty()) g.text(font, status, x, actionsTop() - GAP - lh, TEXT_COLOUR, true);
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent e) {
        if (SurfClient.HISTORY_KEY.matches(e)) {
            onClose();
            return true;
        }
        return super.keyPressed(e);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
