import me.usainsrht.utimber.model.Probe;
import org.bukkit.block.Block;

import java.util.*;

/**
 * Leftover canopy analysis shared by Detect, Layouts and RealTest.
 *
 * A felled tree's own canopy block that is still there after the cut(s) is a leftover. Every leftover gets
 *  - a state: ORPHAN  = nothing holds it any more. A leaf with no #logs block within 6 face steps through leaves
 *                       (it hangs in the air until random ticks decay it), or a wart/mushroom block/shroomlight
 *                       not connected to any wood (floats forever).
 *               ATTACHED = still held by a log that is still standing (another tree, or an unfelled part).
 *  - a reason:  NBR   = the detector collected it, then dropNeighbourLeaves gave it to another log
 *               ORDER = not collected, but the same search rules reach it when each search start runs on its own:
 *                       lost because of the shared visited set (search order)
 *               REACH = not reachable with the tree's leaf_distance box / steps at all
 */
public class Left {
    static final int NBR = 0, ORDER = 1, REACH = 2;
    static final String[] REASON = {"neighbour rule", "search order", "out of reach"};
    static final char[] LETTER = {'N', 'O', 'R'};
    static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    static String id(Detect.W w, Set<Long> removed, long k) {
        return removed != null && removed.contains(k) ? "air" : w.get(Detect.kx(k), Detect.ky(k), Detect.kz(k));
    }

    /** true if the leftover canopy block at k is no longer held by anything */
    static boolean orphan(Detect.W w, Set<Long> removed, long k) {
        String id = id(w, removed, k);
        if (Detect.isDecayingLeaf(id)) {
            if (w.isPersistent(Detect.kx(k), Detect.ky(k), Detect.kz(k))) return false;
            // vanilla: distance 1 next to a log, +1 per leaf step, decays at 7
            Map<Long, Integer> dist = new HashMap<>();
            ArrayDeque<Long> q = new ArrayDeque<>();
            dist.put(k, 1); q.add(k);
            while (!q.isEmpty()) {
                long c = q.poll();
                int d = dist.get(c);
                for (int[] f : FACES) {
                    long n = Detect.key(Detect.kx(c) + f[0], Detect.ky(c) + f[1], Detect.kz(c) + f[2]);
                    String nid = id(w, removed, n);
                    if (Detect.isDecayLog(nid)) return false;
                    if (d < 6 && !dist.containsKey(n) && Detect.isDecayingLeaf(nid)) { dist.put(n, d + 1); q.add(n); }
                }
            }
            return true;
        }
        // never-decaying canopy: held if connected (26-adjacent, through such blocks) to any wood
        Set<Long> seen = new HashSet<>();
        ArrayDeque<Long> q = new ArrayDeque<>();
        seen.add(k); q.add(k);
        while (!q.isEmpty() && seen.size() < 5000) {
            long c = q.poll();
            for (int[] f : RealWorld.N26) {
                long n = Detect.key(Detect.kx(c) + f[0], Detect.ky(c) + f[1], Detect.kz(c) + f[2]);
                if (seen.contains(n)) continue;
                String nid = id(w, removed, n);
                if (Detect.isWood(nid)) return false;
                if (RealWorld.neverDecays(nid)) { seen.add(n); q.add(n); }
            }
        }
        return seen.size() < 5000;
    }

    static Set<Long> keys(Collection<Block> blocks) {
        Set<Long> s = new HashSet<>();
        for (Block b : blocks) s.add(Detect.keyOf(b));
        return s;
    }

    /** reason for a leftover of one cut */
    static int reason(long k, Set<Long> preDrop, Probe.Res pr, Set<Long>[] idealCache) {
        if (preDrop.contains(k)) return NBR;
        if (idealCache[0] == null) idealCache[0] = keys(pr.ideal());
        return idealCache[0].contains(k) ? ORDER : REACH;
    }

