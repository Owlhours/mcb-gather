# Gathering: from an empty inventory to the build (needs Baritone)

`/mcbc gather <name> [x y z]` gets what a schematic needs and then builds it, starting from whatever you carry
(nothing is fine). The first call is a dry run: it lists what it will get, the first steps of its plan, and, item by
item, anything it **can't get yet**. The same call within 60 s starts it. `/mcbc gather <name> x y z with <item>`
also comes home with one more item (for instance the shears a sheep pen is harvested with).

- **What it can get (v1):** what comes from overworld blocks with up to stone tools and a furnace: logs of every
  wood, dirt, sand, red sand, gravel, clay, stone (as cobblestone), deepslate, granite, diorite, andesite, tuff,
  sandstone, coal, iron and copper ore, and everything the game's own recipes make from those at a crafting table or
  in a furnace (planks, sticks, doors, fences, slabs, stairs, glass, smooth stone, stone bricks, torches, iron ...).
- **What it can't:** anything that has to be killed or farmed for (string, so scaffolding; slime, gunpowder, bone ...; wool comes from sheared sheep), the nether
  or the end, villagers, farming, or a stonecutter. The plan lists them up front with counts and reasons ("Left out of
  the build: 2 Beacon (needs nether_star (needs mobs))"), together with blocks no player gets in survival (see
  `/mcbc build` in the [README](README.md), step 4). Running the same command again is the yes: it builds the rest, and
  the end names what was not built. As many as can be had are built (the lowest ones), what hangs on a missing block is
  left out with it, and nothing is put in its place. If the list has grown by the time you confirm, it is shown again. The
  result still counts these blocks as missing. `-Dmcbc.gaps=no` (or `MCBC_GAPS=no`) doesn't start while something can't be
  had; `yes` never asks twice.
- **Grass blocks** it can't have are built with dirt where grass spreads onto it by itself; the plan says so, and names
  the cells no grass gets to. `-Dmcbc.grassDirt=off` asks for real grass blocks instead.
- **How:** each round it reads the inventory and plans the cheapest way to everything still missing (mcb.gather in
  `core/`: break a natural block, craft or smelt, with the tools and stations each needs), then does the first
  step: Baritone mines and walks; it crafts in the 2x2 grid or at a crafting table and smelts in a furnace with slot
  clicks, putting down its own table and furnace (and walking back to one within 24 blocks rather than making
  another). Then it plans again, so what got used up on the way is noticed. When nothing is missing it walks back to
  where you stood and starts the build at once (no second dry run). Recipes are read from the game itself, so data
  packs count.
- **Temporary blocks:** it gets 32 dirt (cobblestone if the build uses dirt) for the build's temporary blocks. A
  gathered build does not ask for scaffolding (it needs string).
- **Taking over:** any movement, jump, sneak, click or inventory key, or a screen you open (Esc), pauses it and gives
  you the player; `/mcbc resume` or K carries on, `/mcbc stop` ends it. It says why when it gives up (for example
  "Baritone found no oak_log to mine").
- **Limits:** singleplayer worlds only for now (the recipes come from the game's own server); peaceful or a safe
  area (it does not fight); Baritone mines with its usual x-ray of loaded chunks.

## Your supply chests first

Name the chests it may use (`/mcbc supply here`, `/mcbc supply add`, or a click in Tactical View), then run
`/mcbc gather` near them. It uses what they hold before it crafts anything, and crafts before it gathers from the world.
A chest you named is entirely for the bot: anything in it may be taken, used up or emptied, tools, named items and full
shulker boxes included. It never opens your other ones.

- **First call: it looks.** It walks to every supply container within 48 blocks (a double chest counts once), opens it
  and notes what is inside. In singleplayer it also looks in natural chests nobody has opened yet (villages, dungeons).
  The others are counted in the plan ("Left alone: 7 other containers here"). It breaks and places nothing on the way. A
  container it can't reach without digging, or that won't open, is skipped and named. Then the plan comes in the
  chat: what it takes from which container, and what it still gathers or makes. The same call within 60 s starts.
- **Only what the plan needs.** It takes exact counts, also as crafting ingredients, tools, fuel or a crafting table.
  Nothing else in your containers is touched, and nothing you carry is put away.
- **Far sites and big loads.** It carries the load to the build site. If it doesn't all fit in one inventory, it
  first gets a chest or two (from storage, or crafted), puts them by the build site as supply containers, and
  makes as many trips as it needs. The build then fetches from them as usual. The chests stay registered after the
  build (`/mcbc supply list`), until you leave the world.
- **Any height, any distance.** A supply container the build can't fetch from (too high, too low, no way to it from the
  site) is no reason to refuse any more: the bot takes what it needs out of it and carries it to the site.
- **Your base is left alone.** The base is the area of all containers there, named or not (natural ones apart), plus 24 blocks around it. In there
  nothing is broken, and nothing is placed except next to the build box under open sky (its crafting table, furnace
  and chests). It never uses a furnace of yours. Baritone is told to leave the base's blocks of the kind it mines
  alone; if it still goes for one, the client refuses the break, and it moves further out.
