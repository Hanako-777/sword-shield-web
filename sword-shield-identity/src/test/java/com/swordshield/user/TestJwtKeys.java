package com.swordshield.user;

import com.swordshield.user.config.JwtSigningConfiguration;
import com.swordshield.user.service.AccessTokenService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

/** 测试使用独立的临时 RSA 密钥，避免依赖开发环境的私钥。 */
final class TestJwtKeys {
    static final KeyPair KEYS;
    static final Path PUBLIC_KEY;
    static final Path PRIVATE_KEY;

    static {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KEYS = generator.generateKeyPair();
            PUBLIC_KEY = writePem("PUBLIC KEY", KEYS.getPublic().getEncoded());
            PRIVATE_KEY = writePem("PRIVATE KEY", KEYS.getPrivate().getEncoded());
        } catch (Exception exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    static AccessTokenService accessTokens() throws Exception {
        var encoder = new JwtSigningConfiguration().jwtEncoder(new FileSystemResource(PUBLIC_KEY),
                new FileSystemResource(PRIVATE_KEY));
        return new AccessTokenService(encoder, "sword-shield-identity", "sword-shield-portal-api");
    }

    static NimbusJwtDecoder decoder() {
        return NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
    }

    private static Path writePem(String type, byte[] key) throws Exception {
        Path file = Files.createTempFile("sword-shield-test-", ".pem");
        file.toFile().deleteOnExit();
        Files.writeString(file, "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(key)
                + "\n-----END " + type + "-----\n");
        return file;
    }
}
