package backend.websocket;

import backend.controller.ClipboxController;
import backend.controller.SignalingController;
import backend.controller.WebSocketController;
import backend.entity.Device;
import backend.model.Message;
import backend.model.SignalMessage;
import backend.repository.DeviceRepository;
import backend.security.JwtService;
import backend.security.SyncSpherePrincipal;
import backend.service.PairingService;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class NativeWebSocketHandler extends TextWebSocketHandler {
    private static final int MAX_FRAME_CHARS = 1_000_000;
    private static final Pattern SIGNAL_TOPIC = Pattern.compile("^/topic/signal/([A-Z0-9]{12})$");
    private static final Pattern CLIPBOX_TOPIC = Pattern.compile("^/topic/clipbox/([A-Z0-9]{4,12})(/errors)?$");
    private static final Pattern PAIRING_TOPIC = Pattern.compile("^/topic/pairing/([A-Za-z0-9-]{1,64})$");
    private static final Pattern MESSAGES_TOPIC = Pattern.compile("^/topic/messages/([^/]+)$");

    private final NativeWebSocketHub hub;
    private final JwtService jwtService;
    private final DeviceRepository deviceRepository;
    private final PairingService pairingService;
    private final SignalingController signalingController;
    private final ClipboxController clipboxController;
    private final WebSocketController webSocketController;
    private final ObjectMapper objectMapper;

    public NativeWebSocketHandler(
            NativeWebSocketHub hub,
            JwtService jwtService,
            DeviceRepository deviceRepository,
            PairingService pairingService,
            SignalingController signalingController,
            ClipboxController clipboxController,
            WebSocketController webSocketController,
            ObjectMapper objectMapper
    ) {
        this.hub = hub;
        this.jwtService = jwtService;
        this.deviceRepository = deviceRepository;
        this.pairingService = pairingService;
        this.signalingController = signalingController;
        this.clipboxController = clipboxController;
        this.webSocketController = webSocketController;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(MAX_FRAME_CHARS);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        if (message.getPayloadLength() > MAX_FRAME_CHARS) {
            closeWithError(session, "frame_too_large", "WebSocket frame is too large.");
            return;
        }

        JsonNode frame;
        try {
            frame = objectMapper.readTree(message.getPayload());
        } catch (JacksonException error) {
            sendError(session, "invalid_json", "Send one valid JSON object per WebSocket frame.");
            return;
        }
        if (frame == null || !frame.isObject()) {
            sendError(session, "invalid_frame", "A JSON object is required.");
            return;
        }

        String command = frame.path("command").asText("");
        SyncSpherePrincipal principal = hub.principal(session.getId());
        if (principal == null) {
            if (!"AUTH".equals(command)) {
                closeWithError(session, "authentication_required", "Authenticate before sending WebSocket commands.");
                return;
            }
            authenticate(session, frame);
            return;
        }
        if (!isCurrent(principal)) {
            closeWithError(session, "session_revoked", "This paired device is no longer authorized.");
            return;
        }

        switch (command) {
            case "SUBSCRIBE" -> subscribe(session, principal, frame.path("destination").asText(""));
            case "UNSUBSCRIBE" -> hub.unsubscribe(session.getId(), frame.path("destination").asText(""));
            case "SEND" -> dispatch(session, principal, frame);
            case "PING" -> hub.sendToSession(session.getId(), Map.of("command", "PONG"));
            default -> sendError(session, "unsupported_command", "Unsupported WebSocket command.");
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        hub.remove(session.getId());
        clipboxController.onDisconnect(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        hub.remove(session.getId());
        clipboxController.onDisconnect(session.getId());
        if (session.isOpen()) session.close(CloseStatus.SERVER_ERROR);
    }

    private void authenticate(WebSocketSession session, JsonNode frame) throws Exception {
        String token = frame.path("token").asText("");
        if (token.isBlank()) token = cookieToken(session);
        if (!jwtService.isTokenValid(token)) {
            closeWithError(session, "invalid_token", "The bearer token is invalid or expired.");
            return;
        }

        SyncSpherePrincipal principal = new SyncSpherePrincipal(
                jwtService.extractEmail(token),
                jwtService.extractDeviceId(token)
        );
        if (!isCurrent(principal)) {
            closeWithError(session, "session_revoked", "This paired device is no longer authorized.");
            return;
        }
        hub.register(session, principal);
        hub.sendToSession(session.getId(), Map.of("command", "CONNECTED"));
    }

    private String cookieToken(WebSocketSession session) {
        String cookieHeader = session.getHandshakeHeaders().getFirst(HttpHeaders.COOKIE);
        if (cookieHeader == null) return "";
        for (String part : cookieHeader.split(";")) {
            String[] pair = part.trim().split("=", 2);
            if (pair.length == 2 && "syncsphere_session".equals(pair[0])) return pair[1];
        }
        return "";
    }

    private void subscribe(WebSocketSession session, SyncSpherePrincipal principal, String destination) {
        if (!isAuthorizedDestination(destination, principal)) {
            sendError(session, "subscription_denied", "You are not authorized to subscribe to this destination.");
            return;
        }
        hub.subscribe(session.getId(), destination);
        hub.sendToSession(session.getId(), Map.of(
                "command", "SUBSCRIBED",
                "destination", destination
        ));
    }

    private void dispatch(WebSocketSession session, SyncSpherePrincipal principal, JsonNode frame)
            throws JacksonException {
        String destination = frame.path("destination").asText("");
        JsonNode body = frame.get("body");
        if (body == null || !body.isObject()) {
            sendError(session, "invalid_body", "The WebSocket command body must be a JSON object.");
            return;
        }

        switch (destination) {
            case "/app/signal" -> {
                SignalMessage signal = objectMapper.treeToValue(body, SignalMessage.class);
                String room = signal.getSessionId();
                if (room == null || !hasRoomAccess(room, principal)
                        || !hub.isSubscribed(session.getId(), "/topic/signal/" + room)) {
                    sendError(session, "signal_denied", "Join an authorized signaling room before sending.");
                    return;
                }
                signalingController.signal(signal, principal);
            }
            case "/app/clipbox" -> {
                Map<String, Object> clipboxMessage = objectMapper.convertValue(
                        body, new TypeReference<>() {});
                String room = clipboxMessage.get("room") instanceof String value ? value.toUpperCase() : "";
                if (!hasRoomAccess(room, principal)
                        || !hub.isSubscribed(session.getId(), "/topic/clipbox/" + room)) {
                    sendError(session, "clipbox_denied", "Join an authorized Clipbox room before sending.");
                    return;
                }
                clipboxController.handle(clipboxMessage, session.getId(), principal);
            }
            case "/app/send" -> {
                Message userMessage = objectMapper.treeToValue(body, Message.class);
                webSocketController.sendMessage(userMessage, principal);
            }
            default -> sendError(session, "destination_denied", "This WebSocket destination is not available.");
        }
    }

    private boolean isAuthorizedDestination(String destination, SyncSpherePrincipal principal) {
        Matcher signal = SIGNAL_TOPIC.matcher(destination);
        if (signal.matches()) return hasRoomAccess(signal.group(1), principal);

        Matcher clipbox = CLIPBOX_TOPIC.matcher(destination);
        if (clipbox.matches()) return hasRoomAccess(clipbox.group(1), principal);

        Matcher pairing = PAIRING_TOPIC.matcher(destination);
        if (pairing.matches()) return pairing.group(1).equals(principal.deviceId());

        Matcher messages = MESSAGES_TOPIC.matcher(destination);
        return messages.matches() && messages.group(1).equals(principal.email());
    }

    private boolean hasRoomAccess(String room, SyncSpherePrincipal principal) {
        if (room == null || !pairingService.isActiveRoomOwnedBy(room, principal.email())) return false;
        if (principal.deviceId() == null) return true;
        return deviceRepository.findByDeviceUUID(principal.deviceId())
                .filter(device -> principal.email().equals(device.getOwnerEmail()))
                .map(Device::getPairingCode)
                .filter(room::equals)
                .isPresent();
    }

    private boolean isCurrent(SyncSpherePrincipal principal) {
        if (principal.deviceId() == null) return true;
        return deviceRepository.findByDeviceUUID(principal.deviceId())
                .filter(device -> principal.email().equals(device.getOwnerEmail()))
                .map(Device::getPairingCode)
                .filter(code -> code != null && code.matches("[A-Z0-9]{12}"))
                .isPresent();
    }

    private void sendError(WebSocketSession session, String code, String message) {
        hub.sendToSocket(session, Map.of(
                "command", "ERROR",
                "code", code,
                "message", message
        ));
    }

    private void closeWithError(WebSocketSession session, String code, String message) throws Exception {
        sendError(session, code, message);
        session.close(CloseStatus.POLICY_VIOLATION);
    }
}
