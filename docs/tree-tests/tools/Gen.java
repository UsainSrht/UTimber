import com.google.gson.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.BlackholeTickAccess;

import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Predicate;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Places vanilla tree features with the game's own code into an in-memory world and dumps the blocks.
 * Output line format:  scenario|groundBlock|ownerIndex:x,y,z,block;...|origins
 */
public class Gen {

    static final int GROUND_Y = 63;

    // ---------------- in-memory world ----------------
    static class World {
        final Map<Long, BlockState> blocks = new HashMap<>();
        final Map<Long, Integer> owner = new HashMap<>();
        final BlockState ground;
        final BlockState below = Blocks.DIRT.defaultBlockState();
        int currentOwner = 0;
        RandomSource random = RandomSource.create(0);

        World(BlockState ground) { this.ground = ground; }

        BlockState get(BlockPos p) {
            BlockState s = blocks.get(p.asLong());
            if (s != null) return s;
            if (p.getY() == GROUND_Y) return ground;
            if (p.getY() < GROUND_Y) return below;
            return Blocks.AIR.defaultBlockState();
        }

        void set(BlockPos p, BlockState s) {
            blocks.put(p.asLong(), s);
            owner.put(p.asLong(), currentOwner);
        }

        WorldGenLevel proxy() {
            return (WorldGenLevel) Proxy.newProxyInstance(Gen.class.getClassLoader(), new Class[]{WorldGenLevel.class}, (proxy, m, args) -> {
                String n = m.getName();
                int ac = args == null ? 0 : args.length;
                switch (n) {
                    case "getBlockState": return get((BlockPos) args[0]);
                    case "getFluidState": return get((BlockPos) args[0]).getFluidState();
                    case "setBlock":
                        if (ac >= 3) { set(((BlockPos) args[0]).immutable(), (BlockState) args[1]); return true; }
                        break;
                    case "removeBlock": set(((BlockPos) args[0]).immutable(), Blocks.AIR.defaultBlockState()); return true;
                    case "destroyBlock": set(((BlockPos) args[0]).immutable(), Blocks.AIR.defaultBlockState()); return true;
                    case "isStateAtPosition": return ((Predicate<BlockState>) args[1]).test(get((BlockPos) args[0]));
                    case "isFluidAtPosition": return ((Predicate<Object>) args[1]).test(get((BlockPos) args[0]).getFluidState());
                    case "getMinY": return -64;
                    case "getHeight":
                        if (ac == 0) return 384;
                        return GROUND_Y + 1;
                    case "getRandom": return random;
                    case "getSeed": return 0L;
                    case "ensureCanWrite": return true;
                    case "getBlockEntity": return ac == 1 ? null : Optional.empty();
                    case "getBlockTicks": case "getFluidTicks": return BlackholeTickAccess.emptyLevelList();
                    case "hashCode": return System.identityHashCode(proxy);
                    case "equals": return proxy == args[0];
                    case "toString": return "FakeWorldGenLevel";
                    case "isClientSide": return false;
                    case "getSkyDarken": return 0;
                    case "scheduleTick": return null;
                    case "getGameTime": return 0L;
                    case "registryAccess": return RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
                }
                if (m.isDefault()) return InvocationHandler.invokeDefault(proxy, m, args);
                throw new UnsupportedOperationException("FakeWorldGenLevel." + m);
            });
        }
    }

    // ---------------- tag binding ----------------
    @SuppressWarnings({"unchecked", "rawtypes"})
    static <T> void bindTags(String jarPath, String folder, Registry<T> registry, ResourceKey key) throws Exception {
        Map<String, JsonArray> raw = new HashMap<>();
        try (JarFile jar = new JarFile(jarPath)) {
            String prefix = "data/minecraft/tags/" + folder + "/";
            Enumeration<JarEntry> en = jar.entries();
            while (en.hasMoreElements()) {
                JarEntry e = en.nextElement();
                if (!e.getName().startsWith(prefix) || !e.getName().endsWith(".json")) continue;
                String id = e.getName().substring(prefix.length(), e.getName().length() - 5);
                try (Reader r = new InputStreamReader(jar.getInputStream(e), StandardCharsets.UTF_8)) {
                    raw.put("minecraft:" + id, JsonParser.parseReader(r).getAsJsonObject().getAsJsonArray("values"));
                }
            }
        }
        Map<String, Set<String>> resolved = new HashMap<>();
        for (String t : raw.keySet()) resolve(t, raw, resolved, new HashSet<>());
        Map<TagKey<T>, List<Holder<T>>> map = new HashMap<>();
        for (Map.Entry<String, Set<String>> e : resolved.entrySet()) {
            List<Holder<T>> list = new ArrayList<>();
            for (String id : e.getValue()) {
                Optional<Holder.Reference<T>> h = registry.get(Identifier.parse(id));
                h.ifPresent(list::add);
            }
            map.put(TagKey.create(key, Identifier.parse(e.getKey())), list);
        }
        registry.prepareTagReload(new TagLoader.LoadResult<>(key, map)).apply();
    }

