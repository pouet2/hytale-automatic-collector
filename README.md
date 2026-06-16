# THE_Collector (Automatic Collector)

Search and retrieve items from **all nearby chests** through a single block — no more
digging through hundreds of chests to find that one stack of Thorium.

The perfect companion to [Automatic Storage](https://www.curseforge.com/hytale/mods/automatic-storage):
one mod sorts your items in, this one gets them out.

## Features

- **One block, all your storage**: place THE_Collector near your chests, right-click,
  and browse everything stored around it
- **Category browsing**: items grouped by their native categories, with icons and
  translated names (uses your game language)
- **Instant search**: type a name, press Enter, pick from the results
- **Keep-one mode** (default on): always leaves one item of each type per chest, so
  chest-based sorting systems (like Automatic Storage) keep working
- **Server-friendly**: built for high-population servers — a single chest scan per
  session, no per-keystroke network traffic, all heavy filtering done on cached data
- **Same range as crafting benches**: uses the server's bench gameplay config
  (16 blocks horizontal, 6 vertical by default), so it respects custom server configs
- **Never destroys items**: anything that doesn't fit in your inventory goes right
  back into its chest

## Bedrock Protection

Players can protect their storage from collectors by walling chests with
**bedrock**. The collector uses a line-of-sight check from its center to each
chest center: if bedrock blocks that line, the chest is ignored.

| Protected chest hidden | Mixed setup | Open chest visible |
|---|---|---|
| ![Chest behind bedrock is excluded](docs/images/bedrock-protection-1.png) | ![Two visible chests](docs/images/bedrock-protection-2.png) | ![Open chest is collected](docs/images/bedrock-protection-3.png) |

> **Tip:** the check is line-of-sight, so a single bedrock block on the direct
> line is enough to hide a chest from one angle. For full protection, enclose
> the chest so no clear line remains.

## Usage

1. Craft THE_Collector at a **Workbench** (Survival tab) — end-game recipe:
   40x Thorium Bar, 20x Onyxium Bar, 20x Gold Bar
2. Place it within range of your chests
3. Right-click it: browse by category or search by name
4. Select an item, enter a quantity, hit **Collect**

## Compatibility

- Works with any chest/container block, vanilla or modded
- Custom items from other mods are supported (uncategorized items appear under "Misc")
- Designed alongside Automatic Storage's keep-one convention

## Status

**Beta (0.1.0)** — feature-complete and tested in single player. Multiplayer
stress-testing in progress. Report issues on the GitHub tracker!