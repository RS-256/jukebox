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
/jukebox listener add <id> player <target>
/jukebox listener add <id> pos <pos> [<rotation> [<dimension>]]
/jukebox listener remove <id>
/jukebox listener enable <id>
/jukebox listener disable <id>
/jukebox listener move <id> <pos> [<rotation>]
/jukebox listener list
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
- Listeners can be changed during a recording. They are dropped when the recording ends,
  whether it is saved or cancelled.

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


## feature works

```
[x] client cli export
[ ] client gui export
[ ] configurable export setting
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
