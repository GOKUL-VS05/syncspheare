package backend.service;

import backend.model.Device;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class DeviceService {

    private final Map<String, Device> devices = new ConcurrentHashMap<>();

    public void register(Device device) {
        device.setOnline(true);
        devices.put(device.getDeviceId(), device);
    }

    public void setOnline(String deviceId, boolean online) {
        Device device = devices.get(deviceId);
        if (device != null) {
            device.setOnline(online);
        }
    }

    public Collection<Device> getDevices() {
        return devices.values();
    }

    public Collection<Device> getDevices(String ownerEmail) {
        return devices.values().stream()
                .filter(device -> ownerEmail.equals(device.getUserEmail()))
                .toList();
    }

    public void remove(String deviceId) {
        devices.remove(deviceId);
    }

    public void setOnline(String deviceId, boolean online, String ownerEmail) {
        Device device = devices.get(deviceId);
        if (device != null && ownerEmail.equals(device.getUserEmail())) {
            device.setOnline(online);
        }
    }
}
