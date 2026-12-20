# Extended Item IDs (ZombieBuddy mod)

Raises Project Zomboid B42's WorldDictionary limit for items and entities from 32,767
to about 65,500.

## How it works
- Vanilla assigns IDs 0..32766 from one counter shared by items and entities, and throws
  `Max item ID value reached for WorldDictionary!` at 32767.
- IDs are signed 16-bit numbers, and vanilla never uses -32768..-2. Every place that stores,
  saves, sends or looks up these IDs treats them as raw numbers (checked across all 18 game
  classes that touch them and all 1,414 vanilla Lua files).
- When a batch of new items would not fit below 32767, the mod lets vanilla assign the part
  that still fits (up to 32766), then moves the counter to -32768 for the rest. The vanilla check
  (`counter < 32767`) then keeps passing, and vanilla assigns those IDs as usual.
  This matters most on a new game, where every item arrives in one batch: a fresh world with
  e.g. 34,872 items gets 0..32766 and -32768..-30664.
- Total capacity is 65,534 items and entities (0..32766 and -32768..-2).
- -1 is never assigned: the game uses it as "unset". If the extended range runs out, the mod
  stops the load with a clear error instead of reusing IDs.
- Existing IDs are never changed.

## Install
Copy a built version of the `ExtendedItemIDs` folder to `%USERPROFILE%\Zomboid\mods\`.
Works with ZombieBuddy 2.x (current Steam release) and 3.x (beta); `mod.info` picks the right jar.
The jar is unsigned, so ZombieBuddy will ask once whether to load it.
In multiplayer, the server needs the mod (IDs are assigned on the server).

On workshop: https://steamcommunity.com/sharedfiles/filedetails/?id=3836013737

## Changes
- 1.1: a batch that doesn't fit the vanilla range is now split instead of moved whole into the
  extended range. Fixes "Extended ID range exhausted" on new games with more than 32,767 items.
  Saves already using negative IDs carry on exactly as before.

## Removing it later
Don't remove the mod from a save that has started using negative IDs. Vanilla would keep
going in the negative range but has no stop before -1, so near the very end of the range it
could reuse IDs. Your backup is the way back.

## Building from source
`./build.sh /path/to/projectzomboid.jar` (needs JDK 25). The stubs in `stubs/` exist only so
the code compiles; ZombieBuddy provides the real annotations at runtime.
`test/` runs the real game classes against the mod's logic (37 checks). The 42.22+ game jar is
signed, so run the tests against a copy with the `META-INF/*.SF/*.RSA` signature files removed.

## License
Public domain ([Unlicense](LICENSE)). Use, change and redistribute it however you like.
