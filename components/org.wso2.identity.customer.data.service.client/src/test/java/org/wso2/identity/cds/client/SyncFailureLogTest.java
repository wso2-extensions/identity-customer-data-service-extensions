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

import org.apache.commons.logging.Log;
import org.mockito.ArgumentCaptor;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.io.IOException;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;

/**
 * Tests the one log line of a sync to CDD that is not applied.
 */
public class SyncFailureLogTest {

    private Log log;

    @BeforeMethod
    public void setUp() {

        log = mock(Log.class);
    }

    @Test
    public void testAUserSyncFailure() {

        SyncFailureLog.userSyncFailed(log, SyncFailureLog.PROFILE_SYNC, "acme.com", "POST_DELETE_USER_WITH_ID",
                "u-1", "status=500, code=n/a, message=n/a, description=n/a", null);

        verify(log).warn("CDD profile sync failed for tenant: acme.com, event: POST_DELETE_USER_WITH_ID, user: u-1. "
                + "The change is not synced to CDD. Reason: status=500, code=n/a, message=n/a, description=n/a");
    }

    @Test
    public void testAnOrganizationSyncFailure() {

        SyncFailureLog.organizationSyncFailed(log, "acme.com", "ORG_CREATED", "o-1",
                "status=400, code=CDS-10001, message=Bad request, description=Not valid.", null);

        verify(log).warn("CDD organization sync failed for tenant: acme.com, event: ORG_CREATED, organization: o-1. "
                + "The change is not synced to CDD. Reason: status=400, code=CDS-10001, message=Bad request, "
                + "description=Not valid.");
    }

    @Test
    public void testASyncFailureWithoutAUserOrAnOrganization() {

        SyncFailureLog.syncFailed(log, SyncFailureLog.PROFILE_SCHEMA_SYNC, "acme.com", "POST_ADD_LOCAL_CLAIM",
                "ConnectException: Connection refused", null);

        verify(log).warn("CDD profile schema sync failed for tenant: acme.com, event: POST_ADD_LOCAL_CLAIM. "
                + "The change is not synced to CDD. Reason: ConnectException: Connection refused");
    }

    @Test
    public void testAnUnknownUserIsNamedAsNull() {

        SyncFailureLog.userSyncFailed(log, SyncFailureLog.PROFILE_SYNC, "acme.com", "AUTHENTICATION_SUCCESS", null,
                "reason", null);

        verify(log).warn("CDD profile sync failed for tenant: acme.com, event: AUTHENTICATION_SUCCESS, user: null. "
                + "The change is not synced to CDD. Reason: reason");
    }

    // A value with a line break cannot start a forged log line.
    @Test
    public void testTheValuesCannotBreakTheLine() {

        SyncFailureLog.userSyncFailed(log, SyncFailureLog.PROFILE_SYNC, "acme.com\nWARN fake", "E\r\nX", "u\n1",
                "bad\nreason", null);

        ArgumentCaptor<String> line = ArgumentCaptor.forClass(String.class);
        verify(log).warn(line.capture());
        assertFalse(line.getValue().contains("\n") || line.getValue().contains("\r"), line.getValue());
    }

    @Test
    public void testTheStackTraceIsLoggedAtDebugOnly() {

        IOException cause = new IOException("Connection reset");
        when(log.isDebugEnabled()).thenReturn(true);

        SyncFailureLog.userSyncFailed(log, SyncFailureLog.PROFILE_SYNC, "acme.com", "POST_ADD_USER", "u-1",
                SyncFailureLog.reasonOf(cause), cause);

        ArgumentCaptor<String> warn = ArgumentCaptor.forClass(String.class);
        verify(log).warn(warn.capture());
        verify(log, never()).warn(anyString(), eq(cause));
        ArgumentCaptor<String> debug = ArgumentCaptor.forClass(String.class);
        verify(log, times(1)).debug(debug.capture(), eq(cause));
        assertEquals(debug.getValue(), "Stack trace of the error: CDD profile sync failed for tenant: acme.com, "
                + "event: POST_ADD_USER, user: u-1");
        // A search for the syncs that are not applied finds one line per sync.
        assertFalse(debug.getValue().contains(SyncFailureLog.NOT_SYNCED));
    }

    @Test
    public void testNoStackTraceWithoutDebug() {

        IOException cause = new IOException("Connection reset");
        when(log.isDebugEnabled()).thenReturn(false);

        SyncFailureLog.userSyncFailed(log, SyncFailureLog.PROFILE_SYNC, "acme.com", "POST_ADD_USER", "u-1",
                SyncFailureLog.reasonOf(cause), cause);

        verify(log, never()).debug(anyString(), eq(cause));
    }

    @Test
    public void testTheReasonOfAnException() {

        assertEquals(SyncFailureLog.reasonOf(new IOException("Read timed out")), "IOException: Read timed out");
    }
}
