package backend.controller;

import org.junit.jupiter.api.Test;
import backend.service.DeviceService;
import backend.service.PairingService;
import backend.security.SyncSpherePrincipal;
import backend.websocket.NativeWebSocketHub;

import java.util.List;
import java.util.Map;
import java.security.Principal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentCaptor.forClass;

class ClipboxControllerTest {
    @Test
    void joiningAndAddingClipBroadcastsTheRoomState() {
        NativeWebSocketHub webSocketHub = mock(NativeWebSocketHub.class);
        PairingService pairingService = mock(PairingService.class);
        when(pairingService.isActiveRoomCode("ABCD23FGHJKL")).thenReturn(true);
        when(pairingService.isActiveRoomOwnedBy("ABCD23FGHJKL", "user@example.com")).thenReturn(true);
        ClipboxController controller = new ClipboxController(webSocketHub, new DeviceService(), pairingService);
        Principal principal = new SyncSpherePrincipal("user@example.com", null);

        controller.handle(Map.of(
                "type", "join",
                "room", "ABCD23FGHJKL",
                "deviceId", "device-1"
        ), "session-1", principal);
        controller.handle(Map.of(
                "type", "add",
                "room", "ABCD23FGHJKL",
                "deviceId", "device-1",
                "text", "Hello from another device"
        ), "session-1", principal);

        var stateCaptor = forClass(Map.class);
        verify(webSocketHub, times(2)).sendToTopic(
                eq("/topic/clipbox/ABCD23FGHJKL"), (Object) stateCaptor.capture());
        @SuppressWarnings("unchecked")
        Map<String, Object> finalState = (Map<String, Object>) stateCaptor.getAllValues().get(1);
        assertEquals(1, finalState.get("devices"));
        @SuppressWarnings("unchecked")
        List<ClipboxController.Clip> items = (List<ClipboxController.Clip>) finalState.get("items");
        assertEquals("Hello from another device", items.get(0).getText());
    }

    @Test
    void revokedPairingCannotJoinClipboxOrBroadcastRoomData() {
        NativeWebSocketHub webSocketHub = mock(NativeWebSocketHub.class);
        PairingService pairingService = mock(PairingService.class);
        when(pairingService.isActiveRoomCode("ABCD23FGHJKL")).thenReturn(false);
        ClipboxController controller = new ClipboxController(webSocketHub, new DeviceService(), pairingService);

        controller.handle(Map.of(
                "type", "join",
                "room", "ABCD23FGHJKL",
                "deviceId", "device-1"
        ), "session-1", new SyncSpherePrincipal("user@example.com", null));

        verify(webSocketHub, times(0)).sendToTopic(
                eq("/topic/clipbox/ABCD23FGHJKL"), org.mockito.ArgumentMatchers.any(Object.class));
    }
}
