package backend.controller;

import backend.model.SignalMessage;
import backend.security.SyncSpherePrincipal;
import backend.service.PairingService;
import backend.websocket.NativeWebSocketHub;
import org.springframework.stereotype.Component;

import java.security.Principal;

@Component
public class SignalingController {
    private final NativeWebSocketHub webSocketHub;
    private final PairingService pairingService;

    public SignalingController(NativeWebSocketHub webSocketHub, PairingService pairingService) {
        this.webSocketHub = webSocketHub;
        this.pairingService = pairingService;
    }

    public void signal(SignalMessage message, Principal authenticatedPrincipal) {
        if (message.getSessionId() == null || message.getSessionId().isBlank()) return;
        if (!(authenticatedPrincipal instanceof SyncSpherePrincipal principal)
                || !pairingService.isActiveRoomOwnedBy(message.getSessionId(), principal.email())) {
            return;
        }
        if (principal.deviceId() != null) {
            if (!principal.deviceId().equals(message.getSenderId())) return;
            message.setSenderId(principal.deviceId());
        } else if (pairingService.isOwnedDevice(message.getSenderId(), principal.email())) {
            return;
        }
        webSocketHub.sendToTopic("/topic/signal/" + message.getSessionId(), message);
    }
}
