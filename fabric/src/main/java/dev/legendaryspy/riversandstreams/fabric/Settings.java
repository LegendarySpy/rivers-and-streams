package dev.legendaryspy.riversandstreams.fabric;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import dev.legendaryspy.riversandstreams.core.WorldSettings;

/**
 * {@code config/riversandstreams.json} holds the settings new worlds start with. Each world keeps its own copy from the day
 * it was made, so later changes never cut a river off at the edge of explored land.
 */
public final class Settings {
    private Settings() {}

    private static final Logger LOG = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE = "riversandstreams.json";

    /** As written, every value optional. */
    private record Stored(Double streams, Double width, Integer maxWidth, Double lakes, Double bends) {}

    private static Path config() { return FabricLoader.getInstance().getConfigDir().resolve(FILE); }

    /** What new worlds start with. */
    public static WorldSettings forNewWorlds() {
        if (!Files.exists(config())) save(WorldSettings.defaults());
        return read(config());
    }

    public static void save(WorldSettings s) { write(config(), s); }

    static WorldSettings ofWorld(ServerLevel level) {
        Path file = level.getServer().getWorldPath(LevelResource.ROOT).resolve(FILE);
        if (Files.exists(file)) return read(file);
        // A world that was played before it had settings was made with the defaults.
        WorldSettings s = level.getGameTime() == 0 ? forNewWorlds() : WorldSettings.defaults();
        write(file, s);
        return s;
    }

    private static WorldSettings read(Path file) {
        WorldSettings d = WorldSettings.defaults();
        try {
            Stored s = GSON.fromJson(Files.readString(file), Stored.class);
            if (s == null) return d;
            return new WorldSettings(or(s.streams, d.streams()), or(s.width, d.width()), or(s.maxWidth, d.maxWidth()),
                or(s.lakes, d.lakes()), or(s.bends, d.bends()));
        } catch (IOException | JsonParseException e) {
            LOG.error("Rivers & Streams: cannot read {}, using the defaults", file, e);
            return d;
        }
    }

    private static <T> T or(T value, T fallback) { return value == null ? fallback : value; }

    private static void write(Path file, WorldSettings s) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(s) + "\n");
        } catch (IOException e) {
            LOG.error("Rivers & Streams: cannot write {}", file, e);
        }
    }
}
