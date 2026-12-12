# Create Liteminer Compat

A small addon that makes [Create](https://modrinth.com/mod/create) work with
[Liteminer](https://modrinth.com/mod/liteminer)'s area selection.

While the Liteminer key is held:

* **Manual application** (e.g. Andesite Alloy on stripped logs to make Andesite Casing) is applied to
  every matching block in the selection. One use of the held item is always kept for the clicked block.
* **Wrench** rotations and sneak-pickups are applied to every wrenchable block in the selection.
  Other mods' wrenches (`c:tools/wrench` on NeoForge, `forge:tools/wrench` on Forge) work on Create blocks too.

Every extra block is clicked through a normal right-click event, so claim and protection mods can
deny it, and the selection respects Liteminer's block limit.

## Branches

| Branch | Minecraft | Loader | Create | Liteminer |
|---|---|---|---|---|
| `1.21.1-neoforge` | 1.21.1 | NeoForge | 6.0.10+ | 4.7.1+ |
| `1.20.1-forge` | 1.20.1 | Forge | 6.0.8+ | 4.6.0+ |

Build with `./gradlew build`; the jar is in `build/libs`.
