import me.usainsrht.utimber.model.DetectedTree;
import org.bukkit.block.Block;

import java.io.*;
import java.util.*;

/**
 * Real world tests on saved 26.4 worlds.
 * Usage: RealTest config.yml worldDir areas.json [worldDir areas.json ...]
 *
 * For every natural tree in the inner part of each area:
 *  A. cut at every bottom trunk log (each cut on an untouched world)
 *  B. cut 2 blocks above the bottom (player leaves a stump)
 *  C. clear the whole area tree by tree, cuts add up (two orders: row by row, random); what is left at the end
 *  D. false triggers: breaking wood that is not part of a living tree
 * Ownership of leaves/logs between trees: grown from each trunk through its own kind of wood and canopy, first to reach wins
 * (like vanilla leaf distance). Trees that appear in two overlapping areas are counted once.
 */
public class RealTest {
    static final int[][] N26 = RealWorld.N26;
    static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    static class Agg {
        int cuts, felled, floatCuts, nbrLogCuts, nbrLeaf5Cuts, capCuts;
        long floating, nbrLogs, nbrLeaves, ownCanopy, ownLeft, nanos, maxNanos;
        Map<String, Integer> configs = new TreeMap<>();
    }

    static class Clear {
        int trees, felled, takenEarlier, notFelled;
        long ownLogs, logsFloating, logsStanding, ownLeaves, leavesStay, ownCaps, capsLeft, capsFloating;
        void add(Clear c) {
            trees += c.trees; felled += c.felled; takenEarlier += c.takenEarlier; notFelled += c.notFelled;
            ownLogs += c.ownLogs; logsFloating += c.logsFloating; logsStanding += c.logsStanding;
            ownLeaves += c.ownLeaves; leavesStay += c.leavesStay; ownCaps += c.ownCaps; capsLeft += c.capsLeft; capsFloating += c.capsFloating;
        }
    }

