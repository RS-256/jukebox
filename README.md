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


## feature works

```
[ ] client cli export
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
