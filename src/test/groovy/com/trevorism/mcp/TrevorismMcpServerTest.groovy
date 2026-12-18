package com.trevorism.mcp

import com.trevorism.auth.ClaimsInspector
import com.trevorism.auth.LogAccessPolicy
import com.trevorism.client.PassThroughClient
import com.trevorism.logs.CloudLoggingClient
import com.trevorism.logs.LogQuery
import com.trevorism.logs.ServiceLocator
import com.trevorism.mcp.curated.CuratedToolRegistry
import com.trevorism.model.ServiceEntry
import com.trevorism.service.ServiceRegistry
import com.trevorism.service.SpecHarvester
import org.junit.jupiter.api.Test

class TrevorismMcpServerTest {

    private static final Map OPERATOR = [subject: "agent", id: "42", role: "user", permissions: "CRE", tenant: null]

    private static ServiceRegistry stubRegistry(List<ServiceEntry> entries) {
        new ServiceRegistry() {
            @Override
            List<ServiceEntry> listServices(String bearer) { entries }
            @Override
            ServiceEntry byName(String name, String bearer) { entries.find { it.name == name } }
        }
    }

    private static SpecHarvester stubHarvester(Map result) {
        new SpecHarvester() {
            @Override
            Map describe(String baseUrl) { result }
        }
    }

    private static PassThroughClient recordingPassThrough(List calls) {
        new PassThroughClient() {
            @Override
            Map callApi(String method, String url, String body, String accessToken) {
                calls << [method: method, url: url, body: body, accessToken: accessToken]
                return PassThroughClient.toolText("ok")
            }
        }
    }

    private static PassThroughClient scriptedPassThrough(List<String> urls, Map<String, Map> responsesByUrl) {
        new PassThroughClient() {
            @Override
            Map callApi(String method, String url, String body, String accessToken) {
                urls << url
                return responsesByUrl[url] ?: PassThroughClient.toolError("Downstream 404: Not Found")
            }
        }
    }

    private static Map ping(TrevorismMcpServer s, String baseUrl) {
        s.handle([
                jsonrpc: "2.0", id: 60, method: "tools/call",
                params : [name: "ping_service", arguments: [baseUrl: baseUrl]]], "tok").result as Map
    }

    private static ClaimsInspector stubInspector() {
        new ClaimsInspector() {
            @Override
            Map inspect(String accessToken) {
                [subject: "me", role: "user", permissions: "CRE", tenant: "t1", accessToken: accessToken]
            }
        }
    }

    private static ClaimsInspector inspectorFor(Map claims) {
        new ClaimsInspector() {
            @Override
            Map inspect(String accessToken) {
                claims + [accessToken: accessToken]
            }
        }
    }

    private static ClaimsInspector undecodableInspector() {
        new ClaimsInspector() {
            @Override
            Map inspect(String accessToken) {
                throw new IllegalArgumentException("bad token")
            }
        }
    }

    private static CloudLoggingClient recordingLogs(List<LogQuery> queries, Map result = [count: 0, entries: []]) {
        new CloudLoggingClient(null) {
            @Override
            Map read(LogQuery query) {
                queries << query
                return result
            }
        }
    }

    private static ServiceLocator stubLocator(Map located) {
        new ServiceLocator(null) {
            @Override
            Map locate(String serviceName, String bearer) { located }
        }
    }

    private static TrevorismMcpServer server(ServiceRegistry r, SpecHarvester h, PassThroughClient p,
                                             CloudLoggingClient logs = recordingLogs([]),
                                             ServiceLocator locator = stubLocator(null),
                                             ClaimsInspector inspector = stubInspector()) {
        new TrevorismMcpServer(r, h, p, new CuratedToolRegistry(p), inspector, logs, locator,
                new LogAccessPolicy([OPERATOR.id as String]))
    }

    private static TrevorismMcpServer logServer(ClaimsInspector inspector, CloudLoggingClient logs = recordingLogs([]),
                                                ServiceLocator locator = stubLocator(null)) {
        server(stubRegistry([]), stubHarvester([:]), recordingPassThrough([]), logs, locator, inspector)
    }

    private static List<String> toolNames(TrevorismMcpServer s) {
        s.handle([jsonrpc: "2.0", id: 2, method: "tools/list"], "Bearer t").result.tools.collect { it.name }
    }

