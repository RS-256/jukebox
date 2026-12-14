# Jukebox

Records the sounds of a server, tick by tick, so they can later be exported as audio without any lag.

## Recording

```
/jukebox record start [<name>]
/jukebox record stop
/jukebox record cancel
/jukebox record status
```

All `/jukebox` commands need permission level 2.

- `start` begins a recording. Without a name it is called `<world>_<yyyyMMdd-HHmmss>`.
  Names with spaces need quotes: `/jukebox record start "my take"`.
- `stop` saves it as `<world>/jukebox/discs/<name>.disc`. Stopping the server saves it too.
- `cancel` throws it away.

While recording, the file is written to `<world>/jukebox/discs/.<name>.recording/`.
If the server crashes, that folder is left as it is and is not recovered automatically.

### What is recorded

- **Sounds played by the world** (blocks, entities, note blocks, ...), with their raw position, volume, pitch
  and random seed. They are recorded even when no player is in range.
- **Sounds sent to players directly** (`/playsound`, raid horns, other mods), once per sound,
  with the receiving players. `/playsound` keeps its raw position, volume and `minVolume`.
- **`/stopsound`**, in order with the sounds around it.
- **Tick rate changes** (`/tick rate`, `freeze`, `step`, `sprint`). Time is counted in game ticks, so lag and
  sprinting do not change the timing, and frozen ticks are skipped.
- **Listener poses**: the eye position and facing of each listener, written only when they move or turn.

## Listeners

A listener is the point of view a recording can later be heard from.
The sounds are recorded the same with or without listeners; listeners only add a track of poses.

```
/jukebox listener add <id> player <target> [<scope>]
/jukebox listener add <id> pos <pos> [<rotation> [<dimension>]] [<scope>]
/jukebox listener remove <id>
/jukebox listener enable <id>
/jukebox listener disable <id>
/jukebox listener move <id> <pos> [<rotation>]
/jukebox listener scope <id> <scope>
/jukebox listener list [merged|<scope>]
/jukebox listener info <id>
```

- `player` follows a player, across dimensions. When the player leaves, this is recorded once,
  and the track goes on when they come back.
- `pos` stays at a fixed point. The rotation defaults to `0 0` and the dimension to yours.
  Pitch is clamped to -90..90. `move` changes the point of a `pos` listener.
- Ids use `a-z`, `0-9`, `_`, `.` and `-`, up to 64 characters. `camera` is reserved.
- The player who runs `/jukebox record start` is added as a listener, with an id made from their name,
  unless a listener already follows them. Started from the console or a command block without listeners,
  the recording goes on with a warning.
- Listeners can be changed during a recording.

### Scopes

A listener is in one of three scopes. When several have the same id, the one furthest down this table is used.

| Scope    | Kept in                             | Lasts                                                           |
|----------|-------------------------------------|-----------------------------------------------------------------|
| `global` | `config/jukebox/jukebox.json`       | until removed, in every world                                   |
| `local`  | `config/jukebox/world/<world>.json` | until removed, in this world                                    |
| `flash`  | memory only                         | until the next recording ends, whether it is saved or cancelled |

- `add` without a scope adds to `flash`, and so does starting a recording.
- `remove`, `enable`, `disable` and `move` change the listener in use, and its file if it has one.
  Once it is removed, one with the same id in a scope above it in the table is used again.
- `scope` moves the listener in use to another scope, replacing one with the same id there.
- `list` shows the listeners in use. `list <scope>` shows everything in that scope.

## Discs

```
/jukebox disc list
/jukebox disc info <disc>
/jukebox disc delete <disc>
/jukebox disc convert <disc> json
/jukebox disc convert <disc> disc
```

- `convert <disc> json` writes `<name>.disc.json`, an uncompressed copy for reading and debugging.
  `convert <disc> disc` packs a `.disc.json` back into a `.disc`. The source is kept,
  and an existing file is never overwritten.
- `delete` removes only `.disc` files. Remove `.disc.json` files by hand.

A `.disc` is a ZIP of two JSON files, `header.json` and `ticks.json`, so it can be read without the mod:

```
unzip -p my_take.disc ticks.json
```

`ticks.json` holds one tick per line.

