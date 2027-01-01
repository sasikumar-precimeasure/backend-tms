package com.tmsbackend.domain.model;

import java.time.Instant;
import java.util.List;

// Mirrors tms/src/domain/entities/Device2241BRegisterMap.ts's
// Device2241BReadings - one snapshot per push interval per 2241B device.
// channels always describes CH1..CH16 in order (fewer if the client sent
// fewer); temperatures are already scaled to °C.
public record Device2241BReading(
        String deviceId,
        Instant recordedAt,
        Boolean autoMode,
        Double fanSetpoint,
        Double fanDiff,
        Double alarmSetpoint,
        Double alarmDiff,
        Double tripSetpoint,
        Double tripDiff,
        Double scanSpeed,
        Double currentOutputChannel,
        Double fanRelayDelay,
        Double alarmRelayDelay,
        Double tripRelayDelay,
        Integer channelEnableMask,
        List<Channel> channels) {

    public static final int CHANNEL_COUNT = 16;

    public record Channel(int channel, Boolean enabled, Double temperature, Double temperatureMax, Integer status) {
    }

    // The reading for CHn (1-based), or null if not present.
    public Channel channel(int n) {
        if (channels == null) return null;
        return channels.stream().filter(c -> c.channel() == n).findFirst().orElse(null);
    }

    public boolean isChannelEnabled(int n) {
        if (channelEnableMask != null) return ((channelEnableMask >> (n - 1)) & 1) == 1;
        Channel c = channel(n);
        return c != null && Boolean.TRUE.equals(c.enabled());
    }
}
