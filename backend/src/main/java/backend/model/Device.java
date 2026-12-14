package backend.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class Device {

    @NotBlank
    @Size(max = 64)
    @Pattern(regexp = "[A-Za-z0-9-]+")
    private String deviceId;
    @NotBlank
    @Size(max = 120)
    private String deviceName;
    @NotBlank
    @Pattern(regexp = "[A-Za-z-]+")
    private String deviceType; // LAPTOP, MOBILE
    private String userEmail;
    private boolean online;

    public Device() {
    }

    public Device(String deviceId, String deviceName, String deviceType,
                  String userEmail, boolean online) {
        this.deviceId = deviceId;
        this.deviceName = deviceName;
        this.deviceType = deviceType;
        this.userEmail = userEmail;
        this.online = online;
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

    public String getDeviceType() {
        return deviceType;
    }

    public void setDeviceType(String deviceType) {
        this.deviceType = deviceType;
    }

    public String getUserEmail() {
        return userEmail;
    }

    public void setUserEmail(String userEmail) {
        this.userEmail = userEmail;
    }

    public boolean isOnline() {
        return online;
    }

    public void setOnline(boolean online) {
        this.online = online;
    }
}
