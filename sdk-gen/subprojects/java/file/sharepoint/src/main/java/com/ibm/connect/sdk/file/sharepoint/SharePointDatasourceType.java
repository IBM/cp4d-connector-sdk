/* *************************************************** */
/*                                                     */
/* (C) Copyright IBM Corp. 2026                        */
/*                                                     */
/* *************************************************** */
package com.ibm.connect.sdk.file.sharepoint;

import java.util.Collections;

import com.ibm.connect.sdk.file.FileConnector;
import com.ibm.connect.sdk.file.FileLabels;
import com.ibm.wdp.connect.common.sdk.api.models.CustomDatasourceTypeAction;
import com.ibm.wdp.connect.common.sdk.api.models.CustomDatasourceTypeActionProperties;
import com.ibm.wdp.connect.common.sdk.api.models.CustomDatasourceTypeProperty;
import com.ibm.wdp.connect.common.sdk.api.models.CustomDatasourceTypeProperty.TypeEnum;
import com.ibm.wdp.connect.common.sdk.api.models.CustomFlightDatasourceType;
import com.ibm.wdp.connect.common.sdk.api.models.CustomFlightDatasourceTypeProperties;
import com.ibm.wdp.connect.common.sdk.api.models.DatasourceTypeDiscovery;
import com.ibm.wdp.connect.common.sdk.api.models.DatasourceTypePropertyValues;
import com.ibm.wdp.connect.common.sdk.api.models.DiscoveryAssetType;
import com.ibm.wdp.connect.common.sdk.api.models.DiscoveryPathProperty;
import com.ibm.wdp.connect.common.sdk.api.models.DiscoveryPathSegment;

/**
 * The definition of a custom SharePoint data source type.
 */
public class SharePointDatasourceType extends CustomFlightDatasourceType
{
    /**
     * An instance of the custom SharePoint data source type.
     */
    public static final SharePointDatasourceType INSTANCE = new SharePointDatasourceType();

    /**
     * The unique identifier name of the data source type.
     */
    public static final String DATASOURCE_TYPE_NAME = "custom_sharepoint";

    /**
     * Action name for retrieving the ACL of a SharePoint item.
     */
    public static final String ACTION_GET_ACL = SharePointConnector.ACTION_GET_ACL;

    /**
     * Action name for retrieving file metadata (last_modified, size) of a SharePoint file.
     */
    public static final String ACTION_GET_FILE_METADATA = SharePointConnector.ACTION_GET_FILE_METADATA;

    private static final String CREDENTIALS_GROUP = "credentials";
    private static final String FILE_NAME = "file_name";
    private static final String FILE_FORMAT = "file_format";

    /**
     * Defines a custom data source type for SharePoint.
     */
    public SharePointDatasourceType()
    {
        super();

        setName(DATASOURCE_TYPE_NAME);
        setLabel(SharePointLabels.DATASOURCE_TYPE_LABEL.format());
        setDescription(SharePointLabels.DATASOURCE_TYPE_DESCRIPTION.format());
        setAllowedAsSource(true);
        setAllowedAsTarget(true);
        setStatus(CustomFlightDatasourceType.StatusEnum.ACTIVE);
        setTags(Collections.emptyList());
        final CustomFlightDatasourceTypeProperties properties = new CustomFlightDatasourceTypeProperties();
        setProperties(properties);

        addConnectionProperties(properties);
        addTargetProperties(properties);
        addSourceProperties(properties);
        addDiscovery();
        addActions();
    }

    private static void addConnectionProperties(CustomFlightDatasourceTypeProperties properties)
    {
        properties.addConnectionItem(connectionProperty("tenant_id", SharePointLabels.CONNECTION_TENANT_ID_LABEL.format(),
                SharePointLabels.CONNECTION_TENANT_ID_DESCRIPTION.format(), true, false));
        properties.addConnectionItem(connectionProperty("client_id", SharePointLabels.CONNECTION_CLIENT_ID_LABEL.format(),
                SharePointLabels.CONNECTION_CLIENT_ID_DESCRIPTION.format(), true, false));
        properties.addConnectionItem(connectionProperty("client_secret", SharePointLabels.CONNECTION_CLIENT_SECRET_LABEL.format(),
                SharePointLabels.CONNECTION_CLIENT_SECRET_DESCRIPTION.format(), true, true));
        properties.addConnectionItem(connectionProperty("refresh_token", SharePointLabels.CONNECTION_REFRESH_TOKEN_LABEL.format(),
                SharePointLabels.CONNECTION_REFRESH_TOKEN_DESCRIPTION.format(), true, true));
        properties.addConnectionItem(connectionProperty("site", SharePointLabels.CONNECTION_SITE_LABEL.format(),
                SharePointLabels.CONNECTION_SITE_DESCRIPTION.format(), true, false));
        properties.addConnectionItem(connectionProperty("url", SharePointLabels.CONNECTION_URL_LABEL.format(),
                SharePointLabels.CONNECTION_URL_DESCRIPTION.format(), false, false));
    }

