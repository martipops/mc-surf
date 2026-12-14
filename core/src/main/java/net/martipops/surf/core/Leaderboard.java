package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * One course's times: each player's best per style, with the splits of that run (checkpoint index and ticks).
 * Saved as text, one line per entry: {@code style uuid ticks tickRate date splits name}, splits as
 * {@code index:ticks,...} or {@code -}. Faster is fewer seconds (ticks / tickRate), so runs at different tick rates
 * compare fairly; a tie keeps the earlier run.
 */
public final class Leaderboard {
    public record Entry(UUID player, String name, long ticks, double tickRate, long date, List<RunTimer.Split> splits) {
        public double seconds() { return ticks / tickRate; }

        /** The split at this checkpoint, or null. */
        public RunTimer.Split split(int index) {
            for (RunTimer.Split s : splits) if (s.index() == index) return s;
            return null;
        }

        /**
         * How far a run at this checkpoint (ticks at rate) is behind this entry's split there, in seconds (negative:
         * ahead), or NaN if this entry has no split there.
         */
        public double splitGap(int index, long ticks, double rate) {
            RunTimer.Split s = split(index);
            return s == null ? Double.NaN : ticks / rate - s.ticks() / tickRate;
        }
    }

    /** What a submitted finish did: a personal best or not, the old best, the record before it, the rank now. */
    public record Result(boolean personalBest, Entry previous, Entry recordBefore, int rank, int of) {
        public boolean record() { return personalBest && rank == 1; }
    }

    private static final String NO_SPLITS = "-";
    private static final int FIELDS = 7;
    private final Map<Style, Map<UUID, Entry>> byStyle = new EnumMap<>(Style.class);

    /** Keeps the finish if it's the player's best in that style. */
    public Result submit(Style style, Entry e) {
        Map<UUID, Entry> m = byStyle.computeIfAbsent(style, s -> new HashMap<>());
        Entry old = m.get(e.player());
        Entry recordBefore = record(style);
        boolean pb = old == null || e.seconds() < old.seconds();
        if (pb) m.put(e.player(), e);
        return new Result(pb, old, recordBefore, rank(style, e.player()), m.size());
    }

    /** The fastest n in a style, fastest first. */
    public List<Entry> top(Style style, int n) {
        return sorted(style).stream().limit(n).toList();
    }

    public Entry best(Style style, UUID player) {
        return byStyle.getOrDefault(style, Map.of()).get(player);
    }

    /** The style's fastest entry, or null. */
    public Entry record(Style style) {
        List<Entry> s = sorted(style);
        return s.isEmpty() ? null : s.get(0);
    }

    /** 1 for the fastest, or 0 if the player has no time in that style. */
    public int rank(Style style, UUID player) {
        List<Entry> s = sorted(style);
        for (int i = 0; i < s.size(); i++) if (s.get(i).player().equals(player)) return i + 1;
        return 0;
    }

    public int size(Style style) {
        return byStyle.getOrDefault(style, Map.of()).size();
    }

    /** Every time on the board, all styles. */
    public int size() {
        int n = 0;
        for (Map<UUID, Entry> m : byStyle.values()) n += m.size();
        return n;
    }

    /** The player with a time here under this name (any case, any style), or null. */
    public UUID playerNamed(String name) {
        for (Map<UUID, Entry> m : byStyle.values()) {
            for (Entry e : m.values()) if (e.name().equalsIgnoreCase(name)) return e.player();
        }
        return null;
    }

    /** Takes the player's time off in this style (null: every style). How many came off. */
    public int remove(Style style, UUID player) {
        int n = 0;
        for (var e : byStyle.entrySet()) {
            if ((style == null || e.getKey() == style) && e.getValue().remove(player) != null) n++;
        }
        return n;
    }

    /**
     * What a player's client needs for one style: the top n and the player's own entry (if not among them), as a
     * smaller board. Ranks on it are not the real ones past n; the real rank and count go beside it.
     */
    public Leaderboard slice(Style style, int n, UUID player) {
        Leaderboard s = new Leaderboard();
        for (Entry e : top(style, n)) s.submit(style, e);
        Entry mine = best(style, player);
        if (mine != null) s.submit(style, mine);
        return s;
    }

    private List<Entry> sorted(Style style) {
        List<Entry> l = new ArrayList<>(byStyle.getOrDefault(style, Map.of()).values());
        l.sort(Comparator.comparingDouble(Entry::seconds).thenComparingLong(Entry::date));
        return l;
    }

    public String encode() {
        StringBuilder sb = new StringBuilder();
        for (var st : byStyle.entrySet()) {
            for (Entry e : st.getValue().values()) {
                StringBuilder sp = new StringBuilder();
                for (RunTimer.Split s : e.splits()) sp.append(sp.length() == 0 ? "" : ",").append(s.index()).append(':').append(s.ticks());
                sb.append(st.getKey().id).append(' ').append(e.player()).append(' ').append(e.ticks()).append(' ')
                    .append(String.format(Locale.ROOT, "%s", e.tickRate())).append(' ').append(e.date()).append(' ')
                    .append(sp.length() == 0 ? NO_SPLITS : sp).append(' ').append(e.name()).append('\n');
            }
        }
        return sb.toString();
    }

    /** Reads encode()'s text; bad lines are skipped. */
    public static Leaderboard decode(String text) {
        return decode(text, new ArrayList<>());
    }

    /** Reads encode()'s text; bad lines (not blank) are skipped and added to bad. */
    public static Leaderboard decode(String text, List<String> bad) {
        Leaderboard b = new Leaderboard();
        for (String line : text.split("\n")) {
            if (line.isBlank()) continue;
            String[] f = line.trim().split(" ", FIELDS);
            if (f.length < FIELDS) {
                bad.add(line);
                continue;
            }
            try {
                Style st = Style.byId(f[0]);
                if (st == null) {
                    bad.add(line);
                    continue;
                }
                List<RunTimer.Split> splits = new ArrayList<>();
                if (!f[5].equals(NO_SPLITS)) {
                    for (String s : f[5].split(",")) {
                        String[] kv = s.split(":");
                        splits.add(new RunTimer.Split(Integer.parseInt(kv[0]), Long.parseLong(kv[1])));
                    }
                }
                Entry e = new Entry(UUID.fromString(f[1]), f[6], Long.parseLong(f[2]), Double.parseDouble(f[3]), Long.parseLong(f[4]), splits);
                if (e.ticks() > 0 && e.tickRate() > 0) b.submit(st, e);
                else bad.add(line);
            } catch (RuntimeException damaged) {
                bad.add(line); // a damaged line: left out
            }
        }
        return b;
    }
}
