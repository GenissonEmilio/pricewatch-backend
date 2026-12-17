package com.pricewatch.api.auth;

import java.util.UUID;

record AuthUser(UUID id, String name, String email, String role) {}
