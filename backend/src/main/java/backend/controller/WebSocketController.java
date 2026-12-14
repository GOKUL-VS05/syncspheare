package backend.controller;

import backend.model.Message;
import backend.websocket.NativeWebSocketHub;
import org.springframework.stereotype.Component;

import java.security.Principal;

@Component
public class WebSocketController {
    private final NativeWebSocketHub webSocketHub;

    public WebSocketController(NativeWebSocketHub webSocketHub) {
        this.webSocketHub = webSocketHub;
    }

    public void sendMessage(Message message, Principal principal) {
        message.setSender(principal.getName());
        webSocketHub.sendToTopic("/topic/messages/" + principal.getName(), message);
    }
}