package com.pricewatch.api.auth;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.regex.Pattern;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.stereotype.Component;

@Component
public final class PasswordHashes {
    // Java's regex quantifiers count code points. Category Cs excludes unpaired surrogates.
    static final String REGISTRATION_PASSWORD_PATTERN = "[^\\p{Cs}]{12,128}";
    private static final Pattern REGISTRATION_PASSWORD = Pattern.compile(REGISTRATION_PASSWORD_PATTERN);
    static final String LOGIN_PASSWORD_PATTERN = "[^\\p{Cs}]{1,128}";
    private static final Pattern LOGIN_PASSWORD = Pattern.compile(LOGIN_PASSWORD_PATTERN);

    private static final int ITERATIONS = 600_000;
    private static final int SALT_BYTES = 16;
    private static final int HASH_BYTES = 32;
    private static final String PREFIX = "$pbkdf2-sha256$v1$" + ITERATIONS + "$";
    private static final Pattern FORMAT = Pattern.compile(Pattern.quote(PREFIX)
            + "([0-9a-f]{" + (SALT_BYTES * 2) + "})\\$([0-9a-f]{" + (HASH_BYTES * 2) + "})");
    private static final HexFormat HEX = HexFormat.of();
    private final SecureRandom random = new SecureRandom();

    public String hash(String password) {
        if (password == null || !REGISTRATION_PASSWORD.matcher(password).matches()) {
            throw new IllegalArgumentException("Senha inválida.");
        }
        var salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        byte[] hash = derive(password, salt);
        try {
            return PREFIX + HEX.formatHex(salt) + "$" + HEX.formatHex(hash);
        } finally {
            Arrays.fill(hash, (byte) 0);
        }
    }

    public boolean matches(String password, String storedHash) {
        if (password == null || !LOGIN_PASSWORD.matcher(password).matches() || storedHash == null) {
            return false;
        }
        var encoded = FORMAT.matcher(storedHash);
        if (!encoded.matches()) return false;

        byte[] expected = HEX.parseHex(encoded.group(2));
        byte[] actual = derive(password, HEX.parseHex(encoded.group(1)));
        try {
            return MessageDigest.isEqual(expected, actual);
        } finally {
            Arrays.fill(actual, (byte) 0);
        }
    }

    private static byte[] derive(String password, byte[] salt) {
        char[] characters = password.toCharArray();
        var spec = new PBEKeySpec(characters, salt, ITERATIONS, HASH_BYTES * Byte.SIZE);
        Arrays.fill(characters, '\0');
        try {
            // SunJCE's PBKDF2 encodes the complete password in UTF-8.
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256", "SunJCE")
                    .generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Derivação de senha indisponível.", exception);
        } finally {
            spec.clearPassword();
        }
    }
}