- **What you carry stays yours.** Items you carry that the build doesn't use are never put in a chest, also not by
  the build when it restocks.
- **Supply containers by the site**: their stock of the build's own blocks is left for the build to fetch, and the rest
  is taken for crafting.
- `-Dmcbc.takeFrom=all` (or `MCBC_TAKE_FROM=all`) takes from every container within the radius.
- `/mcbc base <blocks>` sets the radius (0 = off: only what you carry). `baseRadius` and `baseMargin` in
  `config/mcb-client.properties` keep it.

`/mcbc gather <name> x y z with shears` also comes home with one more item (here the shears a sheep pen is harvested with).

## Farms: sugar cane

- `/mcbc farm add <name> cane x1 y1 z1 x2 y2 z2` names the box of a sugar cane farm you built (at most 64 x 16 high x
  64). `/mcbc farm list`, `/mcbc farm remove <name>`. Kept per world or server and dimension, in
  `config/mcb-client-farms.properties`.
- **A farm is left alone.** Gathering breaks and places nothing in its box, 2 blocks round it, 3 below and 1 above
  (the sand, the water and what holds them), as in your base. A gather whose build box reaches into that is refused.
  `/mcbc build` is not held back by it.
- `/mcbc farm harvest <name>` walks there, breaks every cane that stands on a cane (never a bottom block), picks up
  the drops, says how many came in and stops. On the way it breaks and places nothing at all, so there has to be a
  way to walk. Your keys, K, `/mcbc pause`, `resume` and `stop` work as for gathering. It does not watch for mobs.

## Farms: automatic ones (iron, mobs ...)

- `/mcbc farm add <name> chest x1 y1 z1 x2 y2 z2` names the box of a farm that fills chests by itself.
- `/mcbc farm harvest <name>` walks to each chest, barrel and shulker box in the box, takes everything and says what came. It breaks and
  places nothing.

## Farms: trees

- `/mcbc farm add <name> trees x1 y1 z1 x2 y2 z2` names the box of planted trees (with their crowns).
- `/mcbc farm harvest <name>` fells every log in the box it can reach (small trees; it builds nothing to climb on), picks up what drops
  and plants a sapling where a trunk stood, if it has one. An axe in the selected hotbar slot speeds it up.

A harvest walks with the mod's own walker, switched on for the harvest only.

## Farms: cobblestone generator

- `/mcbc farm add <name> cobble x1 y1 z1 x2 y2 z2` names the cell(s) where the cobblestone (or stone) forms, not the lava or water.
- `/mcbc farm harvest <name>` with a pickaxe in the hotbar breaks what forms there until 64 more are in the inventory. It does not check
  for lava nearby here: your generator has to be one you can stand at.

## Farms: sheep

- `/mcbc farm add <name> sheep x1 y1 z1 x2 y2 z2` names the box of a sheep pen; no block of it or round it is broken or placed.
- `/mcbc farm harvest <name>` with shears anywhere in your inventory, **standing inside the pen** (it opens no gate yet): each grown sheep that
  has its wool is shorn once (never hit), the wool picked up, and it says how much came in.
## The Nether

A build that needs what only the Nether has makes the trip itself and says so before it goes (peaceful worlds only;
`-Dmcbc.netherTrips=false` turns that off). It also makes obsidian on a lava pool (`-Dmcbc.obsidian=false` turns that
off). These commands do one part of it by hand. `/mcbc stop` or any movement key ends these; what is missing of the kit it gets first.

- `/mcbc nether portal`: builds and lights a portal near you, goes through and comes straight back.
- `/mcbc nether secure`: closes the portal on the Nether side in with blast-proof blocks. `/mcbc nether return` does that and
  comes home.
- `/mcbc nether gather <item> <count>`: gets something near the portal out there, then comes home.
- `/mcbc nether blazes [rods]`: builds a room round the live blaze spawner next to you and fights from it for blaze rods.

## Settings you can switch off

Java settings (JVM arguments). All of these are on unless set as shown.

