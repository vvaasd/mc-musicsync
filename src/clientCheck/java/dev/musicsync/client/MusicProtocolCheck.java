package dev.musicsync.client;

import dev.musicsync.network.MusicProtocol.*;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;

public final class MusicProtocolCheck {
    public static void main(String[] args) {
        Identifier dimension = Identifier.parse("minecraft:the_nether");
        Track track = new Track(Identifier.parse("minecraft:music.nether.basalt_deltas"),
                Identifier.parse("my_pack:music/custom_01"), 0.75F, 1.5F);
        for (Action action : Action.values()) {
            var packet = new ClientPacket(action, dimension, 42, action == Action.OFFER ? track : null, 12345);
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                ClientPacket.CODEC.encode(buffer, packet);
                require(packet.equals(ClientPacket.CODEC.decode(buffer)) && !buffer.isReadable(), "Client packet round trip: " + action);
            } finally { buffer.release(); }
        }
        for (Notice notice : Notice.values()) {
            var packet = new ServerPacket(notice, dimension, 43, notice == Notice.CLOCK ? null : new UUID(1, 2),
                    notice == Notice.PREPARE || notice == Notice.SELECT ? track : null, 98765, 12345,
                    notice == Notice.SELECT ? Identifier.parse("mymusic:campfire") : null);
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                ServerPacket.CODEC.encode(buffer, packet);
                require(packet.equals(ServerPacket.CODEC.decode(buffer)) && !buffer.isReadable(), "Server packet round trip: " + notice);
            } finally { buffer.release(); }
        }
        invalid(() -> new Track(track.event(), track.sound(), Float.NaN, 1));
        invalid(() -> new Track(track.event(), track.sound(), 1, Float.POSITIVE_INFINITY));
        invalid(() -> new Track(track.event(), Identifier.parse("pack:../outside"), 1, 1));
        invalid(() -> new Track(track.event(), track.sound(), -1, 1));
        invalid(() -> new Track(track.event(), track.sound(), 1, 0));

        ServerClock clock = new ServerClock();
        clock.sent(1_000);
        require(!clock.accept(999, 51_050, 1_100), "Unsolicited clock sample rejected");
        require(clock.accept(1_000, 51_050, 1_100), "Valid clock sample accepted");
        require(clock.localDeadline(52_000) == 2_000, "Clock offset must use RTT midpoint");
        require(!clock.accept(1_000, 51_050, 1_100), "Duplicate sample rejected");
        clock.sent(2_000);
        require(clock.accept(2_000, 52_400, 2_400), "Slower sample received");
        require(clock.localDeadline(52_000) == 2_000, "High latency outlier must not replace better estimate");
        clock.sent(3_000);
        require(!clock.accept(3_000, 53_000, 9_000), "Very late sample rejected");
        System.out.println("PASS: all packet codecs, invalid track rejection, monotonic clock offset and jitter filtering");
    }

    private static void invalid(Runnable create) {
        try { create.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid track accepted");
    }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
