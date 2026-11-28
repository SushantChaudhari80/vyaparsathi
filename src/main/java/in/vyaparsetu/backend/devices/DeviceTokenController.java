package in.vyaparsetu.backend.devices;

import in.vyaparsetu.backend.devices.DeviceTokenDtos.DeviceResponse;
import in.vyaparsetu.backend.devices.DeviceTokenDtos.RegisterRequest;
import in.vyaparsetu.backend.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/devices/tokens")
@PreAuthorize("isAuthenticated()")
@SecurityRequirement(name = "bearerAuth")
public class DeviceTokenController {

    private final DeviceTokenService service;

    public DeviceTokenController(DeviceTokenService service) {
        this.service = service;
    }

    @PostMapping
    public DeviceResponse register(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody RegisterRequest request) {
        return service.register(principal.userId(), request);
    }

    @GetMapping
    public List<DeviceResponse> list(
            @AuthenticationPrincipal AuthPrincipal principal) {
        return service.listActive(principal.userId());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deactivate(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long id) {
        service.deactivate(principal.userId(), id);
        return ResponseEntity.noContent().build();
    }
}