## Exporting

```
/cjukebox disc export <disc> [<option> ...]
```

`/cjukebox` runs on your own client, so exporting needs the mod there.
The disc is played through the game's own sound engine, but into a WAV file instead of the speakers,
so the file sounds like what the listener would have heard: your sound settings, Directional Audio
and mods that change how sounds play all apply.

- Discs are looked up in `.minecraft/jukebox/discs/` and, in singleplayer, in the open world's
  `jukebox/discs/`. To export a recording from a server, copy its `.disc` into `.minecraft/jukebox/discs/`.
- The file is written to `.minecraft/jukebox/exports/`. An existing file is never overwritten.
- These folders and the defaults of the options below can be changed, see [Config](#config).
- The export runs a little every tick, so the game keeps going. Progress is shown above the hotbar
  and the result in the chat. The game makes no sound until it ends. Only one export runs at a time,
  and closing the game stops it and deletes the unfinished file.
- With the same disc, options, sound settings and mods, the file comes out the same, byte for byte.

### Options

Options come in any order, the last one of a kind wins.

```
/cjukebox disc export my_take listener stage rate 44100 format i16
/cjukebox disc export my_take volume music 0 volume record 1 out my_take_records
```

| Option                       | Values                           | Default                                                   |
|------------------------------|----------------------------------|-----------------------------------------------------------|
| `listener <id>`              | a listener of the disc           | the one that followed you, else the first one of the disc |
| `rate <hz>`                  | 8000 ~ 192000 `integer`          | 48000                                                     |
| `format <format>`            | `f32`, `i32`, `i24`, `i16`, `u8` | `f32`                                                     |
| `channels <channels>`        | `mono`, `stereo`                 | `stereo`                                                  |
| `volume <category> <volume>` | 0.0 ~ 1.0 `float`                | your sound settings                                       |
| `tail <ms>`                  | 0 ~ 600000 `integer`             | 10000                                                     |
| `range-filter <bool>`        | `boolean`; `true` or `false`     | `true`                                                    |
| `out <name>`                 | a file name as `string`          | `<disc>_<listener>`                                       |

- `listener`: the ids are suggested from the disc. Discs from 0.1.0 do not list them, so type the id;
  without one, the first listener with a pose is used. Sounds sent only to some players are heard by a
  `player` listener among them, and never by a `pos` listener. Discs from 0.1.0 do not tell which kind a
  listener is, so there every listener hears them.
- `volume`: the categories are those of the sound settings: `master`, `music`, `record`, `weather`, `block`,
  `hostile`, `neutral`, `player`, `ambient`, `voice` and `ui`. `master` scales the others, as in the game.
  The settings are read when the export starts; moving a slider during an export does not change it.
- `tail`: after the last tick, the export goes on while something still plays, but no longer than this.
- `range-filter`: with `true`, only what reached the listener in the game is played: sounds within their range
  and in the same dimension, and `/playsound` out of range moved next to the listener at its `minVolume`.
  With `false`, every sound is played where it was recorded, except those sent only to other players.
  Far sounds still fade with distance.
- `out`: `.wav` is added when missing. Folders are not allowed.

## Config

Settings are JSON files in `config/jukebox/`, all with the same keys. A `local` file only needs the keys it changes:
a key that is left out takes its value from `jukebox.json`, and one left out there has its default.

| File                    | Scope    | Used for                                                                |
|-------------------------|----------|-------------------------------------------------------------------------|
| `jukebox.json`          | `global` | everything; written with the defaults when the game starts without it   |
| `world/<world>.json`    | `local`  | recording in that world, and exporting while playing it in singleplayer |
| `server/<address>.json` | `local`  | exporting while connected to that server                                |

`<world>` is the name of the save folder, or `level-name` on a dedicated server. `<address>` is the address in your
server list in lower case. If it has characters other than `a-z`, `0-9`, `.`, `_` and `-`, such as the `:` before a
port, they become `_` and a short hash is added: `play.example.com:25565` is `play.example.com_25565-55c60581.json`.
`/cjukebox config save local` makes the file with the right name.

```json
{
  "version": 1,
  "recording": {
    "listenerUpdate": { "minMove": 0.01, "minAngle": 0.1 },
    "listeners": {
      "stage": { "type": "pos", "dimension": "minecraft:overworld", "pos": [0.5, 65.0, 0.5], "rot": [0.0, 0.0] },
      "me": { "type": "player", "uuid": "00000000-0000-0000-0000-000000000000", "enabled": false }
    }
  },
  "export": {
    "sampleRate": 48000,
    "format": "f32",
    "channels": "stereo",
    "volumes": { "music": 0.0 },
    "applyRangeFilter": true,
    "tailMaxMs": 10000,
    "outputDir": "jukebox/exports"
  },
  "storage": {
    "discDir": "jukebox/discs",
    "codec": "deflate"
  }
}
```

| Key                                 | Values                                 | Default           |
|-------------------------------------|----------------------------------------|-------------------|
| `recording.listenerUpdate.minMove`  | blocks, 0 or more                      | `0.01`            |
| `recording.listenerUpdate.minAngle` | degrees, 0 ~ 360                       | `0.1`             |
| `recording.listeners`               | listeners by id                        | none              |
| `export.sampleRate`                 | as the option `rate`                   | `48000`           |
| `export.format`                     | as the option `format`                 | `f32`             |
| `export.channels`                   | as the option `channels`               | `stereo`          |
| `export.volumes`                    | `null`, or 0.0 ~ 1.0 by category       | `null`            |
| `export.applyRangeFilter`           | as the option `range-filter`           | `true`            |
| `export.tailMaxMs`                  | as the option `tail`                   | `10000`           |
| `export.outputDir`                  | a folder, from `.minecraft`            | `jukebox/exports` |
| `storage.discDir`                   | a folder, from the world               | `jukebox/discs`   |
| `storage.codec`                     | `deflate`, or `raw` for no compression | `deflate`         |

- `recording.listenerUpdate`: how far a listener moves or turns before its pose is recorded again.
- `recording.listeners`: the `global` and `local` [listeners](#scopes). `rot` is `[yaw, pitch]` and may be left out.
  Unlike the other keys, those of `jukebox.json` and the world file are used together. Server files have no use for them.
- `export.volumes`: the categories listed replace your sound settings, the others keep them. `null` keeps them all.
  The object counts as one value, so one in a `local` file replaces the whole one in `jukebox.json`.
- `storage.discDir`: for exporting, discs are looked up in this folder of `.minecraft` too.
- Folders can also be absolute paths.
- Options given to `/cjukebox disc export` win over the config.
- Wrong values and unknown keys are ignored with a warning in the log. A file that is not valid JSON is ignored as
  a whole and left as it is. Comments are allowed, but are lost when a command writes the file.

### Commands

```
/jukebox config show [merged|<scope>]
/jukebox config get <key>
/jukebox config set [<scope>] <key> <value>
/jukebox config reset [<scope>] <key>
/jukebox config save <global|local>
/jukebox config reload
```

`/jukebox config` is for the server, so for recording. `/cjukebox config` has the same commands for your client,
so for exporting. On a dedicated server, set the `export` keys with `/cjukebox config`.

- `set` without a scope sets a `flash` value. It wins over the files, is kept in memory only, and is dropped when the
  next recording (`/jukebox`) or export (`/cjukebox`) ends. One set while that is running is kept for the one after.
- `set export.volumes.<category> <volume>` sets a single category.
- `save` moves the `flash` values into a file, to keep what you tried out.
- `reset` removes a key from a scope, `flash` without one, so the value under it is used again.
- `show` lists the values in use and the scope each comes from. `show <scope>` lists what that scope sets.
- `reload` reads the files again after editing them by hand. Starting a world or a server does so too,
  and joining a server reads its `server/<address>.json` again.

```
/cjukebox config set export.format i16
/cjukebox config set global export.volumes.music 0
/jukebox config set local storage.codec raw
```

## feature works

```
[x] client cli export
[ ] client gui export
[x] configurable export setting
[ ] recovering
[ ] client record
[ ] client-only sound recording
[ ] server cli export
```

## Build

```
./gradlew :1.21.11:build
```

The jar is written to `versions/1.21.11/build/libs/`.

## License

MIT
