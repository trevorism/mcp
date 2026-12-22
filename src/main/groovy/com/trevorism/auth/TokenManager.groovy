package com.trevorism.auth

import com.trevorism.http.JsonHttpClient
import com.trevorism.http.util.InvalidRequestException
import groovy.json.JsonOutput
import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.slf4j.Logger
import org.slf4j.LoggerFactory

import java.util.concurrent.ConcurrentHashMap

@Singleton
class TokenManager {

    private static final Logger log = LoggerFactory.getLogger(TokenManager)
    private static final String REDEEM_URL = "https://auth.trevorism.com/token/refresh/redeem"
    private static final String SIGN_IN_URL = "https://auth.trevorism.com/token"
    private static final long ACCESS_TTL_MILLIS = 13 * 60 * 1000L
    private static final long NOT_REDEEMABLE_TTL_MILLIS = 60 * 60 * 1000L
    private static final long REFUSED_CREDENTIALS_TTL_MILLIS = 60 * 1000L

    private final JsonHttpClient http = new JsonHttpClient()
    private final Map<String, CachedToken> cache = new ConcurrentHashMap<>()
    private final Map<String, CachedToken> credentialCache = new ConcurrentHashMap<>()
    private ClaimsInspector claimsInspector

    @Inject
    TokenManager(ClaimsInspector claimsInspector) {
        this.claimsInspector = claimsInspector
    }

    protected TokenManager() {}

    String authenticate(String authorizationHeader) {
        String accessToken = resolveAccessToken(authorizationHeader)
        return accessToken && claimsInspector.isValid(accessToken) ? accessToken : null
    }

    String resolveAccessToken(String authorizationHeader) {
        if (BasicCredentials.isBasic(authorizationHeader)) {
            return signInWith(BasicCredentials.parse(authorizationHeader))
        }
        String bearer = bearerFrom(authorizationHeader)
        if (!bearer) {
            return null
        }

        CachedToken cached = cache.get(bearer)
        if (cached && !cached.isExpired()) {
            return cached.accessToken ?: bearer
        }

        try {
            String accessToken = redeem(bearer)
            if (accessToken) {
                cache.put(bearer, new CachedToken(accessToken, System.currentTimeMillis() + ACCESS_TTL_MILLIS))
                evictExpired()
                log.info("Redeemed a refresh token for a fresh access token (cached ${ACCESS_TTL_MILLIS / 60000}m)")
                return accessToken
            }
            rememberNotRedeemable(bearer)
        } catch (InvalidRequestException e) {
            if (e.statusCode >= 400 && e.statusCode < 500) {
                rememberNotRedeemable(bearer)
            }
            log.debug("Redeem failed (${e.statusCode}); treating bearer as an access token")
        } catch (Exception e) {
            log.warn("Unexpected error redeeming refresh token: ${e.message}")
        }
        return bearer
    }

    private void rememberNotRedeemable(String bearer) {
        cache.put(bearer, new CachedToken(null, System.currentTimeMillis() + NOT_REDEEMABLE_TTL_MILLIS))
        evictExpired()
    }

    private String signInWith(BasicCredentials credentials) {
        if (!credentials) {
            return null
        }
        String fingerprint = credentials.fingerprint()
        CachedToken cached = credentialCache.get(fingerprint)
        if (cached && !cached.isExpired()) {
            return cached.accessToken
        }

        try {
            String accessToken = signIn(credentials.username, credentials.password)
            if (accessToken) {
                rememberCredentials(fingerprint, accessToken, ACCESS_TTL_MILLIS)
                log.info("Signed in ${credentials.username} with Basic credentials (access token cached ${ACCESS_TTL_MILLIS / 60000}m)")
                return accessToken
            }
            rememberCredentials(fingerprint, null, REFUSED_CREDENTIALS_TTL_MILLIS)
        } catch (InvalidRequestException e) {
            if (e.statusCode >= 400 && e.statusCode < 500) {
                rememberCredentials(fingerprint, null, REFUSED_CREDENTIALS_TTL_MILLIS)
            }
            log.warn("Basic sign-in failed (${e.statusCode})")
        } catch (Exception e) {
            log.warn("Unexpected ${e.class.simpleName} signing in with Basic credentials")
        }
        return null
    }

    private void rememberCredentials(String fingerprint, String accessToken, long ttlMillis) {
        credentialCache.put(fingerprint, new CachedToken(accessToken, System.currentTimeMillis() + ttlMillis))
        evictExpired()
    }

    protected String redeem(String refreshToken) {
        String body = JsonOutput.toJson([refreshToken: refreshToken])
        return http.post(REDEEM_URL, body)?.trim()
    }

    protected String signIn(String username, String password) {
        return http.post(SIGN_IN_URL, signInRequest(username, password))?.trim()
    }

    static String signInRequest(String username, String password) {
        return JsonOutput.toJson([id: username, password: password, type: "user"])
    }

    private void evictExpired() {
        cache.entrySet().removeIf { it.value.isExpired() }
        credentialCache.entrySet().removeIf { it.value.isExpired() }
    }

    static String bearerFrom(String header) {
        if (!header) return null
        String h = header.trim()
        if (h.toLowerCase().startsWith("bearer")) {
            h = h.substring("bearer".length()).trim()
        }
        return h ?: null
    }

    private static class CachedToken {
        final String accessToken
        final long expiresAt

        CachedToken(String accessToken, long expiresAt) {
            this.accessToken = accessToken
            this.expiresAt = expiresAt
        }

        boolean isExpired() {
            return System.currentTimeMillis() >= expiresAt
        }
    }
}
