package backend.controller;

import backend.model.Device;
import backend.service.DeviceService;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import backend.security.JwtService;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collection;
import java.security.Principal;

@RestController
@RequestMapping("/api/device")
@Validated
public class DeviceController {

    private final DeviceService deviceService;
    private final JwtService jwtService;

    public DeviceController(DeviceService deviceService, JwtService jwtService) {
        this.deviceService = deviceService;
        this.jwtService = jwtService;
    }

    @PostMapping("/register")
    public Device register(@Valid @RequestBody Device device, Principal principal,
                           jakarta.servlet.http.HttpServletRequest request) {
        requireOwnPairedDevice(device.getDeviceId(), request);
        device.setUserEmail(principal.getName());
        deviceService.register(device);
        return device;
    }

    @GetMapping("/list")
    public Collection<Device> getDevices(Principal principal) {
        return deviceService.getDevices(principal.getName());
    }

    @PutMapping("/{deviceId}/status")
    public void updateStatus(@PathVariable @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9-]+") String deviceId,
                             @RequestParam boolean online, Principal principal,
                             jakarta.servlet.http.HttpServletRequest request) {
        requireOwnPairedDevice(deviceId, request);
        deviceService.setOnline(deviceId, online, principal.getName());
    }

    private void requireOwnPairedDevice(String deviceId, jakarta.servlet.http.HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "A paired Android session is required.");
        }
        String token = header.substring(7).trim();
        if (!jwtService.isTokenValid(token) || !deviceId.equals(jwtService.extractDeviceId(token))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This Android session cannot update another device.");
        }
    }
}