    static final Map<String, Agg> A_TYPE = new TreeMap<>(), A_AREA = new LinkedHashMap<>(), B_TYPE = new TreeMap<>();
    static final Map<String, Clear> C_AREA = new LinkedHashMap<>();
    static final Map<String, Clear> C_TOTAL = new LinkedHashMap<>();
    static final Map<String, int[]> FALSE = new LinkedHashMap<>();
    static final List<String> FALSE_EX = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        Thread t = new Thread(null, () -> { try { run(args); } catch (Exception e) { throw new RuntimeException(e); } }, "real", 1L << 30);
        t.start(); t.join();
    }

    static void run(String[] args) throws Exception {
        Detect.pool = Arrays.stream(org.bukkit.Material.values()).filter(m -> !m.name().startsWith("LEGACY_") && m.isItem() && !m.isBlock()).iterator();
        Detect.loadPlugin(new File(args[0]));
        RealWorld.AIR = RealWorld.state("air", false, true);
        for (int wi = 1; wi + 1 < args.length; wi += 2) {
            String worldDir = args[wi];
            String worldName = new File(worldDir).getParentFile().getName();
            Set<Long> seenOverworld = new HashSet<>(), seenNether = new HashSet<>();
            com.google.gson.JsonArray areas = new com.google.gson.JsonParser().parse(new FileReader(args[wi + 1])).getAsJsonArray();
            for (com.google.gson.JsonElement el : areas) {
                com.google.gson.JsonObject a = el.getAsJsonObject();
                String dim = a.get("dim").getAsString();
                area(worldDir, worldName, dim, a.get("biome").getAsString(), a.get("cx0").getAsInt(), a.get("cz0").getAsInt(), a.get("cx1").getAsInt(), a.get("cz1").getAsInt(),
                        dim.equals("overworld") ? seenOverworld : seenNether);
            }
        }
        print();
    }

    static class Area {
        RealWorld.RW w;
        Set<Long> wood = new HashSet<>();
        List<RealWorld.TreeBase> trees = new ArrayList<>();
        Map<Long, RealWorld.TreeBase> owner = new HashMap<>();
        Set<Long> treeWood = new HashSet<>();
        int ix0, iz0, ix1, iz1, minY, maxY, cx0, cz0, cx1, cz1;
        boolean inner(long[] b) { return b[0] >= ix0 && b[0] <= ix1 && b[2] >= iz0 && b[2] <= iz1; }
    }

    static void area(String worldDir, String worldName, String dim, String biome, int cx0, int cz0, int cx1, int cz1, Set<Long> seen) throws IOException {
        Area ar = new Area();
        RealWorld.RW w = ar.w = new RealWorld.RW();
        File regionDir = new File(worldDir, "dimensions/minecraft/" + dim + "/region");
        for (int cx = cx0; cx <= cx1; cx++) for (int cz = cz0; cz <= cz1; cz++) RealWorld.loadChunk(w, regionDir, cx, cz);
        if (w.chunks.isEmpty()) { System.err.println("no chunks for " + biome); return; }
        ar.cx0 = cx0; ar.cz0 = cz0; ar.cx1 = cx1; ar.cz1 = cz1;
        ar.minY = w.minSection * 16; ar.maxY = ar.minY + 16 * w.chunks.values().iterator().next().length - 1;
        ar.ix0 = (cx0 + 1) * 16; ar.iz0 = (cz0 + 1) * 16; ar.ix1 = cx1 * 16 - 1; ar.iz1 = cz1 * 16 - 1;
        for (int x = cx0 * 16; x <= cx1 * 16 + 15; x++) for (int z = cz0 * 16; z <= cz1 * 16 + 15; z++) for (int y = ar.minY; y <= ar.maxY; y++) {
            int s = w.stateAt(x, y, z);
            if (s != RealWorld.AIR && Detect.isWood(RealWorld.STATE_ID.get(s))) ar.wood.add(Detect.key(x, y, z));
        }
        findTrees(ar);
        String areaName = (dim.equals("overworld") ? "" : "nether:") + biome;
        String areaKey = worldName + " " + areaName;

        // which trees are new (not counted in an overlapping area of the same world)
        Set<RealWorld.TreeBase> counted = new HashSet<>();
        for (RealWorld.TreeBase g : ar.trees) {
            if (!ar.inner(g.bases.get(0))) continue;
            long k = Detect.key((int) g.bases.get(0)[0], (int) g.bases.get(0)[1], (int) g.bases.get(0)[2]);
            if (seen.add(k)) counted.add(g);
        }

        // A + B: single cuts on the untouched world
        Agg area = A_AREA.computeIfAbsent(areaName, k -> new Agg());
        for (RealWorld.TreeBase g : counted) {
            String type = g.type + (g.bases.size() > 1 ? " (2x2)" : "");
            for (long[] b : g.bases) {
                Agg t = A_TYPE.computeIfAbsent(type, k -> new Agg());
                cutOnce(ar, g, (int) b[0], (int) b[1], (int) b[2], t, area);
            }
            long[] b = g.bases.get(0);
            int h = 0; while (w.get((int) b[0], (int) b[1] + h, (int) b[2]).equals(g.type)) h++;
            if (h >= 4) cutOnce(ar, g, (int) b[0], (int) b[1] + 2, (int) b[2], B_TYPE.computeIfAbsent(type, k -> new Agg()), null);
        }

        // C: clear the area, two orders
        for (String order : new String[]{"row by row", "random"}) {
            List<RealWorld.TreeBase> list = new ArrayList<>();
            for (RealWorld.TreeBase g : ar.trees) if (ar.inner(g.bases.get(0))) list.add(g);
            list.sort(Comparator.<RealWorld.TreeBase>comparingLong(g -> g.bases.get(0)[0]).thenComparingLong(g -> g.bases.get(0)[2]));
            if (order.equals("random")) Collections.shuffle(list, new Random(areaKey.hashCode()));
            Clear c = clear(ar, list, counted);
            C_AREA.computeIfAbsent(areaName + " | " + order, k -> new Clear()).add(c);
            C_TOTAL.computeIfAbsent((dim.equals("overworld") ? "overworld" : "nether") + " | " + order, k -> new Clear()).add(c);
            w.over.clear();
        }

        // D: false triggers
        int[] ft = FALSE.computeIfAbsent(areaName, k -> new int[3]);
        for (long k : ar.wood) {
            if (ar.treeWood.contains(k)) continue;
            int x = Detect.kx(k), y = Detect.ky(k), z = Detect.kz(k);
            if (x < ar.ix0 || x > ar.ix1 || z < ar.iz0 || z > ar.iz1) continue;
            if (RealWorld.hasCanopy(w, x, y, z, -2, 6)) continue;
            ft[0]++;
            DetectedTree d = Detect.breakBlock(w.block(x, y, z));
            if (d != null) { ft[1]++; ft[2] += d.logs.size(); if (FALSE_EX.size() < 10) FALSE_EX.add(areaKey + " " + w.get(x, y, z) + " at " + x + " " + y + " " + z + " -> " + d.tree.name + " " + d.logs.size() + " logs"); }
        }
        System.err.println(areaKey + ": trees " + ar.trees.size() + ", counted " + counted.size());
    }

    static void findTrees(Area ar) {
        RealWorld.RW w = ar.w;
        Map<Long, long[]> footing = new HashMap<>();
        Set<Long> qualified = new HashSet<>();
        for (long k : ar.wood) {
            int x = Detect.kx(k), y = Detect.ky(k), z = Detect.kz(k);
            String id = w.get(x, y, z);
            if (!RealWorld.isTrunkType(id) || !w.axisY(x, y, z)) continue;
            String below = w.get(x, y - 1, z);
            boolean ok = RealWorld.isSoil(below) || (id.equals("mangrove_log") && below.contains("mangrove_roots"))
                    || (id.endsWith("_stem") && RealWorld.neverDecays(below));
            if (!ok) continue;
            footing.put(k, new long[]{x, y, z});
            int top = y;
            while (w.get(x, top + 1, z).equals(id)) top++;
            if (top - y >= 2 && RealWorld.hasCanopy(w, x, top, z, -3, 4)) qualified.add(k);
        }
        Set<Long> grouped = new HashSet<>();
        List<Long> fkeys = new ArrayList<>(footing.keySet());
        Collections.sort(fkeys);
        for (long start : fkeys) {
            if (!grouped.add(start)) continue;
            RealWorld.TreeBase g = new RealWorld.TreeBase();
            g.type = w.get(Detect.kx(start), Detect.ky(start), Detect.kz(start));
            ArrayDeque<Long> q = new ArrayDeque<>();
            q.add(start);
            boolean anyQualified = false;
            while (!q.isEmpty()) {
                long k = q.poll();
                g.bases.add(footing.get(k));
                if (qualified.contains(k)) anyQualified = true;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -4; dy <= 4; dy++) {
                    long n = Detect.key(Detect.kx(k) + dx, Detect.ky(k) + dy, Detect.kz(k) + dz);
                    if (footing.containsKey(n) && !grouped.contains(n) && w.get(Detect.kx(n), Detect.ky(n), Detect.kz(n)).equals(g.type)) { grouped.add(n); q.add(n); }
                }
            }
            // bases on real ground only (stems on wart blocks and branch stubs over hanging moss are not trunk bases)
            if (g.bases.stream().anyMatch(b -> RealWorld.isSoil(w.get((int) b[0], (int) b[1] - 1, (int) b[2]))))
                g.bases.removeIf(b -> !RealWorld.isSoil(w.get((int) b[0], (int) b[1] - 1, (int) b[2])));
            g.bases.sort(Comparator.<long[]>comparingLong(b -> b[1]).thenComparingLong(b -> b[0]).thenComparingLong(b -> b[2]));
            if (anyQualified) ar.trees.add(g);
        }
        for (RealWorld.TreeBase g : ar.trees) for (long[] b : g.bases) {
            int x = (int) b[0], y = (int) b[1], z = (int) b[2];
            for (int yy = y; w.get(x, yy, z).equals(g.type); yy++) g.column.add(Detect.key(x, yy, z));
        }
        ArrayDeque<Long> q = new ArrayDeque<>();
        for (RealWorld.TreeBase g : ar.trees) for (long k : g.column) if (ar.treeWood.add(k)) q.add(k);
        while (!q.isEmpty()) {
            long k = q.poll();
            for (int[] d : N26) {
                long n = Detect.key(Detect.kx(k) + d[0], Detect.ky(k) + d[1], Detect.kz(k) + d[2]);
                if (ar.wood.contains(n) && ar.treeWood.add(n)) q.add(n);
            }
        }
        // ownership
        for (RealWorld.TreeBase g : ar.trees) for (long k : g.column) if (!ar.owner.containsKey(k)) { ar.owner.put(k, g); q.add(k); }
        while (!q.isEmpty()) {
            long k = q.poll();
            RealWorld.TreeBase g = ar.owner.get(k);
            boolean isWood = ar.wood.contains(k);
            String gk = RealWorld.kindOf(g.type);
            for (int[] d : N26) {
                boolean face = Math.abs(d[0]) + Math.abs(d[1]) + Math.abs(d[2]) == 1;
                long n = Detect.key(Detect.kx(k) + d[0], Detect.ky(k) + d[1], Detect.kz(k) + d[2]);
                if (ar.owner.containsKey(n)) continue;
                String nid = w.get(Detect.kx(n), Detect.ky(n), Detect.kz(n));
                if (!RealWorld.sameKind(gk, nid)) continue;
                if (isWood && ar.wood.contains(n)) { ar.owner.put(n, g); q.add(n); }
                else if (face && Detect.isCanopy(nid) && !w.isPersistent(Detect.kx(n), Detect.ky(n), Detect.kz(n))) { ar.owner.put(n, g); q.add(n); }
            }
        }
        ar.owner.forEach((k, o) -> { if (!ar.wood.contains(k)) o.canopy.add(k); });
    }

    static void cutOnce(Area ar, RealWorld.TreeBase g, int x, int y, int z, Agg t, Agg area) {
        RealWorld.RW w = ar.w;
        long t0 = System.nanoTime();
        DetectedTree d = Detect.breakBlock(w.block(x, y, z));
        long dt = System.nanoTime() - t0;
        Set<Long> removed = new HashSet<>();
        removed.add(Detect.key(x, y, z));
        int nbrLeaves = 0, ownLeft = 0, nbrLogs = 0;
        if (d != null) {
            for (Block b : d.logs) {
                long k = Detect.keyOf(b); removed.add(k);
                RealWorld.TreeBase o = ar.owner.get(k);
                if (o != null && o != g) nbrLogs++;
            }
            for (Block b : d.leaves) {
                long k = Detect.keyOf(b); removed.add(k);
                RealWorld.TreeBase o = ar.owner.get(k);
                if (o != null && o != g) nbrLeaves++;
            }
            for (long k : g.canopy) if (!removed.contains(k)) ownLeft++;
        }
        int floating = d == null ? 0 : RealWorld.floatingCreated(w, ar.wood, removed, x, y, z, ar.minY);
        int caps = d == null ? 0 : RealWorld.floatingCaps(w, ar.wood, removed, x, y, z);
        for (Agg a : new Agg[]{t, area}) {
            if (a == null) continue;
            a.cuts++; a.nanos += dt; a.maxNanos = Math.max(a.maxNanos, dt);
            a.configs.merge(d == null ? "NONE" : d.tree.name, 1, Integer::sum);
            if (d == null) continue;
            a.felled++;
            if (floating > 0) { a.floatCuts++; a.floating += floating; }
            if (nbrLogs > 0) { a.nbrLogCuts++; a.nbrLogs += nbrLogs; }
            if (nbrLeaves >= 5) a.nbrLeaf5Cuts++;
            a.nbrLeaves += nbrLeaves;
            if (caps > 0) a.capCuts++;
            a.ownCanopy += g.canopy.size(); a.ownLeft += ownLeft;
        }
    }

    static Clear clear(Area ar, List<RealWorld.TreeBase> order, Set<RealWorld.TreeBase> counted) {
        RealWorld.RW w = ar.w;
        Clear c = new Clear();
        Set<Long> wood = new HashSet<>(ar.wood);
        Set<Long> groundedBefore = groundedWood(ar, wood);
        Set<RealWorld.TreeBase> cleared = new HashSet<>();
        for (RealWorld.TreeBase g : order) {
            long[] cut = null;
            for (long[] b : g.bases) if (w.get((int) b[0], (int) b[1], (int) b[2]).equals(g.type)) { cut = b; break; }
            boolean count = counted.contains(g);
            cleared.add(g);
            if (count) c.trees++;
            if (cut == null) { if (count) c.takenEarlier++; continue; }
            DetectedTree d = Detect.breakBlock(w.block((int) cut[0], (int) cut[1], (int) cut[2]));
            long ck = Detect.key((int) cut[0], (int) cut[1], (int) cut[2]);
            w.setAir(ck); wood.remove(ck);
            if (d == null && System.getProperty("why") != null) {
                StringBuilder sb = new StringBuilder("WHY " + g.type + " " + cut[0] + " " + cut[1] + " " + cut[2] + " colH=" + g.column.size() + " nowCol=");
                int h = 0; while (w.get((int) cut[0], (int) cut[1] + h, (int) cut[2]).equals(g.type)) h++; sb.append(h);
                for (me.usainsrht.utimber.model.Tree t : me.usainsrht.utimber.TimberUtil.detectTree(w.block((int) cut[0], (int) cut[1], (int) cut[2]))) {
                    me.usainsrht.utimber.model.TreeDetector td = new me.usainsrht.utimber.model.TreeDetector(w.block((int) cut[0], (int) cut[1], (int) cut[2]), t); td.start();
                    try { java.lang.reflect.Field lf = td.getClass().getDeclaredField("logs"), vf = td.getClass().getDeclaredField("leaves"); lf.setAccessible(true); vf.setAccessible(true);
                        sb.append(" | ").append(t.name).append(" L").append(((Set<?>) lf.get(td)).size()).append("/").append(t.minLogs).append(" V").append(((Set<?>) vf.get(td)).size()).append("/").append(t.minLeaves);
                    } catch (Exception ex) { throw new RuntimeException(ex); }
                }
                int ownCan = 0, ownCanNow = 0; for (long k : g.canopy) { ownCan++; if (Detect.isCanopy(w.get(Detect.kx(k), Detect.ky(k), Detect.kz(k)))) ownCanNow++; }
                sb.append(" ownCanopy ").append(ownCanNow).append("/").append(ownCan);
                System.err.println(sb);
            }
            if (d == null) { if (count) c.notFelled++; continue; }
            if (count) c.felled++;
            for (Block b : d.logs) { long k = Detect.keyOf(b); w.setAir(k); wood.remove(k); }
            for (Block b : d.leaves) w.setAir(Detect.keyOf(b));
        }
        // what is left of the cleared trees
        Set<Long> groundedAfter = groundedWood(ar, wood);
        Set<Long> supported = supportedLeaves(ar, wood);
        Set<Long> capsAttached = attachedCaps(ar, wood);
        for (Map.Entry<Long, RealWorld.TreeBase> e : ar.owner.entrySet()) {
            RealWorld.TreeBase g = e.getValue();
            if (!cleared.contains(g) || !counted.contains(g)) continue;
            long k = e.getKey();
            String orig = RealWorld.STATE_ID.get(stateNoOver(w, k));
            String now = w.get(Detect.kx(k), Detect.ky(k), Detect.kz(k));
            if (Detect.isWood(orig)) {
                c.ownLogs++;
                if (now.equals(orig)) {
                    if (groundedAfter.contains(k)) c.logsStanding++;
                    else if (groundedBefore.contains(k)) c.logsFloating++;
                }
            } else if (Detect.isDecayingLeaf(orig)) {
                c.ownLeaves++;
                if (now.equals(orig) && supported.contains(k)) c.leavesStay++;
            } else if (Detect.isCanopy(orig)) {
                c.ownCaps++;
                if (now.equals(orig)) { c.capsLeft++; if (!capsAttached.contains(k)) c.capsFloating++; }
            }
        }
        return c;
    }

    static int stateNoOver(RealWorld.RW w, long k) {
        Integer o = w.over.remove(k);
        int s = w.stateAt(Detect.kx(k), Detect.ky(k), Detect.kz(k));
        if (o != null) w.over.put(k, o);
        return s;
    }

    /** wood connected (26-adjacent, through wood) to wood standing on the ground */
    static Set<Long> groundedWood(Area ar, Set<Long> wood) {
        Set<Long> g = new HashSet<>();
        ArrayDeque<Long> q = new ArrayDeque<>();
        for (long k : wood) {
            int x = Detect.kx(k), y = Detect.ky(k), z = Detect.kz(k);
            boolean edge = x <= ar.cx0 * 16 || x >= ar.cx1 * 16 + 15 || z <= ar.cz0 * 16 || z >= ar.cz1 * 16 + 15;
            if (edge || RealWorld.isSoil(ar.w.get(x, y - 1, z))) { g.add(k); q.add(k); }
        }
        while (!q.isEmpty()) {
            long k = q.poll();
            for (int[] d : N26) {
                long n = Detect.key(Detect.kx(k) + d[0], Detect.ky(k) + d[1], Detect.kz(k) + d[2]);
                if (wood.contains(n) && g.add(n)) q.add(n);
            }
        }
        return g;
    }

    /** decaying leaves that stay: within 6 leaf steps of a remaining #logs block (vanilla), or persistent */
    static Set<Long> supportedLeaves(Area ar, Set<Long> wood) {
        RealWorld.RW w = ar.w;
        Map<Long, Integer> dist = new HashMap<>();
        ArrayDeque<Long> q = new ArrayDeque<>();
        for (long k : wood) if (Detect.isDecayLog(w.get(Detect.kx(k), Detect.ky(k), Detect.kz(k)))) { dist.put(k, 0); q.add(k); }
        while (!q.isEmpty()) {
            long k = q.poll();
            int d = dist.get(k);
            if (d >= 6) continue;
            for (int[] f : FACES) {
                long n = Detect.key(Detect.kx(k) + f[0], Detect.ky(k) + f[1], Detect.kz(k) + f[2]);
                if (dist.containsKey(n)) continue;
                if (!Detect.isDecayingLeaf(w.get(Detect.kx(n), Detect.ky(n), Detect.kz(n)))) continue;
                dist.put(n, d + 1); q.add(n);
            }
        }
        return dist.keySet();
    }

    /** never-decaying canopy (wart, mushroom blocks, shroomlight) still connected, through such blocks, to remaining wood */
    static Set<Long> attachedCaps(Area ar, Set<Long> wood) {
        RealWorld.RW w = ar.w;
        Set<Long> seen = new HashSet<>();
        ArrayDeque<Long> q = new ArrayDeque<>();
        for (long k : wood) {
            for (int[] d : N26) {
                long n = Detect.key(Detect.kx(k) + d[0], Detect.ky(k) + d[1], Detect.kz(k) + d[2]);
                if (!seen.contains(n) && RealWorld.neverDecays(w.get(Detect.kx(n), Detect.ky(n), Detect.kz(n)))) { seen.add(n); q.add(n); }
            }
        }
        while (!q.isEmpty()) {
            long k = q.poll();
            for (int[] d : N26) {
                long n = Detect.key(Detect.kx(k) + d[0], Detect.ky(k) + d[1], Detect.kz(k) + d[2]);
                if (!seen.contains(n) && RealWorld.neverDecays(w.get(Detect.kx(n), Detect.ky(n), Detect.kz(n)))) { seen.add(n); q.add(n); }
            }
        }
        return seen;
    }

    // ---------------- output ----------------
    static String pct(long a, long b) { return b == 0 ? "-" : Math.round(100.0 * a / b) + "%"; }
    static String avg(long a, long b) { return b == 0 ? "0" : String.format(Locale.ROOT, "%.1f", (double) a / b); }

    static void header(String first) {
        System.out.printf("%-34s %6s %7s %9s %9s %9s %9s %10s %10s %9s %9s %6s %6s  %s%n", first, "cuts", "felled", "floatLog%", "avgFloat",
                "nbrLog%", "avgNbrLog", "nbrLeaf5+%", "avgNbrLeaf", "ownLeft%", "floatCap%", "avgMs", "maxMs", "configs");
    }
    static void row(String k, Agg a) {
        System.out.printf("%-34s %6d %7s %9s %9s %9s %9s %10s %10s %9s %9s %6.2f %6.1f  %s%n", k, a.cuts, pct(a.felled, a.cuts), pct(a.floatCuts, a.felled), avg(a.floating, a.floatCuts),
                pct(a.nbrLogCuts, a.felled), avg(a.nbrLogs, a.nbrLogCuts), pct(a.nbrLeaf5Cuts, a.felled), avg(a.nbrLeaves, a.felled), pct(a.ownLeft, a.ownCanopy),
                pct(a.capCuts, a.felled), a.nanos / 1e6 / Math.max(1, a.cuts), a.maxNanos / 1e6, Detect.fmtAll(a.configs));
    }
    static void clearHeader() {
        System.out.printf("%-44s %6s %8s %13s %10s %13s %14s %14s %12s %13s%n", "", "trees", "felled", "takenByEarlier", "notFelled",
                "logsFloating", "stumpsLeft", "leavesStay", "capsLeft", "capsFloating");
    }
    static void clearRow(String k, Clear c) {
        System.out.printf("%-44s %6d %8s %13s %10s %13s %14s %14s %12s %13s%n", k, c.trees, pct(c.felled, c.trees), pct(c.takenEarlier, c.trees), pct(c.notFelled, c.trees),
                c.logsFloating + " (" + pct(c.logsFloating, c.ownLogs) + ")", c.logsStanding + " (" + pct(c.logsStanding, c.ownLogs) + ")",
                c.leavesStay + " (" + pct(c.leavesStay, c.ownLeaves) + ")", c.capsLeft + " (" + pct(c.capsLeft, c.ownCaps) + ")", c.capsFloating + " (" + pct(c.capsFloating, c.ownCaps) + ")");
    }

    static void print() {
        System.out.println("=== A. CUT AT EVERY BOTTOM LOG, PER TRUNK TYPE (each cut on an untouched world; rates over felled cuts) ===");
        header("trunk");
        A_TYPE.forEach(RealTest::row);
        System.out.println("\n=== A. PER BIOME ===");
        header("biome");
        A_AREA.forEach(RealTest::row);
        System.out.println("\n=== B. CUT 2 BLOCKS ABOVE THE BOTTOM (stump stays) ===");
        header("trunk");
        B_TYPE.forEach(RealTest::row);
        System.out.println("\n=== C. CLEAR EVERY TREE IN THE AREA ONE AFTER ANOTHER (cuts add up); what is left of the cleared trees ===");
        System.out.println("felled = felled by its own cut; takenByEarlier = its trunk was already taken by a neighbour's cut; notFelled = timber did not trigger");
        System.out.println("logsFloating / stumpsLeft: own logs left in the air / standing on the ground; leavesStay: own leaves that will never decay (still near a log);");
        System.out.println("capsLeft / capsFloating: own wart and mushroom blocks left (they never decay) / of those, not attached to any wood");
        clearHeader();
        C_TOTAL.forEach(RealTest::clearRow);
        System.out.println();
        C_AREA.forEach(RealTest::clearRow);
        System.out.println("\n=== D. FALSE TRIGGERS (breaking wood that is not part of a living tree: fallen logs, structures, stumps) ===");
        int[] tot = new int[3];
        FALSE.forEach((k, v) -> { if (v[0] > 0) System.out.printf("%-34s tested %5d  triggered %4d  logs removed %5d%n", k, v[0], v[1], v[2]); for (int i = 0; i < 3; i++) tot[i] += v[i]; });
        System.out.printf("%-34s tested %5d  triggered %4d  logs removed %5d%n", "TOTAL", tot[0], tot[1], tot[2]);
        FALSE_EX.forEach(e -> System.out.println("  e.g. " + e));
    }
}