    static Set<String> resolve(String tag, Map<String, JsonArray> raw, Map<String, Set<String>> done, Set<String> stack) {
        if (done.containsKey(tag)) return done.get(tag);
        Set<String> out = new LinkedHashSet<>();
        JsonArray arr = raw.get(tag);
        if (arr == null || !stack.add(tag)) return out;
        for (JsonElement el : arr) {
            String v = el.isJsonObject() ? el.getAsJsonObject().get("id").getAsString() : el.getAsString();
            if (v.startsWith("#")) out.addAll(resolve(v.substring(1), raw, done, stack));
            else out.add(v.contains(":") ? v : "minecraft:" + v);
        }
        done.put(tag, out);
        return out;
    }

    // ---------------- main ----------------
    static HolderLookup.RegistryLookup<Feature> features;
    static net.minecraft.world.level.chunk.ChunkGenerator CHUNK_GEN;
    static net.minecraft.world.level.chunk.ChunkGenerator makeChunkGen() throws Exception {
        Field f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe"); f.setAccessible(true);
        Object u = f.get(null);
        return (net.minecraft.world.level.chunk.ChunkGenerator) u.getClass().getMethod("allocateInstance", Class.class).invoke(u, net.minecraft.world.level.levelgen.FlatLevelSource.class);
    }

    static Feature feature(String name) {
        return features.getOrThrow(ResourceKey.create(Registries.FEATURE, Identifier.withDefaultNamespace(name))).value();
    }

    static BlockState groundFor(String name) {
        if (name.contains("crimson")) return Blocks.CRIMSON_NYLIUM.defaultBlockState();
        if (name.contains("warped")) return Blocks.WARPED_NYLIUM.defaultBlockState();
        if (name.contains("mushroom")) return Blocks.MYCELIUM.defaultBlockState();
        return Blocks.GRASS_BLOCK.defaultBlockState();
    }

    static String id(BlockState s) {
        return BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
    }

