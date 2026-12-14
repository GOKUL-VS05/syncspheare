package backend.websocket;

import backend.security.SyncSpherePrincipal;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class NativeWebSocketHub {
    private static final Logger logger = LoggerFactory.getLogger(NativeWebSocketHub.class);

    private final ObjectMapper objectMapper;
    private final Map<String, ClientConnection> connections = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> subscribers = new ConcurrentHashMap<>();

    public NativeWebSocketHub(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void register(WebSocketSession session, SyncSpherePrincipal principal) {
        connections.put(session.getId(), new ClientConnection(session, principal));
    }

    public SyncSpherePrincipal principal(String sessionId) {
        ClientConnection connection = connections.get(sessionId);
        return connection == null ? null : connection.principal;
    }

    public void subscribe(String sessionId, String destination) {
        ClientConnection connection = connections.get(sessionId);
        if (connection == null) return;
        connection.subscriptions.add(destination);
        subscribers.computeIfAbsent(destination, ignored -> ConcurrentHashMap.newKeySet()).add(sessionId);
    }

    public void unsubscribe(String sessionId, String destination) {
        ClientConnection connection = connections.get(sessionId);
        if (connection == null || !connection.subscriptions.remove(destination)) return;
        removeSubscriber(destination, sessionId);
    }

    public boolean isSubscribed(String sessionId, String destination) {
        ClientConnection connection = connections.get(sessionId);
        return connection != null && connection.subscriptions.contains(destination);
    }

    public void sendToTopic(String destination, Object body) {
        Set<String> recipients = subscribers.get(destination);
        if (recipients == null) return;
        for (String sessionId : recipients) {
            send(sessionId, Map.of(
                    "command", "MESSAGE",
                    "destination", destination,
                    "body", body
            ));
        }
    }

    public void sendToSession(String sessionId, Object frame) {
        ClientConnection connection = connections.get(sessionId);
        if (connection != null) send(connection.session, frame);
    }

    public void sendToSocket(WebSocketSession session, Object frame) {
        send(session, frame);
    }

    public void remove(String sessionId) {
        ClientConnection removed = connections.remove(sessionId);
        if (removed == null) return;
        for (String destination : removed.subscriptions) {
            removeSubscriber(destination, sessionId);
        }
    }

    private void send(String sessionId, Object frame) {
        ClientConnection connection = connections.get(sessionId);
        if (connection == null || !connection.session.isOpen()) return;
        send(connection.session, frame);
    }

    private void send(WebSocketSession session, Object frame) {
        if (!session.isOpen()) return;
        try {
            String json = objectMapper.writeValueAsString(frame);
            synchronized (session) {
                if (session.isOpen()) {
                    session.sendMessage(new TextMessage(json));
                }
            }
        } catch (JacksonException error) {
            logger.error("Could not encode a native WebSocket frame.", error);
        } catch (IOException error) {
            logger.warn("Could not deliver a native WebSocket frame.");
            remove(session.getId());
        }
    }

    private void removeSubscriber(String destination, String sessionId) {
        Set<String> destinationSubscribers = subscribers.get(destination);
        if (destinationSubscribers == null) return;
        destinationSubscribers.remove(sessionId);
        if (destinationSubscribers.isEmpty()) {
            subscribers.remove(destination, destinationSubscribers);
        }
    }

    private static final class ClientConnection {
        private final WebSocketSession session;
        private final SyncSpherePrincipal principal;
        private final Set<String> subscriptions = ConcurrentHashMap.newKeySet();

        private ClientConnection(WebSocketSession session, SyncSpherePrincipal principal) {
            this.session = session;
            this.principal = principal;
        }
    }
}
