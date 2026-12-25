// Drives a headless 26.4 dedicated server: locate tree biomes, force-load 10x10 chunks around each (two locate origins per biome), save, stop.
const { spawn } = require('child_process');
const fs = require('fs');
// WORK: folder holding libs/ (26.4 libraries) and server2/ (server.properties, eula.txt); JAR: the 26.4 client jar; JAVA: java 25 executable
const S = process.env.WORK || ".";
const JAR = process.env.JAR || "minecraft26-4client.jar";

const OVERWORLD = ["forest", "flower_forest", "birch_forest", "old_growth_birch_forest", "dark_forest", "pale_garden", "cherry_grove",
    "dappled_forest", "mangrove_swamp", "swamp", "jungle", "sparse_jungle", "bamboo_jungle", "taiga", "snowy_taiga", "old_growth_pine_taiga",
    "old_growth_spruce_taiga", "grove", "windswept_forest", "windswept_hills", "savanna", "savanna_plateau", "windswept_savanna", "wooded_badlands",
    "meadow", "plains", "sunflower_plains", "snowy_plains", "mushroom_fields"];
const NETHER = ['crimson_forest', 'warped_forest'];
const HALF = 5; // chunks each side -> 10x10 chunks
const ORIGINS = [[0, 0], [6000, -6000]];

const java = spawn(process.env.JAVA || "java",
    ['-Xmx8G', '-cp', `${JAR};${S}/libs/*`, 'net.minecraft.server.Main', '--nogui'],
    { cwd: `${S}/server2` });

let waiters = [];
let buf = '';
const log = fs.createWriteStream(`${S}/server2/driver.log`);
function onLine(line) {
    log.write(line + '\n');
    for (const w of waiters.slice()) if (w.re.test(line)) { waiters = waiters.filter(x => x !== w); w.resolve(line); }
}
java.stdout.on('data', d => { buf += d; let i; while ((i = buf.indexOf('\n')) >= 0) { onLine(buf.slice(0, i).replace(/\r$/, '')); buf = buf.slice(i + 1); } });
java.stderr.on('data', d => log.write('ERR ' + d));
function waitFor(re, ms = 600000) {
    return new Promise((resolve, reject) => {
        const w = { re, resolve };
        waiters.push(w);
        setTimeout(() => { waiters = waiters.filter(x => x !== w); reject(new Error('timeout ' + re)); }, ms);
    });
}
async function cmd(c, re, ms) { const p = re ? waitFor(re, ms) : null; java.stdin.write(c + '\n'); return p; }
const sleep = ms => new Promise(r => setTimeout(r, ms));

(async () => {
    await waitFor(/Done \(/);
    const areas = [];
    for (const [dim, list] of [['overworld', OVERWORLD], ['the_nether', NETHER]]) {
        for (const b of list) for (const [ox, oz] of ORIGINS) {
            const line = await cmd(`execute in minecraft:${dim} positioned ${dim === "the_nether" ? ox / 8 : ox} 64 ${dim === "the_nether" ? oz / 8 : oz} run locate biome minecraft:${b}`, /nearest minecraft:|Could not find|no biome|Unknown/i, 600000);
            const m = line.match(/\[(-?\d+), (?:~|-?\d+), (-?\d+)\]/);
            if (!m) { console.log('not found:', b, line); continue; }
            const cx = Math.floor(+m[1] / 16), cz = Math.floor(+m[2] / 16);
            const a = { dim, biome: b, x: +m[1], z: +m[2], cx0: cx - HALF, cz0: cz - HALF, cx1: cx + HALF - 1, cz1: cz + HALF - 1 };
            areas.push(a);
            console.log('located', b, a.x, a.z);
            await cmd(`execute in minecraft:${dim} run forceload add ${a.cx0 * 16} ${a.cz0 * 16} ${a.cx1 * 16 + 15} ${a.cz1 * 16 + 15}`, /Marked|already|forceload|chunk/i, 60000).catch(() => {});
        }
    }
    fs.writeFileSync(`${S}/server2/areas.json`, JSON.stringify(areas, null, 1));
    // wait until every chunk of every area reports loaded
    for (const a of areas) {
        for (let cx = a.cx0; cx <= a.cx1; cx++) for (let cz = a.cz0; cz <= a.cz1; cz++) {
            for (let tries = 0; ; tries++) {
                const r = await cmd(`execute in minecraft:${a.dim} if loaded ${cx * 16 + 8} 0 ${cz * 16 + 8}`, /Test (passed|failed)/, 60000);
                if (/passed/.test(r)) break;
                if (tries > 600) throw new Error('chunk never loaded ' + a.biome);
                await sleep(1000);
            }
        }
        console.log('loaded', a.dim, a.biome);
    }
    await sleep(5000);
    await cmd('save-all flush', /Saved the game/, 600000);
    await cmd('stop', null);
    java.on('exit', () => { console.log('server stopped'); log.end(); });
})().catch(e => { console.error(e); java.stdin.write('stop\n'); });
