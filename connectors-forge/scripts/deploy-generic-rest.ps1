param(
    [string]$PropertiesFile = (Join-Path $PSScriptRoot "deploy-generic-rest.properties"),
    [string]$DslFile,
    [switch]$Help
)

$ErrorActionPreference = "Stop"

# ============================================
# Help
# ============================================

if ($Help) {
    Write-Host @"
Usage: deploy-generic-rest.ps1 [-PropertiesFile <path>] [-DslFile <path>]

Deploys AND registers a GenericRest connector in IBM Cloud Pak for Data
(IBM Cloud or on-premises) with a single POST of the DSL to /v2/datasource_types.

Parameters:
  -PropertiesFile   Properties file (default: deploy-generic-rest.properties next to the script)
  -DslFile          DSL file to deploy (overrides 'dsl_file' property)

Required properties (in properties file):
  Authentication (choose one):
    - apikey (for IBM Cloud)
    OR
    - username AND password (for on-premises CP4D)

  auth_uri
  datasource_types_uri
  dsl_file

Optional:
  ca_certificate_path   CA certificate (PEM) to trust (private/self-signed CA)
  request_timeout       Request timeout in seconds (default: 120)
"@
    exit 0
}

# ============================================
# Main
# ============================================

Write-Host ""
Write-Host "=========================================="
Write-Host "GenericRest Connector Deployment Script"
Write-Host "=========================================="
Write-Host ""

if (-not (Test-Path $PropertiesFile)) {
    throw "Properties file not found: $PropertiesFile (copy deploy-generic-rest.properties.template and fill in the values)"
}

Write-Host "Found properties file: $PropertiesFile"

# ============================================
# Read properties
# ============================================

Write-Host "Reading configuration..."

$props = @{}

Get-Content $PropertiesFile | ForEach-Object {
    if ($_ -match "^\s*([^#][^=]*)=(.*)$") {
        $props[$matches[1].Trim()] = $matches[2].Trim()
    }
}

$APIKEY = $props["apikey"]
$USERNAME = $props["username"]
$PASSWORD = $props["password"]
$AUTH_URI = $props["auth_uri"]
$DATASOURCE_TYPES_URI = $props["datasource_types_uri"]
$DSL_FILE = $props["dsl_file"]
$CA_CERT_PATH = $props["ca_certificate_path"]
$REQUEST_TIMEOUT = $props["request_timeout"]

if ($DslFile) {
    $DSL_FILE = $DslFile
}

if (-not $REQUEST_TIMEOUT) {
    $REQUEST_TIMEOUT = "120"
}

# ============================================
# Validate
# ============================================

Write-Host ""
Write-Host "[1/3] Validating required properties..."

if (-not $APIKEY -and (-not $USERNAME -or -not $PASSWORD)) {
    Write-Host "ERROR: Missing authentication credentials"
    Write-Host "Provide either 'apikey' OR both 'username' and 'password'"
    throw "Authentication validation failed"
}

if ($APIKEY -and ($USERNAME -or $PASSWORD)) {
    Write-Host "ERROR: Conflicting authentication methods"
    Write-Host "Provide either 'apikey' OR 'username'+'password', not both"
    throw "Authentication validation failed"
}

$missing = @()
if (-not $AUTH_URI) { $missing += "auth_uri" }
if (-not $DATASOURCE_TYPES_URI) { $missing += "datasource_types_uri" }
if (-not $DSL_FILE) { $missing += "dsl_file" }

if ($missing.Count -gt 0) {
    throw "Missing required properties: $($missing -join ', ')"
}

foreach ($uri in @($AUTH_URI, $DATASOURCE_TYPES_URI)) {
    if ($uri -notmatch "^https://") {
        throw "Only HTTPS endpoints are allowed: $uri"
    }
}

$timeoutSeconds = 0
if (-not [int]::TryParse($REQUEST_TIMEOUT, [ref]$timeoutSeconds) -or $timeoutSeconds -le 0) {
    throw "request_timeout must be a positive integer"
}

