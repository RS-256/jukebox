## v0.3.0 - 2026-12-16

### Added

- `config/jukebox/jukebox.json`: the global config, read when the game starts and written with the defaults if it is missing. A missing key keeps its default; invalid values and unknown keys are reported in the log and ignored. Comments are allowed.
  - `recording.listenerUpdate.minMove` / `minAngle`: how far a listener moves (blocks) or turns (degrees) before its pose is recorded again. Default: `0.01` / `0.1`.
  - `export.sampleRate` / `format` / `channels` / `applyRangeFilter` / `tailMaxMs`: defaults of the export options `rate` / `format` / `channels` / `range-filter` / `tail`.
  - `export.volumes`: category volumes in place of the sound settings, like `{"record": 0.5}`; the `volume` option still wins. `null` uses the sound settings. Default: `null`.
  - `export.outputDir`: where exports are written, relative to `.minecraft`. Default: `jukebox/exports`.
  - `storage.discDir`: where discs are recorded, relative to the world, and also looked up from `.minecraft` for exports. Default: `jukebox/discs`.
  - `storage.codec`: `deflate` or `raw`, for the discs written by recording and `convert`. Default: `deflate`.
- Local configs over the global one, with the same keys; a key left out keeps the global value. Only the `config` and listener commands write them.
  - `config/jukebox/world/<world>.json`: for recording in that world (`<world>` is its save directory name, `level-name` on a dedicated server), read when it starts, and for exporting while playing it in singleplayer.
  - `config/jukebox/server/<address>.json`: for exporting while connected to that server, read on joining. `<address>` is the address in the server list in lower case; when it has characters other than `a-z`, `0-9`, `.`, `_` and `-`, those become `_` and 8 hex digits of its SHA-1 are added, like `play.example.com_25565-55c60581`.
- `recording.listeners` in the global and world configs: listeners by id that stay, like `"stage": {"type": "pos", "dimension": "minecraft:overworld", "pos": [0.5, 65.0, 0.5], "rot": [0.0, 0.0]}` or `"rs256": {"type": "player", "uuid": "<uuid>"}`; `"enabled": false` disables one. They are read when the server starts. With the same id, the world one wins over the global one, and a flash one (added by command without a scope, or the player who starts a recording) wins over both.
- `/jukebox listener add <id> player <target> [global|local|flash]` / `add <id> pos <pos> [<rotation> [<dimension>]] [global|local|flash]`: `global` and `local` write the listener to the global or world config; without a scope it is flash as before.
- `/jukebox listener scope <id> <global|local|flash>`: moves a listener to another scope, replacing one with the same id there.
- `/jukebox listener list [merged|global|local|flash]`: lists the listeners in effect, or those of one scope, with their scope.
- `/jukebox config` and `/cjukebox config`: the config of the server (global, world, flash) and of the client (global, world or server, flash).
  - `set [global|local|flash] <key> <value>`: without a scope the value is flash: kept only until the next recording (server) or export (client) ends. A value set during a recording is kept for the one after. Values that do not fit the key are refused. `export.volumes.<category>` sets one category.
  - `reset [global|local|flash] <key>`: removes the key from that scope, so the one under it is used.
  - `save <global|local>`: moves the flash values into that file.
  - `show [merged|global|local|flash]` / `get <key>`: the values in effect and where they come from, or those of one scope.
  - `reload`: reads the files again.

### Changed

- `/jukebox listener remove` / `enable` / `disable` / `move` act on the listener in effect and write the change to its config. Removing one shows when a listener of a lower scope with the same id takes its place.
- Only flash listeners are dropped when a recording ends.
- The server reads the global and world configs again when it starts; `storage.discDir` is taken when it is needed rather than when the server starts.

## v0.2.0 - 2026-12-05

### Added

- `/cjukebox disc export <disc> [option]`: renders a disc into `.minecraft/jukebox/exports/` as the listener heard it, through the game's own sound engine. Discs are looked up in `.minecraft/jukebox/discs/` and, in singleplayer, in the open world. An existing file is never overwritten. Options come in any order, the last one of a kind wins:
  - `listener <id>`: whose ears to use. Default: your own listener, else the first one of the disc.
  - `rate <hz>`: sample rate, 8000 to 192000. Default: 48000.
  - `format <f32|i32|i24|i16|u8>`: sample format. Default: `f32`.
  - `channels <mono|stereo>`: channel layout. Default: `stereo`.
  - `volume <category> <volume>`: volume of a category, 0.0 to 1.0, in place of the sound settings. Categories: `master`, `music`, `record`, `weather`, `block`, `hostile`, `neutral`, `player`, `ambient`, `voice`, `ui`. Default: the sound settings when the export starts; changing them during an export does not change it.
  - `tail <ms>`: how long to go on at most after the last tick while something still plays, 0 to 600000. Default: 10000.
  - `range-filter <bool>`: whether to apply the game's range and dimension checks, which decide what reaches the listener. `false` plays every sound as recorded, except those sent to other players only. Default: `true`.
  - `out <name>`: file name. Default: `<disc>_<listener>.wav`.
- `header.json` lists the listeners with poses in the recording, and `listener` events of players carry their `eyeHeight`.

## v0.1.0 - 2026-11-09

### Added

- `/jukebox record start [<name>]` / `stop` / `cancel` / `status`: records the server into `<world>/jukebox/discs/<name>.disc`. Tick rate changes (`/tick rate|freeze|step|sprint`) are recorded; frozen ticks are skipped.
- Sounds played by the world (blocks, entities, noteblocks, ...) are recorded with their raw pos, volume, pitch and random seed, even when no player is in range.
- Sounds sent to players directly (`/playsound`, raid horn, other mods) are recorded once per sound with the receiving players as `targets`; `/playsound` keeps its raw position, volume and `minVolume`.
- `/stopsound` is recorded as a `stop` event with its sound, category and receiving players, in order with the sounds around it.
- `/jukebox listener add <id> player <target>` / `add <id> pos <pos> [<rotation>] [<dimension>]` / `remove` / `list` / `info` / `enable` / `disable` / `move`: chooses whose poses are recorded, also during a recording.
- `/jukebox disc list` / `info <disc>` / `delete <disc>` / `convert <disc> <disc|json>`: looks at, deletes and converts recordings. `convert` keeps the source file and never overwrites.
- The player who runs `/jukebox record start` is added as a listener (id from their name), and their eye position and facing are recorded as `listener` events whenever they move or turn. Listeners are dropped when the recording ends. Started without a player and without listeners, a warning is shown and the sounds are still recorded.
