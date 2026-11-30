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

package org.wso2.identity.cds.auth.listener;

import org.mockito.MockedStatic;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import org.wso2.carbon.identity.application.authentication.framework.context.AuthenticationContext;
import org.wso2.carbon.identity.application.authentication.framework.exception.UserIdNotFoundException;
import org.wso2.carbon.identity.application.authentication.framework.model.AuthenticatedUser;
import org.wso2.carbon.identity.event.event.Event;
import org.wso2.identity.cds.auth.listener.internal.AuthListenerServiceDataHolder;
import org.wso2.identity.cds.client.CDSClient;
import org.wso2.identity.cds.client.SyncFailureLog;
import org.wso2.identity.cds.config.mgt.CDSConfigService;
import org.wso2.identity.cds.config.mgt.exception.CDSConfigMgtServerException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;
import static org.wso2.carbon.identity.event.IdentityEventConstants.Event.AUTHENTICATION_SUCCESS;
import static org.wso2.carbon.identity.event.IdentityEventConstants.Event.SESSION_TERMINATE;

/**
 * Tests what the authentication listener logs when it cannot send a sync.
 */
public class AuthEventListenerLogTest {

    private static final String TENANT_DOMAIN = "acme.com";
    private static final String CONFIG_ERROR = "Error while retrieving the CDD config.";

    private CDSConfigService cdsConfigService;
    private MockedStatic<CDSClient> cdsClient;
    private AuthenticationContext context;
    private AuthenticatedUser user;

    @BeforeMethod
    public void setUp() throws Exception {

        cdsConfigService = mock(CDSConfigService.class);
        when(cdsConfigService.isCDSEnabled(TENANT_DOMAIN)).thenReturn(true);
        AuthListenerServiceDataHolder.setCDSConfigService(cdsConfigService);
        cdsClient = mockStatic(CDSClient.class);
        user = mock(AuthenticatedUser.class);
        context = mock(AuthenticationContext.class);
        when(context.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(context.getLastAuthenticatedUser()).thenReturn(user);
        when(context.getProperty("cds_profile")).thenReturn("c00kie-profile");
    }

    @AfterMethod
    public void tearDown() {

        cdsClient.close();
        AuthListenerServiceDataHolder.setCDSConfigService(null);
    }

    @Test
    public void testASignInSyncIsLoggedWhenTheConfigCannotBeRead() throws Exception {

        when(cdsConfigService.isCDSEnabled(TENANT_DOMAIN)).thenThrow(
                new CDSConfigMgtServerException(CONFIG_ERROR, "The database is not available.", "65002"));

        String output = capture(() -> new AuthEventListener().handleEvent(event(AUTHENTICATION_SUCCESS)));

        String expected = "CDD profile sync failed for tenant: acme.com, event: AUTHENTICATION_SUCCESS, user: null. "
                + SyncFailureLog.NOT_SYNCED + " Reason: The CDD config of the tenant cannot be read. "
                + "CDSConfigMgtServerException: " + CONFIG_ERROR;
        int count = 0;
        for (String line : output.split("\\R")) {
            if (line.contains(SyncFailureLog.NOT_SYNCED)) {
                count++;
                assertTrue(line.contains(" WARN") && line.contains(expected), "Expected '" + expected + "': " + line);
            }
        }
        assertEquals(count, 1, "Expected one line: " + output);
        assertFalse(output.contains("CDD is not enabled for the tenant"), output);
    }

    // A user without a user ID has no profile in CDD, as with a blank user ID: the sync is skipped without a WARN.
    @Test
    public void testAUserWithoutAUserIdIsSkippedWithoutAWarn() throws Exception {

        when(user.getUserId()).thenThrow(new UserIdNotFoundException("User id is not available."));

        for (String eventName : new String[]{AUTHENTICATION_SUCCESS, SESSION_TERMINATE}) {
            String output = capture(() -> new AuthEventListener().handleEvent(event(eventName)));

            for (String line : output.split("\\R")) {
                if (line.contains("[" + AuthEventListener.class.getName() + "]")) {
                    assertFalse(line.contains(" WARN"), eventName + ": " + line);
                }
            }
        }
        cdsClient.verify(() -> CDSClient.triggerIdentityDataSync(anyString(), anyMap(), anyString()), never());
    }

    private Event event(String eventName) {

        Map<String, Object> properties = new HashMap<>();
        properties.put("context", context);
        return new Event(eventName, properties);
    }

    @FunctionalInterface
    private interface Call {

        void run() throws Exception;
    }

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