# Relative DSL path is resolved against the script directory
if (-not [System.IO.Path]::IsPathRooted($DSL_FILE)) {
    $DSL_FILE = Join-Path $PSScriptRoot $DSL_FILE
}

if (-not (Test-Path $DSL_FILE)) {
    throw "DSL file not found: $DSL_FILE"
}

if ($CA_CERT_PATH -and -not (Test-Path $CA_CERT_PATH)) {
    throw "CA certificate file not found: $CA_CERT_PATH"
}

$DSL_JSON = Get-Content $DSL_FILE -Raw -Encoding UTF8
try {
    $null = $DSL_JSON | ConvertFrom-Json
} catch {
    throw "DSL file is not valid JSON: $DSL_FILE"
}

Write-Host "All required properties are present"

# ============================================
# Display config
# ============================================

Write-Host ""
Write-Host "Configuration:"
$authMethod = if ($APIKEY) { "API Key" } else { "Username/Password" }
Write-Host "  Auth Method:         $authMethod"
Write-Host "  Auth URI:            $AUTH_URI"
Write-Host "  Datasource API:      $DATASOURCE_TYPES_URI"
Write-Host "  DSL File:            $DSL_FILE"
Write-Host "  Request Timeout:     ${timeoutSeconds}s"
if ($CA_CERT_PATH) {
    Write-Host "  CA Certificate:      $CA_CERT_PATH"
}

# ============================================
# HTTP client (TLS validation always enabled)
# ============================================

Add-Type -AssemblyName System.Net.Http
[System.Net.ServicePointManager]::SecurityProtocol = [System.Net.SecurityProtocolType]::Tls12

if ($CA_CERT_PATH) {
    # Trust a private CA in addition to normal validation: the chain must build
    # successfully and terminate at the supplied CA certificate.
    if (-not ("GenericRestCaValidator" -as [type])) {
        Add-Type -ReferencedAssemblies System.Net.Http -TypeDefinition @"
using System.Net.Http;
using System.Net.Security;
using System.Security.Cryptography.X509Certificates;
public static class GenericRestCaValidator {
    public static X509Certificate2 Ca;
    public static bool Validate(HttpRequestMessage request, X509Certificate2 cert, X509Chain chain, SslPolicyErrors errors) {
        if (errors == SslPolicyErrors.None) { return true; }
        if (cert == null || Ca == null) { return false; }
        if ((errors & ~SslPolicyErrors.RemoteCertificateChainErrors) != 0) { return false; }
        using (var custom = new X509Chain()) {
            custom.ChainPolicy.RevocationMode = X509RevocationMode.NoCheck;
            custom.ChainPolicy.VerificationFlags = X509VerificationFlags.AllowUnknownCertificateAuthority;
            custom.ChainPolicy.ExtraStore.Add(Ca);
            if (!custom.Build(cert)) { return false; }
            var root = custom.ChainElements[custom.ChainElements.Count - 1].Certificate;
            return root.Thumbprint == Ca.Thumbprint;
        }
    }
}
"@
    }
    [GenericRestCaValidator]::Ca = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2((Resolve-Path $CA_CERT_PATH).Path)
}

$handler = New-Object System.Net.Http.HttpClientHandler
if ($CA_CERT_PATH) {
    $callbackType = [Func[System.Net.Http.HttpRequestMessage, System.Security.Cryptography.X509Certificates.X509Certificate2, System.Security.Cryptography.X509Certificates.X509Chain, System.Net.Security.SslPolicyErrors, bool]]
    $handler.ServerCertificateCustomValidationCallback = [System.Delegate]::CreateDelegate($callbackType, [GenericRestCaValidator].GetMethod("Validate"))
}
$client = New-Object System.Net.Http.HttpClient($handler)
$client.Timeout = [TimeSpan]::FromSeconds($timeoutSeconds)

