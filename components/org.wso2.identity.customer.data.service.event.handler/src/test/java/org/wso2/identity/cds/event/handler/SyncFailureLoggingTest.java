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

package org.wso2.identity.cds.event.handler;

import org.mockito.MockedStatic;
import org.slf4j.MDC;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import org.wso2.carbon.identity.core.ThreadLocalAwareThreadPoolExecutor;
import org.wso2.carbon.identity.core.util.IdentityTenantUtil;
import org.wso2.carbon.identity.core.util.IdentityUtil;
import org.wso2.carbon.identity.event.event.Event;
import org.wso2.carbon.identity.organization.management.service.util.OrganizationManagementUtil;
import org.wso2.identity.cds.client.CDSClient;
import org.wso2.identity.cds.client.SyncFailureLog;
import org.wso2.identity.cds.config.mgt.CDSConfigService;
import org.wso2.identity.cds.config.mgt.exception.CDSConfigMgtServerException;
import org.wso2.identity.cds.event.handler.internal.EventHandlerDataHolder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertTrue;
import static org.wso2.carbon.identity.event.IdentityEventConstants.Event.POST_DELETE_USER_WITH_ID;
import static org.wso2.carbon.identity.event.IdentityEventConstants.Event.POST_SET_USER_CLAIM_VALUES_WITH_ID;

/**
 * Tests that the event handlers log a sync that is not applied with {@link SyncFailureLog}, as the client does, and
 * that the organization sync runs with the log context of the request that sent it.
 */
public class SyncFailureLoggingTest {

    private static final String TENANT_DOMAIN = "acme.com";
    private static final String USER_ID = "8a6e3c1f-6c1b-4d5e-9a3e-0e5c2b7d9f10";
    private static final String ORG_ID = "4f088c20-150a-424c-9e01-abe2450b78ae";
    private static final String CORRELATION_ID = "Correlation-ID";
    private static final String CONFIG_ERROR = "Error while retrieving the CDD config.";

    private CDSConfigService cdsConfigService;
    private MockedStatic<CDSClient> cdsClient;
    private MockedStatic<IdentityTenantUtil> identityTenantUtil;
    private MockedStatic<OrganizationManagementUtil> organizationManagementUtil;

    @BeforeClass
    public void setUpCarbonHome() throws Exception {

        // CarbonContext reads the carbon home when the class loads.
        Path carbonHome = Paths.get("target", "carbon-home").toAbsolutePath();
        Files.createDirectories(carbonHome.resolve(Paths.get("repository", "conf")));
        System.setProperty("carbon.home", carbonHome.toString());
    }

    @BeforeMethod
    public void setUp() throws Exception {

        cdsConfigService = mock(CDSConfigService.class);
        when(cdsConfigService.isCDSEnabled(TENANT_DOMAIN)).thenReturn(true);
        EventHandlerDataHolder.setCDSConfigService(cdsConfigService);
        cdsClient = mockStatic(CDSClient.class);
        identityTenantUtil = mockStatic(IdentityTenantUtil.class);
        identityTenantUtil.when(IdentityTenantUtil::getTenantDomainFromContext).thenReturn(TENANT_DOMAIN);
        identityTenantUtil.when(() -> IdentityTenantUtil.getTenantDomain(1)).thenReturn(TENANT_DOMAIN);
        organizationManagementUtil = mockStatic(OrganizationManagementUtil.class);
        organizationManagementUtil.when(() -> OrganizationManagementUtil.isOrganization(anyString()))
                .thenReturn(false);
    }

    @AfterMethod
    public void tearDown() {

        IdentityUtil.threadLocalProperties.get().remove(Constants.PROCESS_ADD_SHARED_USER);
        MDC.clear();
        organizationManagementUtil.close();
        identityTenantUtil.close();
        cdsClient.close();
        EventHandlerDataHolder.setCDSConfigService(null);
    }

    @Test
    public void testAUserSyncIsLoggedWhenTheConfigCannotBeRead() throws Exception {

        failConfigRead();
        Map<String, Object> properties = userProperties();

        String output = capture(() -> new IdentityEventHandler().handleEvent(
                new Event(POST_DELETE_USER_WITH_ID, properties)));

        assertOneFailureLine(output, IdentityEventHandler.class, "CDD profile sync failed for tenant: acme.com, "
                + "event: POST_DELETE_USER_WITH_ID, user: null. " + SyncFailureLog.NOT_SYNCED + " Reason: The CDD "
                + "config of the tenant cannot be read. CDSConfigMgtServerException: " + CONFIG_ERROR);
        cdsClient.verify(() -> CDSClient.triggerIdentityDataSync(anyString(), anyMap(), anyString()), never());
    }

