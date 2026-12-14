package backend.service;

import backend.dto.PairingChallengeResponse;
import backend.dto.PairingClaimRequest;
import backend.dto.PairingClaimResponse;
import backend.entity.DesktopInstallation;
import backend.entity.Device;
import backend.repository.DesktopInstallationRepository;
import backend.repository.DeviceRepository;
import backend.repository.ConnectionRequestRepository;
import backend.security.JwtService;
import backend.websocket.NativeWebSocketHub;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PairingServiceTest {
    @Test
    void otpPairsDeviceOnceAndIssuesRevocableDeviceToken() {
        DeviceRepository devices = mock(DeviceRepository.class);
        DesktopInstallationRepository desktops = mock(DesktopInstallationRepository.class);
        DesktopInstallation desktop = desktop("desktop-id", "user@example.com");
        when(desktops.findByDesktopIdAndOwnerEmail("desktop-id", "user@example.com"))
                .thenReturn(Optional.of(desktop));
        when(devices.findByDeviceUUID("android-device")).thenReturn(Optional.empty());
        when(devices.save(any(Device.class))).thenAnswer(invocation -> invocation.getArgument(0));
        PairingService service = new PairingService(
                devices, desktops,
                new JwtService("01234567890123456789012345678901"),
                mock(NativeWebSocketHub.class), mock(ConnectionRequestRepository.class));

        PairingChallengeResponse challenge = service.createChallenge("user@example.com", "desktop-id");
        assertEquals(challenge.pairId(), service.createChallenge("user@example.com", "desktop-id").pairId());
        PairingClaimRequest request = new PairingClaimRequest();
        request.setOtp(challenge.otp());
        request.setDeviceId("android-device");
        request.setDeviceName("Test Android");

        PairingClaimResponse paired = service.claim(request, "127.0.0.1");

        assertEquals("user@example.com", paired.ownerEmail());
        assertEquals("desktop-id", paired.desktopId());
        assertEquals(12, paired.pairingCode().length());
        assertEquals("android-device", desktop.getActiveDeviceId());
        assertTrue(desktop.getActiveSessionLastSeen() != null);
        assertTrue(new JwtService("01234567890123456789012345678901").isTokenValid(paired.token()));
        assertThrows(ResponseStatusException.class, () -> service.claim(request, "127.0.0.1"));
        assertTrue((Boolean) service.getChallengeStatus(challenge.pairId(), "user@example.com").get("paired"));
    }

    @Test
    void unpairedDeviceCanBeReassignedToNewAccount() {
        DeviceRepository devices = mock(DeviceRepository.class);
        DesktopInstallationRepository desktops = mock(DesktopInstallationRepository.class);
        when(desktops.findByDesktopIdAndOwnerEmail("desktop-id", "new-owner@example.com"))
                .thenReturn(Optional.of(desktop("desktop-id", "new-owner@example.com")));
        Device device = new Device();
        device.setDeviceUUID("android-device");
        device.setOwnerEmail("old-owner@example.com");
        when(devices.findByDeviceUUID("android-device")).thenReturn(Optional.of(device));
        when(devices.findByOwnerEmail("new-owner@example.com")).thenReturn(java.util.List.of());
        when(devices.save(any(Device.class))).thenAnswer(invocation -> invocation.getArgument(0));
        PairingService service = new PairingService(
                devices, desktops,
                new JwtService("01234567890123456789012345678901"),
                mock(NativeWebSocketHub.class), mock(ConnectionRequestRepository.class));
        PairingChallengeResponse challenge = service.createChallenge("new-owner@example.com", "desktop-id");
        PairingClaimRequest request = new PairingClaimRequest();
        request.setOtp(challenge.otp());
        request.setDeviceId("android-device");

        PairingClaimResponse response = service.claim(request, "127.0.0.1");

        assertEquals("new-owner@example.com", response.ownerEmail());
        assertEquals("new-owner@example.com", device.getOwnerEmail());
    }

    @Test
    void pairedDeviceCannotBeReassignedToAnotherAccount() {
        DeviceRepository devices = mock(DeviceRepository.class);
        DesktopInstallationRepository desktops = mock(DesktopInstallationRepository.class);
        when(desktops.findByDesktopIdAndOwnerEmail("desktop-id", "new-owner@example.com"))
                .thenReturn(Optional.of(desktop("desktop-id", "new-owner@example.com")));
        Device device = new Device();
        device.setDeviceUUID("android-device");
        device.setOwnerEmail("old-owner@example.com");
        device.setPairingCode("ABCD23FGHJKL");
        when(devices.findByDeviceUUID("android-device")).thenReturn(Optional.of(device));
        PairingService service = new PairingService(
                devices, desktops,
                new JwtService("01234567890123456789012345678901"),
                mock(NativeWebSocketHub.class), mock(ConnectionRequestRepository.class));
        PairingChallengeResponse challenge = service.createChallenge("new-owner@example.com", "desktop-id");
        PairingClaimRequest request = new PairingClaimRequest();
        request.setOtp(challenge.otp());
        request.setDeviceId("android-device");

        assertThrows(ResponseStatusException.class, () -> service.claim(request, "127.0.0.1"));
        assertEquals("old-owner@example.com", device.getOwnerEmail());
    }

    @Test
    void unlinkRevokesRoomAndRemovesDevicePairing() {
        DeviceRepository devices = mock(DeviceRepository.class);
        DesktopInstallationRepository desktops = mock(DesktopInstallationRepository.class);
        NativeWebSocketHub messaging = mock(NativeWebSocketHub.class);
        Device device = new Device();
        device.setDeviceUUID("android-device");
        device.setOwnerEmail("user@example.com");
        device.setPairingCode("ABCD23FGHJKL");
        when(devices.findByDeviceUUID("android-device")).thenReturn(Optional.of(device));
        when(devices.existsByPairingCode("ABCD23FGHJKL")).thenReturn(false);
        PairingService service = new PairingService(
                devices, desktops,
                new JwtService("01234567890123456789012345678901"),
                messaging);

        service.unpair("android-device", "user@example.com");

        assertNull(device.getPairingCode());
        assertFalse(device.isOnline());
        verify(messaging).sendToTopic(eq("/topic/pairing/android-device"), any(Object.class));
        verify(messaging).sendToTopic(eq("/topic/signal/ABCD23FGHJKL"), any(Object.class));
        verify(messaging).sendToTopic(eq("/topic/clipbox/ABCD23FGHJKL"), any(Object.class));
    }

    @Test
    void connectionRequestUnlocksDesktopOnlyAfterAndroidApproval() {
        DeviceRepository devices = mock(DeviceRepository.class);
        DesktopInstallationRepository desktops = mock(DesktopInstallationRepository.class);
        NativeWebSocketHub messaging = mock(NativeWebSocketHub.class);
        Device device = new Device();
        device.setDeviceUUID("android-device");
        device.setOwnerEmail("user@example.com");
        device.setDeviceName("Test Android");
        device.setPairingCode("ABCD23FGHJKL");
        when(desktops.findByDesktopIdAndOwnerEmail("desktop-id", "user@example.com"))
                .thenReturn(Optional.of(desktop("desktop-id")));
        when(devices.findByDeviceUUID("android-device")).thenReturn(Optional.of(device));
        PairingService service = new PairingService(
                devices, desktops,
                new JwtService("01234567890123456789012345678901"),
                messaging);

        String requestId = service.requestConnection(
                "android-device", "user@example.com", "desktop-id").get("requestId");

        assertEquals("PENDING", service.getConnectionStatus(requestId, "user@example.com").get("status"));
        assertEquals("desktop-id", service.getConnectionStatus(requestId, "user@example.com").get("desktopId"));
        assertThrows(ResponseStatusException.class, () -> service.respondToConnection(
                requestId, "android-device", "another-desktop", true));
        assertEquals("APPROVED", service.respondToConnection(
                requestId, "android-device", "desktop-id", true).get("status"));
        assertEquals("APPROVED", service.getConnectionStatus(requestId, "user@example.com").get("status"));
        verify(messaging, times(2)).sendToTopic(eq("/topic/pairing/android-device"), any(Object.class));
    }

    @Test
    void androidCanRequestConnectionAndDesktopCanApproveIt() {
        DeviceRepository devices = mock(DeviceRepository.class);
        DesktopInstallationRepository desktops = mock(DesktopInstallationRepository.class);
        NativeWebSocketHub messaging = mock(NativeWebSocketHub.class);
        Device device = new Device();
        device.setDeviceUUID("android-device");
        device.setOwnerEmail("user@example.com");
        device.setDeviceName("Test Android");
        device.setPairingCode("ABCD23FGHJKL");
        when(desktops.findByDesktopIdAndOwnerEmail("desktop-id", "user@example.com"))
                .thenReturn(Optional.of(desktop("desktop-id")));
        when(desktops.findByDesktopIdAndOwnerEmail("another-desktop", "user@example.com"))
                .thenReturn(Optional.of(desktop("another-desktop")));
        when(devices.findByDeviceUUID("android-device")).thenReturn(Optional.of(device));
        PairingService service = new PairingService(
                devices, desktops,
                new JwtService("01234567890123456789012345678901"),
                messaging);

        String requestId = service.requestConnectionFromDevice(
                "android-device", "user@example.com", "desktop-id")
                .get("requestId");

        assertEquals("ANDROID", service.getConnectionStatus(requestId, "user@example.com").get("requestedBy"));
        assertEquals(1, service.getPendingConnectionRequests("user@example.com", "desktop-id").size());
        assertTrue(service.getPendingConnectionRequests("user@example.com", "another-desktop").isEmpty());
        assertThrows(ResponseStatusException.class, () -> service.respondToConnectionAsOwner(
                requestId, "user@example.com", "another-desktop", true));
        assertEquals("APPROVED", service.respondToConnectionAsOwner(
                requestId, "user@example.com", "desktop-id", true).get("status"));
    }

    @Test
    void disconnectingDesktopSessionClearsPresenceAndEndsRemoteAccess() {
        DeviceRepository devices = mock(DeviceRepository.class);
        DesktopInstallationRepository desktops = mock(DesktopInstallationRepository.class);
        ConnectionRequestRepository requests = mock(ConnectionRequestRepository.class);
        NativeWebSocketHub messaging = mock(NativeWebSocketHub.class);
        Device device = new Device();
        device.setDeviceUUID("android-device");
        device.setOwnerEmail("user@example.com");
        device.setPairingCode("ABCD23FGHJKL");
        DesktopInstallation desktop = desktop("desktop-id");
        desktop.setActiveDeviceId("android-device");
        when(devices.findByDeviceUUID("android-device")).thenReturn(Optional.of(device));
        when(desktops.findByDesktopIdAndOwnerEmail("desktop-id", "user@example.com"))
                .thenReturn(Optional.of(desktop));
        when(requests.findByOwnerEmailAndDesktopId("user@example.com", "desktop-id"))
                .thenReturn(java.util.List.of());
        PairingService service = new PairingService(
                devices, desktops,
                new JwtService("01234567890123456789012345678901"),
                messaging, requests);

        service.disconnectActiveConnection("desktop-id", "android-device", "user@example.com");

        assertNull(desktop.getActiveDeviceId());
        assertNull(desktop.getActiveSessionLastSeen());
        verify(messaging).sendToTopic(eq("/topic/pairing/android-device"), any(Object.class));
        verify(messaging).sendToTopic(eq("/topic/signal/ABCD23FGHJKL"), any(Object.class));
    }

    private DesktopInstallation desktop(String desktopId) {
        return desktop(desktopId, "user@example.com");
    }

    private DesktopInstallation desktop(String desktopId, String ownerEmail) {
        DesktopInstallation desktop = new DesktopInstallation();
        desktop.setDesktopId(desktopId);
        desktop.setOwnerEmail(ownerEmail);
        return desktop;
    }

}