    static void dump(PrintWriter out, String scenario, World w, List<BlockPos> origins) {
        StringBuilder sb = new StringBuilder();
        sb.append(scenario).append('|').append(id(w.ground)).append('|');
        for (Map.Entry<Long, BlockState> e : w.blocks.entrySet()) {
            BlockState s = e.getValue();
            if (s.isAir()) continue;
            BlockPos p = BlockPos.of(e.getKey());
            sb.append(w.owner.get(e.getKey())).append(':').append(p.getX()).append(',').append(p.getY()).append(',').append(p.getZ()).append(',').append(id(s));
            if (s.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.PERSISTENT)
                    && s.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.PERSISTENT)) sb.append("+p");
            sb.append(';');
        }
        sb.append('|');
        for (BlockPos o : origins) sb.append(o.getX()).append(',').append(o.getY()).append(',').append(o.getZ()).append(';');
        out.println(sb);
    }

    public static void main(String[] a) throws Exception {
        String jar = a[0];
        int samples = a[1].equals("ids") ? 0 : Integer.parseInt(a[1]);
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        if (a[1].equals("ids")) { try (PrintWriter p = new PrintWriter("block_ids.txt")) { BuiltInRegistries.BLOCK.keySet().forEach(k -> p.println(k.getPath())); } try (PrintWriter p = new PrintWriter("item_ids.txt")) { BuiltInRegistries.ITEM.keySet().forEach(k -> p.println(k.getPath())); } return; }
        bindTags(jar, "block", BuiltInRegistries.BLOCK, Registries.BLOCK);
        bindTags(jar, "fluid", BuiltInRegistries.FLUID, Registries.FLUID);
        HolderLookup.Provider lookup = VanillaRegistries.createWorldLookup();
        features = lookup.lookupOrThrow(Registries.FEATURE);
        CHUNK_GEN = makeChunkGen();

        // every feature that is a tree-like generator
        List<String> treeNames = new ArrayList<>();
        Map<String, String> types = new TreeMap<>();
        features.listElements().forEach(h -> {
            String cls = h.value().getClass().getSimpleName();
            String name = h.key().identifier().getPath();
            types.put(name, cls);
            if (cls.equals("TreeFeature") || cls.contains("Fungus") || cls.contains("Mushroom") || cls.equals("FallenTreeFeature"))
                treeNames.add(name);
        });
        Collections.sort(treeNames);
        try (PrintWriter tl = new PrintWriter(new FileWriter("feature_types.txt"))) {
            types.forEach((k, v) -> tl.println(k + " " + v));
        }

        if (a.length > 2 && a[2].equals("biomes")) {
            // biome selector -> trees per chunk (from data/minecraft/worldgen/placed_feature/*.json)
            Map<String, Integer> biomes = new LinkedHashMap<>();
            biomes.put("trees_dappled_forest", 6);
            biomes.put("trees_cherry", 10);
            biomes.put("dark_forest_vegetation", 16);
            biomes.put("pale_garden_vegetation", 16);
            biomes.put("trees_mangrove", 25);
            biomes.put("trees_birch_and_oak_leaf_litter", 10);
            biomes.put("trees_flower_forest", 6);
            biomes.put("trees_jungle", 50);
            biomes.put("trees_old_growth_spruce_taiga", 10);
            biomes.put("trees_old_growth_pine_taiga", 10);
            biomes.put("trees_taiga", 10);
            biomes.put("trees_savanna", 1);
            biomes.put("trees_swamp", 2);
            biomes.put("trees_grove", 10);
            biomes.put("trees_windswept_forest", 3);
            biomes.put("trees_birch", 10);
            Map<String, String> placedToFeature = new HashMap<>();
            try (PrintWriter out = new PrintWriter(new BufferedWriter(new FileWriter("biomes.txt")))) {
                for (Map.Entry<String, Integer> b : biomes.entrySet()) {
                    String placedName = b.getKey();
                    // the placed feature's JSON names the selector feature it runs
                    String json = new String(Gen.class.getClassLoader().getResourceAsStream("data/minecraft/worldgen/placed_feature/" + placedName + ".json").readAllBytes(), StandardCharsets.UTF_8);
                    String featName = JsonParser.parseString(json).getAsJsonObject().get("feature").getAsString().replace("minecraft:", "");
                    Feature sel = feature(featName);
                    int done = 0, fallenAborted = 0;
                    for (int seed = 0; seed < samples; seed++) {
                        World w = new World(placedName.contains("mangrove") ? Blocks.MUD.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
                        RandomSource rnd = RandomSource.create(seed * 104729L + placedName.hashCode());
                        w.random = rnd;
                        List<BlockPos> origins = new ArrayList<>();
                        int n = b.getValue() * 9;
                        for (int i = 0; i < n; i++) {
                            BlockPos p = new BlockPos(rnd.nextInt(48), GROUND_Y + 1, rnd.nextInt(48));
                            origins.add(p);
                            w.currentOwner = i;
                            if (!w.get(p).isAir()) continue; // heightmap would put it on top of another tree
                            try { sel.place(w.proxy(), CHUNK_GEN, rnd, p); } catch (UnsupportedOperationException ex) {
                                fallenAborted++; continue;
                            }
                        }
                        dump(out, "biome:" + placedName + ":" + seed, w, origins);
                        done++;
                    }
                    System.err.println(placedName + " -> " + featName + " (" + types.get(featName) + ") areas " + done + ", fallen-tree placements cut short: " + fallenAborted);
                }
            }
            return;
        }

        if (a.length > 2 && a[2].equals("layouts")) {
            // evenly spaced copies of one tree: a line of 5 and a 3x3 grid, 0..10 empty blocks between trunks.
            // the centre tree is grown first (owner 0) and is the one that gets cut
            int[][] line = {{0, 0}, {-1, 0}, {1, 0}, {-2, 0}, {2, 0}};
            int[][] grid = {{0, 0}, {-1, -1}, {0, -1}, {1, -1}, {-1, 0}, {1, 0}, {-1, 1}, {0, 1}, {1, 1}};
            try (PrintWriter out = new PrintWriter(new BufferedWriter(new FileWriter("layouts.txt")))) {
                for (String name : treeNames) {
                    if (types.get(name).equals("FallenTreeFeature")) continue;
                    Feature f = feature(name);
                    int width = name.contains("dark_oak") || name.contains("pale_oak") || name.startsWith("mega_") ? 2 : 1;
                    int placedTotal = 0, wanted = 0;
                    for (int gap = 0; gap <= 10; gap++) {
                        int spacing = width + gap;
                        for (String layout : new String[]{"line", "grid"}) {
                            int[][] order = layout.equals("line") ? line : grid;
                            for (int seed = 0; seed < samples; seed++) {
                                World w = new World(groundFor(name));
                                w.random = RandomSource.create(seed * 7907L + gap * 104729L + layout.hashCode() * 31L + name.hashCode());
                                List<BlockPos> origins = new ArrayList<>();
                                boolean centreOk = false;
                                int placed = 0;
                                for (int i = 0; i < order.length; i++) {
                                    BlockPos o = new BlockPos(order[i][0] * spacing, GROUND_Y + 1, order[i][1] * spacing);
                                    w.currentOwner = i;
                                    boolean ok = false;
                                    if (w.get(o).isAir()) {
                                        try { ok = f.place(w.proxy(), CHUNK_GEN, w.random, o); } catch (UnsupportedOperationException ex) { ok = false; }
                                    }
                                    if (ok) placed++;
                                    if (i == 0) centreOk = ok;
                                    origins.add(o);
                                }
                                wanted += order.length; placedTotal += placed;
                                if (centreOk) dump(out, layout + ":" + gap + ":" + name + ":" + seed + ":" + placed, w, origins);
                            }
                        }
                    }
                    System.err.println(name + " layouts: neighbours grown " + placedTotal + "/" + wanted);
                }
            }
            return;
        }

        try (PrintWriter out = new PrintWriter(new BufferedWriter(new FileWriter("trees.txt")))) {
            Map<String, Integer> failures = new TreeMap<>();
            // 1) isolated trees
            for (String name : treeNames) {
                Feature f = feature(name);
                int placed = 0;
                for (int seed = 0; seed < samples; seed++) {
                    World w = new World(groundFor(name));
                    w.random = RandomSource.create(seed * 7919L + name.hashCode());
                    BlockPos origin = new BlockPos(0, GROUND_Y + 1, 0);
                    boolean ok;
                    try {
                        ok = f.place(w.proxy(), CHUNK_GEN, w.random, origin);
                    } catch (UnsupportedOperationException ex) {
                        System.err.println(name + ": " + ex.getMessage()); if (treeNames.indexOf(name) == 0) ex.printStackTrace();
                        break;
                    }
                    if (!ok) { failures.merge(name, 1, Integer::sum); continue; }
                    placed++;
                    dump(out, "single:" + name + ":" + seed, w, List.of(origin));
                }
                System.err.println(name + " placed " + placed + "/" + samples + " (" + types.get(name) + ")");
            }
            // 2) forests: 3x3 grid of the same tree at a given spacing, detection is run on the centre one
            int forestSamples = Math.max(1, samples / 5);
            for (String name : treeNames) {
                if (types.get(name).equals("FallenTreeFeature")) continue;
                Feature f = feature(name);
                for (int spacing : new int[]{3, 4, 5, 6}) {
                    for (int seed = 0; seed < forestSamples; seed++) {
                        World w = new World(groundFor(name));
                        w.random = RandomSource.create(seed * 31L + spacing * 1000003L + name.hashCode());
                        List<BlockPos> origins = new ArrayList<>();
                        // centre first so it always generates fully, then neighbours grow around it
                        int[][] order = {{0,0},{-1,-1},{0,-1},{1,-1},{-1,0},{1,0},{-1,1},{0,1},{1,1}};
                        boolean centreOk = false;
                        for (int i = 0; i < order.length; i++) {
                            BlockPos o = new BlockPos(order[i][0] * spacing, GROUND_Y + 1, order[i][1] * spacing);
                            w.currentOwner = i;
                            if (w.get(o).isAir()) {
                                boolean ok;
                                try { ok = f.place(w.proxy(), CHUNK_GEN, w.random, o); } catch (UnsupportedOperationException ex) { ok = false; }
                                if (i == 0) centreOk = ok;
                            }
                            origins.add(o);
                        }
                        if (centreOk) dump(out, "forest" + spacing + ":" + name + ":" + seed, w, origins);
                    }
                }
            }
            System.err.println("place() returned false: " + failures);
        }
    }
}
