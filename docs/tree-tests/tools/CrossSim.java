import me.usainsrht.utimber.model.DetectedTree;
import org.bukkit.block.Block;

import java.io.*;
import java.util.*;

/**
 * Cross-check of the simulator against the real plugin on a Paper server (see paper/src/xprobe/XProbe.java).
 *  plan config.yml worldDir areas.json cuts.txt biome[,biome...] clearBiome[,clearBiome...]
 *      every natural tree base in the chosen overworld areas -> "S" lines (detect only),
 *      then every tree of the clear areas, row by row -> "C" lines (detect and remove, cuts add up)
 *  sim  config.yml worldDir areas.json cuts.txt out.txt
 *      runs the same lines on the saved world with the simulator, same output format as XProbe
 */
public class CrossSim {
    public static void main(String[] args) throws Exception {
        Thread t = new Thread(null, () -> { try { run(args); } catch (Exception e) { throw new RuntimeException(e); } }, "cross", 1L << 30);
        t.start(); t.join();
    }

    static void run(String[] a) throws Exception {
        Detect.pool = Arrays.stream(org.bukkit.Material.values()).filter(m -> !m.name().startsWith("LEGACY_") && m.isItem() && !m.isBlock()).iterator();
        Detect.loadPlugin(new File(a[1]));
        RealWorld.AIR = RealWorld.state("air", false, true);
        String worldDir = a[2];
        com.google.gson.JsonArray areas = new com.google.gson.JsonParser().parse(new FileReader(a[3])).getAsJsonArray();
        RealWorld.RW w = new RealWorld.RW();
        File regionDir = new File(worldDir, "dimensions/minecraft/overworld/region");
        if (a[0].equals("plan")) {
            Set<String> pick = new HashSet<>(Arrays.asList(a[5].split(","))), clear = new HashSet<>(Arrays.asList(a[6].split(",")));
            List<String> single = new ArrayList<>(), clears = new ArrayList<>();
            Set<Long> seen = new HashSet<>();
            int id = 0;
            for (com.google.gson.JsonElement el : areas) {
                com.google.gson.JsonObject o = el.getAsJsonObject();
                String biome = o.get("biome").getAsString();
                if (!o.get("dim").getAsString().equals("overworld") || !(pick.contains(biome) || clear.contains(biome))) continue;
                RealTest.Area ar = load(o, regionDir);
                for (RealWorld.TreeBase g : ar.trees) {
                    if (!ar.inner(g.bases.get(0))) continue;
                    StringBuilder pos = new StringBuilder();
                    for (long[] b : g.bases) pos.append(' ').append(b[0]).append(' ').append(b[1]).append(' ').append(b[2]);
                    long k = Detect.key((int) g.bases.get(0)[0], (int) g.bases.get(0)[1], (int) g.bases.get(0)[2]);
                    if (pick.contains(biome) && seen.add(k)) single.add("S s" + (id++) + "_" + biome + " " + g.type + pos);
                }
                if (clear.contains(biome)) {
                    List<RealWorld.TreeBase> list = new ArrayList<>();
                    for (RealWorld.TreeBase g : ar.trees) if (ar.inner(g.bases.get(0))) list.add(g);
                    list.sort(Comparator.<RealWorld.TreeBase>comparingLong(g -> g.bases.get(0)[0]).thenComparingLong(g -> g.bases.get(0)[2]));
                    for (RealWorld.TreeBase g : list) {
                        StringBuilder pos = new StringBuilder();
                        for (long[] b : g.bases) pos.append(' ').append(b[0]).append(' ').append(b[1]).append(' ').append(b[2]);
                        clears.add("C c" + (id++) + "_" + biome + " " + g.type + pos);
                    }
                    clear.remove(biome); // one area per clear biome
                }
            }
            try (PrintWriter p = new PrintWriter(a[4])) { single.forEach(p::println); clears.forEach(p::println); }
            System.out.println("single " + single.size() + ", clear " + clears.size());
            return;
        }
        // sim: load every area touched by the cuts
        List<String> lines = java.nio.file.Files.readAllLines(new File(a[4]).toPath());
        for (com.google.gson.JsonElement el : areas) {
            com.google.gson.JsonObject o = el.getAsJsonObject();
            if (!o.get("dim").getAsString().equals("overworld")) continue;
            int cx0 = o.get("cx0").getAsInt(), cz0 = o.get("cz0").getAsInt(), cx1 = o.get("cx1").getAsInt(), cz1 = o.get("cz1").getAsInt();
            boolean used = false;
            for (String l : lines) {
                String[] p = l.split(" ");
                int x = Integer.parseInt(p[3]), z = Integer.parseInt(p[5]);
                if (x >> 4 >= cx0 && x >> 4 <= cx1 && z >> 4 >= cz0 && z >> 4 <= cz1) { used = true; break; }
            }
            if (!used) continue;
            for (int cx = cx0 - 1; cx <= cx1 + 1; cx++) for (int cz = cz0 - 1; cz <= cz1 + 1; cz++)
                if (!w.chunks.containsKey(RealWorld.RW.ck(cx, cz))) RealWorld.loadChunk(w, regionDir, cx, cz);
        }
        try (PrintWriter out = new PrintWriter(a[5])) {
            for (String l : lines) {
                String[] p = l.trim().split(" ");
                boolean clear = p[0].equals("C");
                String id = p[1], type = p[2];
                int[] cut = null;
                for (int i = 3; i + 2 < p.length; i += 3) {
                    int x = Integer.parseInt(p[i]), y = Integer.parseInt(p[i + 1]), z = Integer.parseInt(p[i + 2]);
                    if (w.get(x, y, z).equals(type)) { cut = new int[]{x, y, z}; break; }
                }
                if (cut == null) { out.println(id + " GONE"); continue; }
                DetectedTree d = Detect.breakBlock(w.block(cut[0], cut[1], cut[2]));
                out.println(id + " " + cut[0] + "," + cut[1] + "," + cut[2] + " " + (d == null ? "NONE" : d.tree.name + " logs " + fmt(d.logs) + " leaves " + fmt(d.leaves)));
                if (clear) {
                    if (d != null) {
                        for (Block b : d.logs) w.setAir(Detect.keyOf(b));
                        for (Block b : d.leaves) w.setAir(Detect.keyOf(b));
                    }
                    w.setAir(Detect.key(cut[0], cut[1], cut[2]));
                }
            }
        }
    }

