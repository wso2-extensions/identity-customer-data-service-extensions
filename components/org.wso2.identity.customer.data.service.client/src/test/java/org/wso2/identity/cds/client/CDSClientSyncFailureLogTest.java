/*
 * Copyright (c) 2026, Choreo Labs LLC. (https://choreolabs.com).
 *
 * Choreo Labs licenses this file to you under the Apache License,
 * Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package org.wso2.identity.cds.client;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;
import org.wso2.carbon.identity.core.util.IdentityUtil;
import org.wso2.carbon.identity.organization.management.service.exception.OrganizationManagementServerException;
import org.wso2.identity.cds.client.exception.CDSServerException;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.fail;
import static org.wso2.carbon.identity.event.IdentityEventConstants.Event.AUTHENTICATION_SUCCESS;
import static org.wso2.carbon.identity.event.IdentityEventConstants.Event.POST_ADD_USER;
import static org.wso2.carbon.identity.event.IdentityEventConstants.Event.POST_DELETE_USER_WITH_ID;
import static org.wso2.carbon.identity.event.IdentityEventConstants.Event.SESSION_TERMINATE;

/**
 * Tests that a sync to CDS that is not applied is logged the same way on every sync path, whatever the cause: one WARN
 * line, without a stack trace, that names the sync, the tenant, the event, the user or the organization, and the
 * reason.
 */
public class CDSClientSyncFailureLogTest {

    private static final String TENANT = "acme";
    private static final String USER_ID = "8a6e3c1f-6c1b-4d5e-9a3e-0e5c2b7d9f10";
    private static final String ORG_ID = "4f088c20-150a-424c-9e01-abe2450b78ae";
    private static final String CDD_SERVER_ERROR = "{\"error\":\"Internal server error\"}";
    private static final String CDD_REFUSED = "{\"code\":\"CDS-10001\",\"message\":\"Bad request\","
            + "\"description\":\"The sync is not valid.\"}";
    private static final String CDD_NOT_ENABLED = "{\"code\":\"CDS-16001\",\"message\":\"Not enabled\","
            + "\"description\":\"CDS is not enabled.\"}";

    private HttpServer fakeCds;
    private ExecutorService fakeCdsThreads;
    // How the fake CDS answers every request: "<status> <body>".
    private volatile String answer;
    private final AtomicInteger requests = new AtomicInteger();
    private String cdsUrl;
    private MockedStatic<Utils> utils;
    private MockedStatic<IdentityUtil> identityUtil;
    private MockedStatic<OrganizationPathResolver> pathResolver;

    @BeforeMethod
    public void setUp() throws IOException {

        answer = "204";
        requests.set(0);
        fakeCds = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        fakeCdsThreads = Executors.newCachedThreadPool();
        fakeCds.setExecutor(fakeCdsThreads);
        fakeCds.createContext("/", this::answer);
        fakeCds.start();
        cdsUrl = "http://127.0.0.1:" + fakeCds.getAddress().getPort();

        utils = mockStatic(Utils.class, Mockito.CALLS_REAL_METHODS);
        utils.when(Utils::getCDSServiceURL).thenAnswer(invocation -> cdsUrl);
        utils.when(Utils::getBase64EncodedCredentials).thenReturn("dXNlcjpwYXNz");
        identityUtil = mockStatic(IdentityUtil.class);
        identityUtil.when(() -> IdentityUtil.getProperty(anyString())).thenReturn(null);
        pathResolver = mockStatic(OrganizationPathResolver.class);
        pathResolver.when(() -> OrganizationPathResolver.pathOf(TENANT)).thenReturn("/t/" + TENANT);
        CDSHttpClient.reset();
    }

    @AfterMethod
    public void tearDown() {

        CDSHttpClient.reset();
        pathResolver.close();
        identityUtil.close();
        utils.close();
        fakeCds.stop(0);
        fakeCdsThreads.shutdownNow();
    }

