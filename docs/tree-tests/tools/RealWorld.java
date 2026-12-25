import me.usainsrht.utimber.model.DetectedTree;
import me.usainsrht.utimber.model.Tree;
import me.usainsrht.utimber.model.TreeDetector;
import me.usainsrht.utimber.TimberUtil;
import org.bukkit.block.Block;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Real-world test: reads region files written by a vanilla 26.4 server and cuts every naturally grown tree with the
 * plugin's own detection. A real world has no "which tree owns this log" information, so every metric is ownership-free:
 *  - floating logs: wood that was connected to the ground before the cut and is not afterwards
 *  - neighbour damage: logs removed from the trunk column of another tree standing on the ground
 *  - floating caps: wart / mushroom blocks (never decay) left with no connection to remaining wood
 *  - false triggers: breaking a log that is not part of any living tree (fallen logs, village houses...) fells something
 *
 * Usage: RealWorld config.yml worldDir areas.json
 */
public class RealWorld {

    // ---------------- world backed by chunk sections ----------------
    static final List<String> STATE_ID = new ArrayList<>();
    static final List<Boolean> STATE_PERSIST = new ArrayList<>();
    static final List<Boolean> STATE_AXIS_Y = new ArrayList<>();
    static final Map<String, Integer> STATE_INDEX = new HashMap<>();

    static int state(String id, boolean persistent, boolean axisY) {
        String k = id + "|" + persistent + "|" + axisY;
        Integer i = STATE_INDEX.get(k);
        if (i != null) return i;
        STATE_ID.add(id); STATE_PERSIST.add(persistent); STATE_AXIS_Y.add(axisY);
        STATE_INDEX.put(k, STATE_ID.size() - 1);
        return STATE_ID.size() - 1;
    }

    static class RW extends Detect.W {
        final Map<Long, short[][]> chunks = new HashMap<>(); // chunk -> sections (index y>>4 - minSection)
        int minSection;
        static long ck(int cx, int cz) { return (((long) cx) << 32) ^ (cz & 0xFFFFFFFFL); }

