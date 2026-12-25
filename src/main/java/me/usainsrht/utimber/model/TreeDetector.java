package me.usainsrht.utimber.model;

import me.usainsrht.utimber.TimberUtil;
import me.usainsrht.utimber.UTimber;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static me.usainsrht.utimber.TimberUtil.isLeaf;
import static me.usainsrht.utimber.TimberUtil.isLog;

public class TreeDetector {

    Set<Block> visitedLogs = new HashSet<>();
    Set<Block> visitedLeaves = new HashSet<>();
    Set<Block> logs = new HashSet<>();
    Set<Block> leaves = new HashSet<>();
    Tree tree;
    Block baseBlock;
    DetectedTree detectedTree;
    BlockFace largeLogBaseFace;
    Set<BlockFace> otherLogsBlockFaces;
    //List<Block> debugVisits = new ArrayList<>();

    public TreeDetector(Block baseBlock, Tree tree) {
        this.baseBlock = baseBlock;
        this.tree = tree;
    }

    // blocks to treat as air: the felled blocks of another tree, when this detector stands in for that tree's neighbour
    Set<Block> asAir = Collections.emptySet();
    // when standing in for a neighbour: the leaf search may stop once it has found all of these (and min_leaves)
    Set<Block> wanted;

    boolean logAt(Block block) {
        return !asAir.contains(block) && isLog(block, tree);
    }

    boolean leafAt(Block block) {
        return !asAir.contains(block) && isLeaf(block, tree);
    }

    public Tree.Part visit(Block block) {
        return visit(block, null);
    }

    public Tree.Part visit(Block block, Tree.Part addIf) {
        if (addIf == Tree.Part.LOG) {
            if (visitedLogs.contains(block)) return null;
            //debugVisits.add(block);
            visitedLogs.add(block);
            if (logAt(block)) {
                logs.add(block);
                return Tree.Part.LOG;
            }
        } else if (addIf == Tree.Part.LEAF) {
            if (visitedLeaves.contains(block)) return null;
            //debugVisits.add(block);
            visitedLeaves.add(block);
            if (leafAt(block)) {
                leaves.add(block);
                return Tree.Part.LEAF;
            }
        } else {
            if (logAt(block)) return Tree.Part.LOG;
            if (leafAt(block)) return Tree.Part.LEAF;
        }

        return null;
    }

    public void start() {
        if (tree.largeLog) {
            // determine where the base log in 2x2 large log
            Block level = TimberUtil.largeLogLevel(baseBlock, tree);
            if (level == null) level = baseBlock;
            Tree.Part[] relativeBlocks = new Tree.Part[4];
            relativeBlocks[0] = visit(level.getRelative(BlockFace.EAST));
            relativeBlocks[1] = visit(level.getRelative(BlockFace.SOUTH));
            relativeBlocks[2] = visit(level.getRelative(BlockFace.WEST));
            relativeBlocks[3] = visit(level.getRelative(BlockFace.NORTH));
            otherLogsBlockFaces = new HashSet<>();
            if (relativeBlocks[0] == Tree.Part.LOG && relativeBlocks[1] == Tree.Part.LOG) {
                largeLogBaseFace = BlockFace.NORTH_WEST;
                otherLogsBlockFaces.add(BlockFace.SOUTH);
                otherLogsBlockFaces.add(BlockFace.EAST);
                otherLogsBlockFaces.add(BlockFace.SOUTH_EAST);
            } else if (relativeBlocks[1] == Tree.Part.LOG && relativeBlocks[2] == Tree.Part.LOG) {
                largeLogBaseFace = BlockFace.NORTH_EAST;
                otherLogsBlockFaces.add(BlockFace.SOUTH);
                otherLogsBlockFaces.add(BlockFace.WEST);
                otherLogsBlockFaces.add(BlockFace.SOUTH_WEST);
            } else if (relativeBlocks[2] == Tree.Part.LOG && relativeBlocks[3] == Tree.Part.LOG) {
                largeLogBaseFace = BlockFace.SOUTH_EAST;
                otherLogsBlockFaces.add(BlockFace.NORTH);
                otherLogsBlockFaces.add(BlockFace.WEST);
                otherLogsBlockFaces.add(BlockFace.NORTH_WEST);
            } else if (relativeBlocks[3] == Tree.Part.LOG && relativeBlocks[0] == Tree.Part.LOG) {
                largeLogBaseFace = BlockFace.SOUTH_WEST;
                otherLogsBlockFaces.add(BlockFace.NORTH);
                otherLogsBlockFaces.add(BlockFace.EAST);
                otherLogsBlockFaces.add(BlockFace.NORTH_EAST);
            } else {
                if (UTimber.instance.debug) Bukkit.broadcastMessage("Large log tree but not a 2x2 log base " + tree.name);
                largeLogBaseFace = null;
            }
        }
        checkLogs(baseBlock);
        searchLeaves();
    }

