package backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record DesktopHeartbeatRequest(
        @NotBlank
        @Pattern(regexp = "^[0-9a-fA-F-]{36}$")
        String desktopId,
        @NotBlank
        @Size(max = 120)
        String deviceName
) {
}
