package com.trevorism.auth

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

class BasicCredentials {

    private static final String SCHEME = "basic"

    final String username
    final String password

    private BasicCredentials(String username, String password) {
        this.username = username
        this.password = password
    }

    static boolean isBasic(String authorizationHeader) {
        List<String> schemeAndValue = schemeAndValue(authorizationHeader)
        return schemeAndValue && schemeAndValue.first().equalsIgnoreCase(SCHEME)
    }

    static BasicCredentials parse(String authorizationHeader) {
        List<String> schemeAndValue = schemeAndValue(authorizationHeader)
        if (!isBasic(authorizationHeader) || schemeAndValue.size() != 2) {
            return null
        }
        String decoded
        try {
            decoded = new String(Base64.decoder.decode(schemeAndValue.last()), StandardCharsets.UTF_8)
        } catch (IllegalArgumentException ignored) {
            return null
        }
        int separator = decoded.indexOf(":")
        if (separator < 1 || separator == decoded.length() - 1) {
            return null
        }
        return new BasicCredentials(decoded.substring(0, separator), decoded.substring(separator + 1))
    }

    String fingerprint() {
        byte[] pair = (username + ":" + password).getBytes(StandardCharsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(pair).encodeHex().toString()
    }

    private static List<String> schemeAndValue(String authorizationHeader) {
        String trimmed = authorizationHeader?.trim()
        return trimmed ? trimmed.split(/\s+/, 2) as List<String> : []
    }
}
