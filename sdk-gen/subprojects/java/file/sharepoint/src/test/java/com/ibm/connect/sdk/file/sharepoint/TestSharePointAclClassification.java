/* *************************************************** */
/*                                                     */
/* (C) Copyright IBM Corp. 2026                        */
/*                                                     */
/* *************************************************** */
package com.ibm.connect.sdk.file.sharepoint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.ibm.wdp.connect.common.sdk.api.models.ConnectionActionConfiguration;
import com.ibm.wdp.connect.common.sdk.api.models.ConnectionActionResponse;
import com.ibm.wdp.connect.common.sdk.api.models.ConnectionProperties;
import com.microsoft.graph.drives.DrivesRequestBuilder;
import com.microsoft.graph.drives.item.DriveItemRequestBuilder;
import com.microsoft.graph.drives.item.items.ItemsRequestBuilder;
import com.microsoft.graph.drives.item.items.item.DriveItemItemRequestBuilder;
import com.microsoft.graph.drives.item.items.item.permissions.PermissionsRequestBuilder;
import com.microsoft.graph.models.DriveItem;
import com.microsoft.graph.models.Identity;
import com.microsoft.graph.models.IdentitySet;
import com.microsoft.graph.models.Permission;
import com.microsoft.graph.models.PermissionCollectionResponse;
import com.microsoft.graph.models.SharePointIdentity;
import com.microsoft.graph.models.SharePointIdentitySet;
import com.microsoft.graph.serviceclient.GraphServiceClient;

/**
 * Unit tests for the ACL classification logic in {@link SharePointConnector}.
 *
 * <p>Tests cover:
 * <ul>
 *   <li>{@code identityWithEmail} static helper — email extraction from additionalData</li>
 *   <li>{@code buildAclResponse} static helper — ACL response structure</li>
 *   <li>{@code performGetAcl} — ACL permission classification into users/groups</li>
 * </ul>
 *
 * <p>All tests are self-contained and do NOT require a live SharePoint account.
 */
public class TestSharePointAclClassification
{

    // -----------------------------------------------------------------------
    // Helper: create a minimal SharePointConnector with mocked graph internals
    // -----------------------------------------------------------------------

    private static SharePointConnector connectorWithMockedGraph(GraphServiceClient mockClient, String driveId)
            throws Exception
    {
        final ConnectionProperties connProps = new ConnectionProperties();
        connProps.put("tenant_id", "test");
        connProps.put("client_id", "test");
        connProps.put("client_secret", "test");
        connProps.put("refresh_token", "test");
        connProps.put("site", "test");

        final SharePointConnector connector = new SharePointConnector(connProps);

        final Field graphClientField = SharePointConnector.class.getDeclaredField("graphClient");
        graphClientField.setAccessible(true);
        graphClientField.set(connector, mockClient);

        final Field driveIdField = SharePointConnector.class.getDeclaredField("driveId");
        driveIdField.setAccessible(true);
        driveIdField.set(connector, driveId);

        return connector;
    }

    /** Calls the private static {@code identityWithEmail(Identity)} via reflection. */
    private static String invokeIdentityWithEmail(Identity identity) throws Exception
    {
        final Method m = SharePointConnector.class.getDeclaredMethod("identityWithEmail", Identity.class);
        m.setAccessible(true);
        return (String) m.invoke(null, identity);
    }

    /** Calls the private static {@code buildAclResponse(String, List, List)} via reflection. */
    @SuppressWarnings("unchecked")
    private static ConnectionActionResponse invokeBuildAclResponse(String path, List<String> users,
            List<String> groups) throws Exception
    {
        final Method m = SharePointConnector.class.getDeclaredMethod("buildAclResponse", String.class, List.class,
                List.class);
        m.setAccessible(true);
        return (ConnectionActionResponse) m.invoke(null, path, users, groups);
    }

    // -----------------------------------------------------------------------
    // identityWithEmail tests
    // -----------------------------------------------------------------------

