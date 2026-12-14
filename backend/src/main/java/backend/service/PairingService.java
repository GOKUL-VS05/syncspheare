package backend.service;

import backend.dto.PairedDeviceResponse;
import backend.dto.PairingChallengeResponse;
import backend.dto.PairingClaimRequest;
import backend.dto.PairingClaimResponse;
import backend.entity.DesktopInstallation;
import backend.entity.Device;
import backend.entity.ConnectionRequest;
import backend.model.SignalMessage;
import backend.repository.DesktopInstallationRepository;
import backend.repository.DeviceRepository;
import backend.repository.ConnectionRequestRepository;
import backend.security.JwtService;
import backend.websocket.NativeWebSocketHub;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class PairingService {
    private static final long CHALLENGE_TTL_SECONDS = 300;
    private static final long CONNECTION_REQUEST_TTL_SECONDS = 60;
    private static final int OTP_ATTEMPTS_PER_MINUTE = 10;
    private static final int MAX_PAIRING_ATTEMPT_KEYS = 10_000;
    private static final String ROOM_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DeviceRepository deviceRepository;
    private final DesktopInstallationRepository desktopInstallationRepository;
    private final JwtService jwtService;
    private final NativeWebSocketHub webSocketHub;
    private final Map<String, Challenge> challenges = new ConcurrentHashMap<>();
    private final Map<String, Challenge> challengesByOtp = new ConcurrentHashMap<>();
    private final Map<String, Challenge> activeChallengesByOwner = new ConcurrentHashMap<>();
    private final ConnectionRequestRepository connectionRequestRepository;
    private final Map<String, ConnectionRequest> testConnectionRequests = new ConcurrentHashMap<>();

    public PairingService(DeviceRepository deviceRepository,
            DesktopInstallationRepository desktopInstallationRepository,
            JwtService jwtService, NativeWebSocketHub webSocketHub) {
        this(deviceRepository, desktopInstallationRepository, jwtService, webSocketHub, null);
    }
    private final Map<String, Deque<Long>> attemptsByAddress = new ConcurrentHashMap<>();

    @Autowired
    public PairingService(
            DeviceRepository deviceRepository,
            DesktopInstallationRepository desktopInstallationRepository,
            JwtService jwtService,
            NativeWebSocketHub webSocketHub,
            ConnectionRequestRepository connectionRequestRepository
    ) {
        this.deviceRepository = deviceRepository;
        this.desktopInstallationRepository = desktopInstallationRepository;
        this.jwtService = jwtService;
        this.webSocketHub = webSocketHub;
        this.connectionRequestRepository = connectionRequestRepository;
    }

    public synchronized PairingChallengeResponse createChallenge(String ownerEmail, String desktopId) {
        if (desktopId == null || desktopId.isBlank() || desktopId.length() > 36) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid desktop installation is required.");
        }
        desktopInstallationRepository.findByDesktopIdAndOwnerEmail(desktopId, ownerEmail)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Desktop installation not found."));
        pruneExpired();
        Challenge existing = activeChallengesByOwner.get(ownerEmail);
        if (existing != null && existing.deviceId == null && existing.expiresAt.isAfter(Instant.now())) {
            if (desktopId.equals(existing.desktopId)) return challengeResponse(existing);
            removeChallenge(existing);
        }
        byte[] secretBytes = new byte[32];
        RANDOM.nextBytes(secretBytes);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
        String otp;
        do {
            otp = String.format(Locale.ROOT, "%08d", RANDOM.nextInt(100_000_000));
        } while (challengesByOtp.containsKey(otp));

        String pairId = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(CHALLENGE_TTL_SECONDS, ChronoUnit.SECONDS);
        Challenge challenge = new Challenge(pairId, secret, otp, ownerEmail, desktopId, expiresAt);
        challenges.put(pairId, challenge);
        challengesByOtp.put(otp, challenge);
        activeChallengesByOwner.put(ownerEmail, challenge);
        return challengeResponse(challenge);
    }

    public Map<String, Object> getChallengeStatus(String pairId, String ownerEmail) {
        pruneExpired();
        Challenge challenge = challenges.get(pairId);
        if (challenge == null || !challenge.ownerEmail.equals(ownerEmail)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pairing request not found or expired.");
        }
        if (challenge.expiresAt.isBefore(Instant.now()) && challenge.deviceId == null) {
            removeChallenge(challenge);
            throw new ResponseStatusException(HttpStatus.GONE, "Pairing code expired. Create a new one.");
        }
        return Map.of(
                "paired", challenge.deviceId != null,
                "deviceId", challenge.deviceId == null ? "" : challenge.deviceId,
                "deviceName", challenge.deviceName == null ? "" : challenge.deviceName
        );
    }

    @Transactional
    public synchronized PairingClaimResponse claim(PairingClaimRequest request, String remoteAddress) {
        if (request == null || request.getDeviceId() == null
                || !request.getDeviceId().matches("[A-Za-z0-9-]{1,64}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid device identifier.");
        }
        allowAttempt(remoteAddress);

        boolean hasQrCredentials = request.getPairId() != null && !request.getPairId().isBlank()
                && request.getSecret() != null && !request.getSecret().isBlank();
        boolean hasOtp = request.getOtp() != null && !request.getOtp().isBlank();
        if (hasQrCredentials == hasOtp) {
            throw invalidPairing();
        }

        Challenge challenge;
        if (hasQrCredentials) {
            challenge = challenges.get(request.getPairId());
            if (challenge == null || !MessageDigest.isEqual(
                    challenge.secret.getBytes(StandardCharsets.UTF_8),
                    request.getSecret().getBytes(StandardCharsets.UTF_8))) {
                throw invalidPairing();
            }
        } else {
            challenge = request.getOtp() == null ? null : challengesByOtp.get(request.getOtp());
            if (challenge == null) throw invalidPairing();
        }

        if (challenge.deviceId != null) {
            throw invalidPairing();
        }
        if (!challenge.expiresAt.isAfter(Instant.now())) {
            removeChallenge(challenge);
            throw invalidPairing();
        }

        Device device = deviceRepository.findByDeviceUUID(request.getDeviceId()).orElse(null);
        if (device != null && !challenge.ownerEmail.equals(device.getOwnerEmail())) {
            if (device.getPairingCode() != null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This device is already linked to another account.");
            }
            device.setOwnerEmail(challenge.ownerEmail);
        }
        if (device == null) {
            device = new Device();
            device.setDeviceUUID(request.getDeviceId());
            device.setOwnerEmail(challenge.ownerEmail);
            device.setDeviceType("ANDROID");
            device.setOs("Android");
        }

        device.setDeviceName(safeDeviceName(request.getDeviceName()));
        device.setOnline(true);
        device.setLastSeen(LocalDateTime.now());
        device.setPairingCode(existingOrNewRoomCode(challenge.ownerEmail));
        device = deviceRepository.save(device);

        DesktopInstallation desktop = desktopInstallationRepository
                .findByDesktopIdAndOwnerEmail(challenge.desktopId, challenge.ownerEmail)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Desktop installation not found."));
        String previousDeviceId = desktop.getActiveDeviceId();
        desktop.setActiveDeviceId(device.getDeviceUUID());
        desktop.setActiveSessionLastSeen(LocalDateTime.now());
        desktopInstallationRepository.save(desktop);
        if (previousDeviceId != null && !previousDeviceId.equals(device.getDeviceUUID())) {
            webSocketHub.sendToTopic(
                    "/topic/pairing/" + previousDeviceId,
                    Map.of(
                            "type", "connect_response",
                            "requestId", "",
                            "desktopId", challenge.desktopId,
                            "approved", false,
                            "disconnected", true
                    )
            );
        }

        challenge.deviceId = device.getDeviceUUID();
        challenge.deviceName = device.getDeviceName();
        challengesByOtp.remove(challenge.otp);
        activeChallengesByOwner.remove(challenge.ownerEmail, challenge);
        return new PairingClaimResponse(
                jwtService.generatePairedDeviceToken(challenge.ownerEmail, device.getDeviceUUID()),
                device.getDeviceUUID(),
                device.getDeviceName(),
                challenge.ownerEmail,
                device.getPairingCode(),
                challenge.desktopId
        );
    }

    public List<PairedDeviceResponse> getPairedDevices(String ownerEmail) {
        List<PairedDeviceResponse> devices = new ArrayList<>();
        for (Device device : deviceRepository.findByOwnerEmail(ownerEmail)) {
            if (device.getPairingCode() != null && device.getPairingCode().matches("[A-Z0-9]{12}")) {
                devices.add(new PairedDeviceResponse(
                        device.getDeviceUUID(),
                        device.getDeviceName(),
                        device.getPairingCode(),
                        device.getCreatedAt()
                ));
            }
        }
        return devices;
    }

    public Map<String, String> requestConnection(String deviceId, String ownerEmail, String desktopId) {
        requireOwnedDesktop(desktopId, ownerEmail);
        return requestConnection(deviceId, ownerEmail, desktopId, "DESKTOP");
    }

    public Map<String, String> requestConnectionFromDevice(
            String deviceId,
            String ownerEmail,
            String desktopId
    ) {
        requireOwnedDesktop(desktopId, ownerEmail);
        return requestConnection(deviceId, ownerEmail, desktopId, "ANDROID");
    }

    private Map<String, String> requestConnection(
            String deviceId,
            String ownerEmail,
            String desktopId,
            String requestedBy
    ) {
        Device device = deviceRepository.findByDeviceUUID(deviceId)
                .filter(item -> ownerEmail.equals(item.getOwnerEmail()) && item.getPairingCode() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Paired device not found."));
        String deviceName = safeDeviceName(device.getDeviceName());
        String requestId = UUID.randomUUID().toString();
        ConnectionRequest request = new ConnectionRequest(
                requestId,
                deviceId,
                ownerEmail,
                Instant.now().plus(CONNECTION_REQUEST_TTL_SECONDS, ChronoUnit.SECONDS),
                requestedBy,
                desktopId
        );
        saveRequest(request);
        webSocketHub.sendToTopic(
                "/topic/pairing/" + deviceId,
                Map.of(
                        "type", "connect_request",
                        "requestId", requestId,
                        "deviceName", deviceName,
                        "desktopId", desktopId,
                        "requestedBy", requestedBy,
                        "expiresAt", request.expiresAt.toString()
                )
        );
        return Map.of("requestId", requestId, "expiresAt", request.expiresAt.toString());
    }

    public List<Map<String, String>> getPendingConnectionRequests(String ownerEmail, String desktopId) {
        requireOwnedDesktop(desktopId, ownerEmail);
        List<Map<String, String>> pending = new ArrayList<>();
        for (ConnectionRequest request : findRequests(ownerEmail, desktopId)) {
            if (!ownerEmail.equals(request.ownerEmail) || !desktopId.equals(request.desktopId)) continue;
            expireConnectionRequest(request);
            if (!"PENDING".equals(request.status)) continue;
            Device device = deviceRepository.findByDeviceUUID(request.deviceId)
                    .filter(item -> ownerEmail.equals(item.getOwnerEmail()) && item.getPairingCode() != null)
                    .orElse(null);
            if (device == null) continue;
            pending.add(Map.of(
                    "requestId", request.requestId,
                    "deviceId", request.deviceId,
                    "desktopId", request.desktopId,
                    "deviceName", safeDeviceName(device.getDeviceName()),
                    "requestedBy", request.requestedBy,
                    "expiresAt", request.expiresAt.toString()
            ));
        }
        return pending;
    }

    public Map<String, String> getConnectionStatus(String requestId, String ownerEmail) {
        ConnectionRequest request = findRequest(requestId);
        if (request == null || !ownerEmail.equals(request.ownerEmail)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection request not found.");
        }
        expireConnectionRequest(request);
        return Map.of(
                "requestId", request.requestId,
                "deviceId", request.deviceId,
                "desktopId", request.desktopId,
                "status", request.status,
                "requestedBy", request.requestedBy,
                "pairingCode", deviceRepository.findByDeviceUUID(request.deviceId)
                        .map(device -> device.getPairingCode())
                        .orElse("")
        );
    }

    public Map<String, String> respondToConnection(
            String requestId,
            String deviceId,
            String desktopId,
            boolean approved
    ) {
        ConnectionRequest request = findRequest(requestId);
        if (request == null || !request.deviceId.equals(deviceId)
                || !request.desktopId.equals(desktopId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection request not found.");
        }
        return completeConnectionRequest(request, approved);
    }

    public Map<String, String> respondToConnectionAsOwner(
            String requestId,
            String ownerEmail,
            String desktopId,
            boolean approved
    ) {
        ConnectionRequest request = findRequest(requestId);
        if (request == null || !request.ownerEmail.equals(ownerEmail)
                || !request.desktopId.equals(desktopId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection request not found.");
        }
        requireOwnedDesktop(desktopId, ownerEmail);
        return completeConnectionRequest(request, approved);
    }

    @Transactional
    public void disconnectConnection(String requestId, String deviceId) {
        ConnectionRequest request = findRequest(requestId);
        if (request == null || !request.deviceId.equals(deviceId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection request not found.");
        }
        if ("PENDING".equals(request.status)) {
            request.status = "CANCELLED";
            saveRequest(request);
        } else if ("APPROVED".equals(request.status)) {
            request.status = "DISCONNECTED";
            saveRequest(request);
        }
        desktopInstallationRepository.findByDesktopIdAndOwnerEmail(request.desktopId, request.ownerEmail)
                .filter(desktop -> deviceId.equals(desktop.getActiveDeviceId()))
                .ifPresent(desktop -> {
                    desktop.setActiveDeviceId(null);
                    desktop.setActiveSessionLastSeen(null);
                    desktopInstallationRepository.save(desktop);
                });
        webSocketHub.sendToTopic(
                "/topic/pairing/" + deviceId,
                Map.of("type", "connect_response", "requestId", requestId,
                        "desktopId", request.desktopId, "approved", false,
                        "cancelled", "CANCELLED".equals(request.status),
                        "disconnected", "DISCONNECTED".equals(request.status)));
        deviceRepository.findByDeviceUUID(deviceId)
                .map(Device::getPairingCode)
                .filter(room -> room != null && !room.isBlank())
                .ifPresent(room -> sendSessionEnd(room, request.desktopId));
    }

    @Transactional
    public void cancelConnectionAsOwner(String requestId, String ownerEmail, String desktopId) {
        ConnectionRequest request = findRequest(requestId);
        if (request == null || !ownerEmail.equals(request.ownerEmail) || !desktopId.equals(request.desktopId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection request not found.");
        }
        requireOwnedDesktop(desktopId, ownerEmail);
        if ("PENDING".equals(request.status)) {
            request.status = "CANCELLED";
            saveRequest(request);
            webSocketHub.sendToTopic("/topic/pairing/" + request.deviceId,
                    Map.of("type", "connect_response", "requestId", request.requestId,
                            "desktopId", desktopId, "approved", false, "cancelled", true,
                            "disconnected", false));
        }
    }

    @Transactional
    public void disconnectActiveConnection(String desktopId, String deviceId, String ownerEmail) {
        Device device = deviceRepository.findByDeviceUUID(deviceId)
                .filter(item -> ownerEmail.equals(item.getOwnerEmail()) && item.getPairingCode() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Paired device not found."));
        desktopInstallationRepository.findByDesktopIdAndOwnerEmail(desktopId, ownerEmail)
                .filter(desktop -> device.getDeviceUUID().equals(desktop.getActiveDeviceId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No active session found for this desktop."));

        ConnectionRequest activeRequest = findApprovedRequest(deviceId, desktopId, ownerEmail);
        if (activeRequest != null) {
            disconnectConnection(activeRequest.requestId, deviceId);
            return;
        }

        desktopInstallationRepository.findByDesktopIdAndOwnerEmail(desktopId, ownerEmail)
                .ifPresent(desktop -> {
                    desktop.setActiveDeviceId(null);
                    desktop.setActiveSessionLastSeen(null);
                    desktopInstallationRepository.save(desktop);
                });
        webSocketHub.sendToTopic(
                "/topic/pairing/" + deviceId,
                Map.of("type", "connect_response", "requestId", "", "desktopId", desktopId,
                        "approved", false, "disconnected", true));
        sendSessionEnd(device.getPairingCode(), desktopId);
    }

    private void sendSessionEnd(String room, String senderId) {
        SignalMessage message = new SignalMessage();
        message.setSessionId(room);
        message.setSenderId(senderId);
        message.setType("SESSION_END");
        message.setPayload("{\"reason\":\"ANDROID_DISCONNECTED\"}");
        webSocketHub.sendToTopic("/topic/signal/" + room, message);
    }

    private Map<String, String> completeConnectionRequest(ConnectionRequest request, boolean approved) {
        expireConnectionRequest(request);
        if ("PENDING".equals(request.status)) {
            boolean stillPaired = deviceRepository.findByDeviceUUID(request.deviceId)
                    .map(device -> device.getPairingCode() != null)
                    .orElse(false);
            request.status = approved && stillPaired ? "APPROVED" : "REJECTED";
            saveRequest(request);
            if ("APPROVED".equals(request.status)) {
                desktopInstallationRepository.findByDesktopIdAndOwnerEmail(request.desktopId, request.ownerEmail)
                        .ifPresent(desktop -> {
                            desktop.setActiveDeviceId(request.deviceId);
                            desktop.setActiveSessionLastSeen(LocalDateTime.now());
                            desktopInstallationRepository.save(desktop);
                        });
            }
            webSocketHub.sendToTopic(
                    "/topic/pairing/" + request.deviceId,
                    Map.of(
                            "type", "connect_response",
                            "requestId", request.requestId,
                            "desktopId", request.desktopId,
                            "approved", "APPROVED".equals(request.status)
                    )
            );
        }
        return Map.of("requestId", request.requestId, "status", request.status);
    }

    private void expireConnectionRequest(ConnectionRequest request) {
        if ("PENDING".equals(request.status) && !request.expiresAt.isAfter(Instant.now())) {
            request.status = "EXPIRED";
            saveRequest(request);
        }
    }

    private void saveRequest(ConnectionRequest request) {
        if (connectionRequestRepository == null) testConnectionRequests.put(request.requestId, request);
        else connectionRequestRepository.save(request);
    }

    private ConnectionRequest findRequest(String requestId) {
        return connectionRequestRepository == null
                ? testConnectionRequests.get(requestId)
                : connectionRequestRepository.findById(requestId).orElse(null);
    }

    private List<ConnectionRequest> findRequests(String ownerEmail, String desktopId) {
        return connectionRequestRepository == null
                ? testConnectionRequests.values().stream()
                    .filter(r -> ownerEmail.equals(r.ownerEmail) && desktopId.equals(r.desktopId)).toList()
                : connectionRequestRepository.findByOwnerEmailAndDesktopId(ownerEmail, desktopId);
    }

    private ConnectionRequest findApprovedRequest(String deviceId, String desktopId, String ownerEmail) {
        return findRequests(ownerEmail, desktopId).stream()
                .filter(request -> deviceId.equals(request.deviceId))
                .filter(request -> "APPROVED".equals(request.status))
                .findFirst()
                .orElse(null);
    }

    private void requireOwnedDesktop(String desktopId, String ownerEmail) {
        if (desktopId == null || desktopId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A desktop installation is required.");
        }
        if (desktopInstallationRepository.findByDesktopIdAndOwnerEmail(desktopId, ownerEmail).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Desktop installation not found.");
        }
    }

    @Transactional
    public void unpair(String deviceId, String ownerEmail) {
        Device device = deviceRepository.findByDeviceUUID(deviceId)
                .filter(item -> ownerEmail.equals(item.getOwnerEmail()) && item.getPairingCode() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Paired device not found."));
        String roomCode = device.getPairingCode();
        device.setPairingCode(null);
        device.setOnline(false);
        deviceRepository.save(device);
        webSocketHub.sendToTopic(
                "/topic/pairing/" + deviceId,
                Map.of("type", "unpaired")
        );
        if (!deviceRepository.existsByPairingCode(roomCode)) {
            webSocketHub.sendToTopic(
                    "/topic/signal/" + roomCode,
                    Map.of(
                            "sessionId", roomCode,
                            "senderId", "syncsphere",
                            "type", "SESSION_END",
                            "payload", "{\"reason\":\"UNPAIRED\"}"
                    )
            );
            webSocketHub.sendToTopic(
                    "/topic/clipbox/" + roomCode,
                    Map.of("type", "unpaired")
            );
        }
    }

    public boolean isActiveRoomCode(String roomCode) {
        return roomCode != null && roomCode.matches("[A-Z0-9]{12}")
                && deviceRepository.existsByPairingCode(roomCode);
    }

    public boolean isActiveRoomOwnedBy(String roomCode, String ownerEmail) {
        return roomCode != null && roomCode.matches("[A-Z0-9]{12}")
                && deviceRepository.findByOwnerEmail(ownerEmail).stream()
                .anyMatch(device -> roomCode.equals(device.getPairingCode()));
    }

    public boolean isOwnedDevice(String deviceId, String ownerEmail) {
        return deviceRepository.findByDeviceUUID(deviceId)
                .filter(device -> ownerEmail.equals(device.getOwnerEmail()))
                .filter(device -> device.getPairingCode() != null)
                .isPresent();
    }

    private String existingOrNewRoomCode(String ownerEmail) {
        String existing = deviceRepository.findByOwnerEmail(ownerEmail).stream()
                .map(device -> device.getPairingCode())
                .filter(code -> code != null && code.matches("[A-Z0-9]{12}"))
                .findFirst()
                .orElse(null);
        if (existing != null) return existing;
        String generated;
        do {
            generated = newRoomCode();
        } while (deviceRepository.existsByPairingCode(generated));
        return generated;
    }

    private String newRoomCode() {
        StringBuilder code = new StringBuilder(12);
        byte[] bytes = new byte[12];
        int limit = 256 / ROOM_ALPHABET.length() * ROOM_ALPHABET.length();
        while (code.length() < 12) {
            RANDOM.nextBytes(bytes);
            for (byte value : bytes) {
                int unsigned = value & 0xff;
                if (unsigned < limit) code.append(ROOM_ALPHABET.charAt(unsigned % ROOM_ALPHABET.length()));
                if (code.length() == 12) break;
            }
        }
        return code.toString();
    }

    private synchronized void allowAttempt(String remoteAddress) {
        String address = remoteAddress == null ? "unknown" : remoteAddress;
        long now = System.currentTimeMillis();
        if (attemptsByAddress.size() >= MAX_PAIRING_ATTEMPT_KEYS) {
            long cutoff = now - 60_000;
            attemptsByAddress.entrySet().removeIf(entry -> {
                Deque<Long> values = entry.getValue();
                synchronized (values) {
                    while (!values.isEmpty() && values.peekFirst() <= cutoff) values.removeFirst();
                    return values.isEmpty();
                }
            });
        }
        if (attemptsByAddress.size() >= MAX_PAIRING_ATTEMPT_KEYS
                && !attemptsByAddress.containsKey(address)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many pairing attempts. Try again later.");
        }
        Deque<Long> attempts = attemptsByAddress.computeIfAbsent(address, ignored -> new ArrayDeque<>());
        synchronized (attempts) {
            while (!attempts.isEmpty() && now - attempts.peekFirst() >= 60_000) attempts.removeFirst();
            if (attempts.size() >= OTP_ATTEMPTS_PER_MINUTE) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many pairing attempts. Try again in a minute.");
            }
            attempts.addLast(now);
        }
    }

    private void pruneExpired() {
        Instant now = Instant.now();
        for (Challenge challenge : challenges.values()) {
            if (challenge.expiresAt.isBefore(now)) removeChallenge(challenge);
        }
        long cutoff = System.currentTimeMillis() - 60_000;
        attemptsByAddress.entrySet().removeIf(entry -> {
            synchronized (entry.getValue()) {
                while (!entry.getValue().isEmpty() && entry.getValue().peekFirst() <= cutoff) {
                    entry.getValue().removeFirst();
                }
                return entry.getValue().isEmpty();
            }
        });
    }

    private void removeChallenge(Challenge challenge) {
        challenges.remove(challenge.pairId, challenge);
        challengesByOtp.remove(challenge.otp, challenge);
        activeChallengesByOwner.remove(challenge.ownerEmail, challenge);
    }

    private PairingChallengeResponse challengeResponse(Challenge challenge) {
        return new PairingChallengeResponse(
                challenge.pairId,
                challenge.secret,
                challenge.otp,
                challenge.expiresAt.toString()
        );
    }

    private String safeDeviceName(String value) {
        if (value == null || value.isBlank()) return "Android device";
        String name = value.trim();
        return name.length() > 80 ? name.substring(0, 80) : name;
    }

    private ResponseStatusException invalidPairing() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Pairing code is invalid, expired, or already used.");
    }

    private static final class Challenge {
        private final String pairId;
        private final String secret;
        private final String otp;
        private final String ownerEmail;
        private final String desktopId;
        private final Instant expiresAt;
        private String deviceId;
        private String deviceName;

        private Challenge(
                String pairId,
                String secret,
                String otp,
                String ownerEmail,
                String desktopId,
                Instant expiresAt
        ) {
            this.pairId = pairId;
            this.secret = secret;
            this.otp = otp;
            this.ownerEmail = ownerEmail;
            this.desktopId = desktopId;
            this.expiresAt = expiresAt;
        }
    }

}
