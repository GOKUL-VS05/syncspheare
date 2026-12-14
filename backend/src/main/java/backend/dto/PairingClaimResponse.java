package backend.dto;

public record PairingClaimResponse(
        String token,
        String deviceId,
        String deviceName,
        String ownerEmail,
        String pairingCode,
        String desktopId
) {
}
