package backend.websocket;

import backend.controller.ClipboxController;
import backend.controller.SignalingController;
import backend.controller.WebSocketController;
import backend.repository.DeviceRepository;
import backend.security.JwtService;
import backend.security.SyncSpherePrincipal;
import backend.service.PairingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NativeWebSocketHandlerTest {
    private final NativeWebSocketHub hub = mock(NativeWebSocketHub.class);
    private final JwtService jwtService = mock(JwtService.class);
    private final DeviceRepository deviceRepository = mock(DeviceRepository.class);
    private final PairingService pairingService = mock(PairingService.class);
    private final SignalingController signalingController = mock(SignalingController.class);
    private final ClipboxController clipboxController = mock(ClipboxController.class);
    private final WebSocketController webSocketController = mock(WebSocketController.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final WebSocketSession session = mock(WebSocketSession.class);
    private NativeWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        when(session.getId()).thenReturn("session-1");
        handler = new NativeWebSocketHandler(
                hub,
                jwtService,
                deviceRepository,
                pairingService,
                signalingController,
                clipboxController,
                webSocketController,
                objectMapper
        );
    }

    @Test
    void authenticatesAndRegistersAccountSession() throws Exception {
        when(hub.principal("session-1")).thenReturn(null);
        when(jwtService.isTokenValid("valid-token")).thenReturn(true);
        when(jwtService.extractEmail("valid-token")).thenReturn("user@example.com");
        when(jwtService.extractDeviceId("valid-token")).thenReturn(null);

        handler.handleTextMessage(session, new TextMessage(
                "{\"command\":\"AUTH\",\"token\":\"valid-token\"}"));

        verify(hub).register(eq(session), eq(new SyncSpherePrincipal("user@example.com", null)));
        verify(hub).sendToSession("session-1", Map.of("command", "CONNECTED"));
    }

    @Test
    void allowsTextFramesUpToTheHandlerLimit() throws Exception {
        handler.afterConnectionEstablished(session);

        verify(session).setTextMessageSizeLimit(1_000_000);
    }

    @Test
    void subscribesOnlyToRoomsOwnedByTheAuthenticatedAccount() throws Exception {
        when(hub.principal("session-1"))
                .thenReturn(new SyncSpherePrincipal("user@example.com", null));
        when(pairingService.isActiveRoomOwnedBy("ABCD23FGHJKL", "user@example.com"))
                .thenReturn(true);

        handler.handleTextMessage(session, new TextMessage(
                "{\"command\":\"SUBSCRIBE\",\"destination\":\"/topic/signal/ABCD23FGHJKL\"}"));

        verify(hub).subscribe("session-1", "/topic/signal/ABCD23FGHJKL");
    }

    @Test
    void rejectsSubscriptionToAnotherAccountsRoom() throws Exception {
        when(hub.principal("session-1"))
                .thenReturn(new SyncSpherePrincipal("user@example.com", null));
        when(pairingService.isActiveRoomOwnedBy("ABCD23FGHJKL", "user@example.com"))
                .thenReturn(false);

        handler.handleTextMessage(session, new TextMessage(
                "{\"command\":\"SUBSCRIBE\",\"destination\":\"/topic/signal/ABCD23FGHJKL\"}"));

        verify(hub, never()).subscribe(any(), any());
        verify(hub).sendToSocket(eq(session), eq(Map.of(
                "command", "ERROR",
                "code", "subscription_denied",
                "message", "You are not authorized to subscribe to this destination."
        )));
    }

    @Test
    void routesSignalsOnlyAfterAuthorizedRoomSubscription() throws Exception {
        when(hub.principal("session-1"))
                .thenReturn(new SyncSpherePrincipal("user@example.com", null));
        when(pairingService.isActiveRoomOwnedBy("ABCD23FGHJKL", "user@example.com"))
                .thenReturn(true);
        when(hub.isSubscribed("session-1", "/topic/signal/ABCD23FGHJKL")).thenReturn(true);

        handler.handleTextMessage(session, new TextMessage(
                "{\"command\":\"SEND\",\"destination\":\"/app/signal\",\"body\":{"
                        + "\"sessionId\":\"ABCD23FGHJKL\",\"senderId\":\"desktop\","
                        + "\"type\":\"OFFER\",\"payload\":\"{}\"}}"));

        verify(signalingController).signal(any(), eq(new SyncSpherePrincipal("user@example.com", null)));
    }
}
