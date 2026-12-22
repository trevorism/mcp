package com.trevorism.auth

import com.trevorism.JwksKeyCache
import com.trevorism.JwksSource
import com.trevorism.TokenVerifier
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.io.Encoders
import io.jsonwebtoken.security.Jwks
import io.jsonwebtoken.security.RsaPublicJwk
import org.junit.jupiter.api.Test

import javax.crypto.SecretKey
import java.security.KeyPair
import java.security.interfaces.RSAPublicKey
import java.time.Clock
import java.time.Instant

class ClaimsInspectorTest {

    private static final SecretKey KEY = Jwts.SIG.HS512.key().build()
    private static final SecretKey OTHER_KEY = Jwts.SIG.HS512.key().build()
    private static final KeyPair PUBLISHED = Jwts.SIG.RS256.keyPair().build()
    private static final KeyPair UNPUBLISHED = Jwts.SIG.RS256.keyPair().build()
    private static final RsaPublicJwk PUBLISHED_JWK = Jwks.builder().key((RSAPublicKey) PUBLISHED.getPublic()).idFromThumbprint().algorithm("RS256").publicKeyUse("sig").build()
    private static final String KEY_SET = '{"keys":[' + Jwks.json(PUBLISHED_JWK) + ']}'

    private static ClaimsInspector inspectorWithKey(SecretKey key) {
        String encoded = key == null ? null : Encoders.BASE64.encode(key.getEncoded())
        new ClaimsInspector(new TokenVerifier(new JwksKeyCache({ -> KEY_SET } as JwksSource, Clock.systemUTC()), encoded, Clock.systemUTC()))
    }

    private static String rs256Token(KeyPair keyPair) {
        Instant now = Instant.now()
        Jwts.builder()
                .header().keyId(PUBLISHED_JWK.getId()).type(TokenVerifier.ACCESS_TOKEN_TYPE).and()
                .subject("me")
                .issuer("https://trevorism.com")
                .audience().add("trevorism.com").and()
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(600)))
                .claim("role", "admin")
                .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                .compact()
    }

    private static String token(SecretKey key, Date expiration) {
        Jwts.builder().subject("me").claim("role", "user").expiration(expiration).signWith(key).compact()
    }

    private static Date minutesFromNow(int minutes) {
        new Date(System.currentTimeMillis() + minutes * 60_000L)
    }

    @Test
    void testTokenSignedWithTheSigningKeyIsValid() {
        assert inspectorWithKey(KEY).isValid(token(KEY, minutesFromNow(10)))
    }

    @Test
    void testTokenSignedWithAnotherKeyIsInvalid() {
        assert !inspectorWithKey(KEY).isValid(token(OTHER_KEY, minutesFromNow(10)))
    }

    @Test
    void testExpiredTokenIsInvalid() {
        assert !inspectorWithKey(KEY).isValid(token(KEY, minutesFromNow(-10)))
    }

    @Test
    void testGarbageIsInvalid() {
        assert !inspectorWithKey(KEY).isValid("not-a-token")
        assert !inspectorWithKey(KEY).isValid(null)
    }

    @Test
    void testInspectDecodesClaims() {
        Map claims = inspectorWithKey(KEY).inspect(token(KEY, minutesFromNow(10)))
        assert claims.subject == "me"
        assert claims.role == "user"
    }

    @Test
    void testRs256TokenFromAPublishedKeyIsValidWithoutTheSigningKey() {
        assert inspectorWithKey(null).isValid(rs256Token(PUBLISHED))
    }

    @Test
    void testRs256TokenFromAnUnpublishedKeyIsInvalid() {
        assert !inspectorWithKey(KEY).isValid(rs256Token(UNPUBLISHED))
    }

    @Test
    void testInspectDecodesRs256Claims() {
        Map claims = inspectorWithKey(null).inspect(rs256Token(PUBLISHED))
        assert claims.subject == "me"
        assert claims.role == "admin"
        assert claims.issuer == "https://trevorism.com"
        assert claims.audience == ["trevorism.com"]
    }
}