    /**
     * Every sync path: the call that sends it, and how its failure line starts.
     */
    @DataProvider
    public Object[][] syncPaths() {

        return new Object[][]{
                {"user change (retried)", (Runnable) () -> CDSClient.triggerIdentityDataSync(
                        POST_DELETE_USER_WITH_ID, userPayload(), TENANT),
                        "CDD profile sync failed for tenant: acme, event: POST_DELETE_USER_WITH_ID, user: " + USER_ID
                                + ". "},
                {"new user (retried)", (Runnable) () -> CDSClient.triggerProfileSync(POST_ADD_USER, userPayload(),
                        TENANT),
                        "CDD profile sync failed for tenant: acme, event: POST_ADD_USER, user: " + USER_ID + ". "},
                {"sign-in", (Runnable) () -> CDSClient.triggerIdentityDataSync(AUTHENTICATION_SUCCESS,
                        userPayload(), TENANT),
                        "CDD profile sync failed for tenant: acme, event: AUTHENTICATION_SUCCESS, user: " + USER_ID
                                + ". "},
                {"sign-out", (Runnable) () -> CDSClient.triggerIdentityDataSync(SESSION_TERMINATE, userPayload(),
                        TENANT),
                        "CDD profile sync failed for tenant: acme, event: SESSION_TERMINATE, user: " + USER_ID
                                + ". "},
                {"profile schema", (Runnable) () -> CDSClient.triggerProfileSchemasync(schemaPayload(), TENANT),
                        "CDD profile schema sync failed for tenant: acme, event: POST_UPDATE_LOCAL_CLAIM. "},
                {"organization", (Runnable) () -> CDSClient.triggerOrganizationSync(organizationPayload(), TENANT),
                        "CDD organization sync failed for tenant: acme, event: ORG_CREATED, organization: " + ORG_ID
                                + ". "}
        };
    }

    /**
     * Every sync path with every cause of a failure.
     */
    @DataProvider
    public Object[][] syncPathsAndFailures() {

        String[][] failures = {
                // The cause, how the fake CDS answers (null: CDS cannot be reached), and the reason logged.
                {"CDD down", null, "HttpHostConnectException"},
                {"CDD server error", "500 " + CDD_SERVER_ERROR, "status=500, code=n/a"},
                {"CDD refused", "400 " + CDD_REFUSED, "status=400, code=CDS-10001"}
        };
        List<Object[]> cases = new ArrayList<>();
        for (Object[] path : syncPaths()) {
            for (String[] failure : failures) {
                cases.add(new Object[]{path[0] + " / " + failure[0], path[1], path[2], failure[1], failure[2]});
            }
        }
        return cases.toArray(new Object[0][]);
    }

    @Test(dataProvider = "syncPathsAndFailures")
    public void testAFailedSyncIsOneWarnInTheSameFormat(String name, Runnable sync, String expectedStart,
                                                        String cdsAnswer, String expectedReason) throws IOException {

        if (cdsAnswer == null) {
            makeCdsUnreachable();
        } else {
            answer = cdsAnswer;
        }

        String output = LogCapture.of(sync);

        assertOneFailureLine(name, output, expectedStart, expectedReason);
    }

    @Test(dataProvider = "syncPaths")
    public void testASyncThatCannotResolveTheOrganizationPathIsLoggedTheSameWay(String name, Runnable sync,
                                                                               String expectedStart) {

        pathResolver.when(() -> OrganizationPathResolver.pathOf(TENANT)).thenThrow(
                new OrganizationManagementServerException("The organization manager is not available."));

        String output = LogCapture.of(sync);

        assertOneFailureLine(name, output, expectedStart, "Reason: The CDD path of the organization cannot be "
                + "resolved. OrganizationManagementServerException: The organization manager is not available.");
        assertFalse(output.contains("ERROR"), name + ": the failure was logged at ERROR: " + output);
    }

    // A sync never fails the operation of the Identity Server: an unexpected error is logged like any failure.
    @Test(dataProvider = "syncPaths")
    public void testAnUnexpectedErrorIsLoggedTheSameWayAndNotThrown(String name, Runnable sync,
                                                                   String expectedStart) {

        pathResolver.when(() -> OrganizationPathResolver.pathOf(TENANT)).thenThrow(
                new IllegalStateException("Unexpected."));

        String output = null;
        try {
            output = LogCapture.of(sync);
        } catch (RuntimeException e) {
            fail(name + ": the sync threw " + e);
        }

        assertOneFailureLine(name, output, expectedStart, "Reason: IllegalStateException: Unexpected.");
    }

    @Test(dataProvider = "syncPaths")
    public void testASyncForAnOrganizationWithoutCDSIsNotLogged(String name, Runnable sync, String expectedStart) {

        answer = "400 " + CDD_NOT_ENABLED;

        String output = LogCapture.of(sync);

        assertFalse(output.contains(SyncFailureLog.NOT_SYNCED), name + ": logged as not synced: " + output);
    }

