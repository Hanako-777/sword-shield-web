package com.swordshield.user.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import java.io.IOException;

/** 用户访问令牌的签发配置。 */
@Configuration
public class JwtSigningConfiguration {
    /** 从外部 PEM 文件加载 RSA 密钥，并创建框架的 JWT 签发器。 */
    @Bean
    public JwtEncoder jwtEncoder(@Value("${app.jwt.public-key-location}") Resource publicKeyFile,
                                 @Value("${app.jwt.private-key-location}") Resource privateKeyFile) throws IOException {
        // 1. 启动时读取公私钥，后续签发直接复用签发器。
        try (var publicKey = publicKeyFile.getInputStream(); var privateKey = privateKeyFile.getInputStream()) {
            var key = new RSAKey.Builder(RsaKeyConverters.x509().convert(publicKey))
                    .privateKey(RsaKeyConverters.pkcs8().convert(privateKey))
                    .build();
            return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
        }
    }
}
