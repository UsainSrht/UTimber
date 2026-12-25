import me.usainsrht.utimber.model.DetectedTree;
import me.usainsrht.utimber.model.Probe;

import java.io.*;
import java.util.*;

/**
 * Layouts layouts.txt config.yml [out.csv] : evenly spaced copies of one tree (line of 5, 3x3 grid, 0..10 empty blocks between
 * trunks). Ownership of every block is exact (which tree grew it).
 *  1. centre cut: the centre tree is cut at every bottom trunk log on the untouched layout
 *  2. clear all: every tree is felled one after another (cuts add up), in three orders: forward (by x, z), reverse, random.
 *     Afterwards, every leaf of a felled tree that is still there is a leftover; orphaned = nothing holds it.
 */
public class Layouts {

    static class A {
        int cuts, felled, ownLogsLeft, nbrLogCuts, nbrLeaf5;
        long nbrLeaves, nbrLogs;
        Left.Tally cut = new Left.Tally();
        // clear all
        int trees, treesFelled, treesTaken, treesNotFelled, clears, clearsWithOrphan;
        long floatLogs;
        Left.Tally clear = new Left.Tally();

        void add(Detect.Outcome o) {
            cuts++;
            if (!o.config.equals("NONE")) { felled++; cut.add(o.left); }
            if (o.leftoverLogs > 0) ownLogsLeft++;
            if (o.foreignLogs > 0) nbrLogCuts++;
            if (o.foreignCanopy >= 5) nbrLeaf5++;
            nbrLeaves += o.foreignCanopy; nbrLogs += o.foreignLogs;
        }
        void add(ClearRes c) {
            clears++;
            trees += c.trees; treesFelled += c.felled; treesTaken += c.taken; treesNotFelled += c.notFelled; floatLogs += c.floatLogs;
            clear.add(c.left);
            if (c.left.orphan > 0) clearsWithOrphan++;
        }
    }

    static final String[] METRICS = {
            "CLEAR ALL: orphanTrees% (felled trees that left at least one own leaf with nothing holding it; FAIL if > 0)",
            "CLEAR ALL: orphan leaves per felled tree (avg)",
            "CLEAR ALL: max orphan leaves of one tree",
            "CLEAR ALL: layouts with any orphan leaf",
            "CLEAR ALL: notFelled% (trees timber did not trigger on)",
            "CENTRE CUT: felled%",
            "CENTRE CUT: orphanCuts% (cuts that left own leaves with nothing holding them; FAIL if > 0)",
            "CENTRE CUT: heldCuts% (cuts that left own leaves a neighbour still holds; they must be taken by that neighbour's cut later)",
            "CENTRE CUT: ownLogsLeft% (cuts leaving own logs in the air)",
            "CENTRE CUT: nbrLogs% (cuts taking neighbour logs)",
            "CENTRE CUT: nbrLeaves (avg neighbour leaves taken per cut)",
    };

    static String cell(A a, int m) {
        switch (m) {
            case 0: return Left.pct(a.clear.unitsWithOrphan, a.clear.units);
            case 1: return Left.avg(a.clear.orphan, a.clear.units);
            case 2: return a.clears == 0 ? "-" : String.valueOf(a.clear.maxOrphan);
            case 3: return Left.pct(a.clearsWithOrphan, a.clears);
            case 4: return Left.pct(a.treesNotFelled, a.trees);
            case 5: return Left.pct(a.felled, a.cuts);
            case 6: return Left.pct(a.cut.unitsWithOrphan, a.cut.units);
            case 7: return Left.pct(a.cut.unitsWithLeft - a.cut.unitsWithOrphan, a.cut.units);
            case 8: return Left.pct(a.ownLogsLeft, a.cuts);
            case 9: return Left.pct(a.nbrLogCuts, a.cuts);
            default: return a.cuts == 0 ? "-" : String.valueOf(Math.round((double) a.nbrLeaves / a.cuts));
        }
    }

