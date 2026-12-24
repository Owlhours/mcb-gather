# Run recorder (client mod, gathering runs)

When switched on (it is off by default), while a gathering run (`/mcbc gather`) goes on in singleplayer, the client mod
writes what happened tick by tick, so a replay viewer can play it back: blocks breaking and going down at the tick they
did, the player each tick, inventory, health, air, and what the bot thought it was doing. Code:
`adapter/client/src/mcbc/record/`, mixins `RecChunkMixin` (every change of a loaded cell on the integrated server) and
`RecGameModeMixin` (which changes the player's own clicks made).

## Turning it on and off
Off by default: nothing is written unless it is switched on, in any of these ways:
- the line `record=on` in `config/mcb-client.properties` (read at start and by `/mcbc reload`; no JVM argument needed);
- the JVM argument `-Dmcbc.record=on`, or the environment variable `MCBC_RECORD=on`. When one of these is given it beats
  the file.

A test harness that reads recordings has to switch it on. Settings (Java system property, or environment variable):

| property | env | default | |
|---|---|---|---|
| `mcbc.record` | `MCBC_RECORD` | the file's `record`, itself `off` | `on`/`1`/`true`/`yes` turns it on, anything else turns it off |
| `mcbc.record.dir` | `MCBC_RECORD_DIR` | `<game dir>/mcb-recordings` | where recordings go |
| `mcbc.record.name` | `MCBC_RECORD_NAME` | `HHmmss-<schematic>` | the run's folder name |
| `mcbc.record.radius` | `MCBC_RECORD_RADIUS` | `64` | block changes farther (horizontally) from the player are left out |

One folder per run under one folder per day: `<dir>/<yyyy-mm-dd>/<name>/rec.tsv.gz`, so old recordings go by deleting
day folders. A recording opens when a run starts and closes 10 s after it ends, when the world closes, or when the JVM
exits. A second run in the same world session while one is open is an event in the same file. Multiplayer is not
recorded (block changes come from the integrated server).

## The world seed
The seed is not in a recording: the header has no `seed` field, and a number after the word `seed` in an event row is
written as `seed <hidden>`. A viewer that rebuilds the terrain from the seed has to be given it some other way (the world
it was recorded in). The same goes for `logs/mcb-client.log` and the mod's own lines in `logs/latest.log`, and the
`/mcbc seed` reply does not show the number (the game copies chat lines into `latest.log`). Not covered, being written by
the game or Fabric and not by this mod: `command_history.txt` keeps what you type (a number given to
`/mcbc seed <number>` stays there), Fabric API logs a mistyped client command with its text, and the game's own `/seed`
reply is logged as any chat line is.

## Other players
A singleplayer world opened to LAN can have other players in it. No row names them: chat rows keep only the mod's and
Baritone's lines (not what players say, nor the server's join, death and advancement lines), and the name of any other
player seen in the world is written as `<player>` in event rows (a death message, Baritone following someone). The
mod's own log lines name no other player either: the builder's safety stop says `another player N blocks away`. What the
game itself writes to `latest.log` (chat, joins and leaves) is not touched.

## File
gzip, flushed about once a second (sync flush), so a run that ends in a kill or crash keeps all but its last ~1-2 s;
read such a file with zlib (`zlib.decompressobj(31)`), which returns everything up to the last flush, instead of
`gzip.open`, which raises on the missing trailer. A file that ends with an `end` event is complete.

UTF-8 text, one row per line, tab-separated, first field = row type. Ticks are integrated-server ticks
(`MinecraftServer.getTickCount()`); client-side rows carry the last server tick that had ended. Replay time 0 = the
first `gather_start` event.

| row | fields | |
|---|---|---|
| `H` | JSON | first line: `format` `"mcbrec"`, `version` 1, `created`, `wall_ms`, `tick0`, `mc`, `mod`, `run` (schematic), `origin` [x,y,z], `size` [sx,sy,sz], `radius`, `goal` {item: count} |
| `P` | tick x y z yaw pitch flags hp food air held | the player (server side), written when any field changed. Feet position, 3 decimals; yaw in Minecraft degrees wrapped to ±180 (0 = +z); flags bit 0 on ground, 1 sneaking, 2 sprinting, 3 climbing, 4 in water, 5 under water, 6 breaking a block (client), 7 dead, 8 swimming, 9 in lava; hp 1 decimal; food 0-20; air 0-300; held = main-hand item id without `minecraft:` |
| `B` | tick x y z state prev cause [dimension] | a cell changed. States in command syntax (`minecraft:oak_log[axis=y]`). Cause: `bot_break` (the cell the player broke), `bot_place` (a replaceable cell got a block from the player's use click), `bot_use` (the clicked block changed in place), `bot_side` (any other cell those clicks changed), `fluid`, `fall_start`, `fall_land`, `collapse` (became air without the player: leaves decaying, plants popping off), `env` (anything else, including leaf `distance` updates). The dimension column is present only outside the overworld |
| `I` | tick item:n item:n ... | the whole inventory summed per item, on change (checked every 5 ticks) |
| `E` | tick kind text | `gather_start`, `state`, `phase`, `round` (the gather run's state machine), `mcbc` (every line of the mod's own event log, incl. the gather log and the builder's messages), `chat` (the mod's `[MCB]` lines and Baritone's `[Baritone]` lines only), `bari_goal` (Baritone's goal; a composite goal as its count and nearest two), `bari_path` (`pathing`/`idle`), `bari_proc` (the Baritone process in control), `skip` (builder skip reason + count added), `hurt` (hp before -> after, damage type), `death` (death message), `respawn`, `end` (why it closed, row counts, ms the recorder spent) |
| `W` | tick wall_ms | every 100 ticks, to map ticks to wall time |
