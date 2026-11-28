package in.vyaparsetu.backend.devices;

import in.vyaparsetu.backend.devices.DeviceTokenDtos.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceTokenServiceTest {

    @Mock
    private DeviceTokenRepository repository;

    @InjectMocks
    private DeviceTokenService service;

    @Test
    void registerAssociatesTokenWithAuthenticatedUser() {
        String fcmToken = "fcm-registration-token";
        RegisterRequest request = new RegisterRequest(
                fcmToken,
                DevicePlatform.ANDROID,
                "Test phone");
        DeviceToken savedToken = mock(DeviceToken.class);
        when(repository.findByFcmToken(fcmToken)).thenReturn(Optional.of(savedToken));
        when(savedToken.getId()).thenReturn(11L);
        when(savedToken.getPlatform()).thenReturn(DevicePlatform.ANDROID);
        when(savedToken.getDeviceName()).thenReturn("Test phone");
        when(savedToken.isActive()).thenReturn(true);
        when(savedToken.getLastSeenAt()).thenReturn(OffsetDateTime.now());

        var response = service.register(42L, request);

        verify(repository).registerOrRefresh(
                42L,
                fcmToken,
                DevicePlatform.ANDROID.name(),
                "Test phone");
        assertEquals(11L, response.id());
    }

    @Test
    void cannotDeactivateAnotherUsersToken() {
        when(repository.findByIdAndUserId(11L, 42L)).thenReturn(Optional.empty());

        assertThrows(
                ResponseStatusException.class,
                () -> service.deactivate(42L, 11L));
        verify(repository).findByIdAndUserId(11L, 42L);
    }
}
