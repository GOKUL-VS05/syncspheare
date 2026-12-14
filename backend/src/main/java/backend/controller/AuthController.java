package backend.controller;

import backend.dto.LoginRequest;
import backend.dto.LoginResponse;
import backend.entity.User;
import backend.service.UserService;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseCookie;

import java.time.Duration;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserService userService;
    public AuthController(UserService userService) {
        this.userService = userService;
    }

    @PostMapping("/register")
    public ResponseEntity<Void> register(@Valid @RequestBody User user) {
        user.setId(null);
        user.setRole("USER");
        userService.register(user);
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    @PostMapping("/login")
    public LoginResponse login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse
    ) {
        LoginResponse response = userService.login(request, servletRequest.getRemoteAddr());
        servletResponse.addHeader("Set-Cookie", sessionCookie(response.getToken(), servletRequest.isSecure()).toString());
        return response;
    }

    @PostMapping("/logout")
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        response.addHeader("Set-Cookie", sessionCookie("", request.isSecure(), Duration.ZERO).toString());
    }

    private ResponseCookie sessionCookie(String token, boolean requestIsSecure) {
        return sessionCookie(token, requestIsSecure, Duration.ofDays(1));
    }

    private ResponseCookie sessionCookie(String token, boolean requestIsSecure, Duration maxAge) {
        return ResponseCookie.from("syncsphere_session", token == null ? "" : token)
                .httpOnly(true)
                .secure(requestIsSecure)
                // HTTPS deployments may serve the Electron UI from a different
                // origin; CSRF protection still covers these credentialed calls.
                .sameSite(requestIsSecure ? "None" : "Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
    }
}
