package com.pricewatch.api.health;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class HealthController {
    private final DataSource dataSource;

    public HealthController(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @GetMapping("/health")
    public HealthResponse health() {
        return new HealthResponse(new Status("ok"));
    }

    @GetMapping("/health/ready")
    public HealthResponse readiness() {
        try (var connection = dataSource.getConnection()) {
            if (connection.isValid(2)) {
                return new HealthResponse(new Status("ready"));
            }
        } catch (SQLException ignored) {
            // Database exceptions can contain connection details.
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    }

    public record HealthResponse(Status data) {}
    public record Status(String status) {}
}
