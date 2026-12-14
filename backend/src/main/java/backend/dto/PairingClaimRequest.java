package backend.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class PairingClaimRequest {
    @Size(max = 64)
    @Pattern(regexp = "[A-Za-z0-9-]+")
    private String pairId;
    @Size(max = 128)
    @Pattern(regexp = "[A-Za-z0-9_-]+")
    private String secret;
    @Pattern(regexp = "\\d{8}")
    private String otp;
    @Size(max = 64)
    @Pattern(regexp = "[A-Za-z0-9-]+")
    private String deviceId;
    @Size(max = 80)
    private String deviceName;

    public String getPairId() {
        return pairId;
    }

    public void setPairId(String pairId) {
        this.pairId = pairId;
    }

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public String getOtp() {
        return otp;
    }

    public void setOtp(String otp) {
        this.otp = otp;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public void setDeviceId(String deviceId) {
        this.deviceId = deviceId;
    }

    public String getDeviceName() {
        return deviceName;
    }

    public void setDeviceName(String deviceName) {
        this.deviceName = deviceName;
    }
}
