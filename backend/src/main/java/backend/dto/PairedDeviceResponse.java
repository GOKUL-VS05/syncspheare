package backend.dto;

import java.time.LocalDateTime;

public record PairedDeviceResponse(
        String deviceId,
        String deviceName,
        String pairingCode,
        LocalDateTime pairedAt
) {
}
