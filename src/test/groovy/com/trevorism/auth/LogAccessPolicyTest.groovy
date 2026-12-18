package com.trevorism.auth

import io.micronaut.context.ApplicationContext
import org.junit.jupiter.api.Test

class LogAccessPolicyTest {

    private static final LogAccessPolicy POLICY = new LogAccessPolicy(["42"])

    @Test
    void testRootAdminCanReadLogs() {
        assert POLICY.canReadLogs([id: "1", role: "admin", tenant: null])
    }

    @Test
    void testAllowlistedRootIdentityCanReadLogs() {
        assert POLICY.canReadLogs([id: "42", role: "user", tenant: null])
    }

    @Test
    void testOtherRootIdentitiesCannotReadLogs() {
        assert !POLICY.canReadLogs([id: "7", role: "user", tenant: null])
        assert !POLICY.canReadLogs([id: "7", role: "system", tenant: null])
        assert !POLICY.canReadLogs([id: "7", role: "internal", tenant: null])
    }

    @Test
    void testTenantIdentitiesCannotReadLogs() {
        assert !POLICY.canReadLogs([id: "7", role: "user", tenant: "t1"])
        assert !POLICY.canReadLogs([id: "7", role: "tenant_admin", tenant: "t1"])
        assert !POLICY.canReadLogs([id: "7", role: "system", tenant: "t1"])
        assert !POLICY.canReadLogs([id: "7", role: "admin", tenant: "t1"])
    }

    @Test
    void testAllowlistedIdInsideATenantCannotReadLogs() {
        assert !POLICY.canReadLogs([id: "42", role: "user", tenant: "t1"])
    }

    @Test
    void testMissingClaimsCannotReadLogs() {
        assert !POLICY.canReadLogs(null)
        assert !POLICY.canReadLogs([:])
    }

    @Test
    void testEmptyAllowlistAdmitsOnlyRootAdmins() {
        assert new LogAccessPolicy([]).canReadLogs([id: "1", role: "admin", tenant: null])
        assert !new LogAccessPolicy([]).canReadLogs([id: "42", role: "user", tenant: null])
        assert !new LogAccessPolicy(null).canReadLogs([id: "42", role: "user", tenant: null])
    }

    @Test
    void testBlankAllowlistEntriesNeverMatch() {
        LogAccessPolicy policy = new LogAccessPolicy(["", " ", null])
        assert !policy.canReadLogs([id: "", role: "user", tenant: null])
        assert !policy.canReadLogs([role: "user", tenant: null])
    }

    @Test
    void testAllowlistIsReadFromConfiguration() {
        ApplicationContext context = ApplicationContext.run(["mcp.log-readers": ["42", "43"]])
        try {
            LogAccessPolicy policy = context.getBean(LogAccessPolicy)
            assert policy.canReadLogs([id: "43", role: "user", tenant: null])
            assert !policy.canReadLogs([id: "44", role: "user", tenant: null])
        } finally {
            context.close()
        }
    }
}
