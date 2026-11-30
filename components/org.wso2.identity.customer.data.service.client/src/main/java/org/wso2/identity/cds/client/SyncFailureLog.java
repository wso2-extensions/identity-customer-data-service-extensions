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

/**
 * The one log line of a sync to CDD that is not applied. Every sync of the Identity Server that fails, wherever it
 * fails, is logged with it, so the failures read the same and one search finds them all:
 * <pre>
 * CDD profile sync failed for tenant: acme.com, event: POST_DELETE_USER_WITH_ID, user: 8a6e3c1f-....
 * The change is not synced to CDD. Reason: status=500, code=n/a, message=n/a, description=n/a
 * </pre>
 * The line is a WARN without a stack trace: the reason names the cause. When the cause is an exception, its stack
 * trace is logged at DEBUG, on a line of its own that names the sync but does not repeat the words above.
 */
public final class SyncFailureLog {

    /**
     * The sync of user changes and sign-in events, POST /profiles/sync.
     */
    public static final String PROFILE_SYNC = "profile sync";
    /**
     * The sync of attribute changes, POST /profile-schema/sync.
     */
    public static final String PROFILE_SCHEMA_SYNC = "profile schema sync";
    /**
     * The sync of organization changes, POST /organizations/event-sync.
     */
    public static final String ORGANIZATION_SYNC = "organization sync";

    /**
     * The words every line has, to search the logs for the syncs that are not applied.
     */
    public static final String NOT_SYNCED = "The change is not synced to CDD.";

    private static final String USER = "user";
    private static final String ORGANIZATION = "organization";

    private SyncFailureLog() {

    }

    /**
     * Log that the sync of a user event is not applied.
     *
     * @param log       Logger of the class where the sync failed.
     * @param operation Name of the sync, such as {@link #PROFILE_SYNC}.
     * @param tenant    Tenant domain.
     * @param event     Name of the event.
     * @param userId    ID of the user, or null when it is not known.
     * @param reason    Why the sync is not applied.
     * @param cause     The exception that failed the sync, or null. Its stack trace is logged at DEBUG.
     */
    public static void userSyncFailed(Log log, String operation, String tenant, Object event, Object userId,
                                      String reason, Throwable cause) {

        log(log, operation, tenant, event, USER, userId, reason, cause);
    }

    /**
     * Log that the sync of an organization event is not applied.
     *
     * @param log            Logger of the class where the sync failed.
     * @param tenant         Tenant domain the event is sent through.
     * @param event          Name of the event.
     * @param organizationId ID of the organization, or null when it is not known.
     * @param reason         Why the sync is not applied.
     * @param cause          The exception that failed the sync, or null. Its stack trace is logged at DEBUG.
     */
    public static void organizationSyncFailed(Log log, String tenant, Object event, Object organizationId,
                                              String reason, Throwable cause) {

        log(log, ORGANIZATION_SYNC, tenant, event, ORGANIZATION, organizationId, reason, cause);
    }

    /**
     * Log that a sync without a user or an organization, such as the profile schema sync, is not applied.
     *
     * @param log       Logger of the class where the sync failed.
     * @param operation Name of the sync, such as {@link #PROFILE_SCHEMA_SYNC}.
     * @param tenant    Tenant domain.
     * @param event     Name of the event.
     * @param reason    Why the sync is not applied.
     * @param cause     The exception that failed the sync, or null. Its stack trace is logged at DEBUG.
     */
    public static void syncFailed(Log log, String operation, String tenant, Object event, String reason,
                                  Throwable cause) {

        log(log, operation, tenant, event, null, null, reason, cause);
    }

    /**
     * The reason of a sync that failed with an exception: its class and message.
     *
     * @param e The exception.
     * @return The reason.
     */
    public static String reasonOf(Throwable e) {

        return e.getClass().getSimpleName() + ": " + e.getMessage();
    }

    /**
     * The reason of a sync that CDD did not accept.
     *
     * @param statusCode  HTTP status of the response of CDD.
     * @param code        Error code CDD returned.
     * @param message     Error message CDD returned.
     * @param description Error description CDD returned.
     * @return The reason.
     */
    static String reasonOf(int statusCode, String code, String message, String description) {

        return String.format("status=%d, code=%s, message=%s, description=%s", statusCode, code, message,
                description);
    }

    static String message(String operation, String tenant, Object event, String subjectName, Object subject,
                          String reason) {

        return headOf(operation, tenant, event, subjectName, subject) + ". " + NOT_SYNCED + " Reason: " +
                Utils.sanitizeForLog(reason);
    }

    // The sync that failed, without the reason: "CDD <operation> failed for tenant: T, event: E, user: U".
    private static String headOf(String operation, String tenant, Object event, String subjectName, Object subject) {

        StringBuilder head = new StringBuilder("CDD ").append(operation)
                .append(" failed for tenant: ").append(Utils.sanitizeForLog(tenant))
                .append(", event: ").append(Utils.sanitizeForLog(event));
        if (subjectName != null) {
            head.append(", ").append(subjectName).append(": ").append(Utils.sanitizeForLog(subject));
        }
        return head.toString();
    }

    private static void log(Log log, String operation, String tenant, Object event, String subjectName,
                            Object subject, String reason, Throwable cause) {

        log.warn(message(operation, tenant, event, subjectName, subject, reason));
        if (cause != null && log.isDebugEnabled()) {
            log.debug("Stack trace of the error: " + headOf(operation, tenant, event, subjectName, subject), cause);
        }
    }
}
