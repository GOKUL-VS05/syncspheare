package backend.controller;

import backend.dto.DesktopHeartbeatRequest;
import backend.security.JwtService;
import backend.service.DesktopInstallationService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class DesktopInstallationControllerTest {
    private static final String SECRET = "01234567890123456789012345678901";

    @Test
    void accountTokenCanRegisterDesktopInstallation() {
        DesktopInstallationService service = mock(DesktopInstallationService.class);
        JwtService jwtService = new JwtService(SECRET);
        DesktopInstallationController controller =
                new DesktopInstallationController(service, jwtService);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + jwtService.generateToken("owner@example.com"));
        DesktopHeartbeatRequest heartbeat = new DesktopHeartbeatRequest(
                "d0c34b16-690a-4b13-87cb-50cf86b15a34", "Windows desktop");
        Principal principal = () -> "owner@example.com";

        controller.heartbeat(heartbeat, principal, request);

        verify(service).heartbeat("owner@example.com", heartbeat);
    }

    @Test
    void pairedAndroidTokenCannotRegisterDesktopInstallation() {
        DesktopInstallationController controller = new DesktopInstallationController(
                mock(DesktopInstallationService.class), new JwtService(SECRET));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer "
                + new JwtService(SECRET).generatePairedDeviceToken("owner@example.com", "phone-id"));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () ->
                controller.heartbeat(
                        new DesktopHeartbeatRequest(
                                "d0c34b16-690a-4b13-87cb-50cf86b15a34", "Windows desktop"),
                        () -> "owner@example.com",
                        request));

        assertEquals(403, error.getStatusCode().value());
    }
}