        final Map<Long, Integer> over = new HashMap<>(); // blocks changed by cuts
        void setAir(long k) { over.put(k, AIR); }
        int stateAt(int x, int y, int z) {
            if (!over.isEmpty()) { Integer o = over.get(Detect.key(x, y, z)); if (o != null) return o; }
            short[][] secs = chunks.get(ck(x >> 4, z >> 4));
            if (secs == null) return AIR;
            int si = (y >> 4) - minSection;
            if (si < 0 || si >= secs.length || secs[si] == null) return AIR;
            return secs[si][((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
        }
        @Override String get(int x, int y, int z) { return STATE_ID.get(stateAt(x, y, z)); }
        @Override boolean isPersistent(int x, int y, int z) { return STATE_PERSIST.get(stateAt(x, y, z)); }
        boolean axisY(int x, int y, int z) { return STATE_AXIS_Y.get(stateAt(x, y, z)); }
        boolean loaded(int x, int z) { return chunks.containsKey(ck(x >> 4, z >> 4)); }
    }
    static int AIR;
    static final Map<String, List<String>> EXAMPLES = new TreeMap<>();

    // ---------------- minimal NBT ----------------
    static Object readTag(DataInputStream in, int type) throws IOException {
        switch (type) {
            case 1: return in.readByte();
            case 2: return in.readShort();
            case 3: return in.readInt();
            case 4: return in.readLong();
            case 5: return in.readFloat();
            case 6: return in.readDouble();
            case 7: { byte[] b = new byte[in.readInt()]; in.readFully(b); return b; }
            case 8: return in.readUTF();
            case 9: { int t = in.readByte(); int n = in.readInt(); List<Object> l = new ArrayList<>(n); for (int i = 0; i < n; i++) l.add(readTag(in, t)); return l; }
            case 10: {
                Map<String, Object> m = new HashMap<>();
                while (true) { int t = in.readByte(); if (t == 0) return m; String name = in.readUTF(); m.put(name, readTag(in, t)); }
            }
            case 11: { int[] a = new int[in.readInt()]; for (int i = 0; i < a.length; i++) a[i] = in.readInt(); return a; }
            case 12: { long[] a = new long[in.readInt()]; for (int i = 0; i < a.length; i++) a[i] = in.readLong(); return a; }
        }
        throw new IOException("bad tag " + type);
    }
    @SuppressWarnings("unchecked")
    static Map<String, Object> readRoot(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(raw));
        int t = in.readByte();
        if (t != 10) throw new IOException("root not compound");
        in.readUTF();
        return (Map<String, Object>) readTag(in, 10);
    }

    @SuppressWarnings("unchecked")
    static void loadChunk(RW w, File regionDir, int cx, int cz) throws IOException {
        File f = new File(regionDir, "r." + (cx >> 5) + "." + (cz >> 5) + ".mca");
        if (!f.exists()) return;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            int idx = (cx & 31) + (cz & 31) * 32;
            raf.seek(idx * 4L);
            int loc = raf.readInt();
            int off = loc >>> 8;
            if (off == 0) return;
            raf.seek(off * 4096L);
            int len = raf.readInt();
            int comp = raf.readByte();
            byte[] data = new byte[len - 1];
            raf.readFully(data);
            InputStream is = new ByteArrayInputStream(data);
            if (comp == 1) is = new GZIPInputStream(is);
            else if (comp == 2) is = new InflaterInputStream(is);
            else if (comp == 4) is = new net.jpountz.lz4.LZ4BlockInputStream(is);
            else if (comp != 3) throw new IOException("compression " + comp);
            Map<String, Object> root = readRoot(is);
            String status = String.valueOf(root.containsKey("Status") ? root.get("Status") : root.get("status"));
            if (!status.endsWith("full")) return;
            List<Object> sections = (List<Object>) root.get("sections");
            int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
            for (Object o : sections) { int y = ((Number) ((Map<String, Object>) o).get("Y")).intValue(); minY = Math.min(minY, y); maxY = Math.max(maxY, y); }
            w.minSection = minY;
            short[][] secs = new short[maxY - minY + 1][];
            for (Object o : sections) {
                Map<String, Object> s = (Map<String, Object>) o;
                int y = ((Number) s.get("Y")).intValue();
                Map<String, Object> bs = (Map<String, Object>) s.get("block_states");
                if (bs == null) continue;
                List<Object> pal = (List<Object>) bs.get("palette");
                int[] map = new int[pal.size()];
                for (int i = 0; i < pal.size(); i++) {
                    Object pe = pal.get(i);
                    Map<String, Object> p = pe instanceof Map ? (Map<String, Object>) pe : Collections.singletonMap("", pe);
                    Object nm = p.containsKey("Name") ? p.get("Name") : p.containsKey("id") ? p.get("id") : p.get("");
                    String name = ((String) nm).replace("minecraft:", "");
                    Map<String, Object> props = (Map<String, Object>) (p.containsKey("Properties") ? p.get("Properties") : p.get("properties"));
                    boolean persistent = props != null && "true".equals(props.get("persistent"));
                    boolean axisY = props == null || props.get("axis") == null || "y".equals(props.get("axis"));
                    map[i] = state(name, persistent, axisY);
                }
                short[] arr = new short[4096];
                long[] d = (long[]) bs.get("data");
                if (d == null) Arrays.fill(arr, (short) map[0]);
                else {
                    int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(pal.size() - 1));
                    int per = 64 / bits;
                    long mask = (1L << bits) - 1;
                    for (int i = 0; i < 4096; i++) arr[i] = (short) map[(int) ((d[i / per] >>> ((i % per) * bits)) & mask)];
                }
                secs[y - minY] = arr;
            }
            w.chunks.put(RW.ck(cx, cz), secs);
        }
    }