    // An error before the sync is sent was logged at DEBUG only, so the sync was lost without a trace.
    @Test
    public void testAUserSyncThatCannotBeBuiltIsLogged() throws Exception {

        Map<String, Object> properties = new HashMap<>();
        properties.put(Constants.TENANT_DOMAIN, TENANT_DOMAIN);
        // A delete event without the user ID.

        String output = capture(() -> new IdentityEventHandler().handleEvent(
                new Event(POST_DELETE_USER_WITH_ID, properties)));

        assertOneFailureLine(output, IdentityEventHandler.class, "CDD profile sync failed for tenant: acme.com, "
                + "event: POST_DELETE_USER_WITH_ID, user: null. " + SyncFailureLog.NOT_SYNCED + " Reason: The sync "
                + "cannot be built. NullPointerException");
    }

    // A claim update without claims has nothing to sync: it is skipped, not a failure.
    @Test
    public void testAClaimUpdateWithoutClaimsIsSkippedWithoutAWarn() throws Exception {

        Map<String, Object> properties = userProperties();
        properties.put(Constants.USER_CLAIMS_PROPERTY, new HashMap<String, Object>());

        String output = capture(() -> new IdentityEventHandler().handleEvent(
                new Event(POST_SET_USER_CLAIM_VALUES_WITH_ID, properties)));

        assertFalse(output.contains(SyncFailureLog.NOT_SYNCED), output);
        assertFalse(linesOf(output, IdentityEventHandler.class).stream().anyMatch(line -> line.contains(" WARN")
                || line.contains(" INFO")), output);
        cdsClient.verify(() -> CDSClient.triggerIdentityDataSync(anyString(), anyMap(), anyString()), never());
    }

    @Test
    public void testAProfileSchemaSyncIsLoggedWhenTheConfigCannotBeRead() throws Exception {

        failConfigRead();
        Map<String, Object> properties = new HashMap<>();
        properties.put("tenantId", 1);

        String output = capture(() -> new ClaimEventHandler().handleEvent(
                new Event("POST_UPDATE_LOCAL_CLAIM", properties)));

        assertOneFailureLine(output, ClaimEventHandler.class, "CDD profile schema sync failed for tenant: acme.com, "
                + "event: POST_UPDATE_LOCAL_CLAIM. " + SyncFailureLog.NOT_SYNCED + " Reason: The CDD config of the "
                + "tenant cannot be read. CDSConfigMgtServerException: " + CONFIG_ERROR);
    }

    @Test
    public void testAnOrganizationSyncIsLoggedWhenTheConfigCannotBeRead() throws Exception {

        failConfigRead();
        Executor executor = mock(Executor.class);
        Map<String, Object> properties = new HashMap<>();
        properties.put(Constants.EVENT_PROP_ORGANIZATION_ID, ORG_ID);

        String output = capture(() -> new OrganizationEventHandler(executor).handleEvent(
                new Event(Constants.POST_ADD_ORGANIZATION, properties)));

        assertOneFailureLine(output, OrganizationEventHandler.class, "CDD organization sync failed for tenant: "
                + "acme.com, event: ORG_CREATED, organization: " + ORG_ID + ". " + SyncFailureLog.NOT_SYNCED
                + " Reason: The CDD config of the tenant cannot be read. CDSConfigMgtServerException: "
                + CONFIG_ERROR);
    }

    @Test
    public void testTheOrganizationSyncRunsOnAnExecutorThatCarriesTheLogContext() throws Exception {

        assertTrue(executorOf(new OrganizationEventHandler()) instanceof ThreadLocalAwareThreadPoolExecutor);
    }

