import { sleep, test } from '@plugwright/runner';

// Phase 4 E2E: a filtered hopper on a real 26.3 server. The first source slot is rejected, so this also checks the
// stall avoidance from spike S1b (the hopper must still move the allowed item).

function expectContains(text: string, needle: string) {
  if (!text.includes(needle)) throw new Error(`expected ${JSON.stringify(needle)} in ${JSON.stringify(text)}`);
}

test('an allow filter only lets the allowed item through, even behind a rejected slot', async ({ server }) => {
  for (const command of [
    'forceload add 0 0',
    'setblock 4 -52 12 minecraft:chest',
    'setblock 4 -51 12 minecraft:hopper[facing=down]',
    'setblock 4 -50 12 minecraft:chest{Items:[{Slot:0b,id:"minecraft:dirt",count:3},{Slot:1b,id:"minecraft:stone",count:2}]}',
  ]) {
    await server.execute(command);
  }
  expectContains(await server.execute('cpptest filter 4 -51 12 allow minecraft:stone'), 'indexed=true');
  await sleep(2500);

  const sink = await server.execute('data get block 4 -52 12 Items');
  expectContains(sink, 'minecraft:stone');
  if (sink.includes('minecraft:dirt')) throw new Error(`dirt passed the filter: ${sink}`);
  expectContains(await server.execute('data get block 4 -50 12 Items'), 'minecraft:dirt');
});

type Server = { execute(cmd: string): Promise<string> };

/**
 * A hopper at (x, -51, z) that only allows {@code allowed}, over an empty chest and below {@code source}, which is placed after the
 * filter so the hopper never sees it unfiltered. Returns the sink's and the source's items.
 */
async function pullThroughFilter(server: Server, x: number, z: number, source: string, allowed: string) {
  await server.execute(`setblock ${x} -52 ${z} minecraft:chest`);
  await server.execute(`setblock ${x} -51 ${z} minecraft:hopper[facing=down]`);
  expectContains(await server.execute(`cpptest filter ${x} -51 ${z} allow ${allowed}`), 'indexed=true');
  await server.execute(`setblock ${x} -50 ${z} ${source}`);
  await sleep(2500);
  return { sink: await server.execute(`data get block ${x} -52 ${z} Items`), source: await server.execute(`data get block ${x} -50 ${z} Items`) };
}

function expectMissing(text: string, needle: string) {
  if (text.includes(needle)) throw new Error(`unexpected ${JSON.stringify(needle)} in ${JSON.stringify(text)}`);
}

test('a filtered hopper under a furnace only takes what vanilla exposes below it', async ({ server }) => {
  const coal = await pullThroughFilter(server, 4, 14,
    'minecraft:furnace{Items:[{Slot:0b,id:"minecraft:coal",count:3},{Slot:1b,id:"minecraft:coal",count:3},{Slot:2b,id:"minecraft:iron_ingot",count:3}]}',
    'minecraft:coal');
  expectMissing(coal.sink, 'minecraft:coal');
  expectContains(coal.source, 'minecraft:coal');

  const bucket = await pullThroughFilter(server, 6, 14,
    'minecraft:furnace{Items:[{Slot:1b,id:"minecraft:bucket",count:1},{Slot:2b,id:"minecraft:iron_ingot",count:3}]}', 'minecraft:bucket');
  expectContains(bucket.sink, 'minecraft:bucket');
});

test('a filtered hopper under a brewing stand only takes what vanilla exposes below it', async ({ server }) => {
  const wart = await pullThroughFilter(server, 8, 14,
    'minecraft:brewing_stand{Items:[{Slot:0b,id:"minecraft:potion",count:1},{Slot:3b,id:"minecraft:nether_wart",count:3},{Slot:4b,id:"minecraft:blaze_powder",count:3}]}',
    'minecraft:nether_wart');
  expectMissing(wart.sink, 'minecraft:nether_wart');
  // The whole stand's data is cut short in the reply, so check the ingredient and fuel slots on their own.
  expectContains(await server.execute('data get block 8 -50 14 Items[{Slot:3b}].id'), 'minecraft:nether_wart');
  expectContains(await server.execute('data get block 8 -50 14 Items[{Slot:4b}].id'), 'minecraft:blaze_powder');

  const bottle = await pullThroughFilter(server, 10, 14,
    'minecraft:brewing_stand{Items:[{Slot:0b,id:"minecraft:potion",count:1},{Slot:3b,id:"minecraft:glass_bottle",count:1}]}', 'minecraft:glass_bottle');
  expectContains(bottle.sink, 'minecraft:glass_bottle');
});

test('skipping a rejected item never gets past a locked chest', async ({ server }) => {
  expectContains(await server.execute('cpptest lock 12 -50 14'), 'cpptest lock ok');
  const locked = await pullThroughFilter(server, 12, 14,
    'minecraft:chest{Items:[{Slot:0b,id:"minecraft:dirt",count:3},{Slot:1b,id:"minecraft:stone",count:2}]}', 'minecraft:stone');
  expectMissing(locked.sink, 'minecraft:stone');
});

test('a hopper pushing into a filtered hopper skips its rejected first slot', async ({ server }) => {
  await server.execute('setblock 11 -52 6 minecraft:chest');
  await server.execute('setblock 11 -51 6 minecraft:hopper[facing=down]');
  expectContains(await server.execute('cpptest filter 11 -51 6 allow minecraft:stone'), 'indexed=true');
  await server.execute('setblock 10 -51 6 minecraft:hopper[facing=east]{Items:[{Slot:0b,id:"minecraft:dirt",count:3},{Slot:1b,id:"minecraft:stone",count:2}]}');
  await sleep(2500);

  const sink = await server.execute('data get block 11 -52 6 Items');
  expectContains(sink, 'minecraft:stone');
  expectMissing(sink, 'minecraft:dirt');
  expectContains(await server.execute('data get block 10 -51 6 Items'), 'minecraft:dirt');
});
