package dev.musicsync.client;

/** NTP-style midpoint estimate using monotonic clocks; wall-clock settings do not matter. */
public final class ServerClock {
    private long pending = Long.MIN_VALUE;
    private long offset;
    private long bestRtt = Long.MAX_VALUE;
    private long sampledAt = Long.MIN_VALUE;

    public void sent(long now) { pending = now; }

    public boolean accept(long echo, long serverTime, long now) {
        if (echo != pending || now < echo || now - echo > 5_000) return false;
        pending = Long.MIN_VALUE;
        long rtt = now - echo;
        if (rtt <= bestRtt || sampledAt == Long.MIN_VALUE || now - sampledAt > 60_000) {
            bestRtt = rtt;
            offset = serverTime - (echo + rtt / 2);
            sampledAt = now;
        }
        return true;
    }

    public boolean ready() { return sampledAt != Long.MIN_VALUE; }
    public long localDeadline(long serverTime) { return serverTime - offset; }
}
