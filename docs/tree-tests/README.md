# Tree detection tests (Minecraft 26.4)

This folder records how UTimber's tree detection was tested against every tree that Minecraft 26.4 can generate, what was found, and what is still broken.

Read it before you change `TreeDetector`, `TimberUtil.detectTree` or the `tree:` section of `config.yml`. If you change any of them, rerun the tests.

There were three rounds:
- **Round 1** (commit `455dde9`) changed the detector and config, and reported leftover leaves as fine. That was wrong (see "Why round 1 got leaves wrong").
- **Round 2** (commit `f83a170`) fixed the tests, checked the simulator against the real plugin on a Paper server, and measured every leftover leaf. No plugin code was changed.
- **Round 3** (this version) fixed the two causes round 2 found, the leaf search order and the neighbour rule, and reran everything.

Version names in the tables and file names:
- **old:** commit `4fe8861`, before round 1
- **round 1:** the detection code of `455dde9`. Rounds 1 and 2 tested this code.
- **round 3:** the current code

Every results file was produced by the same round 3 tools, so the three versions compare directly. Leaves already loose in the untouched world are not counted (see `looseBefore` under Metrics).

## Round 3: what changed (`TreeDetector`)

1. **One leaf flood.** The log search now only records where leaf searches start (`checkLeaves`). After it, `searchLeaves` floods once through leaves from all of those starts. A leaf is allowed if it is inside the `leaf_distance` box of any log that started a search.
   - Before, each start searched on its own but shared one visited set. A search from a nearby log stopped at its box edge, and a later search with a box that reached further could not get past the leaves already visited.
   - The flood collects exactly the leaves that the old rules reach when each start runs alone (`Probe.idealReach()`), whatever the order.
