package backend.dto;

public record PairingChallengeResponse(String pairId, String secret, String otp, String expiresAt) {
}
