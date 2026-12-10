/* *************************************************** */
/*                                                     */
/* (C) Copyright IBM Corp. 2026                        */
/*                                                     */
/* *************************************************** */
package com.ibm.connect.sdk.file.sharepoint;

import static org.slf4j.LoggerFactory.getLogger;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Predicate;

import org.apache.arrow.flight.Ticket;
import org.slf4j.Logger;

import com.azure.core.credential.AccessToken;
import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import com.google.common.collect.ImmutableList;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ibm.connect.sdk.file.FileConnector;
import com.ibm.connect.sdk.file.FileMsgs;
import com.ibm.connect.sdk.file.FileSourceInteraction;
import com.ibm.connect.sdk.file.FileTargetInteraction;
import com.ibm.wdp.connect.common.sdk.api.models.ConnectionActionConfiguration;
import com.ibm.wdp.connect.common.sdk.api.models.ConnectionActionResponse;
import com.ibm.wdp.connect.common.sdk.api.models.ConnectionProperties;
import com.ibm.wdp.connect.common.sdk.api.models.CustomFlightAssetDescriptor;
import com.ibm.wdp.connect.common.sdk.api.models.CustomFlightAssetsCriteria;
import com.ibm.wdp.connect.common.sdk.api.models.DiscoveredAssetDetails;
import com.ibm.wdp.connect.common.sdk.api.models.DiscoveredAssetInteractionProperties;
import com.ibm.wdp.connect.common.sdk.api.models.DiscoveredAssetType;
import com.microsoft.graph.drives.item.items.item.children.ChildrenRequestBuilder;
import com.microsoft.graph.models.Drive;
import com.microsoft.graph.models.DriveCollectionResponse;
import com.microsoft.graph.models.DriveItem;
import com.microsoft.graph.models.DriveItemCollectionResponse;
import com.microsoft.graph.models.Identity;
import com.microsoft.graph.models.Permission;
import com.microsoft.graph.models.PermissionCollectionResponse;
import com.microsoft.graph.models.SharePointIdentitySet;
import com.microsoft.graph.models.Site;
import com.microsoft.graph.models.SiteCollectionResponse;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import reactor.core.publisher.Mono;

/**
 * A connector for connecting to SharePoint via Microsoft Graph.
 */
public class SharePointConnector extends FileConnector
{
    private static final String GRAPH_URL = "https://graph.microsoft.com/.default";
    private static final String OAUTH_URL_TEMPLATE = "https://login.microsoftonline.com/%s/oauth2/v2.0/token";

    private static final Logger LOGGER = getLogger(SharePointConnector.class);

    /**
     * ACL action name.
     */
    static final String ACTION_GET_ACL = "get_acl";

    /**
     * File metadata action name.
     */
    static final String ACTION_GET_FILE_METADATA = "get_file_metadata";

    /**
     * Input path property name for the ACL and file metadata actions.
     */
    static final String ACTION_PATH_PROP = "path";

    private GraphServiceClient graphClient;
    private String driveId;

