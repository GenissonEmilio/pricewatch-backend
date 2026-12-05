package com.pricewatch.api.health;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController {
    @GetMapping("/health")
    public HealthResponse health() {
        return new HealthResponse(new Status("ok"));
    }

    public record HealthResponse(Status data) {}
    public record Status(String status) {}
}