    // ---------------- classification ----------------
    static boolean isTrunkType(String id) {
        return (id.endsWith("_log") || id.endsWith("_stem")) && !id.startsWith("stripped_");
    }
    static boolean isSoil(String id) {
        return !(id.equals("air") || id.equals("cave_air") || id.equals("void_air") || id.equals("water") || id.equals("lava")
                || Detect.isWood(id) || Detect.isCanopy(id) || id.contains("vine") || id.endsWith("carpet") || id.equals("snow")
                || id.contains("grass") && !id.equals("grass_block") || id.endsWith("_fern") || id.equals("fern") || id.contains("flower")
                || id.contains("hanging_moss") || id.endsWith("_sapling") || id.equals("leaf_litter") || id.equals("pink_petals") || id.equals("bush"));
    }
    static boolean hasCanopy(RW w, int x, int y, int z, int dy0, int dy1) {
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) for (int dy = dy0; dy <= dy1; dy++) {
            int s = w.stateAt(x + dx, y + dy, z + dz);
            if (Detect.isCanopy(STATE_ID.get(s)) && !STATE_PERSIST.get(s)) return true;
        }
        return false;
    }
    static boolean neverDecays(String id) { return Detect.isCanopy(id) && !Detect.isDecayingLeaf(id); }

    static final int[][] N26 = new int[26][];
    static { int i = 0; for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) if (dx != 0 || dy != 0 || dz != 0) N26[i++] = new int[]{dx, dy, dz}; }

    static String kindOf(String id) {
        if (id.equals("shroomlight")) return "fungus";
        if (id.equals("nether_wart_block")) return "crimson";
        if (id.equals("warped_wart_block")) return "warped";
        if (id.contains("mushroom")) return "mushroom";
        if (id.contains("azalea")) return "oak";
        if (id.contains("poplar")) return "poplar";
        String k = id.replace("stripped_", "").replace("muddy_", "");
        for (String suf : new String[]{"_leaves", "_log", "_wood", "_stem", "_hyphae", "_roots"}) if (k.endsWith(suf)) return k.substring(0, k.length() - suf.length());
        return k;
    }
    static boolean sameKind(String treeKind, String id) {
        String k = kindOf(id);
        return k.equals(treeKind) || (k.equals("fungus") && (treeKind.equals("crimson") || treeKind.equals("warped")));
    }
    static class TreeBase {
        List<long[]> bases = new ArrayList<>(); // x,y,z
        String type;
        Set<Long> column = new HashSet<>(); // trunk column blocks (vertical logs above every base)
        List<Long> canopy = new ArrayList<>();
        List<int[]> cols = new ArrayList<>(); // x,z,ymin,ymax per base column
        int dist(int x, int y, int z) { int best = 999; for (int[] c : cols) { int d = Math.max(Math.abs(c[0] - x), Math.abs(c[1] - z)) + Math.max(0, Math.max(c[2] - y, y - c[3] - 3)); if (d < best) best = d; } return best; }
    }

    static class Agg {
        int trees, felled, withFloating, withNeighbour, withCaps, withNbrCanopy; long nbrCanopy, nbrCanopyBig, ownCanopy, ownLeft;
        long floating, neighbourLogs, neighbourTrees, caps, removedLogs, removedLeaves;
        int maxFloating, maxNeighbour;
        Map<String, Integer> configs = new TreeMap<>();
        void add(String cfg, int fl, int nTrees, int nLogs, int cp, int rl, int rv) {
            trees++;
            if (!cfg.equals("NONE")) felled++;
            configs.merge(cfg, 1, Integer::sum);
            if (fl > 0) withFloating++;
            if (nTrees > 0) withNeighbour++;
            if (cp > 0) withCaps++;
            floating += fl; neighbourTrees += nTrees; neighbourLogs += nLogs; caps += cp; removedLogs += rl; removedLeaves += rv;
            maxFloating = Math.max(maxFloating, fl); maxNeighbour = Math.max(maxNeighbour, nLogs);
        }
    }

    // ---------------- main ----------------
    public static void main(String[] args) throws Exception {
        Thread t = new Thread(null, () -> { try { run(args); } catch (Exception e) { throw new RuntimeException(e); } }, "real", 1L << 30);
        t.start(); t.join();
    }

    @SuppressWarnings("unchecked")
    static void run(String[] args) throws Exception {
        Detect.pool = Arrays.stream(org.bukkit.Material.values()).filter(m -> !m.name().startsWith("LEGACY_") && m.isItem() && !m.isBlock()).iterator();
        Detect.loadPlugin(new File(args[0]));
        AIR = state("air", false, true);
        String worldDir = args[1];
        com.google.gson.JsonArray areas = new com.google.gson.JsonParser().parse(new FileReader(args[2])).getAsJsonArray();

        Map<String, Agg> byArea = new LinkedHashMap<>(), byType = new TreeMap<>();
        Map<String, int[]> falseTriggers = new LinkedHashMap<>(); // area -> {nonTreeLogsTested, triggered, logsRemoved}
        Map<String, String> falseExamples = new TreeMap<>();

        for (com.google.gson.JsonElement el : areas) {
            com.google.gson.JsonObject a = el.getAsJsonObject();
            String dim = a.get("dim").getAsString(), biome = a.get("biome").getAsString();
            int cx0 = a.get("cx0").getAsInt(), cz0 = a.get("cz0").getAsInt(), cx1 = a.get("cx1").getAsInt(), cz1 = a.get("cz1").getAsInt();
            RW w = new RW();
            File regionDir = new File(worldDir, "dimensions/minecraft/" + dim + "/region");
            for (int cx = cx0; cx <= cx1; cx++) for (int cz = cz0; cz <= cz1; cz++) loadChunk(w, regionDir, cx, cz);
            if (w.chunks.isEmpty()) { System.out.println("no chunks for " + biome); continue; }
            int minY = w.minSection * 16, maxY = minY + 16 * w.chunks.values().iterator().next().length - 1;
            // inner region: skip one chunk ring so trees are complete
            int ix0 = (cx0 + 1) * 16, iz0 = (cz0 + 1) * 16, ix1 = cx1 * 16 - 1, iz1 = cz1 * 16 - 1;

            // all wood in the loaded area
            Set<Long> wood = new HashSet<>();
            for (int x = cx0 * 16; x <= cx1 * 16 + 15; x++) for (int z = cz0 * 16; z <= cz1 * 16 + 15; z++) for (int y = minY; y <= maxY; y++) {
                int s = w.stateAt(x, y, z);
                if (s != AIR && Detect.isWood(STATE_ID.get(s))) wood.add(Detect.key(x, y, z));
            }
            // footings: vertical trunk log standing on soil (mangrove: on roots, fungi: also on another cap)
            Map<Long, long[]> footing = new HashMap<>();
            Set<Long> qualified = new HashSet<>();
            for (long k : wood) {
                int x = Detect.kx(k), y = Detect.ky(k), z = Detect.kz(k);
                String id = w.get(x, y, z);
                if (!isTrunkType(id) || !w.axisY(x, y, z)) continue;
                String below = w.get(x, y - 1, z);
                boolean ok = isSoil(below) || (id.equals("mangrove_log") && below.contains("mangrove_roots"))
                        || (id.endsWith("_stem") && neverDecays(below));
                if (!ok) continue;
                footing.put(k, new long[]{x, y, z});
                int top = y;
                while (w.get(x, top + 1, z).equals(id)) top++;
                if (top - y < 2) continue;
                if (hasCanopy(w, x, top, z, -3, 4)) qualified.add(k);
            }
            // one tree = footings of the same type that touch horizontally, even at different heights (2x2 trunks on slopes)
            Map<Long, TreeBase> groupOf = new HashMap<>();
            List<TreeBase> trees = new ArrayList<>();
            List<Long> fkeys = new ArrayList<>(footing.keySet());
            Collections.sort(fkeys);
            for (long start0 : fkeys) {
                if (groupOf.containsKey(start0)) continue;
                TreeBase g = new TreeBase();
                g.type = w.get(Detect.kx(start0), Detect.ky(start0), Detect.kz(start0));
                ArrayDeque<Long> fq = new ArrayDeque<>();
                fq.add(start0); groupOf.put(start0, g);
                boolean anyQualified = false;
                while (!fq.isEmpty()) {
                    long k = fq.poll();
                    g.bases.add(footing.get(k));
                    if (qualified.contains(k)) anyQualified = true;
                    for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -4; dy <= 4; dy++) {
                        long n = Detect.key(Detect.kx(k) + dx, Detect.ky(k) + dy, Detect.kz(k) + dz);
                        if (footing.containsKey(n) && !groupOf.containsKey(n) && w.get(Detect.kx(n), Detect.ky(n), Detect.kz(n)).equals(g.type)) { groupOf.put(n, g); fq.add(n); }
                    }
                }
                if (g.bases.stream().anyMatch(b -> isSoil(w.get((int) b[0], (int) b[1] - 1, (int) b[2]))))
                    g.bases.removeIf(b -> !isSoil(w.get((int) b[0], (int) b[1] - 1, (int) b[2])));
                g.bases.sort(Comparator.<long[]>comparingLong(b -> b[1]).thenComparingLong(b -> b[0]).thenComparingLong(b -> b[2]));
                if (anyQualified) trees.add(g);
            }
            for (TreeBase g : trees) for (long[] b : g.bases) {
                int x = (int) b[0], y = (int) b[1], z = (int) b[2];
                int yy = y; for (; w.get(x, yy, z).equals(g.type); yy++) g.column.add(Detect.key(x, yy, z));
                g.cols.add(new int[]{x, z, y, yy - 1});
            }
            // logs belonging to living trees: wood connected to any trunk column (used to find "non-tree" logs)
            Set<Long> treeWood = new HashSet<>();
            ArrayDeque<Long> q = new ArrayDeque<>();
            for (TreeBase g : trees) for (long k : g.column) if (treeWood.add(k)) q.add(k);
            while (!q.isEmpty()) {
                long k = q.poll();
                for (int[] d : N26) {
                    long n = Detect.key(Detect.kx(k) + d[0], Detect.ky(k) + d[1], Detect.kz(k) + d[2]);
                    if (wood.contains(n) && treeWood.add(n)) q.add(n);
                }
            }

            // ownership like vanilla leaf distance: grow every tree from its trunk through connected wood and touching canopy at once; first tree to reach a block owns it
            Map<Long, TreeBase> owner = new HashMap<>();
            { ArrayDeque<Long> oq = new ArrayDeque<>();
              for (TreeBase g : trees) for (long k : g.column) if (!owner.containsKey(k)) { owner.put(k, g); oq.add(k); }
              while (!oq.isEmpty()) { long k = oq.poll(); TreeBase g = owner.get(k); boolean isWood = wood.contains(k); String gk = kindOf(g.type);
                for (int[] d : N26) { boolean face = Math.abs(d[0]) + Math.abs(d[1]) + Math.abs(d[2]) == 1;
                  long n = Detect.key(Detect.kx(k) + d[0], Detect.ky(k) + d[1], Detect.kz(k) + d[2]); if (owner.containsKey(n)) continue;
                  String nid = w.get(Detect.kx(n), Detect.ky(n), Detect.kz(n)); if (!sameKind(gk, nid)) continue;
                  if (isWood && wood.contains(n)) { owner.put(n, g); oq.add(n); }
                  else if (face && Detect.isCanopy(w.get(Detect.kx(n), Detect.ky(n), Detect.kz(n)))) { owner.put(n, g); oq.add(n); } } } }
            owner.forEach((k, o) -> { if (!wood.contains(k)) o.canopy.add(k); });
            String areaName = dim.equals("overworld") ? biome : dim + ":" + biome;
            Agg area = byArea.computeIfAbsent(areaName, k -> new Agg());
            for (TreeBase g : trees) for (long[] cut : g.bases) {
                int x = (int) cut[0], y = (int) cut[1], z = (int) cut[2];
                long[] first = g.bases.get(0);
                if (first[0] < ix0 || first[0] > ix1 || first[2] < iz0 || first[2] > iz1) continue;
                DetectedTree d = Detect.breakBlock(w.block(x, y, z));
                Set<Long> removed = new HashSet<>();
                removed.add(Detect.key(x, y, z));
                int rl = 0, rv = 0;
                if (d != null) {
                    for (Block b : d.logs) { removed.add(Detect.keyOf(b)); rl++; }
                    for (Block b : d.leaves) { removed.add(Detect.keyOf(b)); rv++; }
                }
                // when nothing is felled the player just breaks one block: that is vanilla behaviour, not the plugin
                int floating = d == null ? 0 : floatingCreated(w, wood, removed, x, y, z, minY);
                int nTrees = 0, nLogs = 0;
                for (TreeBase o : trees) {
                    if (o == g) continue;
                    long[] ob = o.bases.get(0);
                    if (Math.abs(ob[0] - x) > 24 || Math.abs(ob[2] - z) > 24) continue;
                    int c = 0;
                    if (d != null) for (long k : o.column) if (removed.contains(k)) c++;
                    if (c > 0) { nTrees++; nLogs += c; }
                }
                int caps = d == null ? 0 : floatingCaps(w, wood, removed, x, y, z);
                int nbrCan = 0;
                if (d != null) { List<TreeBase> near = new ArrayList<>(); for (TreeBase o : trees) { if (o == g) continue; long[] ob = o.bases.get(0); if (Math.abs(ob[0] - x) <= 20 && Math.abs(ob[2] - z) <= 20) near.add(o); }
                    for (Block b : d.leaves) { TreeBase ob = owner.get(Detect.keyOf(b)); if (ob != null && ob != g) nbrCan++; } }
                if (nbrCan >= 5 && System.getProperty("lvwhy") != null && areaName.equals(System.getProperty("lvwhy"))) { Map<TreeBase,Integer> per = new HashMap<>(); for (Block b : d.leaves) { TreeBase ob = owner.get(Detect.keyOf(b)); if (ob != null && ob != g) per.merge(ob, 1, Integer::sum); } StringBuilder sb = new StringBuilder("LV " + x + " " + y + " " + z + " cfg=" + d.tree.name + " removedLeaves=" + rv + " nbr=" + nbrCan); per.forEach((o, c) -> sb.append(" | tree@").append(o.bases.get(0)[0]).append(",").append(o.bases.get(0)[1]).append(",").append(o.bases.get(0)[2]).append(" ").append(o.type).append(" x").append(c)); System.err.println(sb); }
                if (nbrCan >= 5) { area.withNbrCanopy++; area.nbrCanopyBig += nbrCan; } area.nbrCanopy += nbrCan;
                int ownLeft = 0; if (d != null) { for (long k : g.canopy) if (!removed.contains(k)) ownLeft++; area.ownCanopy += g.canopy.size(); area.ownLeft += ownLeft; }
                Agg tAgg = byType.computeIfAbsent(g.type + (g.bases.size() > 1 ? " (2x2)" : ""), k -> new Agg()); if (nbrCan >= 5) { tAgg.withNbrCanopy++; tAgg.nbrCanopyBig += nbrCan; } tAgg.nbrCanopy += nbrCan; if (d != null) { tAgg.ownCanopy += g.canopy.size(); tAgg.ownLeft += ownLeft; }
                String cfg = d == null ? "NONE" : d.tree.name;
                if (d == null && System.getProperty("why") != null) {
                    StringBuilder sb = new StringBuilder("WHY " + g.type + "/" + g.bases.size() + " " + dim + " " + x + " " + y + " " + z + " below=" + w.get(x, y - 1, z) + " colH=");
                    for (long[] bb : g.bases) { int h = 0; while (w.get((int) bb[0], (int) bb[1] + h, (int) bb[2]).equals(g.type)) h++; sb.append(h).append("@").append(bb[1]).append(","); }
                    for (Tree t : TimberUtil.detectTree(w.block(x, y, z))) {
                        TreeDetector td = new TreeDetector(w.block(x, y, z), t); td.start();
                        try { java.lang.reflect.Field lf = TreeDetector.class.getDeclaredField("logs"), vf = TreeDetector.class.getDeclaredField("leaves"); lf.setAccessible(true); vf.setAccessible(true);
                            sb.append(" | ").append(t.name).append(" L").append(((Set<?>) lf.get(td)).size()).append("/").append(t.minLogs).append(" V").append(((Set<?>) vf.get(td)).size()).append("/").append(t.minLeaves);
                        } catch (Exception ex) { throw new RuntimeException(ex); }
                    }
                    System.err.println(sb);
                }
                area.add(cfg, floating, nTrees, nLogs, caps, rl, rv);
                String exKey = g.type + "/" + g.bases.size() + (cfg.equals("NONE") ? " NONE" : floating > 0 ? " FLOAT" : nTrees > 0 ? " NBR" : null);
                if (!exKey.endsWith("null")) { List<String> l = EXAMPLES.computeIfAbsent(exKey, k -> new ArrayList<>()); if (l.size() < 3) l.add(dim + " " + x + " " + y + " " + z + " cfg=" + cfg + " float=" + floating + " nbrLogs=" + nLogs); }
                String type = (dim.equals("the_nether") ? "" : "") + g.type + (g.bases.size() > 1 ? " (2x2)" : "");
                byType.computeIfAbsent(type, k -> new Agg()).add(cfg, floating, nTrees, nLogs, caps, rl, rv);
            }
            // false triggers: break wood that is not part of a living tree
            int[] ft = falseTriggers.computeIfAbsent(areaName, k -> new int[3]);
            for (long k : wood) {
                if (treeWood.contains(k)) continue;
                int x = Detect.kx(k), y = Detect.ky(k), z = Detect.kz(k);
                if (x < ix0 || x > ix1 || z < iz0 || z > iz1) continue;
                if (hasCanopy(w, x, y, z, -2, 6)) continue; // could still be a (damaged) tree
                ft[0]++;
                DetectedTree d = Detect.breakBlock(w.block(x, y, z));
                if (d != null) {
                    ft[1]++; ft[2] += d.logs.size();
                    falseExamples.putIfAbsent(areaName + " " + w.get(x, y, z), "at " + x + " " + y + " " + z + " -> '" + d.tree.name + "' " + d.logs.size() + " logs " + d.leaves.size() + " leaves");
                }
            }
            System.err.println(areaName + ": trees " + trees.size() + ", cuts " + area.trees + ", non-tree logs " + ft[0]);
        }

        System.out.println("\n=== REAL WORLD, PER AREA (every natural tree in the inner 6x6 chunks, cut at each of its bottom logs, each cut on an untouched world) ===");
        header();
        byArea.forEach(RealWorld::row);
        System.out.println("\n=== REAL WORLD, PER TRUNK TYPE ===");
        header();
        byType.forEach(RealWorld::row);
        System.out.println("\n=== FALSE TRIGGERS (breaking wood that is not part of a living tree: fallen logs, structures, stumps) ===");
        falseTriggers.forEach((k, v) -> { if (v[0] > 0) System.out.printf("%-32s tested %5d  triggered %4d  logs removed %5d%n", k, v[0], v[1], v[2]); });
        falseExamples.forEach((k, v) -> System.out.println("  e.g. " + k + " " + v));
        System.out.println("\n=== EXAMPLES ===");
        EXAMPLES.forEach((k, v) -> v.forEach(e -> System.out.println(k + "  " + e)));
    }

    static void header() {
        System.out.printf("%-34s %6s %7s %10s %8s %10s %8s %8s %9s %9s %9s %10s %9s  %s%n", "", "cuts", "felled", "floating%", "avgFloat", "hitsNbr%", "nbrLogs", "maxNbr", "floatCap%", "nbrLv5+%", "avgNbrLv", "nbrLvShare", "ownLvLeft", "configs");
    }
    static void row(String k, Agg a) {
        System.out.printf("%-34s %6d %7s %10s %8.1f %10s %8.1f %8d %9s %9s %9.1f %10s %9s  %s%n", k, a.trees, Detect.pct(a.felled, a.trees), Detect.pct(a.withFloating, a.trees),
                a.withFloating == 0 ? 0.0 : (double) a.floating / a.withFloating, Detect.pct(a.withNeighbour, a.trees),
                a.withNeighbour == 0 ? 0.0 : (double) a.neighbourLogs / a.withNeighbour, a.maxNeighbour, Detect.pct(a.withCaps, a.trees), Detect.pct(a.withNbrCanopy, a.trees), a.withNbrCanopy == 0 ? 0.0 : (double) a.nbrCanopyBig / a.withNbrCanopy, Detect.pct((int) a.nbrCanopy, (int) Math.max(1, a.removedLeaves)), Detect.pct((int) a.ownLeft, (int) Math.max(1, a.ownCanopy)), Detect.fmtAll(a.configs));
    }

    /** wood near the cut that was grounded before and is not grounded after removing `removed` */
    static int floatingCreated(RW w, Set<Long> wood, Set<Long> removed, int cx, int cy, int cz, int minY) {
        List<Long> local = new ArrayList<>();
        for (int x = cx - 16; x <= cx + 16; x++) for (int z = cz - 16; z <= cz + 16; z++) for (int y = Math.max(minY, cy - 12); y <= cy + 40; y++) {
            long k = Detect.key(x, y, z);
            if (wood.contains(k)) local.add(k);
        }
        Set<Long> before = grounded(w, wood, Collections.emptySet(), local, cx, cz);
        Set<Long> after = grounded(w, wood, removed, local, cx, cz);
        int n = 0;
        for (long k : before) if (!removed.contains(k) && !after.contains(k)) n++;
        return n;
    }

    static Set<Long> grounded(RW w, Set<Long> wood, Set<Long> removed, List<Long> local, int cx, int cz) {
        Set<Long> g = new HashSet<>();
        ArrayDeque<Long> q = new ArrayDeque<>();
        for (long k : local) {
            if (removed.contains(k)) continue;
            int x = Detect.kx(k), y = Detect.ky(k), z = Detect.kz(k);
            boolean edge = Math.abs(x - cx) == 16 || Math.abs(z - cz) == 16; // connected to things outside the window
            if (edge || isSoil(w.get(x, y - 1, z))) { g.add(k); q.add(k); }
        }
        while (!q.isEmpty()) {
            long k = q.poll();
            for (int[] d : N26) {
                long n = Detect.key(Detect.kx(k) + d[0], Detect.ky(k) + d[1], Detect.kz(k) + d[2]);
                if (wood.contains(n) && !removed.contains(n) && Math.abs(Detect.kx(n) - cx) <= 16 && Math.abs(Detect.kz(n) - cz) <= 16 && g.add(n)) q.add(n);
            }
        }
        return g;
    }

    /** never-decaying canopy (wart / mushroom blocks) near the cut that lost its connection to any remaining wood */
    static int floatingCaps(RW w, Set<Long> wood, Set<Long> removed, int cx, int cy, int cz) {
        List<Long> caps = new ArrayList<>();
        for (int x = cx - 8; x <= cx + 8; x++) for (int z = cz - 8; z <= cz + 8; z++) for (int y = cy; y <= cy + 32; y++)
            if (neverDecays(w.get(x, y, z))) caps.add(Detect.key(x, y, z));
        if (caps.isEmpty()) return 0;
        Set<Long> capSet = new HashSet<>(caps);
        java.util.function.Function<Set<Long>, Set<Long>> attached = (rem) -> {
            Set<Long> seen = new HashSet<>();
            ArrayDeque<Long> q = new ArrayDeque<>();
            for (long k : caps) {
                if (rem.contains(k)) continue;
                for (int[] d : N26) {
                    long n = Detect.key(Detect.kx(k) + d[0], Detect.ky(k) + d[1], Detect.kz(k) + d[2]);
                    if (wood.contains(n) && !rem.contains(n)) { if (seen.add(k)) q.add(k); break; }
                }
            }
            while (!q.isEmpty()) {
                long k = q.poll();
                for (int[] d : N26) {
                    long n = Detect.key(Detect.kx(k) + d[0], Detect.ky(k) + d[1], Detect.kz(k) + d[2]);
                    if (capSet.contains(n) && !rem.contains(n) && seen.add(n)) q.add(n);
                }
            }
            return seen;
        };
        Set<Long> before = attached.apply(Collections.emptySet()), after = attached.apply(removed);
        int n = 0;
        StringBuilder sb = new StringBuilder();
        for (long k : before) if (!removed.contains(k) && !after.contains(k)) { n++;
            int best = 99, bdy = 0; for (long r : removed) { int dd = Math.max(Math.abs(Detect.kx(r) - Detect.kx(k)), Math.abs(Detect.kz(r) - Detect.kz(k))); if (Detect.ky(r) == Detect.ky(k) && dd < best) best = dd; }
            if (sb.length() < 300) sb.append(" [d").append(Math.max(Math.abs(Detect.kx(k) - cx), Math.abs(Detect.kz(k) - cz))).append(" y+").append(Detect.ky(k) - cy).append(" nearRemovedSameY=").append(best).append("]"); }
        if (n > 0 && System.getProperty("capwhy") != null) System.err.println("CAP " + cx + " " + cy + " " + cz + " n=" + n + sb);
        return n;
    }
}
