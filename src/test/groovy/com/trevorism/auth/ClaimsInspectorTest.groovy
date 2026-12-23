package com.trevorism.auth

import com.trevorism.JwksKeyCache
import com.trevorism.JwksSource
import com.trevorism.TokenVerifier
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Jwks
import io.jsonwebtoken.security.RsaPublicJwk
import org.junit.jupiter.api.Test

import java.security.KeyPair
import java.security.interfaces.RSAPublicKey
import java.time.Clock
import java.time.Instant

class ClaimsInspectorTest {

    private static final KeyPair PUBLISHED = Jwts.SIG.RS256.keyPair().build()
    private static final KeyPair UNPUBLISHED = Jwts.SIG.RS256.keyPair().build()
    private static final RsaPublicJwk PUBLISHED_JWK = Jwks.builder().key((RSAPublicKey) PUBLISHED.getPublic()).idFromThumbprint().algorithm("RS256").publicKeyUse("sig").build()
    private static final String KEY_SET = '{"keys":[' + Jwks.json(PUBLISHED_JWK) + ']}'

    private static ClaimsInspector inspector() {
        new ClaimsInspector(new TokenVerifier(new JwksKeyCache({ -> KEY_SET } as JwksSource, Clock.systemUTC()), Clock.systemUTC()))
    }

    private static String rs256Token(KeyPair keyPair, int minutesUntilExpiry) {
        Instant expiration = Instant.now().plusSeconds(minutesUntilExpiry * 60L)
        Jwts.builder()
                .header().keyId(PUBLISHED_JWK.getId()).type(TokenVerifier.ACCESS_TOKEN_TYPE).and()
                .subject("me")
                .issuer("https://trevorism.com")
                .audience().add("trevorism.com").and()
                .issuedAt(Date.from(expiration.minusSeconds(600)))
                .expiration(Date.from(expiration))
                .claim("role", "admin")
                .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                .compact()
    }

    private static String tokenSignedWithTheFormerSharedKey() {
        Jwts.builder()
                .subject("me")
                .claim("role", "user")
                .expiration(new Date(System.currentTimeMillis() + 600_000L))
                .signWith(Jwts.SIG.HS512.key().build())
                .compact()
    }

    @Test
    void testRs256TokenFromAPublishedKeyIsValid() {
        assert inspector().isValid(rs256Token(PUBLISHED, 10))
    }

    @Test
    void testRs256TokenFromAnUnpublishedKeyIsInvalid() {
        assert !inspector().isValid(rs256Token(UNPUBLISHED, 10))
    }

    @Test
    void testExpiredTokenIsInvalid() {
        assert !inspector().isValid(rs256Token(PUBLISHED, -10))
    }

    @Test
    void testTokenSignedWithTheFormerSharedKeyIsInvalid() {
        assert !inspector().isValid(tokenSignedWithTheFormerSharedKey())
    }

    @Test
    void testGarbageIsInvalid() {
        assert !inspector().isValid("not-a-token")
        assert !inspector().isValid(null)
    }

    @Test
    void testInspectDecodesRs256Claims() {
        Map claims = inspector().inspect(rs256Token(PUBLISHED, 10))
        assert claims.subject == "me"
        assert claims.role == "admin"
        assert claims.issuer == "https://trevorism.com"
        assert claims.audience == ["trevorism.com"]
    }
}
