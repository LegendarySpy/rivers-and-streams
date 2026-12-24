# Rivers & Streams

Minecraft rivers never really go anywhere, so this mod adds ones that do. Streams start up in the mountains, run downhill, fill up lakes, go over waterfalls and end up in the ocean.

![Streams running down through an autumn forest and over a waterfall](docs/waterfall.jpg)

- Rivers cut into the land and follow its shape, and the banks use whatever blocks the biome has.
- The water has a current. It pushes you, mobs, boats and items downstream, and that includes the normal Minecraft rivers.
- Waterfalls have mist and sound, and salmon live in the rivers.
- Streams don't freeze, even with other mods that freeze water. Slow water gets a bit of thin ice along the edges, and lakes freeze like normal.
- It uses Minecraft's own water textures, so resource packs work.

![A mountain lake with cherry trees around it](docs/lake.jpg)

![Streams coming off a cliff and joining](docs/streams.jpg)

These pictures were taken with [William Wythers' Overhauled Overworld](https://modrinth.com/mod/wwoo).

## Install

It's for Minecraft 26.4 on Fabric and needs [Fabric API](https://modrinth.com/mod/fabric-api). On a server, everyone who joins needs it too.

Download the jar from [Releases](https://github.com/LegendarySpy/rivers-and-streams/releases) and put it in your `mods` folder.

To build it yourself, you need Java 25:

```
./gradlew :fabric:build
```

The jar ends up in `fabric/build/libs`.

You can add it to a world you already have. New rivers only show up in chunks you haven't been to yet, but the rivers already there start flowing. I'd still make a backup first.

## Settings

When you make a world, go to More, then Rivers. You can change how many streams and lakes there are, how wide the rivers get and how much they bend, and the map shows you what you'll get.

![The river settings with a map of the world](docs/settings.png)

On a server, the same settings are in `config/riversandstreams.json`. Change them before you make the world, since each world keeps the settings it started with.

## License

MIT
