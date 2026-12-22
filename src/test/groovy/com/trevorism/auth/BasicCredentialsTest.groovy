package com.trevorism.auth

import org.junit.jupiter.api.Test

import java.nio.charset.StandardCharsets

class BasicCredentialsTest {

    private static String encode(String pair) {
        return pair.getBytes(StandardCharsets.UTF_8).encodeBase64().toString()
    }

    @Test
    void testParsesUsernameAndPassword() {
        BasicCredentials credentials = BasicCredentials.parse("Basic " + encode("agent:s3cret"))
        assert credentials.username == "agent"
        assert credentials.password == "s3cret"
    }

    @Test
    void testPasswordMayContainColons() {
        assert BasicCredentials.parse("Basic " + encode("agent:pa:ss:word")).password == "pa:ss:word"
    }

    @Test
    void testCredentialsAreDecodedAsUtf8() {
        assert BasicCredentials.parse("Basic " + encode("agent:p\u00e4ss\u00f6rd")).password == "p\u00e4ss\u00f6rd"
    }

    @Test
    void testSchemeIsCaseInsensitiveAndToleratesSpacing() {
        String encoded = encode("agent:s3cret")
        assert BasicCredentials.isBasic("basic " + encoded)
        assert BasicCredentials.parse("BASIC " + encoded).username == "agent"
        assert BasicCredentials.parse("  Basic   " + encoded + "  ").password == "s3cret"
    }

    @Test
    void testBearerAndEmptyHeadersAreNotBasic() {
        assert !BasicCredentials.isBasic(null)
        assert !BasicCredentials.isBasic("")
        assert !BasicCredentials.isBasic("   ")
        assert !BasicCredentials.isBasic("Bearer eyJhbGciOi")
        assert !BasicCredentials.isBasic("eyJhbGciOi")
        assert !BasicCredentials.isBasic("basically-a-token")
        assert BasicCredentials.parse("Bearer " + encode("agent:s3cret")) == null
    }

    @Test
    void testMalformedBasicCredentialsAreRefused() {
        assert BasicCredentials.isBasic("Basic")
        assert BasicCredentials.parse("Basic") == null
        assert BasicCredentials.parse("Basic !!!not-base64") == null
        assert BasicCredentials.parse("Basic " + encode("no-separator")) == null
        assert BasicCredentials.parse("Basic " + encode(":password-only")) == null
        assert BasicCredentials.parse("Basic " + encode("username-only:")) == null
    }

    @Test
    void testFingerprintIdentifiesTheCredentialsWithoutRevealingThem() {
        String fingerprint = BasicCredentials.parse("Basic " + encode("agent:s3cret")).fingerprint()
        assert fingerprint == BasicCredentials.parse("basic " + encode("agent:s3cret")).fingerprint()
        assert fingerprint != BasicCredentials.parse("Basic " + encode("agent:other")).fingerprint()
        assert fingerprint != BasicCredentials.parse("Basic " + encode("other:s3cret")).fingerprint()
        assert fingerprint ==~ /[0-9a-f]{64}/
    }
}
