# Gathering: from an empty inventory to the build (0.8.0, needs Baritone)

`/mcbc gather <name> [x y z]` gets what a schematic needs and then builds it, starting from whatever you carry
(nothing is fine). The first call is a dry run: it lists what it will get, the first steps of its plan, and, item by
item, anything it **can't get yet**. The same call within 60 s starts it.

- **What it can get (v1):** what comes from overworld blocks with up to stone tools and a furnace: logs of every
  wood, dirt, sand, red sand, gravel, clay, stone (as cobblestone), deepslate, granite, diorite, andesite, tuff,
  sandstone, coal, iron and copper ore, and everything the game's own recipes make from those at a crafting table or
  in a furnace (planks, sticks, doors, fences, slabs, stairs, glass, smooth stone, stone bricks, torches, iron ...).
- **What it can't:** anything needing mobs (string, so wool and scaffolding; slime, gunpowder, bone ...), the nether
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

## Your base's storage first (0.9.0)

Run `/mcbc gather` in your base. It uses what your chests already hold before it crafts anything, and crafts before
it gathers from the world.

- **First call: it looks.** It walks to every chest, trapped chest, barrel and placed shulker box within 48 blocks
  (a double chest counts once), opens it and notes what is inside. It breaks and places nothing on the way. A
  container it can't reach without digging, or that won't open, is skipped and named. Then the plan comes in the
  chat: what it takes from which container, and what it still gathers or makes. The same call within 60 s starts.
- **Only what the plan needs.** It takes exact counts, also as crafting ingredients, tools, fuel or a crafting table.
  Nothing else in your containers is touched, and nothing you carry is put away.
- **Far sites and big loads.** It carries the load to the build site. If it doesn't all fit in one inventory, it
  first gets a chest or two (from storage, or crafted), puts them by the build site as supply containers, and
  makes as many trips as it needs. The build then fetches from them as usual. The chests stay registered after the
  build (`/mcbc supply list`).
- **Your base is left alone.** The base is the containers' area plus 24 blocks around it, at every height. In there
  nothing is broken, and nothing is placed except next to the build box under open sky (its crafting table, furnace
  and chests). It never uses a furnace of yours. Baritone is told to leave the base's blocks of the kind it mines
  alone; if it still goes for one, the client refuses the break, and it moves further out.
- **What you carry stays yours.** Items you carry that the build doesn't use are never put in a chest, also not by
  the build when it restocks.
- **Supply containers** count too: their stock of the build's own blocks is left for the build to fetch, and the rest
  can be taken like any base container.
- `/mcbc base <blocks>` sets the radius (0 = off, as 0.8.0: only what you carry). `baseRadius` and `baseMargin` in
  `config/mcb-client.properties` keep it.

## The Nether (new, only when you ask for it)

No gathering run goes there by itself. `/mcbc stop` or any movement key ends these; what is missing of the kit it gets first.

- `/mcbc nether portal`: builds and lights a portal near you, goes through and comes straight back.
- `/mcbc nether secure`: closes the portal on the Nether side in with blast-proof blocks. `/mcbc nether return` does that and
  comes home.
- `/mcbc nether gather <item> <count>`: gets something near the portal out there, then comes home.
- `/mcbc nether blazes [rods]`: builds a room round the live blaze spawner next to you and fights from it for blaze rods.

## Off unless you switch them on

Java settings (JVM arguments) for things that are new and little tested:

| setting | what |
|---|---|
| `-Dmcbc.webs=on` | cobwebs from old mineshafts, the web itself with shears and string with a stone sword or better. The plan holds an iron pickaxe for the way; in singleplayer the webs are looked up in the nearest 600 chunks, those under water left out. Cave spiders are not reckoned with: for peaceful worlds |
| `-Dmcbc.obsidian=true` | makes obsidian for a build on a lava pool |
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
