package dev.musicsync.server;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.concurrent.atomic.AtomicInteger;
import java.lang.reflect.Proxy;
import java.util.stream.Stream;
import dev.musicsync.client.ClientAdminCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.resources.Identifier;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Execute real Brigadier commands at each vanilla permission level, without a server world. */
public final class MusicCommandsCheck {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        AtomicInteger calls = new AtomicInteger();
        MusicCommands.register(dispatcher, (source, next, event) -> {
            calls.incrementAndGet();
            return event != null ? 3 : next ? 2 : 1;
        });
        for (int level = 0; level <= 4; level++) {
            CommandSourceStack source = new CommandSourceStack(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO,
                    null, LevelBasedPermissionSet.forLevel(PermissionLevel.byId(level)), Component.literal("test"), null);
            int before = calls.get();
            String[] commands = {"musicsync start", "musicsync next", "musicsync play mymusic:campfire"};
            for (int i = 0; i < commands.length; i++) {
                try {
                    int result = dispatcher.execute(commands[i], source);
                    require(level >= 2 && result == i + 1, "Wrong permission or command routing");
                } catch (CommandSyntaxException rejected) {
                    require(level < 2, "OP command was rejected");
                }
            }
            require(calls.get() - before == (level >= 2 ? 3 : 0), "Unauthorized command reached the handler");
            // Raw Brigadier suggestions do not filter requirements. Minecraft filters nodes with
            // canUse before sending the tree; getSmartUsage applies the same requirement checks.
            var visible = dispatcher.getSmartUsage(dispatcher.getRoot().getChild("musicsync"), source);
            require(visible.size() == (level >= 2 ? 3 : 0), "Admin command nodes exposed to non-OP");
        }
        checkClientCompletion();
        var metadata = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                java.nio.file.Path.of("examples/custom-music/pack.mcmeta"))).getAsJsonObject().get("pack");
        var formats = net.minecraft.server.packs.metadata.pack.PackFormat.packCodec(
                net.minecraft.server.packs.PackType.CLIENT_RESOURCES).codec()
                .parse(com.mojang.serialization.JsonOps.INSTANCE, metadata).getOrThrow();
        require(formats.isValueInRange(net.minecraft.server.packs.metadata.pack.PackFormat.of(97, 1)),
                "Custom music template must support Minecraft 26.3 resource packs");
        System.out.println("PASS: server-side OP levels 0–4, start/next/play parsing and permission-filtered suggestions");
    }

    private static void checkClientCompletion() {
        CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
        dispatcher.register(ClientAdminCommands.addTo(ClientCommands.literal("musicsync").executes(context -> 1)));
        FabricClientCommandSource source = (FabricClientCommandSource) Proxy.newProxyInstance(
                MusicCommandsCheck.class.getClassLoader(), new Class<?>[] {FabricClientCommandSource.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "permissions" -> LevelBasedPermissionSet.GAMEMASTER;
                    case "getAvailableSounds" -> Stream.of(Identifier.parse("mymusic:campfire"),
                            Identifier.parse("mymusic:battle"), Identifier.parse("minecraft:music.game"));
                    default -> null;
                });
        var suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse("musicsync play mymusic:c", source)).join().getList();
        require(suggestions.size() == 1 && suggestions.getFirst().getText().equals("mymusic:campfire"),
                "Custom resource-pack sounds must appear in client Tab completion");
        for (String command : new String[] {"musicsync start", "musicsync next", "musicsync play mymusic:campfire"}) {
            var parsed = dispatcher.parse(command, source);
            require(!parsed.getReader().canRead() && parsed.getContext().getCommand() != null,
                    "Client root must parse and forward server admin commands");
        }
    }

    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
