package backend.controller;

import backend.dto.DesktopDeviceResponse;
import backend.dto.DesktopHeartbeatRequest;
import backend.dto.DesktopSessionRequest;
import backend.security.JwtService;
import backend.service.DesktopInstallationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api/pairings/desktops")
public class DesktopInstallationController {
    private final DesktopInstallationService desktopService;
    private final JwtService jwtService;

    public DesktopInstallationController(DesktopInstallationService desktopService, JwtService jwtService) {
        this.desktopService = desktopService;
        this.jwtService = jwtService;
    }

    @GetMapping
    public List<DesktopDeviceResponse> getDesktops(Principal principal) {
        return desktopService.getInstallations(principal.getName());
    }

    @PostMapping("/heartbeat")
    public void heartbeat(
            @Valid @RequestBody DesktopHeartbeatRequest request,
            Principal principal,
            HttpServletRequest servletRequest
    ) {
        requireDesktopAccountToken(servletRequest);
        desktopService.heartbeat(principal.getName(), request);
    }

    @PostMapping("/{desktopId}/session")
    public void updateSession(
            @PathVariable String desktopId,
            @RequestBody DesktopSessionRequest request,
            Principal principal,
            HttpServletRequest servletRequest
    ) {
        requireDesktopAccountToken(servletRequest);
        desktopService.updateSession(principal.getName(), desktopId, request);
    }

    private void requireDesktopAccountToken(HttpServletRequest request) {
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.startsWith("Bearer ")) {
            String token = authorization.substring(7).trim();
            if (!jwtService.isTokenValid(token)) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "The desktop account token is invalid.");
            }
            if (jwtService.extractDeviceId(token) != null) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "A desktop account token is required.");
            }
            return;
        }

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean accountOwner = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ACCOUNT_OWNER".equals(authority.getAuthority()));
        if (!accountOwner) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "A desktop account session is required.");
        }
    }
}