    public static int[][] branchSearchOffsets = new int[][]{
            {0,1,0}, /*one block above, put as first element for optimization*/

            {1,0,1}, {1,0,0}, {1,0,-1},
            {0,0,1},          {0,0,-1},
            {-1,0,1}, {-1,0,0}, {-1,0,-1},

            {1,1,1}, {1,1,0}, {1,1,-1},
            {0,1,1},          {0,1,-1},
            {-1,1,1}, {-1,1,0}, {-1,1,-1},

            /*{1,-1,1}, {1,-1,0}, {1,-1,-1},
            {0,-1,1}, {0,-1,0}, {0,-1,-1},
            {-1,-1,1}, {-1,-1,0}, {-1,-1,-1},*/
    };
    public static int[][] branchSearchOffsetsDown = new int[][]{
            {0,1,0}, /*one block above, put as first element for optimization*/

            {1,0,1}, {1,0,0}, {1,0,-1},
            {0,0,1},          {0,0,-1},
            {-1,0,1}, {-1,0,0}, {-1,0,-1},

            {1,1,1}, {1,1,0}, {1,1,-1},
            {0,1,1},          {0,1,-1},
            {-1,1,1}, {-1,1,0}, {-1,1,-1},

            {1,-1,1}, {1,-1,0}, {1,-1,-1},
            {0,-1,1}, {0,-1,0}, {0,-1,-1},
            {-1,-1,1}, {-1,-1,0}, {-1,-1,-1}
    };

    public void checkLogs(Block block) {

        if (!checkLog(block)) {
            if (block != baseBlock) {
                visit(block, Tree.Part.LEAF);
                checkLeaves(block, block);
            }
            return;
        }

        int[][] offsetsList;
        if (tree.logDistanceX > 0) {
            offsetsList = tree.downwardLogs ? branchSearchOffsetsDown : branchSearchOffsets;
        } else {
            offsetsList = tree.downwardLogs ? new int[][]{{0,1,0}, {0,-1,0}} : new int[][]{{0,1,0}};
        }

        for (int[] offsets : offsetsList) {
            Block relative = block.getRelative(offsets[0], offsets[1], offsets[2]);
            checkLogs(relative);
            if (tree.separateLeaves) {
                checkLeaves(block, relative);
            }
        }
    }

    public boolean checkLog(Block block) {
        if (TimberUtil.getXDiff(baseBlock, block) > tree.logDistanceX) {
            return false;
        }
        if (TimberUtil.getYDiff(baseBlock, block) > tree.logDistanceY) {
            return false;
        }
        return visit(block, Tree.Part.LOG) == Tree.Part.LOG;
    }

