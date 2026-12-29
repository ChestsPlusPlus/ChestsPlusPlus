import { test } from '@plugwright/runner';
import { expectContains, expectWithinTicks, type Server, waitTicks } from './support.js';

const MIXED = '{Items:[{Slot:0b,id:"minecraft:dirt",count:3},{Slot:1b,id:"minecraft:stone",count:2}]}';

// Place the source last. At a raised tick rate a hopper can move items between the placement and filter commands.
async function filteredHopper(server: Server, x: number, allowed: string) {
  await server.execute(`setblock ${x} -42 12 minecraft:chest`);
  await server.execute(`setblock ${x} -41 12 minecraft:hopper[facing=down]`);
  expectContains(await server.execute(`cpptest filter ${x} -41 12 allow minecraft:${allowed}`), 'indexed=true');
}

async function expectDelivery(server: Server, x: number, item: string, count: number) {
  const sink = await expectWithinTicks(server, () => server.execute(`cpptest items ${x} -42 12`), `0:minecraft:${item}[]x${count}`, 50);
  if (sink.includes(' ; ')) throw new Error(`unexpected extra items in sink: ${sink}`);
}

async function expectNoTransfer(server: Server, x: number) {
  await waitTicks(server, 50);
  expectContains(await server.execute(`cpptest items ${x} -41 12`), 'empty');
  expectContains(await server.execute(`cpptest items ${x} -42 12`), 'empty');
}

test('a filtered hopper pulls only the allowed item behind a rejected slot', async ({ server }) => {
  await filteredHopper(server, 16, 'stone');
  await server.execute(`setblock 16 -40 12 minecraft:chest${MIXED}`);
  await expectDelivery(server, 16, 'stone', 2);
  expectContains(await server.execute('cpptest items 16 -40 12'), '0:minecraft:dirt[]x3');
});

test('a hopper pushing into a filtered hopper skips its rejected first slot', async ({ server }) => {
  await filteredHopper(server, 18, 'stone');
  await server.execute(`setblock 17 -41 12 minecraft:hopper[facing=east]${MIXED}`);
  await expectDelivery(server, 18, 'stone', 2);
  expectContains(await server.execute('cpptest items 17 -41 12'), '0:minecraft:dirt[]x3');
});

test('skipping a rejected item respects a locked chest', async ({ server }) => {
  await filteredHopper(server, 20, 'stone');
  expectContains(await server.execute('cpptest lock 20 -40 12'), 'cpptest lock ok');
  await server.execute(`setblock 20 -40 12 minecraft:chest${MIXED}`);
  await expectNoTransfer(server, 20);
  expectContains(await server.execute('cpptest items 20 -40 12'), '1:minecraft:stone[]x2');
});

test('a filtered hopper skips a rejected slot in the shared ChestLink inventory', async ({ server }) => {
  await filteredHopper(server, 22, 'stone');
  await server.execute('setblock 22 -40 12 minecraft:chest');
  expectContains(await server.execute('cpptest link chestlink E2EOwner filtered 22 -40 12'), 'cpptest link ok');
  await server.execute(`setblock 24 -40 12 minecraft:chest${MIXED}`);
  expectContains(await server.execute('cpptest link chestlink E2EOwner filtered 24 -40 12'), 'cpptest link ok');
  await expectDelivery(server, 22, 'stone', 2);
  expectContains(await server.execute('cpptest group chestlink E2EOwner filtered'), 'items={DIRT=3}');
});

for (const [index, machine] of ['furnace', 'blast_furnace', 'smoker'].entries()) {
  test(`a filtered hopper leaves ${machine} input and fuel in place`, async ({ server }) => {
    const x = index * 2;
    await filteredHopper(server, x, 'coal');
    const data = '{Items:[{Slot:0b,id:"minecraft:coal",count:3},{Slot:1b,id:"minecraft:coal",count:5},{Slot:2b,id:"minecraft:glass",count:5}]}';
    await server.execute(`setblock ${x} -40 12 minecraft:${machine}${data}`);
    await expectNoTransfer(server, x);
    const source = await server.execute(`cpptest items ${x} -40 12`);
    expectContains(source, '0:minecraft:coal[]x3');
    expectContains(source, '1:minecraft:coal[]x5');
  });
}

for (const [index, bucket] of ['bucket', 'water_bucket'].entries()) {
  test(`a filtered hopper can drain a returned furnace ${bucket}`, async ({ server }) => {
    const x = 6 + index * 2;
    await filteredHopper(server, x, bucket);
    const data = `{Items:[{Slot:1b,id:"minecraft:${bucket}",count:1},{Slot:2b,id:"minecraft:glass",count:5}]}`;
    await server.execute(`setblock ${x} -40 12 minecraft:furnace${data}`);
    await expectDelivery(server, x, bucket, 1);
    expectContains(await server.execute(`cpptest items ${x} -40 12`), 'items 2:minecraft:glass[]x5');
  });
}

for (const [index, item] of ['blaze_powder', 'nether_wart'].entries()) {
  test(`a filtered hopper leaves brewing ${item} inside the stand`, async ({ server }) => {
    const x = 10 + index * 2;
    await filteredHopper(server, x, item);
    const data = '{Fuel:20b,Items:[{Slot:0b,id:"minecraft:potion",count:1},{Slot:3b,id:"minecraft:nether_wart",count:3},{Slot:4b,id:"minecraft:blaze_powder",count:5}]}';
    await server.execute(`setblock ${x} -40 12 minecraft:brewing_stand${data}`);
    await expectNoTransfer(server, x);
    const source = await server.execute(`cpptest items ${x} -40 12`);
    expectContains(source, '3:minecraft:nether_wart[]x3');
    expectContains(source, '4:minecraft:blaze_powder[]x5');
  });
}

test('a filtered hopper can drain a returned brewing bottle', async ({ server }) => {
  await filteredHopper(server, 14, 'glass_bottle');
  const data = '{Fuel:20b,Items:[{Slot:0b,id:"minecraft:potion",count:1},{Slot:3b,id:"minecraft:glass_bottle",count:1}]}';
  await server.execute(`setblock 14 -40 12 minecraft:brewing_stand${data}`);
  await expectDelivery(server, 14, 'glass_bottle', 1);
  const source = await server.execute('cpptest items 14 -40 12');
  expectContains(source, '0:minecraft:potion');
  if (source.includes('minecraft:glass_bottle')) throw new Error(`bottle was left behind: ${source}`);
});
