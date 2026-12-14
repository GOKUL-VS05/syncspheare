package backend.controller;

import backend.dto.PairedDeviceResponse;
import backend.dto.PairingChallengeResponse;
import backend.dto.PairingClaimRequest;
import backend.dto.PairingClaimResponse;
import backend.security.JwtService;
import backend.service.PairingService;
import org.springframework.beans.factory.annotation.Value;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/pairings")
public class PairingController {
    private final PairingService pairingService;
    private final JwtService jwtService;
    private final String publicWebSocketUrl;
    private final int serverPort;

    public PairingController(
            PairingService pairingService,
            JwtService jwtService,
            @Value("${app.websocket.public-url:}") String publicWebSocketUrl,
            @Value("${server.port:8080}") int serverPort
    ) {
        this.pairingService = pairingService;
        this.jwtService = jwtService;
        this.publicWebSocketUrl = publicWebSocketUrl;
        this.serverPort = serverPort;
    }

    @GetMapping("/server")
    public Map<String, String> getServerUrl(Principal principal) {
        return Map.of("wsUrl", resolveWebSocketUrl());
    }

    @PostMapping("/challenges")
    public PairingChallengeResponse createChallenge(
            @RequestParam String desktopId,
            Principal principal
    ) {
        return pairingService.createChallenge(principal.getName(), desktopId);
    }

    @GetMapping("/challenges/{pairId}")
    public Map<String, Object> getChallengeStatus(@PathVariable String pairId, Principal principal) {
        return pairingService.getChallengeStatus(pairId, principal.getName());
    }

    @PostMapping("/claim")
    public PairingClaimResponse claim(@Valid @RequestBody PairingClaimRequest request, HttpServletRequest servletRequest) {
        return pairingService.claim(request, servletRequest.getRemoteAddr());
    }

    @GetMapping("/devices")
    public List<PairedDeviceResponse> getPairedDevices(Principal principal) {
        return pairingService.getPairedDevices(principal.getName());
    }

    @PostMapping("/devices/{deviceId}/connect")
    public Map<String, String> requestConnection(
            @PathVariable String deviceId,
            @RequestParam String desktopId,
            Principal principal
    ) {
        return pairingService.requestConnection(deviceId, principal.getName(), desktopId);
    }

    @PostMapping("/devices/{deviceId}/connect-from-android")
    public Map<String, String> requestConnectionFromAndroid(
            @PathVariable String deviceId,
            @RequestParam String desktopId,
            HttpServletRequest request
    ) {
        String token = pairedToken(request);
        String tokenDeviceId = jwtService.extractDeviceId(token);
        if (!deviceId.equals(tokenDeviceId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This Android session cannot request another device.");
        }
        return pairingService.requestConnectionFromDevice(
                deviceId, jwtService.extractEmail(token), desktopId);
    }

    @GetMapping("/connect/pending")
    public List<Map<String, String>> getPendingConnectionRequests(
            @RequestParam String desktopId,
            Principal principal
    ) {
        return pairingService.getPendingConnectionRequests(principal.getName(), desktopId);
    }

    @GetMapping("/connect/{requestId}")
    public Map<String, String> getConnectionStatus(@PathVariable String requestId, Principal principal) {
        return pairingService.getConnectionStatus(requestId, principal.getName());
    }

    @PostMapping("/connect/{requestId}/approve")
    public Map<String, String> respondToConnection(
            @PathVariable String requestId,
            @RequestParam boolean approved,
        @RequestParam String desktopId,
            HttpServletRequest request
    ) {
    return pairingService.respondToConnection(requestId, deviceIdFromToken(request), desktopId, approved);
    }

    @PostMapping("/connect/{requestId}/desktop-approve")
    public Map<String, String> approveConnectionFromDesktop(
            @PathVariable String requestId,
            @RequestParam boolean approved,
        @RequestParam String desktopId,
            Principal principal
    ) {
    return pairingService.respondToConnectionAsOwner(requestId, principal.getName(), desktopId, approved);
    }

    @PostMapping("/connect/{requestId}/cancel")
    public void cancelConnection(
            @PathVariable String requestId,
            @RequestParam String desktopId,
            Principal principal
    ) {
        pairingService.cancelConnectionAsOwner(requestId, principal.getName(), desktopId);
    }

    @PostMapping("/connect/{requestId}/disconnect")
    public void disconnectConnection(@PathVariable String requestId, HttpServletRequest request) {
        pairingService.disconnectConnection(requestId, deviceIdFromToken(request));
    }

    @PostMapping("/desktops/{desktopId}/disconnect")
    public void disconnectActiveDesktop(@PathVariable String desktopId, HttpServletRequest request) {
        String token = pairedToken(request);
        pairingService.disconnectActiveConnection(
                desktopId,
                jwtService.extractDeviceId(token),
                jwtService.extractEmail(token));
    }

    @DeleteMapping("/devices/{deviceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unpair(@PathVariable String deviceId, Principal principal) {
        pairingService.unpair(deviceId, principal.getName());
    }

    private String deviceIdFromToken(HttpServletRequest request) {
        String token = pairedToken(request);
        String deviceId = jwtService.extractDeviceId(token);
        if (deviceId == null || deviceId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "A paired Android session is required.");
        }
        return deviceId;
    }