    // Utils reports a CDD service URL that cannot be used, such as an HTTP URL to another host, once. Each sync is
    // then skipped at DEBUG, without a request and without a WARN.
    @Test(dataProvider = "syncPaths")
    public void testASyncWithoutAUsableServiceURLIsSkippedWithoutAWarn(String name, Runnable sync,
                                                                       String expectedStart) {

        cdsUrl = null;
        answer = "500 " + CDD_SERVER_ERROR;

        String output = LogCapture.of(sync);

        assertEquals(requests.get(), 0, name + ": a request was sent.");
        assertFalse(output.contains(SyncFailureLog.NOT_SYNCED), name + ": logged as not synced: " + output);
        for (String line : LogCapture.linesOf(output, CDSClient.class)) {
            assertFalse(line.contains(" WARN") || line.contains(" ERROR"), name + ": " + line);
        }
    }

    @Test(dataProvider = "syncPaths")
    public void testASyncThatSucceedsIsNotLogged(String name, Runnable sync, String expectedStart) {

        String output = LogCapture.of(sync);

        assertFalse(output.contains(SyncFailureLog.NOT_SYNCED), name + ": logged as not synced: " + output);
        assertFalse(output.contains(" WARN"), name + ": a WARN was logged: " + output);
    }

    // The caller of an admin call gets the error, and logs it. The client does not log it again.
    @Test
    public void testAnAdminCallThatCannotReachCDDIsThrownWithoutAWarn() throws IOException {

        makeCdsUnreachable();

        String output = LogCapture.of(() -> {
            try {
                CDSClient.updateCDSConfig(TENANT, true);
                fail("The config update did not fail.");
            } catch (CDSServerException e) {
                assertTrue(e.getCause() instanceof IOException, "The I/O error is not kept as the cause: " + e);
            } catch (Exception e) {
                fail("Unexpected exception: " + e);
            }
            try {
                CDSClient.syncServiceCredentials(TENANT, ORG_ID, "client", "secret");
                fail("The service credentials sync did not fail.");
            } catch (CDSServerException e) {
                assertTrue(e.getCause() instanceof IOException, "The I/O error is not kept as the cause: " + e);
            } catch (Exception e) {
                fail("Unexpected exception: " + e);
            }
        });

        for (String line : LogCapture.linesOf(output, CDSClient.class)) {
            assertFalse(line.contains(" WARN") || line.contains(" ERROR"), "The client logged the error: " + line);
        }
    }

    private static void assertOneFailureLine(String name, String output, String expectedStart,
                                             String expectedReason) {

        List<String> lines = LogCapture.linesWith(output, SyncFailureLog.NOT_SYNCED);
        assertEquals(lines.size(), 1, name + ": expected one line: " + output);
        String line = lines.get(0);
        assertTrue(line.contains(" WARN"), name + ": not a WARN: " + line);
        assertTrue(line.contains("[" + CDSClient.class.getName() + "]"), name + ": not logged by the client: "
                + line);
        assertTrue(line.contains(expectedStart + SyncFailureLog.NOT_SYNCED + " Reason: "), name
                + ": expected '" + expectedStart + "': " + line);
        assertTrue(line.contains(expectedReason), name + ": expected the reason '" + expectedReason + "': " + line);
        assertFalse(LogCapture.isFollowedByAStackTrace(output, line), name + ": the WARN has a stack trace: "
                + output);
        // The old messages are gone.
        assertFalse(output.contains("I/O error while triggering"), name + ": " + output);
        assertFalse(output.contains("Could not resolve the CDD path"), name + ": " + output);
    }

    private void makeCdsUnreachable() throws IOException {

        try (ServerSocket closed = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            cdsUrl = "http://127.0.0.1:" + closed.getLocalPort();
        }
    }

    private static Map<String, Object> userPayload() {

        Map<String, Object> payload = new HashMap<>();
        payload.put("userId", USER_ID);
        payload.put("orgHandle", TENANT);
        return payload;
    }

    private static Map<String, Object> schemaPayload() {

        Map<String, Object> payload = new HashMap<>();
        payload.put("event", "POST_UPDATE_LOCAL_CLAIM");
        payload.put("orgHandle", TENANT);
        return payload;
    }

    private static Map<String, Object> organizationPayload() {

        Map<String, Object> payload = new HashMap<>();
        payload.put("event", "ORG_CREATED");
        payload.put("org_id", ORG_ID);
        return payload;
    }

    private void answer(HttpExchange exchange) throws IOException {

        requests.incrementAndGet();
        exchange.getRequestBody().readAllBytes();
        String[] parts = answer.split(" ", 2);
        int status = Integer.parseInt(parts[0]);
        byte[] body = parts.length > 1 ? parts[1].getBytes(StandardCharsets.UTF_8) : new byte[0];
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
        exchange.close();
    }
}