    private static void addTargetProperties(CustomFlightDatasourceTypeProperties properties)
    {
        properties.addTargetItem(property(FILE_NAME, SharePointLabels.TARGET_FILE_NAME_LABEL.format(),
                SharePointLabels.TARGET_FILE_NAME_DESCRIPTION.format(), TypeEnum.STRING, true));
        // file_format: "binary" writes raw bytes; structured formats delegate to Spark.
        properties.addTargetItem(enumProperty(FILE_FORMAT, FileLabels.TARGET_FILE_FORMAT_LABEL.format(),
                FileLabels.TARGET_FILE_FORMAT_DESCRIPTION.format(),
                value("avro", FileLabels.TARGET_FILE_FORMAT_VALUE_AVRO_LABEL.format()),
                value(FileConnector.FILE_FORMAT_BINARY, SharePointLabels.TARGET_FILE_FORMAT_BINARY_LABEL.format()),
                value("csv", FileLabels.TARGET_FILE_FORMAT_VALUE_CSV_LABEL.format()),
                value("delimited", FileLabels.TARGET_FILE_FORMAT_VALUE_DELIMITED_LABEL.format()),
                value("json", FileLabels.TARGET_FILE_FORMAT_VALUE_JSON_LABEL.format()),
                value("orc", FileLabels.TARGET_FILE_FORMAT_VALUE_ORC_LABEL.format()),
                value("parquet", FileLabels.TARGET_FILE_FORMAT_VALUE_PARQUET_LABEL.format()),
                value("xml", FileLabels.TARGET_FILE_FORMAT_VALUE_XML_LABEL.format())));

        // CSV and delimited options
        properties.addTargetItem(stringProperty("date_format", FileLabels.TARGET_DATE_FORMAT_LABEL.format(),
                FileLabels.TARGET_DATE_FORMAT_DESCRIPTION.format()));
        properties.addTargetItem(stringProperty("encoding", FileLabels.TARGET_ENCODING_LABEL.format(),
                FileLabels.TARGET_ENCODING_DESCRIPTION.format()));
        properties.addTargetItem(stringProperty("escape_character_value", FileLabels.TARGET_ESCAPE_CHARACTER_VALUE_LABEL.format(),
                FileLabels.TARGET_ESCAPE_CHARACTER_VALUE_DESCRIPTION.format()));
        properties.addTargetItem(stringProperty("field_delimiter_value", FileLabels.TARGET_FIELD_DELIMITER_VALUE_LABEL.format(),
                FileLabels.TARGET_FIELD_DELIMITER_VALUE_DESCRIPTION.format()));
        properties.addTargetItem(property("first_line_header", FileLabels.TARGET_FIRST_LINE_HEADER_LABEL.format(),
                FileLabels.TARGET_FIRST_LINE_HEADER_DESCRIPTION.format(), TypeEnum.BOOLEAN, false));
        properties.addTargetItem(stringProperty("null_value", FileLabels.TARGET_NULL_VALUE_LABEL.format(),
                FileLabels.TARGET_NULL_VALUE_DESCRIPTION.format()));
        properties.addTargetItem(stringProperty("quote_character_value", FileLabels.TARGET_QUOTE_CHARACTER_VALUE_LABEL.format(),
                FileLabels.TARGET_QUOTE_CHARACTER_VALUE_DESCRIPTION.format()));
        properties.addTargetItem(stringProperty("row_delimiter_value", FileLabels.TARGET_ROW_DELIMITER_VALUE_LABEL.format(),
                FileLabels.TARGET_ROW_DELIMITER_VALUE_DESCRIPTION.format()));
        properties.addTargetItem(stringProperty("time_zone_format", FileLabels.TARGET_TIME_ZONE_FORMAT_LABEL.format(),
                FileLabels.TARGET_TIME_ZONE_FORMAT_DESCRIPTION.format()));
        properties.addTargetItem(stringProperty("timestamp_format", FileLabels.TARGET_TIMESTAMP_FORMAT_LABEL.format(),
                FileLabels.TARGET_TIMESTAMP_FORMAT_DESCRIPTION.format()));

        // XML options
        properties.addTargetItem(stringProperty("row_tag", FileLabels.TARGET_ROW_TAG_LABEL.format(),
                FileLabels.TARGET_ROW_TAG_DESCRIPTION.format()));

        // ORC and Parquet options
        properties.addTargetItem(enumProperty("compression", FileLabels.TARGET_COMPRESSION_LABEL.format(),
                FileLabels.TARGET_COMPRESSION_DESCRIPTION.format(),
                value("none", FileLabels.TARGET_COMPRESSION_VALUE_NONE_LABEL.format()),
                value("brotli", FileLabels.TARGET_COMPRESSION_VALUE_BROTLI_LABEL.format()),
                value("gzip", FileLabels.TARGET_COMPRESSION_VALUE_GZIP_LABEL.format()),
                value("lzo", FileLabels.TARGET_COMPRESSION_VALUE_LZO_LABEL.format()),
                value("lz4", FileLabels.TARGET_COMPRESSION_VALUE_LZ4_LABEL.format()),
                value("lz4_raw", FileLabels.TARGET_COMPRESSION_VALUE_LZ4_RAW_LABEL.format()),
                value("snappy", FileLabels.TARGET_COMPRESSION_VALUE_SNAPPY_LABEL.format()),
                value("uncompressed", FileLabels.TARGET_COMPRESSION_VALUE_UNCOMPRESSED_LABEL.format()),
                value("zlib", FileLabels.TARGET_COMPRESSION_VALUE_ZLIB_LABEL.format()),
                value("zstd", FileLabels.TARGET_COMPRESSION_VALUE_ZSTD_LABEL.format())));
    }