    private String pairedToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "A paired Android token is required.");
        }
        String token = header.substring(7);
        if (!jwtService.isTokenValid(token) || jwtService.extractDeviceId(token) == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "The Android session is invalid.");
        }
        return token;
    }

    private String resolveWebSocketUrl() {
        if (publicWebSocketUrl != null && !publicWebSocketUrl.isBlank()) {
            return normalizeWebSocketUrl(publicWebSocketUrl);
        }
        return "ws://" + detectLocalIpv4() + ":" + serverPort + "/ws";
    }

    private String normalizeWebSocketUrl(String rawUrl) {
        String url = rawUrl.trim();
        if (url.startsWith("http://")) url = "ws://" + url.substring(7);
        if (url.startsWith("https://")) url = "wss://" + url.substring(8);
        if (!url.startsWith("ws://") && !url.startsWith("wss://")) {
            throw new IllegalStateException("app.websocket.public-url must use ws:// or wss://");
        }
        return url.endsWith("/ws") ? url : (url.endsWith("/") ? url + "ws" : url + "/ws");
    }

    private String detectLocalIpv4() {
        List<String> addresses = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                if (!networkInterface.isUp() || networkInterface.isLoopback() || networkInterface.isVirtual()) {
                    continue;
                }
                Enumeration<InetAddress> interfaceAddresses = networkInterface.getInetAddresses();
                while (interfaceAddresses.hasMoreElements()) {
                    InetAddress address = interfaceAddresses.nextElement();
                    if (address instanceof Inet4Address
                            && !address.isLoopbackAddress()
                            && !address.isLinkLocalAddress()) {
                        addresses.add(address.getHostAddress());
                    }
                }
            }
        } catch (SocketException ignored) {
            // Fall back to localhost when the host interfaces cannot be inspected.
        }
        return addresses.stream()
                .distinct()
                .sorted(Comparator.comparingInt(this::networkPreference)
                        .thenComparing(Comparator.naturalOrder()))
                .findFirst()
                .orElse("localhost");
    }

    private int networkPreference(String address) {
        if (address.startsWith("10.") || address.startsWith("192.168.")) return 0;
        if (address.startsWith("172.")) {
            String[] parts = address.split("\\.");
            if (parts.length > 1) {
                try {
                    int second = Integer.parseInt(parts[1]);
                    if (second >= 16 && second <= 31) return 0;
                } catch (NumberFormatException ignored) {
                    // Keep the non-private priority.
                }
            }
        }
        return 1;
    }
}
