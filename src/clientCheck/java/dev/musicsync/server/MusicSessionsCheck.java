package dev.musicsync.server;

import dev.musicsync.network.MusicProtocol.*;
import java.util.*;
import net.minecraft.resources.Identifier;

/** Multiple simulated clients run against the production server state machine. */
public final class MusicSessionsCheck {
    private static final Identifier OVERWORLD = Identifier.withDefaultNamespace("overworld");
    private static final Identifier NETHER = Identifier.withDefaultNamespace("the_nether");
    private static final Track TRACK = new Track(Identifier.withDefaultNamespace("music.game"),
            Identifier.parse("pack:music/replacement"), 0.8F, 1.25F);
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2), C = new UUID(0, 3), D = new UUID(0, 4);
    private final Map<UUID, List<ServerPacket>> inbox = new HashMap<>();
    private final MusicSessions sessions = new MusicSessions((id, packet) ->
            inbox.computeIfAbsent(id, ignored -> new ArrayList<>()).add(packet));

    public static void main(String[] args) {
        new MusicSessionsCheck().dimensionsAndLateJoin();
        new MusicSessionsCheck().failuresAndTimeouts();
        new MusicSessionsCheck().leaderDeparture();
        new MusicSessionsCheck().resetAndStalePackets();
        new MusicSessionsCheck().readinessRevoked();
        System.out.println("PASS: dimension isolation, shared start, late joins, authority, stale packets, failures, timeouts, leader departure");
    }

    private void dimensionsAndLateJoin() {
        sessions.join(A, OVERWORLD, 0);
        sessions.join(B, OVERWORLD, 0);
        sessions.join(C, NETHER, 0);
        long idle = last(A).session();
        send(B, Action.OFFER, OVERWORLD, idle, TRACK, 10);
        require(count(A, Notice.PREPARE) == 0, "Only the leader may choose music");
        send(A, Action.OFFER, NETHER, last(C).session(), TRACK, 10);
        require(count(C, Notice.PREPARE) == 0, "Cannot control another dimension");
        send(A, Action.OFFER, OVERWORLD, idle, TRACK, 20);
        long active = last(A).session();
        require(last(B).track().equals(TRACK), "All participants receive the exact resource and parameters");
        require(count(C, Notice.PREPARE) == 0, "Nether music must be independent");
        sessions.join(D, OVERWORLD, 30);
        require(last(D).notice() == Notice.BUSY, "Join during preparation must wait for next track");
        send(A, Action.READY, OVERWORLD, active, null, 40);
        require(count(A, Notice.START) == 0, "Wait for other participant readiness");
        send(B, Action.READY, OVERWORLD, active, null, 60);
        require(last(A).timestamp() == 60 + MusicSessions.START_LEAD_MS, "Start must be in the future");
        require(last(A).equals(last(B)), "Both clients receive identical start deadlines");
        require(count(D, Notice.START) == 0, "Late joiner must not start halfway");
        send(C, Action.OFFER, NETHER, last(C).session(), TRACK, 70);
        send(C, Action.READY, NETHER, last(C).session(), null, 80);
        require(last(C).notice() == Notice.START, "Nether can play independently");
        send(A, Action.ENDED, OVERWORLD, active, null, 100);
        require(last(A).notice() == Notice.START, "Premature end must be ignored");
        send(A, Action.ENDED, OVERWORLD, active, null, 2_000);
        require(last(A).notice() == Notice.START, "Wait for all current listeners");
        send(B, Action.ENDED, OVERWORLD, active, null, 2_001);
        require(last(D).notice() == Notice.IDLE, "Late joiner participates in next round");
        require(last(C).notice() == Notice.START, "Finishing overworld must not stop Nether");
        send(A, Action.OFFER, OVERWORLD, last(A).session(), TRACK, 2_100);
        require(last(D).notice() == Notice.PREPARE, "Next round includes new player");
    }

    private void failuresAndTimeouts() {
        sessions.join(A, OVERWORLD, 0);
        sessions.join(B, OVERWORLD, 0);
        send(A, Action.OFFER, OVERWORLD, last(A).session(), TRACK, 10);
        long active = last(A).session();
        send(A, Action.READY, OVERWORLD, active, null, 20);
        sessions.tick(10 + MusicSessions.PREPARE_TIMEOUT_MS);
        require(last(A).notice() == Notice.START, "Silent client must not block everyone forever");
        send(B, Action.READY, OVERWORLD, active, null, 11_000);
        require(count(B, Notice.START) == 0, "Readiness after timeout must not cause a late start");
        sessions.tick(10 + MusicSessions.PREPARE_TIMEOUT_MS + MusicSessions.START_LEAD_MS + MusicSessions.MAX_TRACK_MS);
        require(last(A).notice() == Notice.IDLE, "Watchdog releases lost completion reports");
        send(A, Action.OFFER, OVERWORLD, last(A).session(), TRACK, 2_000_000);
        active = last(A).session();
        send(A, Action.FAILED, OVERWORLD, active, null, 2_000_010);
        send(B, Action.FAILED, OVERWORLD, active, null, 2_000_020);
        require(last(A).notice() == Notice.IDLE, "All missing resources must release group");
        send(A, Action.OFFER, OVERWORLD, last(A).session(), TRACK, 2_000_100);
        active = last(A).session();
        send(A, Action.READY, OVERWORLD, active, null, 2_000_110);
        send(B, Action.FAILED, OVERWORLD, active, null, 2_000_120);
        require(last(A).notice() == Notice.START, "A missing resource must not block ready clients");
        send(A, Action.FAILED, OVERWORLD, active, null, 2_000_130);
        require(last(A).notice() == Notice.IDLE, "Playback failure before deadline must release group");
    }

    private void leaderDeparture() {
        sessions.join(A, OVERWORLD, 0);
        sessions.join(B, OVERWORLD, 0);
        send(A, Action.OFFER, OVERWORLD, last(A).session(), TRACK, 0);
        long active = last(A).session();
        send(B, Action.READY, OVERWORLD, active, null, 20);
        sessions.leave(A, 30);
        require(last(B).notice() == Notice.START && last(B).leader().equals(B), "Departing leader cannot stall preparation");
        sessions.join(A, NETHER, 40);
        require(last(A).notice() == Notice.IDLE && last(A).leader().equals(A), "Portal creates independent group");
        send(B, Action.ENDED, OVERWORLD, active, null, 2_000);
        require(last(B).notice() == Notice.IDLE, "Remaining player finishes after leader leaves");
        sessions.leave(B, 2_001);
        sessions.join(B, OVERWORLD, 2_002);
        require(last(B).session() != active, "Empty dimension cannot reuse an old session");
    }

    private void resetAndStalePackets() {
        sessions.join(A, OVERWORLD, 0);
        sessions.join(B, OVERWORLD, 0);
        long idle = last(A).session();
        send(A, Action.OFFER, OVERWORLD, idle, TRACK, 0);
        long active = last(A).session();
        send(A, Action.READY, OVERWORLD, idle, null, 10);
        send(B, Action.READY, OVERWORLD, active, null, 20);
        require(count(B, Notice.START) == 0, "Stale readiness must be ignored");
        sessions.leave(A, 30);
        sessions.join(A, OVERWORLD, 30);
        require(last(A).notice() == Notice.BUSY, "Reload/respawn must wait for next track");
        send(A, Action.READY, OVERWORLD, active, null, 40);
        require(count(A, Notice.START) == 0, "Reset participant cannot rejoin active track");
        send(A, Action.ENDED, OVERWORLD, active, null, 2_000);
        require(last(B).notice() == Notice.START, "Non-listener cannot finish a track");
        send(B, Action.ENDED, OVERWORLD, active, null, 2_100);
        long next = last(B).session();
        send(A, Action.OFFER, OVERWORLD, active, TRACK, 2_200);
        require(last(B).session() == next && last(B).notice() == Notice.IDLE, "Old offer cannot restart track");
    }

    private void readinessRevoked() {
        sessions.join(A, OVERWORLD, 0);
        sessions.join(B, OVERWORLD, 0);
        send(A, Action.OFFER, OVERWORLD, last(A).session(), TRACK, 0);
        long active = last(A).session();
        send(A, Action.READY, OVERWORLD, active, null, 10);
        send(A, Action.FAILED, OVERWORLD, active, null, 20);
        send(B, Action.READY, OVERWORLD, active, null, 30);
        require(count(A, Notice.START) == 0, "Failed preparation after READY must revoke readiness");
        require(last(B).notice() == Notice.START, "Remaining ready participant must still start");
    }

    private void send(UUID player, Action action, Identifier dimension, long session, Track track, long now) {
        sessions.receive(player, new ClientPacket(action, dimension, session, track, 0), now);
    }
    private ServerPacket last(UUID id) { return inbox.get(id).getLast(); }
    private long count(UUID id, Notice notice) { return inbox.get(id).stream().filter(p -> p.notice() == notice).count(); }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
