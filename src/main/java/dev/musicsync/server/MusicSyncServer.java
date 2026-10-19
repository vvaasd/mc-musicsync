package dev.musicsync.server;

import dev.musicsync.network.MusicProtocol.*;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class MusicSyncServer {
    private final Set<UUID> enrolled = new HashSet<>();
    private final Map<UUID, Long> lastClock = new HashMap<>();
    private final MusicSessions sessions;

    private MusicSyncServer(MinecraftServer server) {
        sessions = new MusicSessions((id, packet) -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null && ServerPlayNetworking.canSend(player, ServerPacket.TYPE))
                ServerPlayNetworking.send(player, packet);
        });
    }

    public static long now() { return System.nanoTime() / 1_000_000; }

    public static void register() {
        Map<MinecraftServer, MusicSyncServer> servers = new IdentityHashMap<>();
        ServerLifecycleEvents.SERVER_STARTING.register(s -> servers.put(s, new MusicSyncServer(s)));
        ServerLifecycleEvents.SERVER_STOPPED.register(servers::remove);
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                MusicCommands.register(dispatcher, (source, next, event) -> {
                    if (!MusicCommands.mayControl(source)) return 0;
                    MusicSyncServer state = servers.get(source.getServer());
                    if (state == null) return 0;
                    long now = now();
                    state.reconcile(source.getServer(), now);
                    return MusicCommands.feedback(source,
                            state.sessions.force(source.getLevel().dimension().identifier(), next, event, now));
                }));
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            MusicSyncServer state = servers.get(s);
            if (state == null) return;
            long now = now();
            state.reconcile(s, now);
            state.sessions.tick(now);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            MusicSyncServer state = servers.get(server);
            if (state == null) return;
            UUID id = handler.player.getUUID();
            state.enrolled.remove(id);
            state.lastClock.remove(id);
            state.sessions.leave(id, now());
        });
        ServerPlayNetworking.registerGlobalReceiver(ClientPacket.TYPE, (packet, context) -> {
            MusicSyncServer state = servers.get(context.server());
            if (state != null) state.receive(context.player(), packet);
        });
    }

    private void reconcile(MinecraftServer server, long now) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (enrolled.contains(player.getUUID()))
                sessions.join(player.getUUID(), player.level().dimension().identifier(), now);
        }
    }

    private void receive(ServerPlayer player, ClientPacket packet) {
        if (!ServerPlayNetworking.canSend(player, ServerPacket.TYPE)) return;
        UUID id = player.getUUID();
        long now = now();
        var dimension = player.level().dimension().identifier();
        if (packet.action() == Action.CLOCK) {
            if (now - lastClock.getOrDefault(id, now - 250) < 250) return;
            lastClock.put(id, now);
            ServerPlayNetworking.send(player, new ServerPacket(Notice.CLOCK, dimension, 0, null, null, now, packet.timestamp()));
            return;
        }
        if (!dimension.equals(packet.dimension())) return;
        if (packet.action() == Action.LEAVE) {
            enrolled.remove(id);
            sessions.leave(id, now);
            return;
        }
        if (packet.action() == Action.HELLO) enrolled.add(id);
        if (!enrolled.contains(id)) return;
        if (packet.action() == Action.RESET) {
            sessions.leave(id, now);
        }
        sessions.join(id, dimension, now);
        sessions.receive(id, packet, now);
    }
}
