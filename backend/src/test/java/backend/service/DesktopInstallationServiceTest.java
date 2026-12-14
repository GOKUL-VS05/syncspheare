package backend.service;

import backend.dto.DesktopDeviceResponse;
import backend.dto.DesktopHeartbeatRequest;
import backend.dto.DesktopSessionRequest;
import backend.entity.DesktopInstallation;
import backend.entity.Device;
import backend.repository.DesktopInstallationRepository;
import backend.repository.DeviceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DesktopInstallationServiceTest {
    @Test
    void heartbeatRegistersDesktopUnderTheAuthenticatedAccount() {
        DesktopInstallationRepository desktops = mock(DesktopInstallationRepository.class);
        DeviceRepository devices = mock(DeviceRepository.class);
        when(desktops.findByDesktopId("desktop-id")).thenReturn(Optional.empty());
        when(desktops.save(any(DesktopInstallation.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        DesktopInstallationService service = new DesktopInstallationService(desktops, devices);

        service.heartbeat("owner@example.com",
                new DesktopHeartbeatRequest("desktop-id", "Windows desktop"));

        verify(desktops).save(org.mockito.ArgumentMatchers.argThat(desktop ->
                "owner@example.com".equals(desktop.getOwnerEmail())
                        && "Windows desktop".equals(desktop.getDeviceName())
                        && desktop.getLastSeen() != null));
    }

    @Test
    void desktopInstallationCannotBeClaimedByAnotherAccount() {
        DesktopInstallationRepository desktops = mock(DesktopInstallationRepository.class);
        DesktopInstallation existing = new DesktopInstallation();
        existing.setDesktopId("desktop-id");
        existing.setOwnerEmail("first@example.com");
        when(desktops.findByDesktopId("desktop-id")).thenReturn(Optional.of(existing));
        DesktopInstallationService service = new DesktopInstallationService(
                desktops, mock(DeviceRepository.class));

        assertThrows(ResponseStatusException.class, () -> service.heartbeat(
                "second@example.com",
                new DesktopHeartbeatRequest("desktop-id", "Other desktop")));
    }

    @Test
    void onlyRecentSessionsWithAnOwnedPairedPhoneAreReportedConnected() {
        DesktopInstallationRepository desktops = mock(DesktopInstallationRepository.class);
        DeviceRepository devices = mock(DeviceRepository.class);
        LocalDateTime now = LocalDateTime.now();
        DesktopInstallation active = desktop("active-desktop", "phone-id", now, now);
        DesktopInstallation expired = desktop(
                "expired-desktop", "phone-id", now.minusMinutes(2), now.minusMinutes(2));
        Device phone = new Device();
        phone.setDeviceUUID("phone-id");
        phone.setDeviceName("Pixel");
        phone.setOwnerEmail("owner@example.com");
        phone.setPairingCode("ABCD23FGHJKL");
        when(desktops.findByOwnerEmailOrderByCreatedAtAsc("owner@example.com"))
                .thenReturn(List.of(active, expired));
        when(devices.findByDeviceUUID("phone-id")).thenReturn(Optional.of(phone));
        DesktopInstallationService service = new DesktopInstallationService(desktops, devices);

        List<DesktopDeviceResponse> result = service.getInstallations("owner@example.com");

        assertTrue(result.get(0).online());
        assertTrue(result.get(0).connected());
        assertEquals("Pixel", result.get(0).activeDeviceName());
        assertFalse(result.get(1).online());
        assertFalse(result.get(1).connected());
    }

    @Test
    void activeSessionRequiresAPairedPhoneOwnedByTheSameAccount() {
        DesktopInstallationRepository desktops = mock(DesktopInstallationRepository.class);
        DeviceRepository devices = mock(DeviceRepository.class);
        DesktopInstallation desktop = desktop("desktop-id", null, LocalDateTime.now(), null);
        desktop.setOwnerEmail("owner@example.com");
        Device phone = new Device();
        phone.setDeviceUUID("phone-id");
        phone.setOwnerEmail("someone-else@example.com");
        phone.setPairingCode("ABCD23FGHJKL");
        when(desktops.findByDesktopIdAndOwnerEmail("desktop-id", "owner@example.com"))
                .thenReturn(Optional.of(desktop));
        when(devices.findByDeviceUUID("phone-id")).thenReturn(Optional.of(phone));
        DesktopInstallationService service = new DesktopInstallationService(desktops, devices);

        assertThrows(ResponseStatusException.class, () -> service.updateSession(
                "owner@example.com", "desktop-id", new DesktopSessionRequest("phone-id", true)));
    }

    private DesktopInstallation desktop(
            String desktopId,
            String activeDeviceId,
            LocalDateTime lastSeen,
            LocalDateTime activeSessionLastSeen
    ) {
        DesktopInstallation desktop = new DesktopInstallation();
        desktop.setDesktopId(desktopId);
        desktop.setDeviceName("Desktop");
        desktop.setOwnerEmail("owner@example.com");
        desktop.setLastSeen(lastSeen);
        desktop.setActiveDeviceId(activeDeviceId);
        desktop.setActiveSessionLastSeen(activeSessionLastSeen);
        return desktop;
    }
}
