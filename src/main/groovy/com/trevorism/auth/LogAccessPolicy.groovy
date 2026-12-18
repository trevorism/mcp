package com.trevorism.auth

import com.trevorism.secure.Roles
import io.micronaut.context.annotation.Value
import jakarta.inject.Singleton

@Singleton
class LogAccessPolicy {

    private final Set<String> logReaderIds

    LogAccessPolicy(@Value('${mcp.log-readers:}') List<String> logReaderIds) {
        this.logReaderIds = (logReaderIds ?: []).collect { it?.trim() }.findAll().toSet()
    }

    boolean canReadLogs(Map claims) {
        if (!claims || claims.tenant) {
            return false
        }
        return claims.role == Roles.ADMIN || logReaderIds.contains(claims.id as String)
    }
}