    private static void addSourceProperties(CustomFlightDatasourceTypeProperties properties)
    {
        properties.addSourceItem(property(FILE_NAME, SharePointLabels.SOURCE_FILE_NAME_LABEL.format(),
                SharePointLabels.SOURCE_FILE_NAME_DESCRIPTION.format(), TypeEnum.STRING, true));
        // file_format: "binary" triggers raw byte streaming; structured formats delegate to Spark.
        properties.addSourceItem(enumProperty(FILE_FORMAT, FileLabels.SOURCE_FILE_FORMAT_LABEL.format(),
                FileLabels.SOURCE_FILE_FORMAT_DESCRIPTION.format(),
                value("avro", FileLabels.SOURCE_FILE_FORMAT_VALUE_AVRO_LABEL.format()),
                value(FileConnector.FILE_FORMAT_BINARY, SharePointLabels.SOURCE_FILE_FORMAT_BINARY_LABEL.format()),
                value("csv", FileLabels.SOURCE_FILE_FORMAT_VALUE_CSV_LABEL.format()),
                value("delimited", FileLabels.SOURCE_FILE_FORMAT_VALUE_DELIMITED_LABEL.format()),
                value("json", FileLabels.SOURCE_FILE_FORMAT_VALUE_JSON_LABEL.format()),
                value("orc", FileLabels.SOURCE_FILE_FORMAT_VALUE_ORC_LABEL.format()),
                value("parquet", FileLabels.SOURCE_FILE_FORMAT_VALUE_PARQUET_LABEL.format()),
                value("xml", FileLabels.SOURCE_FILE_FORMAT_VALUE_XML_LABEL.format())));
        properties.addSourceItem(stringProperty("byte_limit", FileLabels.SOURCE_BYTE_LIMIT_LABEL.format(),
                FileLabels.SOURCE_BYTE_LIMIT_DESCRIPTION.format()));
    }

