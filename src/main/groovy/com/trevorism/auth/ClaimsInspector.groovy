package com.trevorism.auth

import com.trevorism.ClaimProperties
import com.trevorism.TokenVerifier
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class ClaimsInspector {

    private TokenVerifier tokenVerifier

    @Inject
    ClaimsInspector(TokenVerifier tokenVerifier) {
        this.tokenVerifier = tokenVerifier
    }

    protected ClaimsInspector() {}

    boolean isValid(String accessToken) {
        try {
            tokenVerifier.verify(accessToken)
            return true
        } catch (Exception ignored) {
            return false
        }
    }

    Map inspect(String accessToken) {
        ClaimProperties claims = tokenVerifier.verify(accessToken)
        return [
                subject    : claims.subject,
                id         : claims.id,
                role       : claims.role,
                permissions: claims.permissions,
                tenant     : claims.tenant,
                type       : claims.type,
                audience   : claims.audience as List,
                issuer     : claims.issuer
        ]
    }
}
