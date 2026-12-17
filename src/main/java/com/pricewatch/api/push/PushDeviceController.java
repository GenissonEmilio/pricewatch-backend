package com.pricewatch.api.push;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.pricewatch.api.shared.http.DataEnvelope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/devices")
class PushDeviceController {
    private final PushDevices devices;

    PushDeviceController(PushDevices devices) {
        this.devices = devices;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    DataEnvelope<DeviceResponse> register(@AuthenticationPrincipal UUID userId, Authentication authentication,
            @Valid @RequestBody DeviceInput input) {
        UUID id = devices.register(userId, sessionId(authentication), input.expoPushToken(), input.platform().name());
        return new DataEnvelope<>(new DeviceResponse(id));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal UUID userId, Authentication authentication, @PathVariable UUID id) {
        devices.remove(userId, sessionId(authentication), id);
    }

    private static UUID sessionId(Authentication authentication) {
        if (authentication != null && authentication.getDetails() instanceof UUID id) {
            return id;
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    record DeviceInput(
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
            @NotBlank @Size(max = 255) @Pattern(regexp = "^(?:Exponent|Expo)PushToken\\[[A-Za-z0-9_-]{1,236}\\]$")
            String expoPushToken,
            @NotNull Platform platform) {
        @Override
        public String toString() {
            return "DeviceInput[platform=" + platform + "]";
        }
    }

    enum Platform { android, ios }

    record DeviceResponse(UUID id) {}
}
