# MCB Gather

**A Minecraft 26.2 bot that starts with an empty inventory, gets the materials for a schematic itself, and then builds
it.** It chops, mines, crafts and smelts what the build needs in survival, walks back, and hands over to
[MCB Builder](https://github.com/Owlhours/mcb-builder), which does the building.

> **In development. There is no release yet and no download here.** The source code is here, and you can build it
> yourself (see below). The builder is released and works today, with materials you supply:
> [download MCB Builder](https://github.com/Owlhours/mcb-builder/releases/latest).

## How it works

1. **It reads the schematic** and lists what is needed, what it can get, and what it can't get yet.
2. **It plans backwards from the game's own recipes:** which blocks to break, what to craft or smelt, and which tools
   and stations that takes.
3. **It does one step, then plans again** from what is really in the inventory, so anything used up on the way is noticed.
4. **It goes back and builds,** then checks the result against the schematic.

It plays through your own character. Walking and mining use [Baritone](https://github.com/cabaletta/baritone) for now;
a walker and a miner of its own are being developed.

## Where it stands (December 2026)

| | |
|---|---|
| **Works in tests** | Small builds of 4 to 238 blocks, from an empty inventory: 139 of 148 runs finished correctly |
| **Can get** | Wood, dirt, sand, gravel, clay, stone and its variants, coal, iron, copper, and what can be crafted or smelted from them; newer and less tried: white wool from sheep, concrete, cobwebs, hay, obsidian and trips to the Nether |
| **Being worked on** | Bigger builds (the first target is 5,000 blocks within 24 hours), grass blocks, farms, monsters |
| **Not yet** | Most materials from mobs or the End, and most from the Nether; multiplayer servers |

About those numbers: the runs were made in real Minecraft, in singleplayer on peaceful, on ten small test builds in
worlds that were also used during development. Expect it to do worse in worlds it has never seen; that test comes next.
Most schematics people share still need at least one material it can't get.

This repository holds only the gathering part. The builder is not copied here: `BUILDER_COMMIT` names one exact commit of
mcb-builder, and `build.sh` puts the two together into one jar. That jar holds the whole client mod, so it replaces
mcb-builder's own client jar; do not install both.

## Build
```
./build.sh          # build/mcb-client-<version>.jar
./build.sh test     # and the checks and tests of both repositories
```
Needs bash, git, curl, unzip, python3 and a JDK 25. For Minecraft 26.2 with Fabric Loader and Fabric API.

## Use
See [client/GATHERING.md](client/GATHERING.md). The run recorder is described in [docs/RECORDING.md](docs/RECORDING.md).

## Working on it
- The folders are laid out as in mcb-builder, and every file here is an extra file. A file with the name of one of the
  builder's stops the build.
- Something the builder has to do differently is a change in mcb-builder: a setting that is off by default, or a hook
  (`mcbc.Hooks`, `mcbc.BuildSetup`, `Nav.ExtraSteps`). Then `BUILDER_COMMIT` moves to that commit.

## When there is a release

It will appear on this repository's releases page. Before that, it has to get through a longer test on the merged code,
including checks that it leaves a player's house and chests alone.

## Licence

MIT, for this project's original work; see [LICENSE](LICENSE). Like the builder, it is written by Claude agents, with a
person setting the goals and making the calls.

NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.
