package xprobe;

import me.usainsrht.utimber.TimberUtil;
import me.usainsrht.utimber.model.DetectedTree;
import me.usainsrht.utimber.model.Tree;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * Cross-check: runs UTimber's own detection (same calls as BreakListener) on the real server world.
 * cuts.txt lines:  S <id> <type> x y z [x y z ...]  detect only (world unchanged)
 *                  C <id> <type> x y z [x y z ...]  detect, then set every detected block and the cut block to air
 * The cut block is the first listed position that still holds <type>.
 */
public class XProbe extends JavaPlugin {
    @Override
    public void onEnable() {
        Bukkit.getScheduler().runTaskLater(this, this::go, 1L);
    }

    private void go() {
        File dir = getDataFolder();
        World world = Bukkit.getWorlds().get(0);
        Map<String, long[]> timing = new TreeMap<>(); // config -> count, total ns, max ns (detect-only lines)
        try (PrintWriter out = new PrintWriter(new FileWriter(new File(dir, "actual.txt")))) {
            for (String line : Files.readAllLines(new File(dir, "cuts.txt").toPath())) {
                if (line.trim().isEmpty()) continue;
                String[] p = line.trim().split(" ");
                boolean clear = p[0].equals("C");
                String id = p[1], type = p[2];
                Block cut = null;
                for (int i = 3; i + 2 < p.length; i += 3) {
                    Block b = world.getBlockAt(Integer.parseInt(p[i]), Integer.parseInt(p[i + 1]), Integer.parseInt(p[i + 2]));
                    if (b.getType().name().toLowerCase(Locale.ROOT).equals(type)) { cut = b; break; }
                }
                if (cut == null) { out.println(id + " GONE"); continue; }
                DetectedTree d = null;
                long t0 = System.nanoTime();
                List<Tree> trees = TimberUtil.detectTree(cut);
                if (trees != null) for (Tree t : trees) { d = TimberUtil.detectTree(cut, t); if (d != null) break; }
                long dt = System.nanoTime() - t0;
                if (!clear) for (String k : new String[]{d == null ? "NONE" : d.tree.name, "ALL"}) { long[] a = timing.computeIfAbsent(k, x -> new long[3]); a[0]++; a[1] += dt; a[2] = Math.max(a[2], dt); }
                out.println(id + " " + cut.getX() + "," + cut.getY() + "," + cut.getZ() + " " + (d == null ? "NONE" : d.tree.name + " logs " + fmt(d.logs) + " leaves " + fmt(d.leaves)));
                if (clear) {
                    if (d != null) {
                        for (Block b : d.logs) b.setType(Material.AIR, false);
                        for (Block b : d.leaves) b.setType(Material.AIR, false);
                    }
                    cut.setType(Material.AIR, false);
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        try (PrintWriter t = new PrintWriter(new FileWriter(new File(dir, "timing.txt")))) {
            timing.forEach((k, a) -> t.printf(Locale.ROOT, "%-16s cuts %5d  avg %7.3f ms  max %7.2f ms%n", k, a[0], a[1] / 1e6 / a[0], a[2] / 1e6));
        } catch (IOException e) { e.printStackTrace(); }
        getLogger().info("XPROBE DONE");
        Bukkit.shutdown();
    }

    static String fmt(Collection<Block> blocks) {
        List<String> l = new ArrayList<>();
        for (Block b : blocks) l.add(b.getX() + "," + b.getY() + "," + b.getZ());
        Collections.sort(l);
        return l.size() + " " + String.join(";", l);
    }
}