    @Test
    void testInitialize() {
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough([]))
        Map response = s.handle([jsonrpc: "2.0", id: 1, method: "initialize", params: [:]], "Bearer t")
        assert response.result.protocolVersion == "2025-06-18"
        assert response.result.serverInfo.name == "trevorism-mcp"
    }

    @Test
    void testInitializeEchoesSupportedRequestedVersion() {
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough([]))
        Map response = s.handle([jsonrpc: "2.0", id: 1, method: "initialize",
                                 params : [protocolVersion: "2025-03-26"]], "Bearer t")
        assert response.result.protocolVersion == "2025-03-26"
    }

    @Test
    void testInitializeFallsBackForUnknownVersion() {
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough([]))
        Map response = s.handle([jsonrpc: "2.0", id: 1, method: "initialize",
                                 params : [protocolVersion: "1999-01-01"]], "Bearer t")
        assert response.result.protocolVersion == "2025-06-18"
    }

    @Test
    void testToolsListHasMetaAndCuratedTools() {
        def names = toolNames(logServer(inspectorFor(OPERATOR)))
        assert names.containsAll(["list_trevorism_services", "describe_service", "whoami", "ping_service",
                                  "call_trevorism_api", "read_gcloud_logs"])
        assert names.containsAll(["get_object", "create_object", "list_lists", "get_list", "get_list_content",
                                  "run_test_suite", "register_test_suite"])
        assert names.size() == 17
    }

    @Test
    void testToolsListHidesReadLogsFromNonOperators() {
        def names = toolNames(server(stubRegistry([]), stubHarvester([:]), recordingPassThrough([])))
        assert !names.contains("read_gcloud_logs")
        assert names.contains("call_trevorism_api")
        assert names.size() == 16
    }

    @Test
    void testWhoamiDecodesToken() {
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough([]))
        Map response = s.handle([
                jsonrpc: "2.0", id: 30, method: "tools/call",
                params : [name: "whoami", arguments: [:]]], "abc")
        def claims = new groovy.json.JsonSlurper().parseText(response.result.content[0].text)
        assert claims.permissions == "CRE"
        assert claims.role == "user"
        assert claims.accessToken == "abc"
    }

    @Test
    void testCuratedToolRoutesThroughPassThrough() {
        List calls = []
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough(calls))
        s.handle([
                jsonrpc: "2.0", id: 20, method: "tools/call",
                params : [name: "get_object", arguments: [kind: "app", id: "42"]]], "tok")
        assert calls[0].method == "GET"
        assert calls[0].url == "https://data.trevorism.com/object/app/42"
        assert calls[0].accessToken == "tok"
    }

    @Test
    void testListCuratedToolRoutesThroughPassThrough() {
        List calls = []
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough(calls))
        s.handle([
                jsonrpc: "2.0", id: 21, method: "tools/call",
                params : [name: "get_list_content", arguments: [id: "6553743902375936"]]], "tok")
        assert calls[0].method == "GET"
        assert calls[0].url == "https://list.data.trevorism.com/object/6553743902375936/content"
        assert calls[0].accessToken == "tok"
    }

    @Test
    void testListServicesUsesRegistry() {
        def registry = stubRegistry([new ServiceEntry("data", "https://data.trevorism.com", "data")])
        def s = server(registry, stubHarvester([:]), recordingPassThrough([]))
        Map response = s.handle([
                jsonrpc: "2.0", id: 3, method: "tools/call",
                params : [name: "list_trevorism_services", arguments: [:]]], "Bearer tok")
        assert response.result.isError == false
        assert response.result.content[0].text.contains("https://data.trevorism.com")
    }

    @Test
    void testDescribeServiceResolvesByName() {
        def registry = stubRegistry([new ServiceEntry("data", "https://data.trevorism.com", "data")])
        def harvester = stubHarvester([baseUrl: "https://data.trevorism.com", title: "Data", operations: []])
        def s = server(registry, harvester, recordingPassThrough([]))
        Map response = s.handle([
                jsonrpc: "2.0", id: 4, method: "tools/call",
                params : [name: "describe_service", arguments: [name: "data"]]], "Bearer tok")
        assert response.result.isError == false
        assert response.result.content[0].text.contains("\"title\":\"Data\"")
    }

    @Test
    void testDescribeUnknownServiceIsError() {
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough([]))
        Map response = s.handle([
                jsonrpc: "2.0", id: 5, method: "tools/call",
                params : [name: "describe_service", arguments: [name: "nope"]]], "Bearer tok")
        assert response.result.isError == true
    }

    @Test
    void testCallTrevorismApiDelegatesToPassThrough() {
        List calls = []
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough(calls))
        // handle() receives the already-resolved access token from the controller (no "Bearer " prefix).
        s.handle([
                jsonrpc: "2.0", id: 6, method: "tools/call",
                params : [name: "call_trevorism_api",
                          arguments: [baseUrl: "https://data.trevorism.com", method: "GET", path: "/object/"]]], "tok")
        assert calls[0].method == "GET"
        assert calls[0].url == "https://data.trevorism.com/object/"
        assert calls[0].accessToken == "tok"
    }

    @Test
    void testDescribeServiceRejectsNonTrevorismHost() {
        def s = server(stubRegistry([]), stubHarvester([title: "X"]), recordingPassThrough([]))
        Map response = s.handle([
                jsonrpc: "2.0", id: 7, method: "tools/call",
                params : [name: "describe_service", arguments: [baseUrl: "https://evil.com"]]], "tok")
        assert response.result.isError == true
        assert response.result.content[0].text.contains("Refused")
    }

    @Test
    void testReadLogsResolvesServiceToProjectAndModule() {
        List<LogQuery> queries = []
        def s = logServer(inspectorFor(OPERATOR),
                recordingLogs(queries, [project: "trevorism-data", count: 1, entries: [[message: "boom"]]]),
                stubLocator([project: "trevorism-data", module: "event"]))
        Map response = s.handle([
                jsonrpc: "2.0", id: 40, method: "tools/call",
                params : [name: "read_gcloud_logs", arguments: [service: "event", severity: "ERROR", since: "2h"]]], "tok")
        assert response.result.isError == false
        assert response.result.content[0].text.contains("boom")
        assert queries[0].project == "trevorism-data"
        assert queries[0].module == "event"
        assert queries[0].severity == "ERROR"
        assert queries[0].since == "2h"
    }

    @Test
    void testReadLogsPrefersExplicitProjectOverService() {
        List<LogQuery> queries = []
        def s = logServer(inspectorFor(OPERATOR), recordingLogs(queries),
                stubLocator([project: "trevorism-data", module: "event"]))
        s.handle([
                jsonrpc: "2.0", id: 41, method: "tools/call",
                params : [name: "read_gcloud_logs",
                          arguments: [service: "event", project: "trevorism-testing"]]], "tok")
        assert queries[0].project == "trevorism-testing"
        assert queries[0].module == "event"
    }

    @Test
    void testReadLogsWithoutProjectOrServiceIsError() {
        def s = logServer(inspectorFor(OPERATOR))
        Map response = s.handle([
                jsonrpc: "2.0", id: 42, method: "tools/call",
                params : [name: "read_gcloud_logs", arguments: [:]]], "tok")
        assert response.result.isError == true
        assert response.result.content[0].text.contains("requires 'service' or 'project'")
    }

    @Test
    void testReadLogsUnresolvableServiceIsError() {
        def s = logServer(inspectorFor(OPERATOR), recordingLogs([]), stubLocator(null))
        Map response = s.handle([
                jsonrpc: "2.0", id: 43, method: "tools/call",
                params : [name: "read_gcloud_logs", arguments: [service: "nope"]]], "tok")
        assert response.result.isError == true
        assert response.result.content[0].text.contains("Could not resolve service 'nope'")
    }

    @Test
    void testReadLogsSurfacesClientFailureAsToolError() {
        def failing = new CloudLoggingClient(null) {
            @Override
            Map read(LogQuery query) { throw new IllegalStateException("Cloud Logging denied access") }
        }
        def s = logServer(inspectorFor(OPERATOR), failing, stubLocator(null))
        Map response = s.handle([
                jsonrpc: "2.0", id: 44, method: "tools/call",
                params : [name: "read_gcloud_logs", arguments: [project: "trevorism-data"]]], "tok")
        assert response.result.isError == true
        assert response.result.content[0].text.contains("denied access")
    }

    private static Map readLogsAs(ClaimsInspector inspector, List<LogQuery> queries) {
        def s = logServer(inspector, recordingLogs(queries), stubLocator([project: "trevorism-data", module: "event"]))
        return s.handle([
                jsonrpc: "2.0", id: 45, method: "tools/call",
                params : [name: "read_gcloud_logs", arguments: [service: "event"]]], "tok").result as Map
    }

    @Test
    void testReadLogsIsRefusedForTenantCallers() {
        List<LogQuery> queries = []
        Map result = readLogsAs(stubInspector(), queries)
        assert result.isError == true
        assert result.content[0].text.contains("limited to platform operators")
        assert queries.isEmpty()
    }

    @Test
    void testReadLogsIsRefusedForRootUsersOutsideTheAllowlist() {
        List<LogQuery> queries = []
        Map result = readLogsAs(inspectorFor([subject: "someone", id: "7", role: "user", tenant: null]), queries)
        assert result.isError == true
        assert queries.isEmpty()
    }

    @Test
    void testReadLogsIsRefusedForAnAllowlistedIdInsideATenant() {
        List<LogQuery> queries = []
        Map result = readLogsAs(inspectorFor(OPERATOR + [tenant: "t1"]), queries)
        assert result.isError == true
        assert queries.isEmpty()
    }

    @Test
    void testReadLogsIsRefusedWhenTheTokenCannotBeDecoded() {
        List<LogQuery> queries = []
        Map result = readLogsAs(undecodableInspector(), queries)
        assert result.isError == true
        assert queries.isEmpty()
    }

    @Test
    void testReadLogsIsAllowedForRootAdmins() {
        List<LogQuery> queries = []
        Map result = readLogsAs(inspectorFor([subject: "trevor", id: "1", role: "admin", tenant: null]), queries)
        assert result.isError == false
        assert queries[0].project == "trevorism-data"
    }

    @Test
    void testNotificationReturnsNull() {
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough([]))
        assert s.handle([jsonrpc: "2.0", method: "notifications/initialized"], "Bearer t") == null
    }

    @Test
    void testUnknownMethodReturnsMethodNotFound() {
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough([]))
        assert s.handle([jsonrpc: "2.0", id: 9, method: "does/notExist"], "Bearer t").error.code == -32601
    }

    @Test
    void testCallApiSerializesObjectBodyAsJson() {
        List calls = []
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough(calls))
        s.handle([
                jsonrpc: "2.0", id: 51, method: "tools/call",
                params : [name     : "call_trevorism_api",
                          arguments: [baseUrl: "https://changelog.project.trevorism.com",
                                      method : "POST",
                                      path   : "/api/entry",
                                      body   : [date: "2026-07-18", repository: "trevorism/prompt"]]]], "tok")
        assert calls[0].body == '{"date":"2026-07-18","repository":"trevorism/prompt"}'
    }

    @Test
    void testCallApiPassesStringBodyThrough() {
        List calls = []
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough(calls))
        s.handle([
                jsonrpc: "2.0", id: 52, method: "tools/call",
                params : [name     : "call_trevorism_api",
                          arguments: [baseUrl: "https://changelog.project.trevorism.com",
                                      method : "POST",
                                      path   : "/api/entry",
                                      body   : '{"date":"2026-07-18"}']]], "tok")
        assert calls[0].body == '{"date":"2026-07-18"}'
    }

    @Test
    void testCallApiLeavesMissingBodyNull() {
        List calls = []
        def s = server(stubRegistry([]), stubHarvester([:]), recordingPassThrough(calls))
        s.handle([
                jsonrpc: "2.0", id: 53, method: "tools/call",
                params : [name     : "call_trevorism_api",
                          arguments: [baseUrl: "https://changelog.project.trevorism.com",
                                      method : "GET",
                                      path   : "/api/entry"]]], "tok")
        assert calls[0].body == null
    }

    @Test
    void testPingServiceAnswersOnPing() {
        List<String> urls = []
        def passThrough = scriptedPassThrough(urls, ["https://data.trevorism.com/ping": PassThroughClient.toolText("pong")])
        Map result = ping(server(stubRegistry([]), stubHarvester([:]), passThrough), "https://data.trevorism.com")
        assert result.isError == false
        assert result.content[0].text == "pong via /ping"
        assert urls == ["https://data.trevorism.com/ping"]
    }

    @Test
    void testPingServiceFallsBackToApiPing() {
        List<String> urls = []
        def passThrough = scriptedPassThrough(urls,
                ["https://goals.project.trevorism.com/api/ping": PassThroughClient.toolText("pong")])
        Map result = ping(server(stubRegistry([]), stubHarvester([:]), passThrough), "https://goals.project.trevorism.com")
        assert result.isError == false
        assert result.content[0].text == "pong via /api/ping"
        assert urls == ["https://goals.project.trevorism.com/ping", "https://goals.project.trevorism.com/api/ping"]
    }

    @Test
    void testPingServiceFallsBackWhenPingReturnsNonPongBody() {
        List<String> urls = []
        def passThrough = scriptedPassThrough(urls, [
                "https://goals.project.trevorism.com/ping"    : PassThroughClient.toolText("<html>app</html>"),
                "https://goals.project.trevorism.com/api/ping": PassThroughClient.toolText("pong")])
        Map result = ping(server(stubRegistry([]), stubHarvester([:]), passThrough), "https://goals.project.trevorism.com")
        assert result.isError == false
        assert result.content[0].text == "pong via /api/ping"
    }

    @Test
    void testPingServiceFailsWhenNeitherPathAnswers() {
        List<String> urls = []
        def passThrough = scriptedPassThrough(urls, [:])
        Map result = ping(server(stubRegistry([]), stubHarvester([:]), passThrough), "https://down.project.trevorism.com")
        assert result.isError == true
        String text = result.content[0].text
        assert text.startsWith("No pong from https://down.project.trevorism.com")
        assert text.contains("/ping -> Downstream 404")
        assert text.contains("/api/ping -> Downstream 404")
        assert urls.size() == 2
    }

    @Test
    void testPingServiceRejectsNonTrevorismHost() {
        List<String> urls = []
        Map result = ping(server(stubRegistry([]), stubHarvester([:]), scriptedPassThrough(urls, [:])), "https://evil.com")
        assert result.isError == true
        assert result.content[0].text.contains("Refused")
        assert urls.isEmpty()
    }
}