    private void addDiscovery()
    {
        // Define the asset types that can be discovered.
        final DatasourceTypeDiscovery discovery = new DatasourceTypeDiscovery();
        setDiscovery(discovery);
        discovery.addAssetTypesItem(new DiscoveryAssetType().name("folder").label(FileLabels.ASSET_TYPE_FOLDER_LABEL.format()));
        discovery.addAssetTypesItem(new DiscoveryAssetType().name("file").label(FileLabels.ASSET_TYPE_FILE_LABEL.format()));

        // Define which properties form the asset path.
        discovery.addPathPropertiesItem(new DiscoveryPathProperty().propertyName(FILE_NAME)
                .addSegmentsItem(new DiscoveryPathSegment().assetTypes("folder").repeatable(true))
                .addSegmentsItem(new DiscoveryPathSegment().assetTypes("file").repeatable(false)));
    }

    private void addActions()
    {
        addActionsItem(action(ACTION_GET_ACL, SharePointLabels.ACTION_GET_ACL_DESCRIPTION.format(),
                property(SharePointConnector.ACTION_PATH_PROP, SharePointLabels.ACTION_GET_ACL_INPUT_PATH_LABEL.format(),
                        SharePointLabels.ACTION_GET_ACL_INPUT_PATH_DESCRIPTION.format(), TypeEnum.STRING, true),
                property("allow", SharePointLabels.ACTION_GET_ACL_OUTPUT_ALLOW_LABEL.format(),
                        SharePointLabels.ACTION_GET_ACL_OUTPUT_ALLOW_DESCRIPTION.format(), TypeEnum.STRING, true),
                property("deny", SharePointLabels.ACTION_GET_ACL_OUTPUT_DENY_LABEL.format(),
                        SharePointLabels.ACTION_GET_ACL_OUTPUT_DENY_DESCRIPTION.format(), TypeEnum.STRING, true)));

        addActionsItem(action(ACTION_GET_FILE_METADATA, SharePointLabels.ACTION_GET_FILE_METADATA_DESCRIPTION.format(),
                property(SharePointConnector.ACTION_PATH_PROP, SharePointLabels.ACTION_GET_FILE_METADATA_INPUT_PATH_LABEL.format(),
                        SharePointLabels.ACTION_GET_FILE_METADATA_INPUT_PATH_DESCRIPTION.format(), TypeEnum.STRING, true),
                property("last_modified", SharePointLabels.ACTION_GET_FILE_METADATA_OUTPUT_LAST_MODIFIED_LABEL.format(),
                        SharePointLabels.ACTION_GET_FILE_METADATA_OUTPUT_LAST_MODIFIED_DESCRIPTION.format(), TypeEnum.STRING, true),
                property("size", SharePointLabels.ACTION_GET_FILE_METADATA_OUTPUT_SIZE_LABEL.format(),
                        SharePointLabels.ACTION_GET_FILE_METADATA_OUTPUT_SIZE_DESCRIPTION.format(), TypeEnum.INTEGER, true)));
    }

    private static CustomDatasourceTypeProperty property(String name, String label, String description, TypeEnum type,
            boolean required)
    {
        return new CustomDatasourceTypeProperty().name(name).label(label).description(description).type(type).required(required);
    }

    private static CustomDatasourceTypeProperty stringProperty(String name, String label, String description)
    {
        return property(name, label, description, TypeEnum.STRING, false);
    }

    private static CustomDatasourceTypeProperty connectionProperty(String name, String label, String description,
            boolean required, boolean masked)
    {
        return property(name, label, description, TypeEnum.STRING, required).masked(masked).group(CREDENTIALS_GROUP);
    }

    private static CustomDatasourceTypeProperty enumProperty(String name, String label, String description,
            DatasourceTypePropertyValues... values)
    {
        final CustomDatasourceTypeProperty property = property(name, label, description, TypeEnum.ENUM, false);
        for (final DatasourceTypePropertyValues value : values) {
            property.addValuesItem(value);
        }
        return property;
    }

    private static DatasourceTypePropertyValues value(String value, String label)
    {
        return new DatasourceTypePropertyValues().value(value).label(label);
    }

    private static CustomDatasourceTypeAction action(String name, String description, CustomDatasourceTypeProperty input,
            CustomDatasourceTypeProperty... outputs)
    {
        final CustomDatasourceTypeActionProperties actionProperties = new CustomDatasourceTypeActionProperties();
        actionProperties.addInputItem(input);
        for (final CustomDatasourceTypeProperty output : outputs) {
            actionProperties.addOutputItem(output);
        }
        return new CustomDatasourceTypeAction().name(name).description(description).properties(actionProperties);
    }

}