    /** leftover tally of one cut or of one cleared area */
    static class Tally {
        long own, left, orphan, attached, looseBefore;
        long[] orphanBy = new long[3], attachedBy = new long[3];
        int units, unitsWithOrphan, unitsWithLeft, maxOrphan, maxLeft;
        void add(Tally t) {
            own += t.own; left += t.left; looseBefore += t.looseBefore; orphan += t.orphan; attached += t.attached;
            for (int i = 0; i < 3; i++) { orphanBy[i] += t.orphanBy[i]; attachedBy[i] += t.attachedBy[i]; }
            units += t.units; unitsWithOrphan += t.unitsWithOrphan; unitsWithLeft += t.unitsWithLeft; maxOrphan = Math.max(maxOrphan, t.maxOrphan); maxLeft = Math.max(maxLeft, t.maxLeft);
        }
        /** close one unit (a cut, or a cleared tree) */
        void unit(long orphanInUnit, long leftInUnit) {
            units++;
            if (orphanInUnit > 0) unitsWithOrphan++;
            if (leftInUnit > 0) unitsWithLeft++;
            maxOrphan = (int) Math.max(maxOrphan, orphanInUnit); maxLeft = (int) Math.max(maxLeft, leftInUnit);
        }
        String reasons(long[] by) {
            long t = by[0] + by[1] + by[2];
            if (t == 0) return "-";
            return String.format("N%d%% O%d%% R%d%%", Math.round(100.0 * by[0] / t), Math.round(100.0 * by[1] / t), Math.round(100.0 * by[2] / t));
        }
    }

    static String pct(long a, long b) { return b == 0 ? "-" : Math.round(100.0 * a / b) + "%"; }
    static String pct1(long a, long b) { return b == 0 ? "-" : String.format(Locale.ROOT, "%.1f%%", 100.0 * a / b); }
    static String avg(long a, long b) { return b == 0 ? "0" : String.format(Locale.ROOT, "%.1f", (double) a / b); }

    // ---------------- pictures ----------------
    /**
     * Horizontal slices (top to bottom) of the box around the given blocks, as they were BEFORE the cut.
     * marks: key -> char drawn there; everything else drawn from the world: other logs 'x', other canopy ',', air ' ', ground '_'
     */
    static String picture(Detect.W w, Collection<Long> box, Map<Long, Character> marks, int pad) {
        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y0 = Integer.MAX_VALUE, y1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
        for (long k : box) {
            x0 = Math.min(x0, Detect.kx(k)); x1 = Math.max(x1, Detect.kx(k));
            y0 = Math.min(y0, Detect.ky(k)); y1 = Math.max(y1, Detect.ky(k));
            z0 = Math.min(z0, Detect.kz(k)); z1 = Math.max(z1, Detect.kz(k));
        }
        x0 -= pad; x1 += pad; z0 -= pad; z1 += pad;
        int width = x1 - x0 + 1;
        int perRow = Math.max(1, 120 / (width + 3));
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("  x %d..%d (left to right), z %d..%d (top to bottom)%n", x0, x1, z0, z1));
        List<Integer> ys = new ArrayList<>();
        for (int y = y1; y >= y0; y--) ys.add(y);
        for (int i = 0; i < ys.size(); i += perRow) {
            List<Integer> group = ys.subList(i, Math.min(ys.size(), i + perRow));
            StringBuilder head = new StringBuilder("  ");
            for (int y : group) head.append(String.format("%-" + (width + 3) + "s", "y=" + y));
            sb.append(head.toString().replaceAll("\\s+$", "")).append('\n');
            for (int z = z0; z <= z1; z++) {
                StringBuilder line = new StringBuilder("  ");
                for (int y : group) {
                    for (int x = x0; x <= x1; x++) {
                        long k = Detect.key(x, y, z);
                        Character c = marks.get(k);
                        if (c == null) {
                            String id = w.get(x, y, z);
                            if (Detect.isWood(id)) c = 'x';
                            else if (Detect.isCanopy(id)) c = ',';
                            else if (id.equals("air") || id.equals("cave_air") || id.equals("water")) c = id.equals("water") ? '~' : ' ';
                            else c = '_';
                        }
                        line.append(c);
                    }
                    line.append("   ");
                }
                sb.append(line.toString().replaceAll("\\s+$", "")).append('\n');
            }
        }
        return sb.toString();
    }

    static final String LEGEND = "legend: * cut block | T own log taken, t own log left | + own leaf taken | N/O/R own leaf LEFT and orphaned (N neighbour rule, O search order, R out of reach),"
            + " n/o/r own leaf left but still held by a standing log | X other tree's log taken, x other log | % other tree's leaf taken, , other leaf | _ ground, ~ water";
}