    /**
     * Creates a SharePoint connector.
     *
     * @param properties
     *            connection properties
     */
    public SharePointConnector(ConnectionProperties properties)
    {
        super(properties);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void connect() throws Exception
    {
        if (graphClient == null) {
            final Properties connectionProperties = getConnectionProperties();
            final String tenantId = getRequiredProperty(connectionProperties, "tenant_id");
            final String clientId = getRequiredProperty(connectionProperties, "client_id");
            final String clientSecret = getRequiredProperty(connectionProperties, "client_secret");
            final String refreshToken = getRequiredProperty(connectionProperties, "refresh_token");
            final String site = getRequiredProperty(connectionProperties, "site");
            // url can be either a document library name (e.g. "Documents") or a SharePoint
            // base URL (e.g. "https://tenant.sharepoint.com").  When it looks like a URL, use
            // it only for site resolution of bare names and fall back to "Documents" for the
            // drive library name.
            final String url = connectionProperties.getProperty("url", "Documents");
            final boolean urlIsBaseUrl = hasHttpProtocol(url);
            final String libraryName = urlIsBaseUrl ? "Documents" : url;

            final AccessToken oauthToken = exchangeRefreshToken(tenantId, clientId, clientSecret, refreshToken);
            final TokenCredential credential = new TokenCredential() {
                @Override
                public Mono<AccessToken> getToken(TokenRequestContext request)
                {
                    return Mono.just(oauthToken);
                }

                @Override
                public AccessToken getTokenSync(TokenRequestContext request)
                {
                    return oauthToken;
                }
            };

            final GraphServiceClient client = new GraphServiceClient(credential, GRAPH_URL);

            // Resolve site ID from site URL or name — must succeed before we commit the client.
            // Pass url so resolveSiteId can construct a full site URL when site is a bare name.
            final String resolvedSiteId = resolveSiteId(client, site, url);

            // Resolve drive ID from the document library name.
            final String resolvedDriveId = resolveDriveId(client, resolvedSiteId, libraryName);

            // All resolution succeeded — commit atomically so a failure above leaves
            // graphClient == null and allows re-connection on the next call.
            graphClient = client;
            driveId = resolvedDriveId;

            LOGGER.info("Connected to SharePoint site '{}', drive '{}'", site, libraryName);
        }
    }

    /**
     * Exchanges a refresh token for a delegated access token via OAuth2 token
     * endpoint.
     */
    private static AccessToken exchangeRefreshToken(String tenantId, String clientId, String clientSecret, String refreshToken)
            throws Exception
    {
        final URL tokenUrl = new URL(String.format(OAUTH_URL_TEMPLATE, tenantId));
        final HttpURLConnection conn = (HttpURLConnection) tokenUrl.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");

        final StringBuilder body = new StringBuilder(512);
        body.append("client_id=").append(URLEncoder.encode(clientId, StandardCharsets.UTF_8)).append("&client_secret=")
                .append(URLEncoder.encode(clientSecret, StandardCharsets.UTF_8)).append("&refresh_token=")
                .append(URLEncoder.encode(refreshToken, StandardCharsets.UTF_8)).append("&grant_type=refresh_token")
                .append("&scope=")
                .append(URLEncoder.encode(GRAPH_URL + " offline_access", StandardCharsets.UTF_8));

        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            os.flush();
        }

        final int responseCode = conn.getResponseCode();
        if (responseCode >= 200 && responseCode < 300) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                final JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                if (json.has("access_token")) {
                    final String accessToken = json.get("access_token").getAsString();
                    final long expiresIn = json.has("expires_in") ? json.get("expires_in").getAsLong() : 3600L;
                    return new AccessToken(accessToken, OffsetDateTime.now().plusSeconds(expiresIn));
                }
                throw new IllegalStateException("Token response did not contain access_token");
            }
        }

        // Log the Microsoft error body (e.g. AADSTS7000215) for diagnosis; the thrown
        // message stays generic so it is not exposed to end users.
        try (InputStream in = conn.getErrorStream() != null ? conn.getErrorStream() : conn.getInputStream()) {
            LOGGER.warn("SharePoint token exchange failed: HTTP {} - {}", responseCode,
                    new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        catch (Exception e) {
            LOGGER.warn("SharePoint token exchange failed: HTTP {} (could not read response body: {})", responseCode, e.getMessage());
        }
        throw new IllegalStateException("SharePoint authentication failed — check your credentials and try again.");
    }

    /**
     * Resolves the SharePoint site ID from a site URL, direct site ID string, or display name.
     * Accepts bare display names, full HTTPS URLs, and "hostname:path" pairs accepted by Graph.
     *
     * <p>When {@code site} is a bare name (no scheme, no dots) and {@code libraryOrBaseUrl}
     * looks like a base SharePoint URL (starts with {@code https://}), constructs the full
     * site URL as {@code libraryOrBaseUrl + "/sites/" + site} and tries that form first.
     * This lets callers pass a bare site name like {@code "Testing"} together with a base URL
     * like {@code "https://tenant.sharepoint.com"} in the {@code url} connection property.
     *
     * @param client
     *            authenticated Graph service client
     * @param site
     *            the site property value (bare name, full URL, or "host:path" form)
     * @param libraryOrBaseUrl
     *            the {@code url} connection property — when it starts with {@code https://} it
     *            is treated as a SharePoint base URL used to compose a site URL for bare names
     * @return resolved site ID
     */
    private static String resolveSiteId(GraphServiceClient client, String site, String libraryOrBaseUrl) throws Exception
    {
        // Try the site string as-is (could be a pre-computed site ID or "host:path"
        // form).
        try {
            final Site directSite = client.sites().bySiteId(site).get();
            if (directSite != null && directSite.getId() != null) {
                return directSite.getId();
            }
        }
        catch (Exception e) {
            LOGGER.warn("Could not resolve site by ID '{}', trying URL extraction or search: {}", site, e.getMessage());
        }

        // Extract hostname:serverRelativePath from a full URL.
        if (hasHttpProtocol(site)) {
            try {
                final URL parsedUrl = new URL(site);
                final String hostname = parsedUrl.getHost();
                final String path = parsedUrl.getPath().isEmpty() ? "/" : parsedUrl.getPath();
                final String composed = hostname + ":" + path;
                final Site composedUrlSite = client.sites().bySiteId(composed).get();
                if (composedUrlSite != null && composedUrlSite.getId() != null) {
                    return composedUrlSite.getId();
                }
            }
            catch (Exception ex) {
                LOGGER.warn("Could not resolve site by composed URL for '{}': {}", site, ex.getMessage());
            }
        }

        // When site is a bare name and url looks like a base SharePoint URL, construct the
        // full site URL: <baseUrl>/sites/<site>.  This handles the case where the connection
        // properties carry host=tenant.sharepoint.com and site=SiteName as separate fields
        // but the connector only exposes a single url property for the base URL.
        final boolean isBareName = !site.contains("://") && !site.contains(".");
        if (isBareName && libraryOrBaseUrl != null && hasHttpProtocol(libraryOrBaseUrl)) {
            try {
                final String composedSiteUrl = libraryOrBaseUrl.replaceAll("/+$", "") + "/sites/" + site;
                LOGGER.debug("Bare site name '{}' — trying composed URL '{}'", site, composedSiteUrl);
                final URL parsedComposed = new URL(composedSiteUrl);
                final String hostname = parsedComposed.getHost();
                final String path = parsedComposed.getPath().isEmpty() ? "/" : parsedComposed.getPath();
                final String composed = hostname + ":" + path;
                final Site composedSite = client.sites().bySiteId(composed).get();
                if (composedSite != null && composedSite.getId() != null) {
                    return composedSite.getId();
                }
            }
            catch (Exception ex) {
                LOGGER.warn("Could not resolve bare site '{}' via composed base URL '{}': {}", site, libraryOrBaseUrl, ex.getMessage());
            }
        }

        // Try searching sites by name/display name
        try {
            // GetRequestConfiguration always initialises queryParameters, so it is never null here.
            final SiteCollectionResponse searchResults = client.sites().get(requestConfiguration -> {
                requestConfiguration.queryParameters.search = site;
            });
            if (searchResults != null && searchResults.getValue() != null && !searchResults.getValue().isEmpty()) {
                for (final Site s : searchResults.getValue()) {
                    if (site.equalsIgnoreCase(s.getName()) || site.equalsIgnoreCase(s.getDisplayName())) {
                        return s.getId();
                    }
                }
                // Fall back to first result
                return searchResults.getValue().get(0).getId();
            }
        }
        catch (Exception ex) {
            LOGGER.warn("Site search failed for '{}': {}", site, ex.getMessage());
        }

        throw new IllegalArgumentException(SharePointMsgs.SITE_NOT_FOUND.format(site));
    }

    /**
     * Resolves the drive ID by document library display name.
     */
    private static String resolveDriveId(GraphServiceClient client, String siteId, String libraryName) throws Exception
    {
        final DriveCollectionResponse drives = client.sites().bySiteId(siteId).drives().get();
        if (drives == null || drives.getValue() == null) {
            throw new IllegalArgumentException(SharePointMsgs.DRIVE_NOT_FOUND.format(libraryName));
        }
        for (final Drive drive : drives.getValue()) {
            if (libraryName.equalsIgnoreCase(drive.getName())) {
                return drive.getId();
            }
        }
        throw new IllegalArgumentException(SharePointMsgs.DRIVE_NOT_FOUND.format(libraryName));
    }

    /**
     * Returns a required connection property, throwing if absent.
     */
    private static String getRequiredProperty(Properties properties, String name)
    {
        final String value = properties.getProperty(name);
        if (value == null) {
            throw new IllegalArgumentException(FileMsgs.MISSING_PROPERTY.format(name));
        }
        return value;
    }

    /**
     * Normalizes a file path to be relative to the SharePoint document library (drive root).
     * Handles full SharePoint URL paths like "/sites/{siteName}/Shared Documents/{relativePath}"
     * or "/sites/{siteName}/{libraryName}/{relativePath}".
     *
     * @param filePath
     *            the input file path
     * @return drive-relative path without leading slash
     */
    private static String normalizeDriveRelativePath(String filePath)
    {
        if (filePath == null) {
            return "";
        }
        String normalized = filePath.startsWith("/") ? filePath.substring(1) : filePath;
        // Check if path has /sites/{name}/... prefix (or sites/{name}/...)
        if (normalized.startsWith("sites/")) {
            // sites/{siteName}/{libraryName}/...
            final String[] segments = normalized.split("/", 4);
            if (segments.length >= 4) {
                // segments[0] = "sites", segments[1] = siteName, segments[2] = libraryName, segments[3] = relativePath
                normalized = segments[3];
            } else if (segments.length == 3) {
                // segments[0] = "sites", segments[1] = siteName, segments[2] = libraryName (or file directly)
                normalized = segments[2];
            }
        }
        return normalized;
    }

    /**
     * Builds the Graph path reference for an item at {@code filePath} relative to
     * the drive root. The Graph SDK uses the special ID format
     * {@code "root:/{path}:"} to address items by path.
     *
     * @param filePath
     *            slash-delimited path (leading "/" stripped automatically)
     * @return Graph item ID reference string
     */
    private static String pathToItemId(String filePath)
    {
        final String normalized = normalizeDriveRelativePath(filePath);
        return "root:/" + normalized + ":";
    }

    /**
     * Resolves a slash-delimited file path to the corresponding {@link DriveItem}.
     *
     * @param filePath
     *            slash-delimited path (e.g. {@code "folder/file.txt"})
     * @return the {@link DriveItem} for the resolved file
     * @throws IllegalArgumentException
     *             if the item is not found
     */
    DriveItem resolveFile(String filePath) throws Exception
    {
        try {
            return graphClient.drives().byDriveId(driveId).items().byDriveItemId(pathToItemId(filePath)).get();
        }
        catch (Exception e) {
            throw new IllegalArgumentException(SharePointMsgs.FILE_NOT_FOUND.format(filePath), e);
        }
    }

    /**
     * Lists children at the given folder path (or root if null/empty/"/").
     */
    private List<DriveItem> listChildren(String folderPath) throws Exception
    {
        final String normalized = (folderPath == null || folderPath.isEmpty() || folderPath.equals("/")) ? ""
                : (folderPath.startsWith("/") ? folderPath.substring(1) : folderPath);
        final ChildrenRequestBuilder childrenBuilder = graphClient.drives().byDriveId(driveId).items()
                .byDriveItemId(normalized.isEmpty() ? "root" : "root:/" + normalized + ":").children();
        // Graph returns children in pages; follow @odata.nextLink until the last page.
        final List<DriveItem> items = new ArrayList<>();
        DriveItemCollectionResponse response = childrenBuilder.get();
        while (response != null) {
            if (response.getValue() != null) {
                items.addAll(response.getValue());
            }
            final String nextLink = response.getOdataNextLink();
            response = nextLink == null ? null : childrenBuilder.withUrl(nextLink).get();
        }
        return items;
    }

    private static boolean hasHttpProtocol(final String url)
    {
        return url.startsWith("https://") || url.startsWith("http://");
    }

    /**
     * {@inheritDoc}
     *
     * <p>Uses a background thread writing to a pipe so the caller can stream.
     */
    @Override
    protected InputStream openFile(String filePath) throws Exception
    {
        final DriveItem item = resolveFile(filePath);
        final String itemId = item.getId();
        if (itemId == null) {
            throw new IllegalArgumentException(SharePointMsgs.FILE_NOT_FOUND.format(filePath));
        }
        final PipedOutputStream pipeOut = new PipedOutputStream();
        final PipedInputStream pipeIn = new PipedInputStream(pipeOut, 65536);

        final Thread downloadThread = new Thread(() -> {
            try {
                final InputStream content = graphClient.drives().byDriveId(driveId).items().byDriveItemId(itemId).content().get();
                if (content != null) {
                    final byte[] buf = new byte[65536];
                    int n;
                    while ((n = content.read(buf)) != -1) {
                        pipeOut.write(buf, 0, n);
                    }
                    content.close();
                }
            }
            catch (Exception e) {
                LOGGER.warn("SharePoint download thread failed for '{}': {}", filePath, e.getMessage(), e);
            }
            finally {
                try {
                    pipeOut.close();
                }
                catch (Exception ignored) {
                    // Nothing to do.
                }
            }
        }, "sharepoint-download-" + filePath);
        downloadThread.setDaemon(true);
        downloadThread.start();

        return pipeIn;
    }

    /**
     * Returns the file size (in bytes) for a SharePoint file identified by path.
     */
    long getFileSize(String filePath) throws Exception
    {
        final DriveItem item = resolveFile(filePath);
        final Long size = item.getSize();
        return size != null ? size : 0L;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Returns folders and files at the path specified in {@code criteria.getPath()}.
     */
    @Override
    public List<CustomFlightAssetDescriptor> discoverAssets(CustomFlightAssetsCriteria criteria) throws Exception
    {
        final String path = criteria.getPath();
        final int offset = criteria.getOffset() == null || criteria.getOffset() < 0 ? 0 : criteria.getOffset();
        final int limit = criteria.getLimit() == null || criteria.getLimit() < 0 ? Integer.MAX_VALUE : criteria.getLimit();

        final List<DriveItem> children;
        try {
            children = listChildren(path);
        }
        catch (Exception listError) {
            // The path may identify a single file: describe it, including its detected
            // format and schema, so the framework can complete the asset descriptor.
            final DriveItem item;
            try {
                item = resolveFile(path);
            }
            catch (Exception resolveError) {
                throw listError;
            }
            if (item.getFile() != null) {
                return Collections.singletonList(describeFile(path, item));
            }
            throw listError;
        }
        final List<CustomFlightAssetDescriptor> descriptors = new ArrayList<>();
        int totalSeen = 0;
        int added = 0;

        for (final DriveItem item : children) {
            totalSeen++;
            if (totalSeen <= offset) {
                continue;
            }
            if (added >= limit) {
                break;
            }
            final String itemName = item.getName();
            final String normalized = (path == null || path.equals("/")) ? "" : (path.startsWith("/") ? path : "/" + path);
            final String assetPath = normalized.isEmpty() ? "/" + itemName : normalized + "/" + itemName;

            if (item.getFolder() != null) {
                descriptors.add(
                        new CustomFlightAssetDescriptor().id(item.getId()).name(itemName).path(assetPath).assetType(folderAssetType()));
            } else {
                final DiscoveredAssetDetails details = new DiscoveredAssetDetails();
                if (item.getSize() != null) {
                    details.put("file_size", item.getSize());
                }
                final DiscoveredAssetInteractionProperties interactionProperties = new DiscoveredAssetInteractionProperties();
                interactionProperties.put("file_name", assetPath);
                descriptors.add(new CustomFlightAssetDescriptor().id(item.getId()).name(itemName).path(assetPath).assetType(fileAssetType())
                        .details(details).interactionProperties(interactionProperties));
            }
            added++;
        }
        return descriptors;
    }

    /**
     * Builds a fully described file descriptor (size, MIME type, file format,
     * delimited-file properties and fields) for a single file path.
     */
    private CustomFlightAssetDescriptor describeFile(String path, DriveItem item) throws Exception
    {
        final String assetPath = path.startsWith("/") ? path : "/" + path;
        final DiscoveredAssetDetails details = new DiscoveredAssetDetails();
        if (item.getSize() != null) {
            details.put("file_size", item.getSize());
        }
        final DiscoveredAssetInteractionProperties interactionProperties = new DiscoveredAssetInteractionProperties();
        interactionProperties.put("file_name", assetPath);
        final CustomFlightAssetDescriptor asset = new CustomFlightAssetDescriptor().id(item.getId()).name(item.getName()).path(assetPath)
                .assetType(fileAssetType()).details(details).interactionProperties(interactionProperties);
        addFileDetails(asset, assetPath);
        return asset;
    }

    private DiscoveredAssetType folderAssetType()
    {
        return new DiscoveredAssetType().type("folder").dataset(false).datasetContainer(true);
    }

    private DiscoveredAssetType fileAssetType()
    {
        return new DiscoveredAssetType().type("file").dataset(true).datasetContainer(false);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public FileSourceInteraction getSourceInteraction(CustomFlightAssetDescriptor asset, Ticket ticket) throws Exception
    {
        return new SharePointSourceInteraction(this, asset, ticket);
    }

    /**
     * Uploads an {@link InputStream} to SharePoint as the file identified by
     * {@code filePath}. Uses Graph's PUT-to-path content endpoint. If the file
     * already exists it is replaced; otherwise a new file is created.
     *
     * @param filePath
     *            slash-delimited destination path
     * @param content
     *            the data to upload
     * @throws Exception
     */
    void uploadFile(String filePath, InputStream content) throws Exception
    {
        final String itemRef = pathToItemId(filePath);
        graphClient.drives().byDriveId(driveId).items().byDriveItemId(itemRef).content().put(content);
        LOGGER.info("Uploaded file '{}'", filePath);
    }

    /**
     * Deletes the files and (recursively) folders directly under {@code folderPath}
     * whose names satisfy {@code nameFilter}. Used to clean up test data without
     * touching other content of a shared folder. Does nothing if the folder does
     * not exist.
     *
     * @param folderPath
     *            slash-delimited path of the parent folder
     * @param nameFilter
     *            selects the child names to delete
     * @return the number of items deleted
     */
    int deleteChildren(String folderPath, Predicate<String> nameFilter) throws Exception
    {
        final List<DriveItem> children;
        try {
            children = listChildren(folderPath);
        }
        catch (Exception folderNotFound) {
            return 0;
        }
        int deleted = 0;
        for (final DriveItem item : children) {
            if (item.getId() != null && item.getName() != null && nameFilter.test(item.getName())) {
                graphClient.drives().byDriveId(driveId).items().byDriveItemId(item.getId()).delete();
                deleted++;
            }
        }
        return deleted;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public FileTargetInteraction getTargetInteraction(CustomFlightAssetDescriptor asset) throws Exception
    {
        return new SharePointTargetInteraction(this, asset);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Handles the {@code get_acl} and {@code get_file_metadata} actions.
     */
    @Override
    public ConnectionActionResponse performAction(String action, ConnectionActionConfiguration properties) throws Exception
    {
        if (!ACTION_GET_FILE_METADATA.equals(action) && !ACTION_GET_ACL.equals(action)) {
            throw new UnsupportedOperationException(FileMsgs.UNSUPPORTED_ACTION.format(action));
        }

        final Properties inputProperties = com.ibm.connect.sdk.util.ModelMapper.toProperties(properties);
        final String path = inputProperties.getProperty(ACTION_PATH_PROP);
        if (path == null || path.isEmpty()) {
            throw new IllegalArgumentException(FileMsgs.MISSING_PROPERTY.format(ACTION_PATH_PROP));
        }

        if (ACTION_GET_FILE_METADATA.equals(action)) {
            return performGetFileMetadata(path);
        }
        return performGetAcl(path);
    }

    /**
     * Executes the {@code get_file_metadata} action.
     */
    private ConnectionActionResponse performGetFileMetadata(String path) throws Exception
    {
        final DriveItem item = resolveFile(path);
        final ConnectionActionResponse response = new ConnectionActionResponse();
        if (item.getLastModifiedDateTime() != null) {
            response.put("last_modified", item.getLastModifiedDateTime().toInstant().toString());
        } else {
            response.put("last_modified", "");
        }
        response.put("size", item.getSize() != null ? item.getSize() : 0L);
        return response;
    }

    /**
     * Executes the {@code get_acl} action for a given SharePoint path.
     * Lists permissions on the resolved item and classifies each entry using
     * {@code grantedToV2} (a {@link SharePointIdentitySet}) as follows:
     * <ol>
     *   <li>SharePoint site groups ({@code getSiteGroup() != null}) — skipped entirely.</li>
     *   <li>Azure AD groups ({@code getGroup() != null}) — display name added to
     *       {@code allowGroups}.</li>
     *   <li>Azure AD users ({@code getSiteUser() != null} with membership login) — email
     *       extracted from {@code additionalData}; falls back to display name.</li>
     *   <li>Fallback — reads {@code grantedTo.user} and extracts email the same way.</li>
     * </ol>
     */
    private ConnectionActionResponse performGetAcl(String path)
    {
        final List<String> allowUsers = new ArrayList<>();
        final List<String> allowGroups = new ArrayList<>();

        try {
            final DriveItem item = resolveFile(path);
            final PermissionCollectionResponse permsResponse
                    = graphClient.drives().byDriveId(driveId).items().byDriveItemId(item.getId()).permissions().get();
            if (permsResponse != null && permsResponse.getValue() != null) {
                for (final Permission perm : permsResponse.getValue()) {
                    final SharePointIdentitySet v2 = perm.getGrantedToV2();

                    if (v2 != null) {
                        // 1. SharePoint site group — skip entirely.
                        if (v2.getSiteGroup() != null) {
                            continue;
                        }

                        // 2. Azure AD group — add display name to allowGroups.
                        if (v2.getGroup() != null) {
                            final String displayName = v2.getGroup().getDisplayName();
                            if (displayName != null) {
                                allowGroups.add(displayName);
                            }
                            continue;
                        }

                        // 3. Azure AD user — extract email from additionalData; fall back to display name.
                        if (v2.getSiteUser() != null) {
                            final String loginName = v2.getSiteUser().getLoginName();
                            if (loginName != null && loginName.startsWith("i:0#.f|membership|")) {
                                final String email = identityWithEmail(v2.getSiteUser());
                                if (email != null) {
                                    allowUsers.add(email);
                                }
                                continue;
                            }
                        }
                    }

                    // 4. Fallback — read grantedTo.user and extract email.
                    if (perm.getGrantedTo() != null && perm.getGrantedTo().getUser() != null) {
                        final String email = identityWithEmail(perm.getGrantedTo().getUser());
                        if (email != null) {
                            allowUsers.add(email);
                        }
                    }
                }
            }
        }
        catch (Exception e) {
            LOGGER.warn("Could not retrieve permissions for path '{}': {}", path, e.getMessage(), e);
        }

        return buildAclResponse(path, allowUsers, allowGroups);
    }

    /**
     * Extracts the email address from an {@link Identity} by reading the
     * {@code "email"} key from {@code additionalData}. Falls back to
     * {@link Identity#getDisplayName()} when email is absent.
     *
     * @param identity
     *            the identity to read; may be {@code null}
     * @return email address, display name, or {@code null} when identity is null
     */
    private static String identityWithEmail(Identity identity)
    {
        if (identity == null) {
            return null;
        }
        final Map<String, Object> extra = identity.getAdditionalData();
        if (extra != null && extra.get("email") instanceof String) {
            return (String) extra.get("email");
        }
        return identity.getDisplayName();
    }

    /**
     * Builds the standardised ACL response.
     */
    private static ConnectionActionResponse buildAclResponse(String path, List<String> allowUsers, List<String> allowGroups)
    {
        final ConnectionActionResponse response = new ConnectionActionResponse();
        response.put("path", path);

        final Map<String, Object> allow = new LinkedHashMap<>();
        allow.put("users", ImmutableList.copyOf(allowUsers));
        allow.put("groups", ImmutableList.copyOf(allowGroups));
        response.put("allow", allow);

        final Map<String, Object> deny = new LinkedHashMap<>();
        deny.put("users", ImmutableList.of());
        deny.put("groups", ImmutableList.of());
        response.put("deny", deny);

        final Map<String, Object> inheritance = new LinkedHashMap<>();
        inheritance.put("enabled", Boolean.FALSE);
        inheritance.put("parent_precedence", "parent");
        response.put("inheritance", inheritance);

        response.put("precedence", "deny");
        return response;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void commit()
    {
        // Do nothing.
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void close() throws Exception
    {
        super.close();
        graphClient = null;
        driveId = null;
    }
}
