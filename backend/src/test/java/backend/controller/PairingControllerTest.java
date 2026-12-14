package backend.controller;

import backend.service.PairingService;
import backend.security.JwtService;
import org.junit.jupiter.api.Test;

import java.security.Principal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class PairingControllerTest {
    @Test
    void configuredPublicWebSocketUrlIsNormalizedForTheQrCode() {
        PairingController controller = new PairingController(
                mock(PairingService.class),
                mock(JwtService.class),
                "https://sync.example.com",
                8080
        );

        Principal principal = () -> "user@example.com";

        assertEquals(
                "wss://sync.example.com/ws",
                controller.getServerUrl(principal).get("wsUrl")
        );
    }
}
