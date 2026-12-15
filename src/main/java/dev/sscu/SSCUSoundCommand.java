package dev.sscu;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;

public final class SSCUSoundCommand {
    private static final SuggestionProvider<CommandSourceStack> GROUP_SUGGESTIONS = (ctx, builder) ->
        SharedSuggestionProvider.suggest(new String[] {"impact", "launch", "burst"}, builder);

    private static final SuggestionProvider<CommandSourceStack> SOUND_SUGGESTIONS = (ctx, builder) ->
        SharedSuggestionProvider.suggestResource(BuiltInRegistries.SOUND_EVENT.keySet(), builder);

    private SSCUSoundCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var soundNode = Commands.literal("sound")
            .then(Commands.literal("list")
                .executes(ctx -> listAll(ctx.getSource()))
                .then(Commands.argument("group", StringArgumentType.word())
                    .suggests(GROUP_SUGGESTIONS)
                    .executes(ctx -> listGroup(ctx.getSource(), StringArgumentType.getString(ctx, "group")))))
            .then(Commands.literal("add")
                .then(Commands.argument("group", StringArgumentType.word())
                    .suggests(GROUP_SUGGESTIONS)
                    .then(Commands.argument("sound", IdentifierArgument.id())
                        .suggests(SOUND_SUGGESTIONS)
                        .then(Commands.argument("volume", FloatArgumentType.floatArg(0.0f, 32.0f))
                            .then(Commands.argument("pitch", FloatArgumentType.floatArg(0.1f, 4.0f))
                                .executes(ctx -> addSound(
                                    ctx.getSource(),
                                    StringArgumentType.getString(ctx, "group"),
                                    IdentifierArgument.getId(ctx, "sound"),
                                    FloatArgumentType.getFloat(ctx, "volume"),
                                    FloatArgumentType.getFloat(ctx, "pitch"),
                                    1
                                ))
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 16))
                                    .executes(ctx -> addSound(
                                        ctx.getSource(),
                                        StringArgumentType.getString(ctx, "group"),
                                        IdentifierArgument.getId(ctx, "sound"),
                                        FloatArgumentType.getFloat(ctx, "volume"),
                                        FloatArgumentType.getFloat(ctx, "pitch"),
                                        IntegerArgumentType.getInteger(ctx, "count")
                                    ))))))))
            .then(Commands.literal("set")
                .then(Commands.argument("group", StringArgumentType.word())
                    .suggests(GROUP_SUGGESTIONS)
                    .then(Commands.argument("index", IntegerArgumentType.integer(0))
                        .then(Commands.argument("volume", FloatArgumentType.floatArg(0.0f, 32.0f))
                            .then(Commands.argument("pitch", FloatArgumentType.floatArg(0.1f, 4.0f))
                                .executes(ctx -> setSound(
                                    ctx.getSource(),
                                    StringArgumentType.getString(ctx, "group"),
                                    IntegerArgumentType.getInteger(ctx, "index"),
                                    FloatArgumentType.getFloat(ctx, "volume"),
                                    FloatArgumentType.getFloat(ctx, "pitch")
                                )))))))
            .then(Commands.literal("remove")
                .then(Commands.argument("group", StringArgumentType.word())
                    .suggests(GROUP_SUGGESTIONS)
                    .then(Commands.argument("index", IntegerArgumentType.integer(0))
                        .executes(ctx -> removeSound(
                            ctx.getSource(),
                            StringArgumentType.getString(ctx, "group"),
                            IntegerArgumentType.getInteger(ctx, "index")
                        )))))
            .then(Commands.literal("clear")
                .then(Commands.argument("group", StringArgumentType.word())
                    .suggests(GROUP_SUGGESTIONS)
                    .executes(ctx -> clearGroup(ctx.getSource(), StringArgumentType.getString(ctx, "group")))))
            .then(Commands.literal("test")
                .then(Commands.argument("group", StringArgumentType.word())
                    .suggests(GROUP_SUGGESTIONS)
                    .executes(ctx -> testGroup(ctx.getSource(), StringArgumentType.getString(ctx, "group")))))
            .then(Commands.literal("reset")
                .executes(ctx -> resetGroup(ctx.getSource(), null))
                .then(Commands.argument("group", StringArgumentType.word())
                    .suggests(GROUP_SUGGESTIONS)
                    .executes(ctx -> resetGroup(ctx.getSource(), StringArgumentType.getString(ctx, "group")))))
            .then(Commands.literal("reload")
                .executes(ctx -> {
                    VanillaSoundConfig.reload();
                    ctx.getSource().sendSuccess(() -> Component.literal("[SSCU] Reloaded sscu_sounds.json"), false);
                    return 1;
                }));

        dispatcher.register(Commands.literal("sscu").then(soundNode));
    }

    private static VanillaSoundConfig.Group parseGroup(CommandSourceStack source, String name) {
        VanillaSoundConfig.Group group = VanillaSoundConfig.Group.byName(name);
        if (group == null) {
            source.sendFailure(Component.literal("[SSCU] Unknown group: " + name + " (use impact, launch, or burst)"));
        }
        return group;
    }

    private static int listAll(CommandSourceStack source) {
        for (VanillaSoundConfig.Group g : VanillaSoundConfig.Group.values()) {
            printGroup(source, g);
        }
        return 1;
    }

    private static int listGroup(CommandSourceStack source, String groupName) {
        VanillaSoundConfig.Group group = parseGroup(source, groupName);
        if (group == null) return 0;
        printGroup(source, group);
        return 1;
    }

    private static void printGroup(CommandSourceStack source, VanillaSoundConfig.Group group) {
        List<VanillaSoundConfig.Entry> entries = VanillaSoundConfig.entries(group);
        source.sendSuccess(() -> Component.literal("[SSCU] " + group.key + " (" + entries.size() + "):"), false);
        for (int i = 0; i < entries.size(); i++) {
            VanillaSoundConfig.Entry e = entries.get(i);
            String line = String.format(Locale.ROOT, "  [%d] %s vol=%.2f pitch=%.2f", i, e.id(), e.volume(), e.pitch());
            source.sendSuccess(() -> Component.literal(line), false);
        }
    }

    private static int addSound(CommandSourceStack source, String groupName, Identifier id, float volume, float pitch, int count) {
        VanillaSoundConfig.Group group = parseGroup(source, groupName);
        if (group == null) return 0;
        if (!BuiltInRegistries.SOUND_EVENT.containsKey(id)) {
            source.sendFailure(Component.literal("[SSCU] Unknown sound: " + id));
            return 0;
        }
        VanillaSoundConfig.add(group, id.toString(), volume, pitch, count);
        source.sendSuccess(() -> Component.literal(
            String.format(Locale.ROOT, "[SSCU] Added %dx %s (vol=%.2f, pitch=%.2f) to %s", count, id, volume, pitch, group.key)
        ), false);
        return count;
    }

    private static int setSound(CommandSourceStack source, String groupName, int index, float volume, float pitch) {
        VanillaSoundConfig.Group group = parseGroup(source, groupName);
        if (group == null) return 0;
        if (!VanillaSoundConfig.set(group, index, volume, pitch)) {
            source.sendFailure(Component.literal("[SSCU] Index out of range: " + index));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(
            String.format(Locale.ROOT, "[SSCU] Updated %s[%d] -> vol=%.2f, pitch=%.2f", group.key, index, volume, pitch)
        ), false);
        return 1;
    }

    private static int removeSound(CommandSourceStack source, String groupName, int index) {
        VanillaSoundConfig.Group group = parseGroup(source, groupName);
        if (group == null) return 0;
        VanillaSoundConfig.Entry removed = VanillaSoundConfig.remove(group, index);
        if (removed == null) {
            source.sendFailure(Component.literal("[SSCU] Index out of range: " + index));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("[SSCU] Removed " + group.key + "[" + index + "]: " + removed.id()), false);
        return 1;
    }

    private static int clearGroup(CommandSourceStack source, String groupName) {
        VanillaSoundConfig.Group group = parseGroup(source, groupName);
        if (group == null) return 0;
        VanillaSoundConfig.clear(group);
        source.sendSuccess(() -> Component.literal("[SSCU] Cleared " + group.key), false);
        return 1;
    }

    private static int testGroup(CommandSourceStack source, String groupName) {
        VanillaSoundConfig.Group group = parseGroup(source, groupName);
        if (group == null) return 0;
        Vec3 pos = source.getPosition();
        VanillaSoundConfig.play(group, source.getLevel(), pos);
        source.sendSuccess(() -> Component.literal("[SSCU] Played " + group.key + " (" + VanillaSoundConfig.entries(group).size() + " sounds)"), false);
        return 1;
    }

    private static int resetGroup(CommandSourceStack source, String groupName) {
        VanillaSoundConfig.Group group = null;
        if (groupName != null) {
            group = parseGroup(source, groupName);
            if (group == null) return 0;
        }
        VanillaSoundConfig.reset(group);
        String label = group == null ? "all groups" : group.key;
        source.sendSuccess(() -> Component.literal("[SSCU] Reset " + label + " to defaults"), false);
        return 1;
    }
}
