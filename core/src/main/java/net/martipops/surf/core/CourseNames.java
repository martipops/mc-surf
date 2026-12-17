package net.martipops.surf.core;

import java.util.regex.Pattern;

/**
 * Course names, which start their boards' and recordings' names. A map's is its file name without the extension; a
 * course built in a world's is built-<dimension>~r<revision> (CourseRevision). The two never meet: a map can't be
 * named like a built course (MapFolder.refusedName).
 */
public final class CourseNames {
    /** The start of every built course's name: never a map's. */
    public static final String BUILT_PREFIX = "built-";
    /** Between a course and what follows in its boards' and runs folders' names (~bonus1, ~r<revision>). */
    public static final String COURSE_MARK = "~";
    /** Between a built course's dimension and its revision. */
    public static final String REVISION_MARK = COURSE_MARK + "r";

    /** A bonus's board (~bonusN), then a physics tag or an older movement's archive (@...), or neither. */
    private static final String AFTER = "(" + Pattern.quote(COURSE_MARK) + "bonus[0-9]+)?(" + Pattern.quote(BoardArchive.TAG_MARK) + ".*)?";
    private static final String REVISION = Pattern.quote(REVISION_MARK) + "[0-9a-f]{" + CourseRevision.DIGITS + "}";
    private static final Pattern LEGACY = Pattern.compile(Pattern.quote(BUILT_PREFIX) + "[^~@]+" + AFTER);

    private CourseNames() {}

    /**
     * A saved map's course: its name, then its revision's short key (MapRevision), so another revision of the map is
     * another board (plan B1). Placement never enters it.
     */
    public static String saved(String name, String revision) {
        return name + REVISION_MARK + MapRevision.shortKey(revision);
    }

    /** The built course of a dimension (its name made safe: built-<namespace>_<path>) at a revision. */
    public static String built(String dimension, String revision) {
        return dimension + REVISION_MARK + revision;
    }

    /**
     * Whether a board or runs folder name is one of the built courses of the dimension named (built-<namespace>_<path>):
     * any revision, then its bonus or tag. Exactly that, so clearing them never takes anything else.
     */
    public static boolean isBuilt(String dimension, String name) {
        return Pattern.matches(Pattern.quote(dimension) + REVISION + AFTER, name);
    }

    /**
     * Whether a board or runs folder name is a built course's from before revisions (built-<dimension>, its bonuses and
     * tags): the layout it was set on can't be told, so it's no revision's. Kept, never cleared.
     */
    public static boolean legacy(String name) {
        return LEGACY.matcher(name).matches();
    }
}