    public static int[][] leaveSearchOffsetsDiagonal = new int[][]{
            {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
            {1, -1, 0},{-1, -1, 0},{0, -1, 1},{0, -1, -1},
            {1, 1, 1}, {1, 1, -1}, {1, -1, 1}, {1, -1, -1},
            {-1, 1, 1}, {-1, 1, -1}, {-1, -1, 1}, {-1, -1, -1}
    };
    public static int[][] leaveSearchOffsetsCardinal = new int[][]{
            {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };
    // leaf search: every start found by the log search, and the centres of the leaf_distance boxes around them
    final Set<Block> leafSearchStarts = new HashSet<>();
    final Set<Block> leafSearchCentres = new HashSet<>();

    /** registers a leaf search from leaf, within leaf_distance of log. the search itself runs in searchLeaves() */
    public void checkLeaves(Block log, Block leaf) {
        leafSearchStarts.add(leaf);
        leafSearchCentres.add(log);
    }

    /**
     * one flood through leaves from every start, allowed anywhere within leaf_distance of any centre. searching from
     * each start separately with one shared visited set made the result depend on the order of the searches: a search
     * from a nearby centre stopped at its box edge, and a later search whose box reached further could not get past the
     * leaves the first one had already visited, leaving edge lines and whole parts of the canopy behind
     */
    void searchLeaves() {
        if (leafSearchStarts.isEmpty()) return;
        int n = leafSearchCentres.size(), i = 0;
        int[] cx = new int[n], cy = new int[n], cz = new int[n];
        for (Block c : leafSearchCentres) { cx[i] = c.getX(); cy[i] = c.getY(); cz[i] = c.getZ(); i++; }
        int[][] steps = tree.diagonalLeaves ? leaveSearchOffsetsDiagonal : leaveSearchOffsetsCardinal;
        Set<Block> searched = new HashSet<>(leafSearchStarts);
        ArrayDeque<Block> queue = new ArrayDeque<>(leafSearchStarts);
        int stillWanted = wanted == null ? -1 : wanted.size();
        if (wanted != null) for (Block leaf : leaves) if (wanted.contains(leaf)) stillWanted--;
        while (!queue.isEmpty()) {
            if (stillWanted == 0 && leaves.size() >= tree.minLeaves) return;
            Block current = queue.poll();
            for (int[] offsets : steps) {
                Block relative = current.getRelative(offsets[0], offsets[1], offsets[2]);
                if (!searched.add(relative)) continue;
                if (!withinLeafDistance(relative, cx, cy, cz)) continue;
                if (leafAt(relative)) {
                    leaves.add(relative);
                    queue.add(relative);
                    if (wanted != null && wanted.contains(relative)) stillWanted--;
                }
            }
        }
    }

    private int lastCentre;

    boolean withinLeafDistance(Block block, int[] cx, int[] cy, int[] cz) {
        int x = block.getX(), y = block.getY(), z = block.getZ();
        // the flood moves locally: the centre that matched last time usually matches again
        if (inBox(x, y, z, cx, cy, cz, lastCentre)) return true;
        for (int i = 0; i < cx.length; i++) {
            if (inBox(x, y, z, cx, cy, cz, i)) {
                lastCentre = i;
                return true;
            }
        }
        return false;
    }

    private boolean inBox(int x, int y, int z, int[] cx, int[] cy, int[] cz, int i) {
        return Math.abs(x - cx[i]) <= tree.leafDistanceX && Math.abs(z - cz[i]) <= tree.leafDistanceX && Math.abs(y - cy[i]) <= tree.leafDistanceY;
    }

    public static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    // vanilla leaves decay beyond this many leaf steps from a log
    public static final int LEAF_SUPPORT_DISTANCE = 6;

    /**
     * leaves touching a neighbouring tree belong to whichever trunk is closer through the leaves, like vanilla leaf
     * decay distance. a collected leaf that is at least as close to a log of the same kind that is not being felled is
     * left in place, but only if that tree's own detection collects it once this tree is gone; otherwise it would be
     * left hanging when both trees are felled. only this tree's own log and leaf types count
     */
    void dropNeighbourLeaves() {
        // every leaf within reach of a collected leaf, and the logs touching them that are not felled
        Map<Block, Integer> region = new HashMap<>();
        Set<Block> otherLogs = new HashSet<>();
        ArrayDeque<Block> queue = new ArrayDeque<>();
        for (Block leaf : leaves) {
            region.put(leaf, 0);
            queue.add(leaf);
        }
        while (!queue.isEmpty()) {
            Block block = queue.poll();
            int depth = region.get(block);
            for (int[] face : FACES) {
                Block next = block.getRelative(face[0], face[1], face[2]);
                if (region.containsKey(next) || otherLogs.contains(next)) continue;
                Material type = next.getType();
                if (tree.logs.contains(type)) {
                    if (!logs.contains(next)) otherLogs.add(next);
                } else if (depth < LEAF_SUPPORT_DISTANCE - 1 && tree.leaves.contains(type)) {
                    region.put(next, depth + 1);
                    queue.add(next);
                }
            }
        }
        if (otherLogs.isEmpty()) return;

        // other logs in a fixed order (lowest first), so the nearest log found for each leaf never depends on set order
        List<Block> sortedOtherLogs = new ArrayList<>(otherLogs);
        sortedOtherLogs.sort(Comparator.comparingInt(Block::getY).thenComparingInt(Block::getX).thenComparingInt(Block::getZ));
        Map<Block, Block> nearestOther = new HashMap<>();
        Map<Block, Integer> otherDistance = distances(sortedOtherLogs, region, LEAF_SUPPORT_DISTANCE, nearestOther);
        // other distances never exceed the support distance, so own distances beyond it never change the comparison
        Map<Block, Integer> ownDistance = distances(logs, region, LEAF_SUPPORT_DISTANCE, null);
        Set<Block> closerToOther = new HashSet<>();
        for (Block leaf : leaves) {
            Integer other = otherDistance.get(leaf);
            if (other != null && other <= ownDistance.getOrDefault(leaf, Integer.MAX_VALUE)) closerToOther.add(leaf);
        }
        if (closerToOther.isEmpty()) return;
        // only the logs nearest to a contested leaf matter
        Set<Block> nearestLogs = new HashSet<>();
        for (Block leaf : closerToOther) nearestLogs.add(nearestOther.get(leaf));

        // what this tree's cut removes for sure
        Set<Block> felled = new HashSet<>(logs);
        for (Block leaf : leaves) if (!closerToOther.contains(leaf)) felled.add(leaf);
        // run the detection of every neighbouring trunk, as if this tree were already felled
        Set<Block> takenByNeighbours = new HashSet<>();
        // the neighbours owning those logs, lowest logs first so the result never depends on set order
        Set<Block> neighbourLogs = new HashSet<>(); // logs of the neighbours already checked
        for (Block other : sortedOtherLogs) {
            if (!nearestLogs.contains(other) || neighbourLogs.contains(other)) continue;
            Block base = trunkBase(other, felled);
            if (neighbourLogs.contains(base)) continue;
            Set<Block> wanted = new HashSet<>(closerToOther);
            wanted.removeAll(takenByNeighbours);
            if (wanted.isEmpty()) break;
            TreeDetector neighbour = neighbourDetection(base, felled, wanted);
            neighbourLogs.add(base);
            if (neighbour != null) {
                neighbourLogs.addAll(neighbour.logs);
                takenByNeighbours.addAll(neighbour.leaves);
            }
        }
        leaves.removeIf(leaf -> closerToOther.contains(leaf) && takenByNeighbours.contains(leaf));
    }

    /** the lowest log reached by walking down from a log, straight down first, then diagonally down */
    Block trunkBase(Block log, Set<Block> felled) {
        Block base = log;
        for (int i = 0; i < 64; i++) {
            Block below = base.getRelative(0, -1, 0);
            if (!felled.contains(below) && isLog(below, tree)) {
                base = below;
                continue;
            }
            Block next = null;
            for (int dx = -1; dx <= 1 && next == null; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                Block b = base.getRelative(dx, -1, dz);
                if (!felled.contains(b) && isLog(b, tree)) { next = b; break; }
            }
            if (next == null) break;
            base = next;
        }
        return base;
    }

    /**
     * what breaking base would collect (same tree choice as BreakListener) with the felled blocks as air, or null.
     * its leaves are complete as far as the wanted leaves go: the search stops once it has them all
     */
    static TreeDetector neighbourDetection(Block base, Set<Block> felled, Set<Block> wanted) {
        for (Tree candidate : TimberUtil.detectTree(base)) {
            TreeDetector detector = new TreeDetector(base, candidate);
            detector.asAir = felled;
            detector.wanted = wanted;
            detector.start();
            if (detector.logs.size() >= candidate.minLogs && detector.leaves.size() >= candidate.minLeaves) return detector;
        }
        return null;
    }

    /**
     * leaf steps from the given logs to every block of the region, up to maxDistance. if nearest is given, it gets the
     * log each block was reached from (the first in iteration order among the nearest ones)
     */
    static Map<Block, Integer> distances(Iterable<Block> sources, Map<Block, Integer> region, int maxDistance, Map<Block, Block> nearest) {
        Map<Block, Integer> distance = new HashMap<>();
        ArrayDeque<Block> queue = new ArrayDeque<>();
        for (Block source : sources) {
            for (int[] face : FACES) {
                Block next = source.getRelative(face[0], face[1], face[2]);
                if (region.containsKey(next) && !distance.containsKey(next)) {
                    distance.put(next, 1);
                    if (nearest != null) nearest.put(next, source);
                    queue.add(next);
                }
            }
        }
        while (!queue.isEmpty()) {
            Block block = queue.poll();
            int d = distance.get(block);
            if (d >= maxDistance) continue;
            for (int[] face : FACES) {
                Block next = block.getRelative(face[0], face[1], face[2]);
                if (!region.containsKey(next) || distance.containsKey(next)) continue;
                distance.put(next, d + 1);
                if (nearest != null) nearest.put(next, nearest.get(block));
                queue.add(next);
            }
        }
        return distance;
    }

    public DetectedTree result() {
        if (logs.size() < tree.minLogs) {
            if (UTimber.instance.debug) Bukkit.broadcastMessage("min logs not met: " + logs.size() + " < " + tree.minLogs + " " + tree.name);
            return null;
        }
        if (leaves.size() < tree.minLeaves) {
            if (UTimber.instance.debug) Bukkit.broadcastMessage("min leaves not met: " + leaves.size() + " < " + tree.minLeaves + " " + tree.name);
            return null;
        }
        /*Bukkit.broadcastMessage("total visits: " + debugVisits.size() + " logs " + logs.size() + " leaves " + leaves.size() + " " + tree.name);
        int i = 0;
        for (Block b : debugVisits) {
            Bukkit.getScheduler().runTaskLater(UTimber.instance, () -> {
                //long amount = IntStream.range(0, debugVisits.size()).filter(index -> Objects.equals(debugVisits.get(index), b)).count();
                Material[] jetGlass = {
                        Material.BLUE_STAINED_GLASS,
                        Material.LIGHT_BLUE_STAINED_GLASS,
                        Material.CYAN_STAINED_GLASS,
                        Material.GREEN_STAINED_GLASS,
                        Material.LIME_STAINED_GLASS,
                        Material.YELLOW_STAINED_GLASS,
                        Material.ORANGE_STAINED_GLASS,
                        Material.RED_STAINED_GLASS,
                        Material.MAGENTA_STAINED_GLASS,
                        Material.PURPLE_STAINED_GLASS,
                        Material.PINK_STAINED_GLASS,
                        Material.WHITE_STAINED_GLASS,
                        Material.LIGHT_GRAY_STAINED_GLASS,
                        Material.GRAY_STAINED_GLASS,
                        Material.BLACK_STAINED_GLASS,
                        Material.BROWN_STAINED_GLASS
                };
                b.setType(b.getType() == Material.AIR
                        ? jetGlass[0]
                        : IntStream.range(0, jetGlass.length)
                        .filter(index -> jetGlass[index] == b.getType())
                        .mapToObj(index -> index + 1 < jetGlass.length ? jetGlass[index + 1] : Material.GOLD_BLOCK)
                        .findFirst()
                        .orElse(b.getType()));
            }, (long)(i++ * 0.5));
        }*/
        if (detectedTree == null && tree.protectNeighbourLeaves) dropNeighbourLeaves();
        return detectedTree != null ? detectedTree : (detectedTree = new DetectedTree(logs, leaves, tree, otherLogsBlockFaces));
    }

}
