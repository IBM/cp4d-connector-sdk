/* *************************************************** */
/*                                                     */
/* (C) Copyright IBM Corp. 2026                        */
/*                                                     */
/* *************************************************** */
package com.ibm.connect.sdk.file.sharepoint;

import static org.junit.Assert.fail;

import org.junit.Test;

import com.ibm.wdp.connect.common.sdk.api.models.ConnectionProperties;

/**
 * Unit tests verifying that {@link SharePointConnector#connect()} surfaces an
 * authentication error immediately when given invalid credentials.
 *
 * <p>SharePoint authenticates via an OAuth2 refresh-token exchange; a bad
 * refresh token or client secret causes the token endpoint to return an error
 * response (HTTP 400/401) which is surfaced immediately. These tests confirm
 * that behaviour — {@code connect()} must throw for bad credentials rather
 * than silently succeeding.
 *
 * <p>Tests run unconditionally — they do not require a real SharePoint account.
 * A real HTTP call is made to the Microsoft token endpoint; the call fails
 * quickly with an auth error (or a connection error in environments without
 * network), and the important invariant is that {@code connect()} throws.
 */
public class TestSharePointBadCredentials
{

    /**
     * {@link SharePointConnector#connect()} must throw when given an invalid
     * refresh token. The Microsoft OAuth2 token endpoint will return a 400 error.
     *
     * @throws Exception
     *             not expected — the connector must throw, not return normally
     */
    @Test
    public void testConnectThrowsForInvalidRefreshToken() throws Exception
    {
        final ConnectionProperties connProps = new ConnectionProperties();
        connProps.put("tenant_id", "00000000-0000-0000-0000-000000000000");
        connProps.put("client_id", "invalid_client_id");
        connProps.put("client_secret", "invalid_client_secret");
        connProps.put("refresh_token", "invalid_refresh_token");
        connProps.put("site", "TestSite");

        try (SharePointConnector connector = new SharePointConnector(connProps)) {
            connector.connect();
            fail("connect() must throw for invalid SharePoint credentials");
        }
        catch (Exception e) {
            // Expected — bad credentials must cause connect() to throw.
        }
    }

    /**
     * {@link SharePointConnector#connect()} must throw when required credentials
     * are missing. The connector should detect the missing property and throw an
     * {@link IllegalArgumentException}.
     *
     * @throws Exception
     *             not expected — the connector must throw, not return normally
     */
    @Test
    public void testConnectThrowsForMissingRequiredProperty() throws Exception
    {
        final ConnectionProperties connProps = new ConnectionProperties();
        // Omit required properties (tenant_id, client_id, etc.)
        connProps.put("site", "TestSite");

        try (SharePointConnector connector = new SharePointConnector(connProps)) {
            connector.connect();
            fail("connect() must throw when required properties are missing");
        }
        catch (Exception e) {
            // Expected — missing required property must cause connect() to throw.
        }
    }
}
