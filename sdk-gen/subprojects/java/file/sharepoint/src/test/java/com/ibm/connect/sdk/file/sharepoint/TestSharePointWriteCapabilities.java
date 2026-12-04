/* *************************************************** */
/*                                                     */
/* (C) Copyright IBM Corp. 2026                        */
/*                                                     */
/* *************************************************** */
package com.ibm.connect.sdk.file.sharepoint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.lang.reflect.Field;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.Test;

import com.ibm.wdp.connect.common.sdk.api.models.CustomDatasourceTypeProperty;
import com.ibm.wdp.connect.common.sdk.api.models.CustomFlightDatasourceType;
import com.ibm.wdp.connect.common.sdk.api.models.DatasourceTypePropertyValues;

/**
 * Unit tests for the SharePoint connector write capabilities.
 *
 * <p>These tests validate the static configuration of {@link SharePointDatasourceType}
 * and the property contract of {@link SharePointTargetInteraction} — they do NOT
 * require a live SharePoint account and will always run.
 */
public class TestSharePointWriteCapabilities
{

    // -----------------------------------------------------------------------
    // SharePointDatasourceType write registration tests
    // -----------------------------------------------------------------------

    /**
     * The SharePoint data source type must declare itself as an allowed target.
     */
    @Test
    public void testAllowedAsTarget()
    {
        assertTrue("SharePoint datasource type must be allowed as a target",
                SharePointDatasourceType.INSTANCE.isAllowedAsTarget());
    }

    /**
     * The target properties must include a required {@code file_name} property.
     */
    @Test
    public void testTargetPropertyFileName()
    {
        final List<CustomDatasourceTypeProperty> targetProps =
                SharePointDatasourceType.INSTANCE.getProperties().getTarget();
        assertNotNull("Target properties list must not be null", targetProps);
        final CustomDatasourceTypeProperty fileNameProp = targetProps.stream()
                .filter(p -> "file_name".equals(p.getName()))
                .findFirst()
                .orElse(null);
        assertNotNull("Target must contain a 'file_name' property", fileNameProp);
        assertTrue("'file_name' target property must be required", fileNameProp.isRequired());
        assertEquals("'file_name' target property must be STRING type",
                CustomDatasourceTypeProperty.TypeEnum.STRING, fileNameProp.getType());
    }

    /**
     * The target properties must include a {@code file_format} enum that lists
     * the {@code binary} format.
     */
    @Test
    public void testTargetPropertyFileFormatIncludesBinary()
    {
        final List<CustomDatasourceTypeProperty> targetProps =
                SharePointDatasourceType.INSTANCE.getProperties().getTarget();
        assertNotNull("Target properties list must not be null", targetProps);
        final CustomDatasourceTypeProperty fileFormatProp = targetProps.stream()
                .filter(p -> "file_format".equals(p.getName()))
                .findFirst()
                .orElse(null);
        assertNotNull("Target must contain a 'file_format' property", fileFormatProp);
        assertEquals("'file_format' must be an ENUM property",
                CustomDatasourceTypeProperty.TypeEnum.ENUM, fileFormatProp.getType());
        final List<String> values = fileFormatProp.getValues().stream()
                .map(DatasourceTypePropertyValues::getValue)
                .collect(Collectors.toList());
        assertTrue("'file_format' values must include 'binary'", values.contains("binary"));
        assertTrue("'file_format' values must include 'csv'", values.contains("csv"));
        assertTrue("'file_format' values must include 'json'", values.contains("json"));
        assertTrue("'file_format' values must include 'parquet'", values.contains("parquet"));
    }

    /**
     * The datasource type must have an ACTIVE status.
     */
    @Test
    public void testDatasourceTypeStatusActive()
    {
        assertEquals("SharePoint datasource type must be ACTIVE",
                CustomFlightDatasourceType.StatusEnum.ACTIVE, SharePointDatasourceType.INSTANCE.getStatus());
    }

    /**
     * The datasource type name must match the expected constant.
     */
    @Test
    public void testDatasourceTypeName()
    {
        assertEquals("Datasource type name must match",
                SharePointDatasourceType.DATASOURCE_TYPE_NAME, SharePointDatasourceType.INSTANCE.getName());
        assertEquals("Datasource type name constant value",
                "custom_sharepoint", SharePointDatasourceType.DATASOURCE_TYPE_NAME);
    }

    // -----------------------------------------------------------------------
    // SharePointTargetInteraction construction validation tests
    // -----------------------------------------------------------------------