    /**
     * The bug: a pool thread kept the log context (MDC) of the request that created it, so a later sync on that
     * thread was logged with the correlation ID, tenant and application of that old request.
     */
    @Test
    public void testEachOrganizationSyncIsLoggedWithTheCorrelationIdOfItsOwnRequest() throws Exception {

        MDC.put(CORRELATION_ID, "probe");
        assertEquals(MDC.get(CORRELATION_ID), "probe", "The MDC of the tests does not keep values.");
        MDC.clear();

        ThreadPoolExecutor executor = (ThreadPoolExecutor) executorOf(new OrganizationEventHandler());
        try {
            int threads = executor.getMaximumPoolSize();
            ConcurrentLinkedQueue<String> seen = new ConcurrentLinkedQueue<>();

            // The first requests create every thread of the pool, each with the log context of its request.
            for (int i = 0; i < threads; i++) {
                MDC.put(CORRELATION_ID, "old-request-" + i);
                MDC.put("tenantId", "1");
                runAndWait(executor, () -> seen.add(String.valueOf(MDC.get(CORRELATION_ID))));
            }
            seen.clear();

            // Later requests reuse those threads.
            for (int i = 0; i < threads * 3; i++) {
                MDC.put(CORRELATION_ID, "new-request-" + i);
                MDC.put("tenantId", "2");
                String expected = "new-request-" + i;
                runAndWait(executor, () -> seen.add(expected + "=" + MDC.get(CORRELATION_ID) + ",tenant="
                        + MDC.get("tenantId")));
            }
            for (String entry : seen) {
                String[] parts = entry.split("=", 2);
                assertEquals(parts[1], parts[0] + ",tenant=2", "A sync was logged with the log context of another "
                        + "request: " + seen);
            }

            // A thread keeps nothing of the last request after its sync.
            MDC.clear();
            List<String> leftOver = new ArrayList<>();
            runAndWait(executor, () -> leftOver.add(MDC.get(CORRELATION_ID)));
            assertNull(leftOver.get(0), "The pool thread kept the correlation ID of the last request.");
        } finally {
            executor.shutdownNow();
        }
    }

    private void failConfigRead() throws Exception {

        when(cdsConfigService.isCDSEnabled(any())).thenThrow(
                new CDSConfigMgtServerException(CONFIG_ERROR, "The database is not available.", "65002"));
    }

    private static Map<String, Object> userProperties() {

        Map<String, Object> properties = new HashMap<>();
        properties.put(Constants.TENANT_DOMAIN, TENANT_DOMAIN);
        properties.put(Constants.USER_ID_PROPERTY, USER_ID);
        return properties;
    }

    private static Executor executorOf(OrganizationEventHandler handler) throws Exception {

        Field field = OrganizationEventHandler.class.getDeclaredField("executor");
        field.setAccessible(true);
        return (Executor) field.get(handler);
    }

    private static void runAndWait(Executor executor, Runnable task) throws InterruptedException {

        CountDownLatch done = new CountDownLatch(1);
        executor.execute(() -> {
            try {
                task.run();
            } finally {
                done.countDown();
            }
        });
        assertTrue(done.await(10, TimeUnit.SECONDS), "The task did not run.");
    }

    private static void assertOneFailureLine(String output, Class<?> logger, String expected) {

        List<String> lines = new ArrayList<>();
        for (String line : output.split("\\R")) {
            if (line.contains(SyncFailureLog.NOT_SYNCED)) {
                lines.add(line);
            }
        }
        assertEquals(lines.size(), 1, "Expected one line: " + output);
        String line = lines.get(0);
        assertTrue(line.contains("[" + logger.getName() + "]") && line.contains(" WARN"), line);
        assertTrue(line.contains(expected), "Expected '" + expected + "': " + line);
        String[] all = output.split("\\R");
        for (int i = 0; i < all.length - 1; i++) {
            if (all[i].equals(line)) {
                assertFalse(all[i + 1].startsWith("\tat ") || all[i + 1].contains("Exception: "),
                        "The WARN has a stack trace: " + output);
            }
        }
    }

    private static List<String> linesOf(String output, Class<?> logger) {

        List<String> lines = new ArrayList<>();
        for (String line : output.split("\\R")) {
            if (line.contains("[" + logger.getName() + "]")) {
                lines.add(line);
            }
        }
        return lines;
    }

    @FunctionalInterface
    private interface Call {

        void run() throws Exception;
    }

    /**
     * Run a call and return what it wrote to the standard output, where the logger of the tests writes.
     */
    private static String capture(Call call) throws Exception {

        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(new TeeOutputStream(original, captured), true));
        try {
            call.run();
        } finally {
            System.out.flush();
            System.setOut(original);
        }
        return new String(captured.toByteArray(), StandardCharsets.UTF_8);
    }

    private static final class TeeOutputStream extends OutputStream {

        private final OutputStream first;
        private final OutputStream second;

        private TeeOutputStream(OutputStream first, OutputStream second) {

            this.first = first;
            this.second = second;
        }

        @Override
        public void write(int b) throws IOException {

            first.write(b);
            second.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {

            first.write(b, off, len);
            second.write(b, off, len);
        }

        @Override
        public void flush() throws IOException {

            first.flush();
            second.flush();
        }
    }
}
