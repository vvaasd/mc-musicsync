package dev.musicsync.network;

import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Small control packets only. Audio always comes from the client's resource packs. */
public final class MusicProtocol {
    private MusicProtocol() {}

    public static boolean validSoundId(Identifier id) {
        return id != null && id.toString().length() <= 256 && !id.getPath().contains("..")
                && !id.getPath().startsWith("/");
    }

    public enum Action { HELLO, CLOCK, OFFER, READY, FAILED, ENDED, RESET, LEAVE, SELECTION_FAILED }
    public enum Notice { IDLE, BUSY, PREPARE, START, CLOCK, SELECT }

    public record Track(Identifier event, Identifier sound, float volume, float pitch) {
        public Track {
            if (!validSoundId(event) || !validSoundId(sound)
                    || !Float.isFinite(volume) || volume < 0 || volume > 16
                    || !Float.isFinite(pitch) || pitch < 0.5F || pitch > 2) {
                throw new IllegalArgumentException("Invalid music selection");
            }
        }

    }

    public record ClientPacket(Action action, Identifier dimension, long session, Track track,
                               long timestamp) implements CustomPacketPayload {
        public static final Type<ClientPacket> TYPE = new Type<>(id("control_c2s_v2"));
        public static final StreamCodec<FriendlyByteBuf, ClientPacket> CODEC = new StreamCodec<>() {
            public ClientPacket decode(FriendlyByteBuf b) {
                return new ClientPacket(b.readEnum(Action.class), readId(b), b.readLong(), readTrack(b), b.readLong());
            }
            public void encode(FriendlyByteBuf b, ClientPacket p) {
                b.writeEnum(p.action); writeId(b, p.dimension); b.writeLong(p.session);
                writeTrack(b, p.track); b.writeLong(p.timestamp);
            }
        };
        @Override public Type<ClientPacket> type() { return TYPE; }
    }

    public record ServerPacket(Notice notice, Identifier dimension, long session, UUID leader,
                               Track track, long timestamp, long echo, Identifier requestedEvent) implements CustomPacketPayload {
        public ServerPacket(Notice notice, Identifier dimension, long session, UUID leader,
                            Track track, long timestamp, long echo) {
            this(notice, dimension, session, leader, track, timestamp, echo, null);
        }
        public static final Type<ServerPacket> TYPE = new Type<>(id("control_s2c_v2"));
        public static final StreamCodec<FriendlyByteBuf, ServerPacket> CODEC = new StreamCodec<>() {
            public ServerPacket decode(FriendlyByteBuf b) {
                Notice notice = b.readEnum(Notice.class);
                Identifier dimension = readId(b);
                long session = b.readLong();
                UUID leader = b.readBoolean() ? b.readUUID() : null;
                Track track = readTrack(b);
                long timestamp = b.readLong();
                long echo = b.readLong();
                return new ServerPacket(notice, dimension, session, leader, track, timestamp, echo,
                        b.readBoolean() ? readId(b) : null);
            }
            public void encode(FriendlyByteBuf b, ServerPacket p) {
                b.writeEnum(p.notice); writeId(b, p.dimension); b.writeLong(p.session);
                b.writeBoolean(p.leader != null);
                if (p.leader != null) b.writeUUID(p.leader);
                writeTrack(b, p.track); b.writeLong(p.timestamp); b.writeLong(p.echo);
                b.writeBoolean(p.requestedEvent != null);
                if (p.requestedEvent != null) writeId(b, p.requestedEvent);
            }
        };
        @Override public Type<ServerPacket> type() { return TYPE; }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(ClientPacket.TYPE, ClientPacket.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ServerPacket.TYPE, ServerPacket.CODEC);
    }

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("musicsync", path); }
    private static Identifier readId(FriendlyByteBuf b) { return Identifier.parse(b.readUtf(256)); }
    private static void writeId(FriendlyByteBuf b, Identifier id) { b.writeUtf(id.toString(), 256); }
    private static Track readTrack(FriendlyByteBuf b) {
        return b.readBoolean() ? new Track(readId(b), readId(b), b.readFloat(), b.readFloat()) : null;
    }
    private static void writeTrack(FriendlyByteBuf b, Track track) {
        b.writeBoolean(track != null);
        if (track != null) {
            writeId(b, track.event); writeId(b, track.sound);
            b.writeFloat(track.volume); b.writeFloat(track.pitch);
        }
    }
}
