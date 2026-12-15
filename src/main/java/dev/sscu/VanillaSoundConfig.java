package dev.sscu;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Editable vanilla sound sets for debugging/tuning in the vanilla-sound (1.0.0) build. */
public final class VanillaSoundConfig {
    public enum Group {
        IMPACT("impact"),
        LAUNCH("launch"),
        BURST("burst");

        public final String key;

        Group(String key) {
            this.key = key;
        }

        public static Group byName(String name) {
            for (Group g : values()) {
                if (g.key.equalsIgnoreCase(name)) return g;
            }
            return null;
        }
    }

    public record Entry(String id, float volume, float pitch) {
        public SoundEvent resolve() {
            Identifier loc = Identifier.tryParse(id);
            if (loc == null) return null;
            return BuiltInRegistries.SOUND_EVENT.getOptional(loc).orElse(null);
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("sscu_sounds.json");

    private static final List<Entry> IMPACT = new ArrayList<>();
    private static final List<Entry> LAUNCH = new ArrayList<>();
    private static final List<Entry> BURST = new ArrayList<>();
    private static boolean loaded;

    private VanillaSoundConfig() {}

    public static synchronized void ensureLoaded() {
        if (!loaded) {
            reload();
        }
    }

    public static synchronized void reload() {
        loaded = true;
        resetInMemory(null);
        if (!Files.isRegularFile(CONFIG_PATH)) {
            save();
            return;
        }
        try {
            String raw = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
            readGroup(root, Group.IMPACT);
            readGroup(root, Group.LAUNCH);
            readGroup(root, Group.BURST);
        } catch (Exception ignored) {
            resetInMemory(null);
        }
    }

    public static synchronized void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            JsonObject root = new JsonObject();
            for (Group g : Group.values()) {
                JsonArray arr = new JsonArray();
                for (Entry e : listMutable(g)) {
                    JsonObject o = new JsonObject();
                    o.addProperty("id", e.id());
                    o.addProperty("volume", e.volume());
                    o.addProperty("pitch", e.pitch());
                    arr.add(o);
                }
                root.add(g.key, arr);
            }
            Files.writeString(CONFIG_PATH, GSON.toJson(root) + "\n", StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // Non-fatal in read-only environments
        }
    }

    public static synchronized List<Entry> entries(Group group) {
        ensureLoaded();
        return List.copyOf(listMutable(group));
    }

    public static synchronized void add(Group group, String id, float volume, float pitch, int count) {
        ensureLoaded();
        List<Entry> list = listMutable(group);
        for (int i = 0; i < count; i++) {
            list.add(new Entry(id, volume, pitch));
        }
        save();
    }

    public static synchronized boolean set(Group group, int index, float volume, float pitch) {
        ensureLoaded();
        List<Entry> list = listMutable(group);
        if (index < 0 || index >= list.size()) return false;
        Entry prev = list.get(index);
        list.set(index, new Entry(prev.id(), volume, pitch));
        save();
        return true;
    }

    public static synchronized Entry remove(Group group, int index) {
        ensureLoaded();
        List<Entry> list = listMutable(group);
        if (index < 0 || index >= list.size()) return null;
        Entry removed = list.remove(index);
        save();
        return removed;
    }

    public static synchronized void clear(Group group) {
        ensureLoaded();
        listMutable(group).clear();
        save();
    }

    public static synchronized void reset(Group groupOrNull) {
        loaded = true;
        resetInMemory(groupOrNull);
        save();
    }

    public static void play(Group group, ServerLevel level, Vec3 at) {
        playExcept(group, level, at, null);
    }

    public static void playExcept(Group group, ServerLevel level, Vec3 at, Entity except) {
        for (Entry entry : entries(group)) {
            SoundEvent sound = entry.resolve();
            if (sound != null) {
                level.playSound(except, at.x, at.y, at.z, sound, SoundSource.PLAYERS, entry.volume(), entry.pitch());
            }
        }
    }

    private static List<Entry> listMutable(Group group) {
        return switch (group) {
            case IMPACT -> IMPACT;
            case LAUNCH -> LAUNCH;
            case BURST -> BURST;
        };
    }

    private static void readGroup(JsonObject root, Group group) {
        if (!root.has(group.key) || !root.get(group.key).isJsonArray()) return;
        List<Entry> list = listMutable(group);
        list.clear();
        for (JsonElement elem : root.getAsJsonArray(group.key)) {
            if (!elem.isJsonObject()) continue;
            JsonObject o = elem.getAsJsonObject();
            if (!o.has("id")) continue;
            String id = o.get("id").getAsString();
            float vol = o.has("volume") ? o.get("volume").getAsFloat() : 1.0f;
            float pitch = o.has("pitch") ? o.get("pitch").getAsFloat() : 1.0f;
            list.add(new Entry(id, vol, pitch));
        }
    }

    private static void resetInMemory(Group groupOrNull) {
        if (groupOrNull == null || groupOrNull == Group.IMPACT) {
            IMPACT.clear();
            IMPACT.add(new Entry("minecraft:item.totem.use", 0.5f, 2.0f));
            IMPACT.add(new Entry("minecraft:block.trial_spawner.spawn_item", 1.5f, 1.75f));
            IMPACT.add(new Entry("minecraft:item.mace.smash_ground_heavy", 0.75f, 1.5f));
            IMPACT.add(new Entry("minecraft:item.mace.smash_ground", 1.0f, 1.5f));
            IMPACT.add(new Entry("minecraft:item.mace.smash_air", 2.5f, 1.6f));
            IMPACT.add(new Entry("minecraft:item.mace.smash_air", 1.75f, 2.0f));
            IMPACT.add(new Entry("minecraft:block.bell.use", 0.5f, 2.0f));
            IMPACT.add(new Entry("minecraft:entity.wither.break_block", 0.25f, 0.4f));
            IMPACT.add(new Entry("minecraft:entity.wither.hurt", 1.25f, 2.0f));
            IMPACT.add(new Entry("minecraft:entity.generic.explode", 0.25f, 0.75f));
            IMPACT.add(new Entry("minecraft:item.trident.thunder", 0.25f, 2.0f));
            IMPACT.add(new Entry("minecraft:entity.breeze.wind_burst", 0.75f, 2.0f));
        }
        if (groupOrNull == null || groupOrNull == Group.LAUNCH) {
            LAUNCH.clear();
            LAUNCH.add(new Entry("minecraft:entity.firework_rocket.launch", 1.2f, 0.72f));
            LAUNCH.add(new Entry("minecraft:entity.firework_rocket.launch", 1.2f, 0.92f));
        }
        if (groupOrNull == null || groupOrNull == Group.BURST) {
            BURST.clear();
            BURST.add(new Entry("minecraft:item.mace.smash_ground", 10.0f, 1.5f));
            BURST.add(new Entry("minecraft:entity.lightning_bolt.thunder", 10.0f, 2.0f));
        }
    }
}
