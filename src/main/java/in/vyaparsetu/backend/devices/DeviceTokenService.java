package in.vyaparsetu.backend.devices;

import in.vyaparsetu.backend.devices.DeviceTokenDtos.DeviceResponse;
import in.vyaparsetu.backend.devices.DeviceTokenDtos.RegisterRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class DeviceTokenService {

    private final DeviceTokenRepository repository;

    public DeviceTokenService(DeviceTokenRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public DeviceResponse register(long userId, RegisterRequest request) {
        repository.registerOrRefresh(
                userId,
                request.fcmToken(),
                request.platform().name(),
                request.deviceName());

        DeviceToken token = repository.findByFcmToken(request.fcmToken())
                .orElseThrow(() -> new IllegalStateException(
                        "Registered device token was not found"));
        return DeviceResponse.from(token);
    }

    @Transactional(readOnly = true)
    public List<DeviceResponse> listActive(long userId) {
        return repository.findAllByUserIdAndActiveTrueOrderByLastSeenAtDesc(userId)
                .stream()
                .map(DeviceResponse::from)
                .toList();
    }

    @Transactional
    public void deactivate(long userId, long tokenId) {
        DeviceToken token = repository.findByIdAndUserId(tokenId, userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Device token not found"));

        if (token.isActive()) {
            token.deactivate();
            repository.save(token);
        }
    }
}