2. **Neighbour rule checked against the neighbour's real detection.** `dropNeighbourLeaves` still finds the collected leaves that another log of the same kind holds as close or closer. Now it leaves such a leaf only if that neighbour would really collect it.
   - For each nearest other log it walks down to the trunk base. Then it runs the same detection `BreakListener` would run there: `TimberUtil.detectTree(base)`, first candidate that meets its minimums. The felled tree's logs and its sure leaves count as air.
   - A contested leaf that no neighbour collects is taken. This includes leaves next to a log that is not a tree (for example a player's log wall).
   - Neighbours are visited lowest log first, so the result never depends on set order. Paper and the simulator give identical output.
   - A neighbour's leaf search stops once it has found every contested leaf. Its own distance search is capped at the leaf support distance (6). Neither changes the result.
3. **No config change.** Round 2 put the leftover leaves of azalea and mangrove down to `leaf_distance`. They were leaves already loose in the untouched generated tree (vanilla decays them). Counted correctly, azalea's leftovers were search order (fixed by 1), and mangrove had none.

## Round 3 results

### Single trees standing alone (`single_trees_round3.txt`)

| | Old | Round 1 | Round 3 |
|---|---|---|---|
| acacia, cuts leaving leaves | 24% | 24% | **0%** |
| poplar (all six variants) | 10–19% | 10–19% | **0%** |
| cherry | 24–30% | 24–30% | **0%** |
| pale oak | 8–9% | 8–9% | **0%** |
| azalea | 21% | 21% | **0%** |
| fungi | 4–6% | 0% | 0% |
| every other variant | 0% | 0% | 0% |

- Every variant is felled 100% with 0 floating logs. Fallen trees and the jungle bush never trigger.
- Cuts 2 blocks above the bottom leave 0 orphaned leaves on every variant except mega jungle: 1 cut in 200 (5 leaves, R). That one is felled as the single-trunk `jungle` config and was the same in round 1.
- Forests (3x3 of one variant, centre cut) leave 0 orphaned leaves.

### Even spacing, clear all (`layouts_round3.txt`)

| | Old | Round 1 | Round 3 |
|---|---|---|---|
| trees left with orphaned leaves, all layouts | 2–8% | 4–14% | **0–1%** (only at gap 0) |
| orphaned leaves in total (11,200 layouts x 3 orders) | | 116,700 | **435** |
| layouts with any orphaned leaf | 11–29% | 15–45% | **0–5%** (5% at gap 0, 1% at gaps 1–2, 0% beyond) |
| centre cut: cuts that leave orphans | 0–4% | 0–4% | **0%** at every gap |

- **What is left (435 leaves):** jungle tree 159 (half R), birch 92, super birch 51, poplar 48, fancy oak 42, mega spruce 16, the rest under 10.
  - Almost all are at gap 0, where crowns grow into each other.
  - They are N: a neighbour collected the leaf when the first tree was cut, but by the time that neighbour was cut, other cuts had changed the area. Why exactly has not been looked at.
- **Unchanged against round 1:** neighbour logs taken, own logs left floating, felled rate. The clearing order makes no difference.
- **Neighbour leaves taken per centre cut:** slightly higher at gaps 0–2, the same beyond.

  | Layout | gap 0 | gap 1 | gap 2 |
  |---|---|---|---|
  | grid, round 1 | 183 | 133 | 93 |
  | grid, round 3 | 214 | 151 | 99 |
  | line, round 1 | 137 | 80 | 58 |
  | line, round 3 | 152 | 86 | 60 |

  These are leaves that round 1 left hanging; now the cut takes them. Old took 222–421 at those gaps.

### Real worlds (`real_world_round3.txt`)

**Clearing whole areas (section C), share of trees left with orphaned leaves:**

| Area | Old | Round 1 | Round 3 |
|---|---|---|---|
| overworld, 9,362 trees | 3% (750–1,030 leaves), 7–8% not felled | 7–8% (2,140–2,480 leaves) | **0%** (71–145 leaves) |
| nether, 1,060 trees | 9–10% (420–470 leaves), 33% not felled | 11–14% (340–360 leaves) | **1%** (32–44 leaves) |
| forest, birch forest, taiga, dappled forest, cherry grove, savanna | 0–18% | 9–20% | 0% (0–3 leaves each) |
| dark forest, pale garden, mangrove swamp (row by row) | 2–13%, 10–17% not felled | 4–9% | 0% (0–2 leaves each) |

- **Where the remaining orphans are:** jungle and bamboo jungle (16–73 leaves), old growth birch forest (about 20) and the nether (32–44). Most are R: leaves outside every tree's leaf box. A large share are single tall jungle or birch trees whose crowns touch.
- **Unchanged against round 1:** floating logs (~5–13), not-felled rates, false triggers (0 of 1,878).
- Held leaves at the end dropped (overworld ~5,700–5,970 → 4,570–4,920). Those are leaves that a standing log, such as a tree outside the area, still holds.

**Single cuts (section A), cuts leaving orphaned leaves:**

| Trunk | Round 1 | Round 3 |
|---|---|---|
| acacia | 25% | **0%** |
| cherry | 13% | **0%** |
| poplar | 12% | **0%** |
| pale oak | 7% | **0%** |
| fungi | 2–7% | 1–2% (R) |
| oak | 1% | 1% (R) |
| everything else | 0% | 0% |

**Neighbour leaves taken per cut, round 1 → round 3:**
- Unchanged for most types: dark oak 4.7 → 4.9, mangrove ~40 → ~41, pale oak 2.9 → 2.9.
- Up for some, because those leaves used to be left hanging:
  - cherry 15.6 → 16.2
  - poplar 2.5 → 2.9
  - birch 0 → 0.9
  - jungle 0 → 0.5
  - crimson fungus 2.7 → 4.1 (2x2: 10.5 → 14.6)
  - warped fungus 2.6 → 4.2 (2x2: 5.5 → 8.1)
- Still far below old (cherry 183, mangrove ~1,450, fungi 37–57).

### Detection time (`results/paper_cross_check.txt`)

Measured on the Paper server, average per cut over 4,162 cuts:

| | Round 1 | Round 3 |
|---|---|---|
| all cuts | 0.44 ms | 0.96 ms |
| mangrove | 1.7 ms (max 4) | 6.6 ms (max 25) |
| dark oak | 0.9 ms | 2.4 ms |
| large spruce | 1.7 ms | 2.3 ms |
| pale oak | 0.8 ms | 2.0 ms |
| cherry | 0.6 ms | 1.0 ms |
| poplar | 0.7 ms | 1.2 ms |
| spruce | 0.15 ms | 0.23 ms |
| birch | 0.35 ms | 0.40 ms |

- The extra time is the neighbours' detection, which only runs when a collected leaf is contested. That is why dense mangrove, dark oak and pale oak forests pay the most.
- A profile on Paper shows the rest is ordinary hash-set work in the leaf flood and the neighbour check. Making it faster would mean replacing `Block` keys with packed coordinates.

### The three in-game reports

All three are gone in round 3: acacia edge line, spruce leaves between trees, poplar edge chunks. Round 1 pictures with real coordinates are in `results/pictures_real_world_round1.txt`. What round 3 still leaves is in `results/pictures_*_round3.txt`.

### Still not done

- **Leftovers that remain:** tall jungle and birch trees whose crowns touch (R), and fungi in the nether (R, about 1% of trees).
- **N orphans in dense layouts:** gap 0 only, about 1% of trees. Not investigated.
- **Detection time:** about 2x on average, about 4x for mangrove (see above).
- **Round 1 items still open:** see "Still not done" in the round 1 record below.

## Why round 1 got leaves wrong

In-game testing found leftover leaves on acacia (one edge line), spruce (between trees) and poplar (edge chunks up to 2x3x3). Round 1 had missed all three because:

1. **Only leaves that never decay were counted as failures.** Single trees and even spacing counted a left leaf only if it was still within 6 steps of a log (`stuckLv%`, `ownLeavesLeft%`). Real-world clearing did the same (`leavesStay`). Every leaf you saw was one that decays eventually, so the tests ignored it. In game those leaves hang in the air for minutes.
2. **The numbers that did show it were accepted as a cost.** Acacia kept 98.4% of its canopy alone, and spruce and poplar went from 0% to 5% own leaves left in real worlds. Round 1 listed "own leaves left 3–6%" under "given up" without looking at why.
3. **Percentages of blocks hid how often it happens.** 1.6% of an acacia canopy is a few blocks, but it happens on a quarter of acacias.
4. **The even-spacing test never felled every tree.** It cut only the centre tree, so leaves left between two trees after both are felled could not show up.
5. **The simulator was never checked against the real plugin.**

Round 2 fixed all five.

## How the tests work

All trees come from the real game. No tree shapes were written by hand.

- **Generator** (`tools/Gen.java`): runs every tree feature in the 26.4 client jar with the game's own code into an in-memory world on flat ground. This covers every `TreeFeature`, huge fungus, huge mushroom and fallen tree. It records which tree placed each block.
- **Real worlds** (`tools/driver.cjs`): two worlds generated by a headless 26.4 dedicated server.
  - **World 1:** seed `8675309`, 26 areas of 8x8 chunks.
  - **World 2:** seed `20261225`, 62 areas of 10x10 chunks. Every biome was located from (0,0) and (6000,-6000).
  - **Biomes:** every overworld tree biome, plus savanna plateau, windswept savanna, windswept hills, sunflower plains and snowy plains, plus crimson forest and warped forest.
  - The outer ring of chunks is loaded but not analysed, so every tree tested is complete.
- **Plugin under test:** the analysers load the real plugin classes and config into stub Bukkit blocks. They run what `BreakListener` runs: `TimberUtil.detectTree(block)`, then the first candidate whose detector result is not null.
  - `tools/Probe.java` subclasses the real `TreeDetector` to record extra data. It records the leaves collected before `dropNeighbourLeaves`, and the search starts, so every leftover leaf can be given a reason.
- **Cross-check on a real server** (`results/paper_cross_check.txt`):
  - Paper 26.4 runs the built UTimber jar on a copy of world 2. A small probe plugin (`tools/xprobe`) runs the same calls as `BreakListener` and writes every block it would remove.
  - Over 4,699 cuts the Paper output and the simulator output (`tools/CrossSim.java`) are **byte for byte identical**. That covers 4,162 single cuts in 11 biomes, and 537 cuts that clear five whole areas one tree after another.
- **Ownership:**
  - In generated trees the owner is exact: the tree that placed the block.
  - In real worlds every tree grows at once from its trunk through its own kind of wood and canopy, and the first to reach a block owns it. Kinds: oak leaves belong to oak and azalea, wart to fungus stems of the same colour, shroomlight to either fungus colour, mushroom blocks to mushroom stems.

### The tests

1. **Single trees** (`results/single_trees_*.txt`)
   - Every variant in the jar (about 60, including bees, leaf litter, planted, the three poplars, both mangroves), 200 samples each.
   - Fallen trees and the jungle bush must not trigger.
   - Each tree is cut at its bottom log, at every bottom log of a 2x2 trunk, and 2 blocks above the bottom.
   - Also included:
     - forests: 3x3 grids of one variant, centre cut
     - player-build cases
2. **Evenly spaced trees** (`results/layouts_*`)
   - Every variant in a line of 5 and in a 3x3 grid, 0 to 10 empty blocks between trunks, 10 seeds each (11,200 layouts).
   - **Centre cut:** the centre tree is cut at every bottom log on the untouched layout.
   - **Clear all (new in round 2):** every tree is felled one after another, so cuts add up. This runs in three orders: forward, reverse and random. Afterwards every leaf of a felled tree that is still there is checked.
3. **Real worlds** (`results/real_world_*.txt`)
   - **A:** cut at every bottom log of every natural tree, each on an untouched world (about 14,000 cuts).
   - **B:** cut 2 blocks above the bottom.
   - **C:** clear every area tree by tree. Round 2 runs it in three orders: row by row, reverse and random.
   - **D:** false triggers: break every log that is not part of a living tree.
4. **Pictures** (`results/pictures_*.txt`): layer-by-layer drawings of failing cuts, with the legend at the top of each file. Real-world pictures give the world seed and the tree's coordinates, so you can open the same tree in game.

### Metrics (round 2)

| Term | Meaning |
|---|---|
| left | an own canopy block (leaf, wart, mushroom block, shroomlight) of a felled tree still there after the cut(s) |
| orphan | a left block that nothing holds: a leaf with no `#logs` block within 6 face steps through leaves (it hangs until random ticks decay it), or a wart/mushroom block with no wood attached (floats forever). **Any orphan is a failure.** |
| held | a left block that a standing log still holds: a neighbour tree, or an unfelled part. Fine only if that neighbour's own cut takes it later; the clearing tests check this. |
| why N | neighbour rule: the detector collected it, then `dropNeighbourLeaves` gave it to another log |
| why O | search order: not collected, but the same search rules reach it when each search start runs on its own |
| why R | out of reach: outside the `leaf_distance` box, or not connected through leaves |
| looseBefore | an own leaf that is already orphaned in the untouched world, before any cut (generation leftovers that vanilla decays anyway). Not counted as left; shown in its own column. Added in round 3; round 2 counted these as R. |
| orphanCuts% / leafCuts% | share of felled cuts that left at least one orphaned (alone: any) own block |
| orphanTrees% | in clearing: share of felled trees with at least one orphaned own block at the end |
| floating logs, nbrLog%, avgNbrLeaf, false triggers | as in round 1: logs left in the air, cuts taking another tree's logs, other trees' leaves taken per cut, non-tree logs that trigger |

## Round 2 record (code of round 1, commit f83a170)

These are the numbers round 2 reported. In this section, "new" means the round 1 code. The round 1 files in `results/` have since been rerun with the round 3 tools, so a few rows differ:
- **azalea:** 21% (search order), not 68% R
- **mangrove:** 0%, not 55–77% R

Both were leaves already loose before any cut.

### Single trees standing alone (round 1 code)

Old and new give the same numbers, except fungi.

| Variant | Cuts leaving leaves | Most left by one cut | Why |
|---|---|---|---|
| acacia | 24% | 5 (one edge line) | O |
| orange / red / yellow poplar, with and without leaf litter | 10–19% | 59–62 | O |
| cherry | 24–30% | 22 | O |
| pale oak (all variants) | 8–9% | 5 | O |
| azalea | 68% | 6 | 72% R, 28% O |
| mangrove / tall mangrove | 55% / 77% | 4 / 7 | R |
| crimson / warped fungus | old: 4–6%, new: 0% | old: 13, new: 0 | R (old) |
| oak, fancy oak, birch, super birch, spruce, pine, dark oak, jungle, mega trees, swamp oak, mushrooms | 0% | 0 | - |

Logs: every variant is 100% felled with 0 floating logs. Fallen trees and the jungle bush never trigger.

### Even spacing, clear all (share of felled trees that left orphaned leaves)

| Family | Old | New | Why (new) |
|---|---|---|---|
| all layouts | 4–9% | 7–15% (13–15% at gaps 0–2) | |
| birch, gaps 0–2 | 0–3% | 15–36% | N |
| jungle tree, gaps 0–2 | 0–4% | 15–56% | N |
| super birch, gaps 0–2 | 0–7% | 25–53% | N |
| fungi | 0–11% at every gap (R) | 1–11% at gaps 0–5, about 0% beyond | mostly N |
| spruce, gap 2 | 11–20% (R) | 0% | - |
| mega spruce / mega pine, gaps 0–3 | 1–35% (R) | 0–4% | N |
| acacia, every gap | 8–27% | 13–30% | O |
| poplar, every gap | 9–36% | 12–27% | O |
| cherry, every gap | 8–33% | 8–22% | O |
| pale oak, every gap | 2–9% | 2–9% | O |
| azalea, every gap | 25–72% | 22–72% | R |
| mangrove / tall mangrove | 9–74% | 12–76% | R |
| oak, dark oak, spruce, pine, mega trees | 0–4% | 0–4% | |

The rate does not depend on the clearing order.

### Real worlds, clearing whole areas (section C)

| Area | Old | New | Why (new) |
|---|---|---|---|
| overworld total, 9,362 trees | 3% (750–1,030 leaves), 7–8% of trees not felled | 7–8% (2,140–2,480 leaves), 0% not felled | about 80% N |
| taiga / snowy taiga | 2% / 4% | 9% / 8% | 100% N |
| old growth pine / spruce taiga | 4% / 5% | 4% / 5% | 100% N (old: R) |
| birch forest / forest | 0% / 1% | 13% / 12% | 100% N |
| dappled forest (poplar) | 16% | 20% | 40% N, 59% O |
| cherry grove | 17% | 17% | 37% N, 63% O |
| savanna (acacia) | 18% | 13–18% | 100% O |
| nether forests | 9–10%, 33% not felled | 11–15%, 8% not felled | mostly N |

- **Single cuts (section A, new):**
  - Cuts that leave orphaned own leaves: acacia 25%, cherry 13%, poplar 12%, pale oak 7%, fungi 2–7%, others about 0%.
  - Many more cuts leave leaves that a neighbour still holds. Examples: dark oak 73%, mangrove 79–83%, spruce 33%, birch 36%, almost all of them N. Those become orphans when the neighbour's cut cannot reach them, which is what the clearing numbers show.
- **Logs:** floating logs after clearing ~70–120 old → ~10 new. False triggers 0 of 1,878, old and new.

### The three in-game reports (round 2)

All three are reproduced, with real coordinates in `results/pictures_real_world_round1.txt`:
- **acacia edge line:** O, about a quarter of acacias.
- **spruce between trees:** N, once both trees are felled.
- **poplar edge chunks:** mostly O, up to about 60 leaves from one cut.

### Causes found (fixed in round 3)

1. **Neighbour rule gives leaves to trees that cannot take them (N).** This is the largest cause now, and round 1 added it.
   - `dropNeighbourLeaves` leaves a leaf behind when another log of the same kind is as close or closer, counted in leaf steps (up to 6).
   - The neighbour's own detector only reaches leaves inside its `leaf_distance` box around its own logs, for example spruce x3/y2 and birch x2/y3. Many leaves given away are outside that box.
   - Once both trees are felled, those leaves hang alone. This hits close-grown birch, jungle, super birch, spruce forests, forests in general, and fungi.
2. **Search order (O).** This was already there before round 1.
   - `TreeDetector.checkLeaves` searches from many start points. Each start may only go `leaf_distance` from itself, but all starts share one visited set.
   - A start near the lower or bent trunk reaches part of the canopy and stops at its limit. When a later start near the branch top reaches those leaves, they count as visited, so the search never goes past them.
   - The result is a missing edge line or top layer, or a whole chunk when it blocks a narrow neck. It hits acacia, poplar, cherry, pale oak, swamp oak and fancy oak.
3. **Out of reach (R).** This was already there before round 1.
   - Round 2 blamed mangrove and azalea here. That was wrong: those leaves were loose before any cut (see `looseBefore`).
   - In the old version, spruce and mega spruce grown 2–3 apart were also affected; round 1's config and rule fixed those.

Round 2 proposed three fixes:
1. an order-independent search
2. leave a leaf only for a neighbour that really takes it
3. a larger `leaf_distance` for mangrove and azalea

Round 3 did 1 and 2. Fix 3 was not needed.

After any change, the bar is:
- 0 orphan cuts on single trees
- 0 orphaned leaves after clearing in layouts and real worlds
- no rise in neighbour logs or leaves taken, or floating logs
- 0 false triggers

## Round 1 record (commit 455dde9)

Leaf numbers below are from the round 1 metric (only leaves that never decay) and are not valid. Logs, felled rates, neighbour logs and false triggers are valid. The round 1 output files are in `results/previous/`.

### What changed

1. **Neighbour leaves are protected.** `TreeDetector.dropNeighbourLeaves`, per-tree option `protect_neighbour_leaves`, default `true`.
   - After a tree passes `min_logs`/`min_leaves`, any collected leaf at least as close to another log as to the felled logs is left in place.
   - Distance is counted in leaf steps (up to 6). Only the tree's own `logs`/`leaves` types count. Ties go to the neighbour.
   - Round 2 found this causes most leftover leaves; round 3 changed it to check the neighbour's real detection.
2. **2x2 trunks on slopes.** `TimberUtil.largeLogLevel`: the `large_log` shape check also looks up to `LARGE_LOG_RISE = 2` blocks above the cut, because one corner often starts higher on a slope.
3. **Fungi config:**
   - `crimson_fungus`/`warped_fungus`: `log_distance_x 0 → 1`, `min_logs 4 → 3`, `min_leaves 12 → 8`.
   - `large_crimson_fungus`/`large_warped_fungus`: `min_logs 24 → 16`.
4. **Mangrove config:** `mangrove_roots`/`muddy_mangrove_roots` removed from `logs`, `min_logs 12 → 2`. Roots joined neighbouring mangroves, so the log search walked from tree to tree.

Earlier, in `4fe8861` and `4353fe5`: poplar tree, `large_warped_fungus`, `ignore_persistent_leaves`, tuned distances.

### Valid round 1 results (old → new)

- **Felled, real worlds:** dark oak 89% → 99%, pale oak 82% → 99%, fungi 78–82% → 93–97%. Clearing, not felled: overworld 7–8% → 0%, nether 32% → 8%.
- **Neighbour leaves taken per cut, real worlds:**
  - oak 23 → 0.7
  - spruce 21 → 0
  - dark oak 143 → 5
  - cherry 183 → 16
  - mangrove ~1,450 → 40
- **Mangrove:** floating logs 41% → 2–5%, neighbour logs 83% → 9–12%.
- **Even spacing, neighbour leaves per cut** (line, gap 1/3/5): 232/175/96 → 81/30/8.
- **Given up:**
  - mangrove roots stay as a stump (about 35 blocks per tree)
  - detection time 0.1–5 ms → 0.2–6.5 ms per cut

### Tried and rejected in round 1 (do not retry blindly)

| Idea | Result |
|---|---|
| Fell lower trunk columns below the cut on slopes | no measurable gain; slope failures were the shape check |
| Wider fungus `leaf_distance_x` (+1 or +2) | more floating wart caps (19% → 25–27%) |
| Vanilla rule: leave any leaf within 6 steps of another log | 38–56% of the felled tree's own leaves left in forests |
| Leaf rule counting any log or leaf type | dark oak trunks claimed mushroom caps; floating mushroom caps 0% → 38% |
| Bias toward the cut tree in the leaf rule (+1..+3 steps) | neighbour leaves back up everywhere (mega spruce at gaps 3–5: 23 → 107–174 per cut) |
| Fungus `min_leaves 4` | fells player builds (stem pillar with 4 wart blocks, stem wall with a wart row) |
| Mangrove roots listed as leaves (`results/previous/real_world_option_roots_as_leaves.txt`) | 21–24% of single cuts leave floating root pieces of neighbouring mangroves |
| Splitting captured logs between trunk bases | fewer neighbour logs but many more own logs left floating |

### Still not done

- **Neighbour logs on dense 2x2 trees:** dark oak and pale oak take another tree's logs in 8–11% of cuts.
- **Bare nether stems:** about 8% of fungi are not felled when a whole area is cleared.
- **Mid-trunk oak cuts:** cutting 2 blocks above the bottom fells an oak only 42% of the time (fewer than `min_logs` above).
- **Player builds touching a tree:** a natural tree touching a player log wall still fells the wall.
- **Mangrove replanting** was not reworked.
- **Live server:** detection is cross-checked on Paper (identical in rounds 2 and 3). Falling-block drops, sounds, replanting and Folia were not exercised.

## Rerunning

Windows, Java 25, node. Large inputs are not in the repo:
- the 26.4 client jar and its libraries
- the generated `trees.txt`/`layouts.txt` (~250 MB)
- the server worlds

1. **Generate trees:** `tools/Gen.java` on the client jar plus its libraries.
   - `java Gen <client.jar> 200` writes `trees.txt`.
   - `java Gen <client.jar> 10 layouts` writes `layouts.txt`.
   - `java Gen <client.jar> ids` writes `block_ids.txt`.
2. **Generate a world:**
   - Set `WORK`, `JAR`, `JAVA`.
   - Put `server.properties` (`level-seed`, `online-mode=false`, `max-tick-time=-1`) and `eula.txt` in `$WORK/server2`.
   - Run `node tools/driver.cjs`. It writes `areas.json` and the world.
3. **Analysers:**
   - Compile `tools/Probe.java` (package `me.usainsrht.utimber.model`, compiled next to the plugin classes on the classpath), plus `Left`, `Detect`, `RealWorld`, `RealTest`, `Layouts` and `CrossSim`.
   - Compile against the plugin's `target/classes`, spigot-api 1.16.4 (guava, gson, snakeyaml, commons-lang, bungeecord-chat), morepaperlib, bstats and lz4-java.
   - In Git Bash, set `MSYS_NO_PATHCONV=1`, or the `;` classpath gets mangled. Run:
     - `java -Dexamples=pictures.txt Detect trees.txt config.yml block_ids.txt`
     - `java -Dexamples=pictures.txt Layouts layouts.txt config.yml out.csv` (about 15 minutes)
     - `java -Dexamples=pictures.txt RealTest config.yml world1 areas1.json world2 areas2.json`
   - To compare versions, build the old commit's classes and run with its classpath and config. Probe compiles against old detectors too.
4. **Paper cross-check:**
   1. `java CrossSim plan config.yml world2 areas2.json cuts.txt <biomes,...> <clear biomes,...>`
   2. Build `tools/xprobe` against the plugin classes into a jar with its `plugin.yml`.
   3. Put UTimber, XProbe, `plugins/XProbe/cuts.txt` and a fresh copy of the world (without `session.lock`) in a Paper 26.4 folder, then start it. It runs the cuts, writes `plugins/XProbe/actual.txt` and `timing.txt`, and stops.
   4. `java CrossSim sim config.yml world2 areas2.json cuts.txt sim.txt`, then compare the two files. Both are written with CRLF line endings; strip them on both sides before comparing.
