package me.usainsrht.utimber.model;

import me.usainsrht.utimber.TimberUtil;
import org.bukkit.block.Block;

import java.util.*;

/**
 * Test-only wrapper around the plugin's real TreeDetector. Runs exactly what BreakListener runs
 * (TimberUtil.detectTree(block) candidates, first non-null result) and records, for the tree that was felled:
 *  - preDrop: leaves the detector collected before dropNeighbourLeaves ran
 *  - result:  the DetectedTree (after the neighbour rule)
 *  - ideal(): every leaf the same search rules (same anchors, same leaf_distance boxes, same face/diagonal steps)
 *             reach when each anchor searches on its own, i.e. without the shared visited set
 * so a leaf that is left behind can be given a reason.
 */
public class Probe extends TreeDetector {

    private int depth;
    private final List<Block[]> anchors = new ArrayList<>();

    public Probe(Block baseBlock, Tree tree) {
        super(baseBlock, tree);
    }

    @Override
    public void checkLeaves(Block log, Block leaf) {
        if (depth == 0) anchors.add(new Block[]{log, leaf});
        depth++;
        try {
            super.checkLeaves(log, leaf);
        } finally {
            depth--;
        }
    }

    public static class Res {
        public DetectedTree detected;
        public Set<Block> preDrop = Collections.emptySet();
        Probe probe;
        private Set<Block> ideal;

        public Set<Block> ideal() {
            if (ideal == null) ideal = probe == null ? Collections.emptySet() : probe.idealReach();
            return ideal;
        }
    }

    public static Res breakBlock(Block block) {
        Res res = new Res();
        List<Tree> trees = TimberUtil.detectTree(block);
        if (trees == null) return res;
        for (Tree t : trees) {
            Probe p = new Probe(block, t);
            p.start();
            Set<Block> pre = new HashSet<>(p.leaves);
            DetectedTree d = p.result();
            if (d != null) {
                res.detected = d;
                res.preDrop = pre;
                res.probe = p;
                return res;
            }
        }
        return res;
    }

    Set<Block> idealReach() {
        int[][] steps = tree.diagonalLeaves ? leaveSearchOffsetsDiagonal : leaveSearchOffsetsCardinal;
        Set<Block> all = new HashSet<>();
        Set<String> done = new HashSet<>();
        for (Block[] a : anchors) {
            Block log = a[0], start = a[1];
            if (!done.add(log.getX() + "," + log.getY() + "," + log.getZ() + "|" + start.getX() + "," + start.getY() + "," + start.getZ())) continue;
            if (TimberUtil.isLeaf(start, tree)) all.add(start);
            Set<Block> seen = new HashSet<>();
            ArrayDeque<Block> q = new ArrayDeque<>();
            q.add(start);
            seen.add(start);
            while (!q.isEmpty()) {
                Block b = q.poll();
                for (int[] o : steps) {
                    Block r = b.getRelative(o[0], o[1], o[2]);
                    if (seen.contains(r)) continue;
                    if (TimberUtil.getXDiff(r, log) > tree.leafDistanceX) continue;
                    if (TimberUtil.getYDiff(r, log) > tree.leafDistanceY) continue;
                    seen.add(r);
                    if (!TimberUtil.isLeaf(r, tree)) continue;
                    all.add(r);
                    q.add(r);
                }
            }
        }
        return all;
    }
}