    /**
     * When the identity has an email in additionalData, it is returned.
     */
    @Test
    public void testIdentityWithEmailReturnsEmailFromAdditionalData() throws Exception
    {
        final Identity identity = new Identity();
        final Map<String, Object> extra = new HashMap<>();
        extra.put("email", "user@tenant.onmicrosoft.com");
        identity.setAdditionalData(extra);
        identity.setDisplayName("User Name");

        final String result = invokeIdentityWithEmail(identity);
        assertEquals("user@tenant.onmicrosoft.com", result);
    }

    /**
     * When additionalData has no email key, displayName is returned as fallback.
     */
    @Test
    public void testIdentityWithEmailFallsBackToDisplayName() throws Exception
    {
        final Identity identity = new Identity();
        identity.setDisplayName("User Name");
        // no additionalData set

        final String result = invokeIdentityWithEmail(identity);
        assertEquals("User Name", result);
    }

    /**
     * A null identity returns null.
     */
    @Test
    public void testIdentityWithEmailNullReturnsNull() throws Exception
    {
        assertNull(invokeIdentityWithEmail(null));
    }

    // -----------------------------------------------------------------------
    // buildAclResponse tests
    // -----------------------------------------------------------------------

    /**
     * The ACL response must contain the required top-level keys with the correct
     * values and structure.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void testBuildAclResponseStructure() throws Exception
    {
        final ConnectionActionResponse response = invokeBuildAclResponse(
                "test/file.docx",
                Arrays.asList("alice@example.com"),
                Arrays.asList("MyGroup"));

        assertNotNull(response);
        assertEquals("test/file.docx", response.get("path"));
        assertEquals("deny", response.get("precedence"));

        final Map<String, Object> allow = (Map<String, Object>) response.get("allow");
        assertNotNull(allow);
        assertEquals(Arrays.asList("alice@example.com"), allow.get("users"));
        assertEquals(Arrays.asList("MyGroup"), allow.get("groups"));

        final Map<String, Object> deny = (Map<String, Object>) response.get("deny");
        assertNotNull(deny);
        assertTrue(((List<?>) deny.get("users")).isEmpty());
        assertTrue(((List<?>) deny.get("groups")).isEmpty());

        final Map<String, Object> inheritance = (Map<String, Object>) response.get("inheritance");
        assertNotNull(inheritance);
        assertFalse((Boolean) inheritance.get("enabled"));
        assertEquals("parent", inheritance.get("parent_precedence"));
    }

    /**
     * Empty user and group lists produce empty lists in the response (not null).
     */
    @Test
    @SuppressWarnings("unchecked")
    public void testBuildAclResponseEmptyLists() throws Exception
    {
        final ConnectionActionResponse response = invokeBuildAclResponse("some/path.docx",
                Arrays.asList(), Arrays.asList());

        final Map<String, Object> allow = (Map<String, Object>) response.get("allow");
        assertNotNull(allow);
        assertTrue(((List<?>) allow.get("users")).isEmpty());
        assertTrue(((List<?>) allow.get("groups")).isEmpty());
    }

    // -----------------------------------------------------------------------
    // performGetAcl classification tests (via performAction + mocked Graph client)
    // -----------------------------------------------------------------------