    static String family(String f) {
        if (f.endsWith("_poplar") || f.contains("_poplar_")) return "poplar";
        return f.replaceAll("_bees_0002_leaf_litter|_bees_\\d+|_bees|_leaf_litter|_no_vine|_planted|_bonemeal|_creaking|_0002", "");
    }

    public static void main(String[] args) throws Exception {
        Thread t = new Thread(null, () -> { try { run(args); } catch (Exception e) { throw new RuntimeException(e); } }, "layouts", 1L << 30);
        t.start(); t.join();
    }

    static final String[] ORDERS = {"forward", "reverse", "random"};

    static void run(String[] args) throws Exception {
        Detect.pool = Arrays.stream(org.bukkit.Material.values()).filter(m -> !m.name().startsWith("LEGACY_") && m.isItem() && !m.isBlock()).iterator();
        Detect.loadPlugin(new File(args[1]));
        Detect.EXAMPLES_PER_LABEL = 1;
        Map<String, A[]> fam = new TreeMap<>(), feat = new TreeMap<>(), overall = new TreeMap<>(), byOrder = new TreeMap<>();
        Map<String, Left.Tally> famWhy = new TreeMap<>();
        long lines = 0, t0 = System.currentTimeMillis();
        try (BufferedReader r = new BufferedReader(new FileReader(args[0]), 1 << 20)) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] sc = line.substring(0, line.indexOf('|')).split(":");
                String layout = sc[0], feature = sc[2];
                int gap = Integer.parseInt(sc[1]);
                Detect.W w = Detect.parse(line);
                List<A> rows = Arrays.asList(fam.computeIfAbsent(family(feature) + " " + layout, k -> newRow())[gap],
                        feat.computeIfAbsent(feature + " " + layout, k -> newRow())[gap], overall.computeIfAbsent("ALL " + layout, k -> newRow())[gap]);
                for (long bp : Detect.breakPoints(w, 0)) {
                    Detect.Outcome o = Detect.evaluate(w, 0, bp, "centre cut " + family(feature) + " " + layout + " gap " + gap);
                    for (A a : rows) a.add(o);
                }
                for (String order : ORDERS) {
                    List<Integer> ord = order(w, order, line.hashCode());
                    ClearRes c = clearAll(w, ord, "clear all (" + order + ") " + family(feature) + " " + layout + " gap " + gap);
                    for (A a : rows) a.add(c);
                    byOrder.computeIfAbsent("ALL " + layout + " " + order, k -> newRow())[gap].add(c);
                    famWhy.computeIfAbsent(family(feature), k -> new Left.Tally()).add(c.left);
                }
                if (++lines % 1000 == 0) System.err.println(lines + " layouts, " + (System.currentTimeMillis() - t0) / 1000 + " s");
            }
        }
        for (int m = 0; m < METRICS.length; m++) {
            System.out.println("\n=== " + METRICS[m] + " | columns: empty blocks between trunks ===");
            StringBuilder h = new StringBuilder(String.format("%-34s", "tree layout"));
            for (int g = 0; g <= 10; g++) h.append(String.format("%6s", g));
            System.out.println(h);
            final int mm = m;
            java.util.function.BiConsumer<String, A[]> pr = (k, row) -> {
                StringBuilder sb = new StringBuilder(String.format("%-34s", k));
                for (int g = 0; g <= 10; g++) sb.append(String.format("%6s", cell(row[g], mm)));
                System.out.println(sb);
            };
            overall.forEach(pr);
            if (m == 0) byOrder.forEach(pr);
            fam.forEach(pr);
        }
        System.out.println("\n=== CLEAR ALL: why the orphaned leaves were left, per family (all gaps, all orders) ===");
        System.out.printf("%-24s %10s %10s %-20s%n", "family", "orphans", "of canopy", "why (N neighbour rule, O search order, R out of reach)");
        famWhy.forEach((k, t) -> System.out.printf("%-24s %10d %10s %-20s%n", k, t.orphan, Left.pct1(t.orphan, t.own), t.reasons(t.orphanBy)));

        if (args.length > 2) try (PrintWriter p = new PrintWriter(args[2])) {
            p.println("feature,layout,gap,cuts,felled,cutOrphanCuts,cutHeldCuts,ownLogsLeftCuts,nbrLogCuts,nbrLogs,nbrLeaves,nbrLeaf5Cuts,"
                    + "clears,trees,treesFelled,treesTaken,treesNotFelled,orphanTrees,orphanLeaves,maxOrphan,ownCanopy,orphanN,orphanO,orphanR,floatLogs");
            feat.forEach((k, row) -> { for (int g = 0; g <= 10; g++) { A a = row[g]; String[] kk = k.split(" ");
                p.println(kk[0] + "," + kk[1] + "," + g + "," + a.cuts + "," + a.felled + "," + a.cut.unitsWithOrphan + "," + (a.cut.unitsWithLeft - a.cut.unitsWithOrphan) + ","
                        + a.ownLogsLeft + "," + a.nbrLogCuts + "," + a.nbrLogs + "," + a.nbrLeaves + "," + a.nbrLeaf5 + ","
                        + a.clears + "," + a.trees + "," + a.treesFelled + "," + a.treesTaken + "," + a.treesNotFelled + "," + a.clear.unitsWithOrphan + "," + a.clear.orphan + ","
                        + a.clear.maxOrphan + "," + a.clear.own + "," + a.clear.orphanBy[0] + "," + a.clear.orphanBy[1] + "," + a.clear.orphanBy[2] + "," + a.floatLogs); } });
        }
        Detect.writeExamples();
    }

    static A[] newRow() { A[] r = new A[11]; for (int i = 0; i < 11; i++) r[i] = new A(); return r; }

    static List<Integer> order(Detect.W w, String order, long seed) {
        List<Integer> l = new ArrayList<>();
        for (int i = 0; i < w.origins.size(); i++) l.add(i);
        l.sort(Comparator.<Integer>comparingLong(i -> w.origins.get(i)[0]).thenComparingLong(i -> w.origins.get(i)[2]));
        if (order.equals("reverse")) Collections.reverse(l);
        if (order.equals("random")) Collections.shuffle(l, new Random(seed));
        return l;
    }

    static class ClearRes {
        int trees, felled, taken, notFelled;
        long floatLogs;
        Left.Tally left = new Left.Tally();
    }

    /** fell every tree in the given order on a copy of the world; what is left of the felled trees */
    static ClearRes clearAll(Detect.W orig, List<Integer> order, String label) {
        Detect.W w = orig.copy();
        ClearRes res = new ClearRes();
        Map<Integer, List<Long>> canopyOf = new HashMap<>(), woodOf = new HashMap<>();
        for (Map.Entry<Long, Integer> e : orig.owner.entrySet()) {
            String id = orig.blocks.get(e.getKey());
            if (id == null) continue;
            if (Detect.isWood(id)) woodOf.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey());
            else if (Detect.isCanopy(id) && !orig.persistent.contains(e.getKey())) canopyOf.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey());
        }
        Map<Long, Integer> reason = new HashMap<>();
        Set<Integer> standing = new HashSet<>();
        Map<Long, Character> cutMarks = new HashMap<>();
        for (int ti : order) {
            res.trees++;
            List<Long> bps = Detect.breakPoints(w, ti);
            if (bps.isEmpty()) { res.taken++; continue; }
            long bp = bps.get(0);
            Probe.Res pr = Probe.breakBlock(w.block(Detect.kx(bp), Detect.ky(bp), Detect.kz(bp)));
            DetectedTree d = pr.detected;
            if (d == null) { res.notFelled++; standing.add(ti); w.clear(bp); continue; }
            res.felled++;
            cutMarks.put(bp, '*');
            Set<Long> removed = Left.keys(d.logs);
            removed.addAll(Left.keys(d.leaves));
            removed.add(bp);
            Set<Long> pre = Left.keys(pr.preDrop);
            for (long k : pre) if (!removed.contains(k)) reason.merge(k, Left.NBR, Math::min);
            // leftovers of every tree this cut touched, judged against this cut (before the world changes)
            Set<Integer> touched = new HashSet<>();
            touched.add(ti);
            for (long k : removed) { Integer o = orig.owner.get(k); if (o != null && Detect.isWood(orig.get(k))) touched.add(o); }
            @SuppressWarnings("unchecked") Set<Long>[] ideal = new Set[1];
            for (int tt : touched) for (long k : canopyOf.getOrDefault(tt, Collections.emptyList())) {
                if (removed.contains(k) || !Detect.isCanopy(w.get(k))) continue;
                reason.merge(k, Left.reason(k, pre, pr, ideal), Math::min);
            }
            for (long k : removed) w.clear(k);
        }
        // what is left of the felled trees
        Set<Long> grounded = groundedWood(w);
        Map<Long, Character> marks = new HashMap<>();
        Set<Long> box = new HashSet<>();
        for (int ti : order) {
            if (standing.contains(ti)) continue;
            long orphanHere = 0, leftHere = 0;
            for (long k : canopyOf.getOrDefault(ti, Collections.emptyList())) {
                box.add(k);
                res.left.own++;
                if (!Detect.isCanopy(w.get(k))) { marks.put(k, '+'); continue; }
                if (Left.orphan(orig, null, k)) { res.left.looseBefore++; continue; } // loose already before any cut
                int r = reason.getOrDefault(k, Left.REACH);
                boolean orphan = Left.orphan(w, null, k);
                res.left.left++; leftHere++;
                if (orphan) { res.left.orphan++; res.left.orphanBy[r]++; orphanHere++; } else { res.left.attached++; res.left.attachedBy[r]++; }
                marks.put(k, orphan ? Left.LETTER[r] : Character.toLowerCase(Left.LETTER[r]));
            }
            res.left.unit(orphanHere, leftHere);
            for (long k : woodOf.getOrDefault(ti, Collections.emptyList())) {
                box.add(k);
                boolean still = Detect.isWood(w.get(k));
                marks.put(k, still ? 't' : 'T');
                if (still && !grounded.contains(k)) res.floatLogs++;
            }
        }
        marks.putAll(cutMarks);
        if (res.left.orphan > 0) {
            List<String> ex = Detect.EXAMPLES.computeIfAbsent(label, x -> new ArrayList<>());
            if (ex.size() < Detect.EXAMPLES_PER_LABEL) {
                Detect.W before = orig;
                ex.add(label + " | trees " + res.trees + ", felled " + res.felled + ", taken by earlier cuts " + res.taken + ", not felled " + res.notFelled
                        + " | orphaned leaves " + res.left.orphan + " (N " + res.left.orphanBy[0] + ", O " + res.left.orphanBy[1] + ", R " + res.left.orphanBy[2] + ")"
                        + " | picture: the layout before clearing, marked with what happened\n" + Left.picture(before, box, marks, 1));
            }
        }
        return res;
    }

    /** wood connected (26-adjacent, through wood) to wood resting on the ground */
    static Set<Long> groundedWood(Detect.W w) {
        Set<Long> g = new HashSet<>();
        ArrayDeque<Long> q = new ArrayDeque<>();
        for (Map.Entry<Long, String> e : w.blocks.entrySet())
            if (Detect.isWood(e.getValue()) && Detect.ky(e.getKey()) <= Detect.GROUND_Y + 1) { g.add(e.getKey()); q.add(e.getKey()); }
        while (!q.isEmpty()) {
            long k = q.poll();
            for (int[] d : RealWorld.N26) {
                long n = Detect.key(Detect.kx(k) + d[0], Detect.ky(k) + d[1], Detect.kz(k) + d[2]);
                if (g.contains(n)) continue;
                String id = w.blocks.get(n);
                if (id != null && Detect.isWood(id)) { g.add(n); q.add(n); }
            }
        }
        return g;
    }
}