function Send-Post {
    param(
        [string]$Uri,
        [System.Net.Http.HttpContent]$Content,
        [string]$BearerToken
    )

    $request = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Post, $Uri)
    $request.Content = $Content
    [void]$request.Headers.TryAddWithoutValidation("Accept", "application/json")
    if ($BearerToken) {
        [void]$request.Headers.TryAddWithoutValidation("Authorization", "Bearer $BearerToken")
    }

    try {
        $response = $client.SendAsync($request).GetAwaiter().GetResult()
        $body = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        return [pscustomobject]@{ Status = [int]$response.StatusCode; Body = $body }
    } catch {
        Write-Host "ERROR: Could not connect to $Uri (check URL, network and TLS certificate trust)"
        throw
    }
}

try {

    # ============================================
    # Get Bearer Token
    # ============================================

    Write-Host ""
    Write-Host "[2/3] Obtaining Bearer Token..."

    if ($APIKEY) {
        Write-Host "Using API Key authentication"
        $form = New-Object 'System.Collections.Generic.Dictionary[string,string]'
        $form.Add("grant_type", "urn:ibm:params:oauth:grant-type:apikey")
        $form.Add("apikey", $APIKEY)
        $tokenContent = New-Object System.Net.Http.FormUrlEncodedContent($form)
    } else {
        Write-Host "Using Username/Password authentication"
        $tokenJson = @{ username = $USERNAME; password = $PASSWORD } | ConvertTo-Json -Compress
        $tokenContent = New-Object System.Net.Http.StringContent($tokenJson, [System.Text.Encoding]::UTF8, "application/json")
    }

    $tokenResult = Send-Post -Uri $AUTH_URI -Content $tokenContent

    if ($tokenResult.Status -ne 200) {
        Write-Host "ERROR: Failed to obtain bearer token (HTTP $($tokenResult.Status))"
        if ($APIKEY) {
            Write-Host "Please verify your API key is correct"
        } else {
            Write-Host "Please verify your username and password are correct"
        }
        throw "Authentication failed"
    }

    $tokenResponse = $tokenResult.Body | ConvertFrom-Json

    # Different field names for Cloud vs on-premises
    $BEARER_TOKEN = $tokenResponse.access_token
    if (-not $BEARER_TOKEN) {
        $BEARER_TOKEN = $tokenResponse.token
    }

    if (-not $BEARER_TOKEN) {
        throw "Failed to extract access token from response"
    }

    Write-Host "Bearer token obtained successfully"

    # ============================================
    # Deploy + Register connector
    # ============================================

    Write-Host ""
    Write-Host "[3/3] Deploying and registering connector..."

    # The DSL is embedded as-is (no re-serialization)
    $payload = '{"dsl_configuration": ' + $DSL_JSON + '}'
    $payloadContent = New-Object System.Net.Http.StringContent($payload, (New-Object System.Text.UTF8Encoding($false)), "application/json")

    Write-Host "Sending request..."
    Write-Host "Endpoint: $DATASOURCE_TYPES_URI"

    $result = Send-Post -Uri $DATASOURCE_TYPES_URI -Content $payloadContent -BearerToken $BEARER_TOKEN

    if ($result.Status -in 200, 201) {
        Write-Host ""
        Write-Host "=========================================="
        Write-Host "Deployment and Registration Successful!"
        Write-Host "=========================================="
        Write-Host "HTTP $($result.Status)"
        if ($result.Body) {
            Write-Host ""
            Write-Host "Response:"
            Write-Host $result.Body
        }
    }
    else {
        Write-Host ""
        Write-Host "=========================================="
        Write-Host "Deployment and Registration Failed"
        Write-Host "=========================================="
        if ($result.Body) {
            Write-Host "Response:"
            Write-Host $result.Body
        }
        throw "Request failed (HTTP $($result.Status))"
    }

} finally {
    $client.Dispose()
}
