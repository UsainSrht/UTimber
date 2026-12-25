import java.io.*;
import java.util.*;

/**
 * Layouts layouts.txt config.yml : evenly spaced copies of one tree (line of 5, 3x3 grid, 0..10 empty blocks between
 * trunks). The centre tree is cut at every bottom trunk log. Ownership of every block is exact (which tree grew it).
 */
public class Layouts {
    static final String[] METRICS = {"felled%", "ownLogsLeft% (cuts leaving own logs)", "ownLeavesLeft% (own canopy left that never decays)",
            "nbrLogs% (cuts taking neighbour logs)", "nbrLeaves (avg neighbour leaves taken per cut)", "nbrLeaves5+% (cuts taking 5+ neighbour leaves)"};

    static class A {
        int cuts, felled, ownLogsLeft, nbrLogCuts, nbrLeaf5;
        long nbrLeaves, ownCanopy, ownCanopyStuck, nbrLogs;
        void add(Detect.Outcome o) {
            cuts++;
            if (!o.config.equals("NONE")) felled++;
            if (o.leftoverLogs > 0) ownLogsLeft++;
            if (o.foreignLogs > 0) nbrLogCuts++;
            if (o.foreignCanopy >= 5) nbrLeaf5++;
            nbrLeaves += o.foreignCanopy; nbrLogs += o.foreignLogs;
            ownCanopy += o.treeCanopy; ownCanopyStuck += o.stuckLeaves;
        }
        String cell(int m) {
            if (cuts == 0) return "-";
            switch (m) {
                case 0: return pct(felled, cuts);
                case 1: return pct(ownLogsLeft, cuts);
                case 2: return pct(ownCanopyStuck, ownCanopy);
                case 3: return pct(nbrLogCuts, cuts);
                case 4: return String.valueOf(Math.round((double) nbrLeaves / cuts));
                default: return pct(nbrLeaf5, cuts);
            }
        }
    }

    static String pct(long a, long b) { return b == 0 ? "-" : Math.round(100.0 * a / b) + "%"; }

    static String family(String f) {
        if (f.endsWith("_poplar") || f.contains("_poplar_")) return "poplar";
        return f.replaceAll("_bees_0002_leaf_litter|_bees_\\d+|_bees|_leaf_litter|_no_vine|_planted|_bonemeal|_creaking|_0002", "");
    }

    public static void main(String[] args) throws Exception {
        Thread t = new Thread(null, () -> { try { run(args); } catch (Exception e) { throw new RuntimeException(e); } }, "layouts", 1L << 30);
        t.start(); t.join();
    }

    static void run(String[] args) throws Exception {
        Detect.pool = Arrays.stream(org.bukkit.Material.values()).filter(m -> !m.name().startsWith("LEGACY_") && m.isItem() && !m.isBlock()).iterator();
        Detect.loadPlugin(new File(args[1]));
        // key: family|layout -> gap -> agg ; and feature|layout|gap for the full table
        Map<String, A[]> fam = new TreeMap<>();
        Map<String, A[]> feat = new TreeMap<>();
        Map<String, A[]> overall = new TreeMap<>();
        try (BufferedReader r = new BufferedReader(new FileReader(args[0]), 1 << 20)) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] sc = line.substring(0, line.indexOf('|')).split(":");
                String layout = sc[0], feature = sc[2];
                int gap = Integer.parseInt(sc[1]);
                Detect.W w = Detect.parse(line);
                List<Long> bps = Detect.breakPoints(w, 0);
                for (long bp : bps) {
                    Detect.Outcome o = Detect.evaluate(w, 0, bp);
                    fam.computeIfAbsent(family(feature) + " " + layout, k -> newRow())[gap].add(o);
                    feat.computeIfAbsent(feature + " " + layout, k -> newRow())[gap].add(o);
                    overall.computeIfAbsent("ALL " + layout, k -> newRow())[gap].add(o);
                }
            }
        }
        for (int m = 0; m < METRICS.length; m++) {
            System.out.println("\n=== " + METRICS[m] + " | columns: empty blocks between trunks ===");
            StringBuilder h = new StringBuilder(String.format("%-30s", "tree layout"));
            for (int g = 0; g <= 10; g++) h.append(String.format("%6s", g));
            System.out.println(h);
            final int mm = m;
            java.util.function.BiConsumer<String, A[]> pr = (k, row) -> {
                StringBuilder sb = new StringBuilder(String.format("%-30s", k));
                for (int g = 0; g <= 10; g++) sb.append(String.format("%6s", row[g].cell(mm)));
                System.out.println(sb);
            };
            overall.forEach(pr);
            fam.forEach(pr);
        }
        if (args.length > 2) try (PrintWriter p = new PrintWriter(args[2])) {
            p.println("feature,layout,gap,cuts,felled,ownLogsLeftCuts,ownCanopy,ownCanopyStuck,nbrLogCuts,nbrLogs,nbrLeaves,nbrLeaf5Cuts");
            feat.forEach((k, row) -> { for (int g = 0; g <= 10; g++) { A a = row[g]; String[] kk = k.split(" ");
                p.println(kk[0] + "," + kk[1] + "," + g + "," + a.cuts + "," + a.felled + "," + a.ownLogsLeft + "," + a.ownCanopy + "," + a.ownCanopyStuck + "," + a.nbrLogCuts + "," + a.nbrLogs + "," + a.nbrLeaves + "," + a.nbrLeaf5); } });
        }
    }

    static A[] newRow() { A[] r = new A[11]; for (int i = 0; i < 11; i++) r[i] = new A(); return r; }
}
