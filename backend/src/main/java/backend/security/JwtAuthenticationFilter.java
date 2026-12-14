package backend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Cookie;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import backend.repository.DeviceRepository;

import java.io.IOException;
import java.util.List;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final DeviceRepository deviceRepository;

    public JwtAuthenticationFilter(JwtService jwtService, DeviceRepository deviceRepository) {
        this.jwtService = jwtService;
        this.deviceRepository = deviceRepository;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {

        String path = request.getServletPath();

        // Allow public endpoints and WebSocket handshake without JWT.
        if (path.startsWith("/api/auth") || path.equals("/api/pairings/claim") || path.startsWith("/ws")) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = bearerToken(request);
        if (token == null) token = cookieToken(request);

        if (token != null) {

            if (jwtService.isTokenValid(token)) {

                String email = jwtService.extractEmail(token);
                String deviceId = jwtService.extractDeviceId(token);
                if (deviceId != null && deviceRepository.findByDeviceUUID(deviceId)
                        .filter(device -> email.equals(device.getOwnerEmail()) && device.getPairingCode() != null)
                        .isEmpty()) {
                    filterChain.doFilter(request, response);
                    return;
                }

                String authority = deviceId == null ? "ROLE_ACCOUNT_OWNER" : "ROLE_PAIRED_DEVICE";
                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(
                                email,
                                null,
                                List.of(new SimpleGrantedAuthority(authority))
                        );

                authentication.setDetails(
                        new WebAuthenticationDetailsSource().buildDetails(request)
                );

                SecurityContextHolder.getContext().setAuthentication(authentication);

            }
        }

        filterChain.doFilter(request, response);
    }

    private String bearerToken(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        return authHeader != null && authHeader.startsWith("Bearer ")
                ? authHeader.substring(7).trim()
                : null;
    }

    private String cookieToken(HttpServletRequest request) {
        if (request.getCookies() == null) return null;
        for (Cookie cookie : request.getCookies()) {
            if ("syncsphere_session".equals(cookie.getName()) && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
