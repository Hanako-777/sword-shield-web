package com.swordshield.user.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/** 为已经确认身份的普通用户签发访问令牌。 */
@Service
public class AccessTokenService {
    private final JwtEncoder encoder;
    private final String issuer;
    private final String audience;

    public AccessTokenService(JwtEncoder encoder, @Value("${app.jwt.issuer}") String issuer,
                              @Value("${app.jwt.audience}") String audience) {
        this.encoder = encoder;
        this.issuer = issuer;
        this.audience = audience;
    }

    /** 根据用户 ID 签发有效期十分钟的 RS256 JWT，返回完整令牌字符串。 */
    public String issueAccessToken(Long userId) {
        // 1. 构造用户身份、签发者、受众和有效期声明。
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .audience(List.of(audience))
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(600))
                .build();

        // 2. 由 Spring Security 使用私钥签名并编码。
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