    /**
     * A permission with {@code grantedToV2.siteGroup} set must be skipped
     * entirely — it must not appear in allow.users or allow.groups.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void testSiteGroupIsSkipped() throws Exception
    {
        // Build a permission with siteGroup set
        final SharePointIdentity siteGroup = new SharePointIdentity();
        siteGroup.setDisplayName("Testing Owners");

        final SharePointIdentitySet v2 = new SharePointIdentitySet();
        v2.setSiteGroup(siteGroup);

        final Permission perm = new Permission();
        perm.setGrantedToV2(v2);

        final ConnectionActionResponse response = runAclWith("acl/file.docx", Arrays.asList(perm));

        final Map<String, Object> allow = (Map<String, Object>) response.get("allow");
        assertTrue("allow.users must be empty", ((List<?>) allow.get("users")).isEmpty());
        assertTrue("allow.groups must be empty", ((List<?>) allow.get("groups")).isEmpty());
    }

    /**
     * A permission with {@code grantedToV2.group} set must have its displayName
     * added to allow.groups.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void testAzureAdGroupGoesToAllowGroups() throws Exception
    {
        final Identity group = new Identity();
        group.setDisplayName("ACL group Members");

        final SharePointIdentitySet v2 = new SharePointIdentitySet();
        v2.setGroup(group);

        final Permission perm = new Permission();
        perm.setGrantedToV2(v2);

        final ConnectionActionResponse response = runAclWith("acl/file.docx", Arrays.asList(perm));

        final Map<String, Object> allow = (Map<String, Object>) response.get("allow");
        assertTrue("allow.users must be empty", ((List<?>) allow.get("users")).isEmpty());
        assertEquals("ACL group Members must appear in allow.groups",
                Arrays.asList("ACL group Members"), allow.get("groups"));
    }

    /**
     * A permission with {@code grantedToV2.siteUser} whose loginName starts with
     * {@code "i:0#.f|membership|"} must have the email from additionalData added
     * to allow.users.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void testAzureAdUserGoesToAllowUsers() throws Exception
    {
        final SharePointIdentity siteUser = new SharePointIdentity();
        siteUser.setLoginName("i:0#.f|membership|alexw@xjw1p.onmicrosoft.com");
        final Map<String, Object> extra = new HashMap<>();
        extra.put("email", "AlexW@xjw1p.onmicrosoft.com");
        siteUser.setAdditionalData(extra);

        final SharePointIdentitySet v2 = new SharePointIdentitySet();
        v2.setSiteUser(siteUser);

        final Permission perm = new Permission();
        perm.setGrantedToV2(v2);

        final ConnectionActionResponse response = runAclWith("acl/file.docx", Arrays.asList(perm));

        final Map<String, Object> allow = (Map<String, Object>) response.get("allow");
        assertEquals("AlexW@xjw1p.onmicrosoft.com must appear in allow.users",
                Arrays.asList("AlexW@xjw1p.onmicrosoft.com"), allow.get("users"));
        assertTrue("allow.groups must be empty", ((List<?>) allow.get("groups")).isEmpty());
    }

    /**
     * A permission that doesn't match site group, AD group, or AD user membership
     * must fall back to {@code grantedTo.user} and add its email to allow.users.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void testFallbackGrantedToUserGoesToAllowUsers() throws Exception
    {
        // No grantedToV2
        final Identity user = new Identity();
        final Map<String, Object> extra = new HashMap<>();
        extra.put("email", "fallback@example.com");
        user.setAdditionalData(extra);

        final IdentitySet grantedTo = new IdentitySet();
        grantedTo.setUser(user);

        final Permission perm = new Permission();
        perm.setGrantedTo(grantedTo);

        final ConnectionActionResponse response = runAclWith("acl/file.docx", Arrays.asList(perm));

        final Map<String, Object> allow = (Map<String, Object>) response.get("allow");
        assertEquals("fallback@example.com must appear in allow.users",
                Arrays.asList("fallback@example.com"), allow.get("users"));
        assertTrue("allow.groups must be empty", ((List<?>) allow.get("groups")).isEmpty());
    }

    /**
     * Mixed scenario: one AD user, one AD group, and one SharePoint site group.
     * The site group must be absent; the AD user must be in allow.users; the AD
     * group must be in allow.groups.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void testMixedPermissionsClassifiedCorrectly() throws Exception
    {
        // 1. SharePoint site group — should be skipped
        final SharePointIdentity siteGroup = new SharePointIdentity();
        siteGroup.setDisplayName("Testing Members");
        final SharePointIdentitySet v2SiteGroup = new SharePointIdentitySet();
        v2SiteGroup.setSiteGroup(siteGroup);
        final Permission permSiteGroup = new Permission();
        permSiteGroup.setGrantedToV2(v2SiteGroup);

        // 2. Azure AD group
        final Identity group = new Identity();
        group.setDisplayName("ACL group Members");
        final SharePointIdentitySet v2Group = new SharePointIdentitySet();
        v2Group.setGroup(group);
        final Permission permGroup = new Permission();
        permGroup.setGrantedToV2(v2Group);

        // 3. Azure AD user
        final SharePointIdentity siteUser = new SharePointIdentity();
        siteUser.setLoginName("i:0#.f|membership|cpadmin@xjw1p.onmicrosoft.com");
        final Map<String, Object> extra = new HashMap<>();
        extra.put("email", "cpadmin@xjw1p.onmicrosoft.com");
        siteUser.setAdditionalData(extra);
        final SharePointIdentitySet v2User = new SharePointIdentitySet();
        v2User.setSiteUser(siteUser);
        final Permission permUser = new Permission();
        permUser.setGrantedToV2(v2User);

        final ConnectionActionResponse response = runAclWith("acl/shared_to_azure_group.docx",
                Arrays.asList(permSiteGroup, permGroup, permUser));

        final Map<String, Object> allow = (Map<String, Object>) response.get("allow");
        assertEquals("Only cpadmin must appear in allow.users",
                Arrays.asList("cpadmin@xjw1p.onmicrosoft.com"), allow.get("users"));
        assertEquals("ACL group Members must appear in allow.groups",
                Arrays.asList("ACL group Members"), allow.get("groups"));
    }

    // -----------------------------------------------------------------------
    // Private helper: wire up a mocked Graph client and run performAction
    // -----------------------------------------------------------------------

    /**
     * Creates a {@link SharePointConnector} with a mocked Graph client that returns
     * the given permission list for {@code path}, then calls
     * {@code performAction("get_acl", ...)} and returns the response.
     */
    @SuppressWarnings("unchecked")
    private static ConnectionActionResponse runAclWith(String path, List<Permission> permissions) throws Exception
    {
        // Build mock chain
        final GraphServiceClient mockClient = mock(GraphServiceClient.class);
        final DrivesRequestBuilder mockDrives = mock(DrivesRequestBuilder.class);
        final DriveItemRequestBuilder mockDriveItem = mock(DriveItemRequestBuilder.class);
        final ItemsRequestBuilder mockItems = mock(ItemsRequestBuilder.class);
        final DriveItemItemRequestBuilder mockItemItem = mock(DriveItemItemRequestBuilder.class);
        final PermissionsRequestBuilder mockPerms = mock(PermissionsRequestBuilder.class);

        when(mockClient.drives()).thenReturn(mockDrives);
        when(mockDrives.byDriveId(any())).thenReturn(mockDriveItem);
        when(mockDriveItem.items()).thenReturn(mockItems);
        when(mockItems.byDriveItemId(any())).thenReturn(mockItemItem);

        // resolveFile(path) → DriveItem with a predictable id
        final DriveItem driveItem = new DriveItem();
        driveItem.setId("item-id-1");
        when(mockItemItem.get()).thenReturn(driveItem);

        // permissions().get() → PermissionCollectionResponse
        final PermissionCollectionResponse permsResponse = new PermissionCollectionResponse();
        permsResponse.setValue(permissions);
        when(mockItemItem.permissions()).thenReturn(mockPerms);
        when(mockPerms.get()).thenReturn(permsResponse);

        try (SharePointConnector connector = connectorWithMockedGraph(mockClient, "drive-id-1")) {
            final ConnectionActionConfiguration inputProps = new ConnectionActionConfiguration();
            inputProps.put(SharePointConnector.ACTION_PATH_PROP, path);

            return connector.performAction(SharePointConnector.ACTION_GET_ACL, inputProps);
        }
    }
}
