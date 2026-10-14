package dev.musicsync.server;

import dev.musicsync.network.MusicProtocol.*;
import java.util.*;
import java.util.function.BiConsumer;
import net.minecraft.resources.Identifier;

/** Server-thread state machine. Transport and time are injected for deterministic checks. */
public final class MusicSessions {
    public static final long PREPARE_TIMEOUT_MS = 10_000;
    public static final long START_LEAD_MS = 1_500;
    public static final long MAX_TRACK_MS = 30 * 60_000;
    private final Map<Identifier, Group> groups = new LinkedHashMap<>();
    private final Map<UUID, Identifier> membership = new HashMap<>();
    private final BiConsumer<UUID, ServerPacket> send;
    private long sequence;

    private enum Phase { IDLE, PREPARING, PLAYING }
    private static final class Group {
        final Identifier dimension;
        final Set<UUID> members = new LinkedHashSet<>();
        final Set<UUID> pending = new HashSet<>();
        final Set<UUID> listeners = new LinkedHashSet<>();
        Phase phase = Phase.IDLE;
        UUID leader;
        long session;
        long deadline;
        long start;
        Track track;
        Group(Identifier dimension, long session) { this.dimension = dimension; this.session = session; }
    }

    public MusicSessions(BiConsumer<UUID, ServerPacket> send) { this.send = send; }

    public void join(UUID player, Identifier dimension, long now) {
        if (dimension.equals(membership.get(player))) return;
        leave(player, now);
        Group g = groups.computeIfAbsent(dimension, d -> new Group(d, ++sequence));
        membership.put(player, dimension);
        g.members.add(player);
        if (g.leader == null) g.leader = player;
        send.accept(player, state(g));
    }

    public void leave(UUID player, long now) {
        Identifier dimension = membership.remove(player);
        Group g = groups.get(dimension);
        if (g == null) return;
        g.members.remove(player);
        g.pending.remove(player);
        g.listeners.remove(player);
        if (g.members.isEmpty()) { groups.remove(dimension); return; }
        if (player.equals(g.leader)) {
            g.leader = g.members.iterator().next();
            broadcast(g, state(g));
        }
        advance(g, now);
    }

    public void receive(UUID player, ClientPacket packet, long now) {
        if (!packet.dimension().equals(membership.get(player))) return;
        Group g = groups.get(packet.dimension());
        if (packet.session() != g.session) return;
        switch (packet.action()) {
            case OFFER -> {
                if (g.phase != Phase.IDLE || !player.equals(g.leader) || packet.track() == null) return;
                g.phase = Phase.PREPARING;
                g.session = ++sequence;
                g.track = packet.track();
                g.pending.addAll(g.members);
                g.deadline = now + PREPARE_TIMEOUT_MS;
                broadcast(g, new ServerPacket(Notice.PREPARE, g.dimension, g.session, g.leader, g.track, 0, 0));
            }
            case READY, FAILED -> {
                if (g.phase == Phase.PREPARING) {
                    if (packet.action() == Action.READY) {
                        if (!g.pending.remove(player)) return;
                        g.listeners.add(player);
                    } else {
                        boolean wasPending = g.pending.remove(player);
                        boolean wasReady = g.listeners.remove(player);
                        if (!wasPending && !wasReady) return;
                    }
                    advance(g, now);
                } else if (g.phase == Phase.PLAYING && packet.action() == Action.FAILED) {
                    g.listeners.remove(player);
                    advance(g, now);
                }
            }
            case ENDED -> {
                if (g.phase == Phase.PLAYING && now >= g.start && g.listeners.remove(player)) advance(g, now);
            }
            default -> { }
        }
    }

    public void tick(long now) {
        for (Group g : groups.values()) advance(g, now);
    }

    private void advance(Group g, long now) {
        if (g.phase == Phase.PREPARING && (g.pending.isEmpty() || now >= g.deadline)) {
            g.pending.clear();
            if (g.listeners.isEmpty()) { finish(g); return; }
            g.phase = Phase.PLAYING;
            g.start = now + START_LEAD_MS;
            g.deadline = g.start + MAX_TRACK_MS;
            ServerPacket start = new ServerPacket(Notice.START, g.dimension, g.session, g.leader, null, g.start, 0);
            // Late joiners and clients that failed preparation never receive this start.
            for (UUID player : g.listeners) send.accept(player, start);
        }
        if (g.phase == Phase.PLAYING && (g.listeners.isEmpty() || now >= g.deadline)) finish(g);
    }

    private void finish(Group g) {
        g.phase = Phase.IDLE;
        g.session = ++sequence;
        g.track = null;
        g.listeners.clear();
        g.pending.clear();
        broadcast(g, state(g));
    }

    private ServerPacket state(Group g) {
        return new ServerPacket(g.phase == Phase.IDLE ? Notice.IDLE : Notice.BUSY,
                g.dimension, g.session, g.leader, null, 0, 0);
    }

    private void broadcast(Group g, ServerPacket packet) {
        for (UUID player : g.members) send.accept(player, packet);
    }
}
