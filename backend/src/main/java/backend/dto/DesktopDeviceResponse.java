package backend.dto;

import java.time.LocalDateTime;

public record DesktopDeviceResponse(
        String desktopId,
        String deviceName,
        boolean online,
        boolean connected,
        String activeDeviceId,
        String activeDeviceName,
        LocalDateTime pairedAt
) {
}