    /**
     * Constructing a {@link SharePointTargetInteraction} without {@code file_name}
     * must throw an {@link IllegalArgumentException}.
     */
    @Test
    public void testTargetInteractionRequiresFileName()
    {
        final com.ibm.wdp.connect.common.sdk.api.models.CustomFlightAssetDescriptor asset =
                new com.ibm.wdp.connect.common.sdk.api.models.CustomFlightAssetDescriptor();
        asset.setDatasourceTypeName(SharePointDatasourceType.DATASOURCE_TYPE_NAME);
        // Intentionally omit interaction properties so file_name is absent.
        asset.setInteractionProperties(new com.ibm.wdp.connect.common.sdk.api.models.DiscoveredAssetInteractionProperties());

        try {
            // SharePointConnector constructor only stores properties; no network call
            // is made until connect() is invoked — safe to use here.
            final com.ibm.wdp.connect.common.sdk.api.models.ConnectionProperties connProps =
                    new com.ibm.wdp.connect.common.sdk.api.models.ConnectionProperties();
            connProps.put("tenant_id", "test");
            connProps.put("client_id", "test");
            connProps.put("client_secret", "test");
            connProps.put("refresh_token", "test");
            connProps.put("site", "test");
            new SharePointTargetInteraction(new SharePointConnector(connProps), asset);
            fail("Expected IllegalArgumentException for missing file_name");
        }
        catch (IllegalArgumentException e) {
            assertTrue("Exception message must mention 'file_name'",
                    e.getMessage() != null && e.getMessage().contains("file_name"));
        }
        catch (Exception e) {
            fail("Expected IllegalArgumentException but got: " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    // -----------------------------------------------------------------------
    // Connection-state reset tests
    // -----------------------------------------------------------------------

    /**
     * When {@link SharePointConnector#connect()} throws (e.g. site resolution
     * fails), the internal {@code graphClient} field must remain {@code null} so
     * that the next call to {@code connect()} attempts reconnection instead of
     * skipping the guard and proceeding with a null {@code siteId}/{@code driveId}.
     *
     * <p>The test uses a well-formed but non-existent site string so that the
     * {@link com.microsoft.graph.serviceclient.GraphServiceClient} is constructed
     * successfully (no network call at construction time) but the first Graph API
     * call inside {@code resolveSiteId} fails.
     */
    @Test
    public void testGraphClientRemainsNullAfterFailedConnect() throws Exception
    {
        final com.ibm.wdp.connect.common.sdk.api.models.ConnectionProperties connProps =
                new com.ibm.wdp.connect.common.sdk.api.models.ConnectionProperties();
        connProps.put("tenant_id", "00000000-0000-0000-0000-000000000001");
        connProps.put("client_id", "00000000-0000-0000-0000-000000000002");
        connProps.put("client_secret", "dummy-secret");
        connProps.put("refresh_token", "dummy-refresh-token");
        // Use a clearly bogus site string that graph cannot resolve; the
        // GraphServiceClient constructor itself does NOT make a network call.
        connProps.put("site", "this-site-does-not-exist-invalid");

        try (SharePointConnector connector = new SharePointConnector(connProps)) {
            try {
                connector.connect();
                // connect() MUST throw — if it doesn't, the Azure credentials somehow
                // resolved (unexpected in a unit-test environment without live creds).
                // That is also fine for this test; we only care about the null-guard.
            }
            catch (Exception expected) {
                // Expected path: connect() threw because site resolution failed.
                // Verify that graphClient is still null — the fix ensures the field
                // is only assigned after all resolution succeeds.
                final Field graphClientField = SharePointConnector.class.getDeclaredField("graphClient");
                graphClientField.setAccessible(true);
                assertNull(
                        "graphClient must remain null after a failed connect() so that reconnection is possible",
                        graphClientField.get(connector));
            }
        }
    }

    /**
     * Tests pathToItemId path resolution with drive-relative and full URL paths.
     */
    @Test
    public void testPathToItemId() throws Exception
    {
        final java.lang.reflect.Method pathToItemIdMethod =
                SharePointConnector.class.getDeclaredMethod("pathToItemId", String.class);
        pathToItemIdMethod.setAccessible(true);

        assertEquals("root:/folder/file.txt:", pathToItemIdMethod.invoke(null, "folder/file.txt"));
        assertEquals("root:/folder/file.txt:", pathToItemIdMethod.invoke(null, "/folder/file.txt"));
        assertEquals("root:/acl/shared.docx:", pathToItemIdMethod.invoke(null, "/sites/Testing/Shared Documents/acl/shared.docx"));
        assertEquals("root:/acl/shared.docx:", pathToItemIdMethod.invoke(null, "sites/Testing/Shared Documents/acl/shared.docx"));
        assertEquals("root:/file.docx:", pathToItemIdMethod.invoke(null, "/sites/Testing/Shared Documents/file.docx"));
    }
}
