package backend.service;

import backend.dto.DesktopDeviceResponse;
import backend.dto.DesktopHeartbeatRequest;
import backend.dto.DesktopSessionRequest;
import backend.entity.DesktopInstallation;
import backend.entity.Device;
import backend.repository.DesktopInstallationRepository;
import backend.repository.DeviceRepository;
import backend.websocket.NativeWebSocketHub;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class DesktopInstallationService {
    private static final long PRESENCE_TTL_SECONDS = 30;

    private final DesktopInstallationRepository desktopRepository;
    private final DeviceRepository deviceRepository;
    private final NativeWebSocketHub webSocketHub;

    public DesktopInstallationService(
            DesktopInstallationRepository desktopRepository,
            DeviceRepository deviceRepository
    ) {
        this(desktopRepository, deviceRepository, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public DesktopInstallationService(
            DesktopInstallationRepository desktopRepository,
            DeviceRepository deviceRepository,
            NativeWebSocketHub webSocketHub
    ) {
        this.desktopRepository = desktopRepository;
        this.deviceRepository = deviceRepository;
        this.webSocketHub = webSocketHub;
    }

    @Transactional
    public void heartbeat(String ownerEmail, DesktopHeartbeatRequest request) {
        DesktopInstallation desktop = desktopRepository.findByDesktopId(request.desktopId())
                .orElseGet(DesktopInstallation::new);
        if (desktop.getOwnerEmail() != null && !ownerEmail.equals(desktop.getOwnerEmail())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This desktop belongs to another account.");
        }
        desktop.setDesktopId(request.desktopId());
        desktop.setOwnerEmail(ownerEmail);
        desktop.setDeviceName(request.deviceName().trim());
        desktop.setLastSeen(LocalDateTime.now());
        desktopRepository.save(desktop);
    }

    @Transactional
    public void updateSession(
            String ownerEmail,
            String desktopId,
            DesktopSessionRequest request
    ) {
        DesktopInstallation desktop = desktopRepository.findByDesktopIdAndOwnerEmail(desktopId, ownerEmail)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Desktop installation not found."));
        if (request.connected()) {
            Device androidDevice = findOwnedPairedDevice(request.deviceId(), ownerEmail);
            String previousDeviceId = desktop.getActiveDeviceId();
            if (previousDeviceId != null
                    && !previousDeviceId.equals(androidDevice.getDeviceUUID())
                    && webSocketHub != null) {
                webSocketHub.sendToTopic(
                        "/topic/pairing/" + previousDeviceId,
                        java.util.Map.of(
                                "type", "connect_response",
                                "requestId", "",
                                "desktopId", desktopId,
                                "approved", false,
                                "disconnected", true
                        )
                );
            }
            desktop.setActiveDeviceId(androidDevice.getDeviceUUID());
            desktop.setActiveSessionLastSeen(LocalDateTime.now());
        } else if (request.deviceId() == null
                || request.deviceId().equals(desktop.getActiveDeviceId())) {
            String disconnectedDeviceId = desktop.getActiveDeviceId();
            desktop.setActiveDeviceId(null);
            desktop.setActiveSessionLastSeen(null);
            if (disconnectedDeviceId != null && webSocketHub != null) {
                webSocketHub.sendToTopic(
                        "/topic/pairing/" + disconnectedDeviceId,
                        java.util.Map.of(
                                "type", "connect_response",
                                "requestId", "",
                                "desktopId", desktopId,
                                "approved", false,
                                "disconnected", true
                        )
                );
            }
        }
        desktopRepository.save(desktop);
    }

    @Transactional(readOnly = true)
    public List<DesktopDeviceResponse> getInstallations(String ownerEmail) {
        LocalDateTime cutoff = LocalDateTime.now().minusSeconds(PRESENCE_TTL_SECONDS);
        return desktopRepository.findByOwnerEmailOrderByCreatedAtAsc(ownerEmail).stream()
                .map(desktop -> toResponse(desktop, ownerEmail, cutoff))
                .toList();
    }

    private DesktopDeviceResponse toResponse(
            DesktopInstallation desktop,
            String ownerEmail,
            LocalDateTime cutoff
    ) {
        boolean recentlySeen = desktop.getLastSeen() != null && desktop.getLastSeen().isAfter(cutoff);
        String activeDeviceName = "";
        boolean connected = false;
        if (recentlySeen
                && desktop.getActiveDeviceId() != null
                && desktop.getActiveSessionLastSeen() != null
                && desktop.getActiveSessionLastSeen().isAfter(cutoff)) {
            Device activeDevice = deviceRepository.findByDeviceUUID(desktop.getActiveDeviceId())
                    .filter(device -> ownerEmail.equals(device.getOwnerEmail()))
                    .filter(device -> device.getPairingCode() != null)
                    .orElse(null);
            if (activeDevice != null) {
                connected = true;
                activeDeviceName = activeDevice.getDeviceName();
            }
        }
        return new DesktopDeviceResponse(
                desktop.getDesktopId(),
                desktop.getDeviceName(),
                recentlySeen,
                connected,
                connected ? desktop.getActiveDeviceId() : "",
                activeDeviceName,
                desktop.getCreatedAt()
        );
    }

    private Device findOwnedPairedDevice(String deviceId, String ownerEmail) {
        if (deviceId == null || deviceId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "An Android device is required for an active session.");
        }
        return deviceRepository.findByDeviceUUID(deviceId)
                .filter(device -> ownerEmail.equals(device.getOwnerEmail()))
                .filter(device -> device.getPairingCode() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "This Android device is not paired to the account."));
    }
}