    static RealTest.Area load(com.google.gson.JsonObject o, File regionDir) throws IOException {
        RealTest.Area ar = new RealTest.Area();
        RealWorld.RW w = ar.w = new RealWorld.RW();
        int cx0 = o.get("cx0").getAsInt(), cz0 = o.get("cz0").getAsInt(), cx1 = o.get("cx1").getAsInt(), cz1 = o.get("cz1").getAsInt();
        for (int cx = cx0; cx <= cx1; cx++) for (int cz = cz0; cz <= cz1; cz++) RealWorld.loadChunk(w, regionDir, cx, cz);
        ar.cx0 = cx0; ar.cz0 = cz0; ar.cx1 = cx1; ar.cz1 = cz1;
        ar.minY = w.minSection * 16; ar.maxY = ar.minY + 16 * w.chunks.values().iterator().next().length - 1;
        ar.ix0 = (cx0 + 1) * 16; ar.iz0 = (cz0 + 1) * 16; ar.ix1 = cx1 * 16 - 1; ar.iz1 = cz1 * 16 - 1;
        for (int x = cx0 * 16; x <= cx1 * 16 + 15; x++) for (int z = cz0 * 16; z <= cz1 * 16 + 15; z++) for (int y = ar.minY; y <= ar.maxY; y++) {
            int s = w.stateAt(x, y, z);
            if (s != RealWorld.AIR && Detect.isWood(RealWorld.STATE_ID.get(s))) ar.wood.add(Detect.key(x, y, z));
        }
        RealTest.findTrees(ar);
        return ar;
    }

    static String fmt(Collection<Block> blocks) {
        List<String> l = new ArrayList<>();
        for (Block b : blocks) l.add(b.getX() + "," + b.getY() + "," + b.getZ());
        Collections.sort(l);
        return l.size() + " " + String.join(";", l);
    }
}