| setting | default | what |
|---|---|---|
| `-Dmcbc.bulk` | off | Gather run: a build whose material is over one inventory load is gathered a load at a time into chest caches (or carried shulker boxes), then carried to the site. `auto`: above the size limit; `on`: any size. The caches are written to a ledger, and each is opened and checked before it is used or broken. |
| `-Dmcbc.bulkMinSlots` | 24 | `mcbc.bulk`: the size limit of `auto`, in inventory slots of material. |
| `-Dmcbc.bulkBatchSlots` | 16 | `mcbc.bulk`: slots of the goal gathered before it is put away. |
| `-Dmcbc.bulkFullFree` | 4 | `mcbc.bulk`: a load is put away when the inventory has this few free slots left. |
| `-Dmcbc.bulkSiteR` | 30 | `mcbc.bulk`: within this many blocks of the build site, material goes straight into a chest at the site. |
| `-Dmcbc.bulkShulker` | true | `mcbc.bulk`: `false` leaves carried shulker boxes unused. |
| `-Dmcbc.ledger` | `<game dir>/mcb/gather-ledger.tsv` | `mcbc.bulk`: the ledger file. |
| `-Dmcbc.concrete=off` | on | Gather run (`off` turns it off): makes concrete from powder set in one water cell and mined back with a pickaxe. A colour that cannot be had is left out of the build. |
| `-Dmcbc.webs=off` | on | Gathering: cobwebs from old mineshafts, the web itself with shears and string with a stone sword or better. The plan holds an iron pickaxe for the way; in singleplayer the webs are looked up in the nearest 600 chunks (`TreeScan`), those under water left out. Cave spiders are not reckoned with: for peaceful worlds. |
| `-Dmcbc.hay=off` | on | Gathering: hay bales from villages, by hand; each is crafted into 9 wheat (targets, packed mud, bread). In singleplayer they are looked up around the places within 640 blocks where the seed and the biome allow a village, then in the nearest chunks, 600 in all (`TreeScan`, `mcb.gather.Villages`). |
| `-Dmcbc.carve=off` | on | Gathering: carved pumpkins (and jack o'lanterns from them): a pumpkin is set down outside the base, cut with shears, broken and picked up (`CarveAction`). |
| `-Dmcbc.obsidian=false` | on | Builds: obsidian is made on a lava pool with a water bucket and mined with a diamond pickaxe, the pickaxe and the bucket fetched or made first. `false`: a build with obsidian says it can't get it. A portal's kit makes obsidian either way. |
| `-Dmcbc.netherTrips=false` | on | Builds: what only the Nether has, the run fetches itself: it gets the kit, builds a portal outside the box, gathers over there, comes home and goes on with the build; said in the chat before it starts. Peaceful worlds only. A trip that brings nothing ends the run with the reason. |
| `-Dmcbc.silkTool=off` | on | Gathering: a silk touch tool stays in the bag for blocks that drop something else with it (stone, ores), when another tool or the hand will do, and is no pickaxe to the planner for them: it makes a plain one. For obsidian and the like it still counts. |
| `-Dmcbc.depotMore=off` | on | Chests at the build site for more than one load: when none can be put down from where the bot stands, it walks round the box to another cell (and carries loads if there is none); what the chests can't take is not carried round again, the containers holding it become supply containers and the builder fetches from them. |
| `-Dmcbc.furnaces=N` | 8 | Gathering: a big smelt is shared over up to N furnaces (at most 8). The plan crafts the extra furnaces (8 cobblestone each); they are filled one after another, then emptied. Outside a base they are left standing and used again; in a base one furnace only, as before. |
| `-Dmcbc.fasterTools=off` | on | Gathering: an axe, shovel or better pickaxe is made before a dig when it saves at least 30 s more than it costs. `off`: a tool is made only where the drop needs one. |
| `-Dmcbc.spareTools=off` | on | With `mcbc.fasterTools`: the plan counts what its tools still break and gets the material for those it wears out before the dig, not when the last one breaks. |
| `-Dmcbc.wool=off` | on | Gathering: white wool from wild sheep with shears, other colours dyed from it. Penned, leashed and named sheep are left alone. |
| `-Dmcbc.shears=off` | on | Gathering: leaves with shears (and no tool that would spoil the drop). |
| `-Dmcbc.strip=off` | on | Gathering: stripped logs, wood and bamboo blocks: a carried one is put down, stripped with an axe and taken back. |
| `-Dmcbc.depotGather=off` | on | Gathered materials that do not fit in the bag (4 stacks of the build's blocks or more) are taken to chests by the build site (up to 12) as the bag fills; the build fetches them from there. Includes what depotMore does. |

Still off unless you switch them on:

| setting | what |
|---|---|
| `-Dmcbc.recover=on` | after a failed step it tries other ways on before it gives up (`report`: only says in the log when it seems stuck) |
| `-Dmcbc.tempCount=n` | brings temporary blocks for a build that has n out at once (at least 32 as before) |

## Building it

The build also downloads Meteor's build of Baritone from maven.meteordev.org to compile against, pinned in
`adapter/versions/26.2+gather.env`. It is not packed into the jar.

## Settings

In `config/mcb-client.properties`, next to the builder's:

| key | default | what |
|---|---|---|
| `baseRadius` | 48 | gathering: the containers within this many blocks are the base's storage (0 = off) |
| `baseMargin` | 24 | gathering: the base is the containers' area plus this much around it |
| `record` | off | `on`: record each gathering run under `mcb-recordings/` ([docs](../docs/RECORDING.md)) |

A gathered build never fills the supply containers itself (`autoFill`).

Farmland and dirt paths are made with a hoe or shovel in a gathered build (`MCB_TOOLWORK`, `docs/SWITCHES.md` of the
builder): it asks for the dirt and a tool (a stone one with a spare, unless one is carried or stored).
