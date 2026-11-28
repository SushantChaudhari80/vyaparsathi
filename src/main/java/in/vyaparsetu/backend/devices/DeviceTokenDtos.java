package in.vyaparsetu.backend.devices;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;

public final class DeviceTokenDtos {

    private DeviceTokenDtos() {
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 4096) String fcmToken,
            @NotNull DevicePlatform platform,
            @Size(max = 120) String deviceName) {
    }

    public record DeviceResponse(
            long id,
            DevicePlatform platform,
            String deviceName,
            boolean active,
            OffsetDateTime lastSeenAt) {

        static DeviceResponse from(DeviceToken token) {
            return new DeviceResponse(
                    token.getId(),
                    token.getPlatform(),
                    token.getDeviceName(),
                    token.isActive(),
                    token.getLastSeenAt());
        }
    }
}
