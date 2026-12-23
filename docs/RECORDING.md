# Run recorder (client mod, gathering runs)

While a gathering run (`/mcbc gather`) goes on in singleplayer, the client mod writes what happened tick by tick, so a
replay viewer can play it back: blocks breaking and going down at the tick they did, the player each tick, inventory,
health, air, and what the bot thought it was doing. Code: `adapter/client/src/mcbc/record/`, mixins `RecChunkMixin`
(every change of a loaded cell on the integrated server) and `RecGameModeMixin` (which changes the player's own clicks
made).

## Turning it on and off
On by default. Settings (Java system property, or environment variable):

| property | env | default | |
|---|---|---|---|
| `mcbc.record` | `MCBC_RECORD` | `on` | `off`/`0`/`false` turns it off |
| `mcbc.record.dir` | `MCBC_RECORD_DIR` | `<game dir>/mcb-recordings` | where recordings go |
| `mcbc.record.name` | `MCBC_RECORD_NAME` | `HHmmss-<schematic>` | the run's folder name |
| `mcbc.record.radius` | `MCBC_RECORD_RADIUS` | `64` | block changes farther (horizontally) from the player are left out |

One folder per run under one folder per day: `<dir>/<yyyy-mm-dd>/<name>/rec.tsv.gz`, so old recordings go by deleting
day folders. A recording opens when a run starts and closes 10 s after it ends, when the world closes, or when the JVM
exits. A second run in the same world session while one is open is an event in the same file. Multiplayer is not
recorded (block changes come from the integrated server).

## File
gzip, flushed about once a second (sync flush), so a run that ends in a kill or crash keeps all but its last ~1-2 s;
read such a file with zlib (`zlib.decompressobj(31)`), which returns everything up to the last flush, instead of
`gzip.open`, which raises on the missing trailer. A file that ends with an `end` event is complete.

UTF-8 text, one row per line, tab-separated, first field = row type. Ticks are integrated-server ticks
(`MinecraftServer.getTickCount()`); client-side rows carry the last server tick that had ended. Replay time 0 = the
first `gather_start` event.

| row | fields | |
|---|---|---|
| `H` | JSON | first line: `format` `"mcbrec"`, `version` 1, `created`, `wall_ms`, `tick0`, `mc`, `mod`, `run` (schematic), `origin` [x,y,z], `size` [sx,sy,sz], `seed`, `radius`, `goal` {item: count} |
| `P` | tick x y z yaw pitch flags hp food air held | the player (server side), written when any field changed. Feet position, 3 decimals; yaw in Minecraft degrees wrapped to ±180 (0 = +z); flags bit 0 on ground, 1 sneaking, 2 sprinting, 3 climbing, 4 in water, 5 under water, 6 breaking a block (client), 7 dead, 8 swimming, 9 in lava; hp 1 decimal; food 0-20; air 0-300; held = main-hand item id without `minecraft:` |
| `B` | tick x y z state prev cause [dimension] | a cell changed. States in command syntax (`minecraft:oak_log[axis=y]`). Cause: `bot_break` (the cell the player broke), `bot_place` (a replaceable cell got a block from the player's use click), `bot_use` (the clicked block changed in place), `bot_side` (any other cell those clicks changed), `fluid`, `fall_start`, `fall_land`, `collapse` (became air without the player: leaves decaying, plants popping off), `env` (anything else, including leaf `distance` updates). The dimension column is present only outside the overworld |
| `I` | tick item:n item:n ... | the whole inventory summed per item, on change (checked every 5 ticks) |
| `E` | tick kind text | `gather_start`, `state`, `phase`, `round` (the gather run's state machine), `mcbc` (every line of the mod's own event log, incl. the gather log and the builder's messages), `chat`, `bari_goal` (Baritone's goal; a composite goal as its count and nearest two), `bari_path` (`pathing`/`idle`), `bari_proc` (the Baritone process in control), `skip` (builder skip reason + count added), `hurt` (hp before -> after, damage type), `death` (death message), `respawn`, `end` (why it closed, row counts, ms the recorder spent) |
| `W` | tick wall_ms | every 100 ticks, to map ticks to wall time |
