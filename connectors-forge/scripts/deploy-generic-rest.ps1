param(
    [string]$PropertiesFile = (Join-Path $PSScriptRoot "deploy-generic-rest.properties"),
    [switch]$Help
)

# ============================================
# Help
# ============================================

if ($Help) {
    Write-Host @"
Usage: deploy-generic-rest.ps1

Deploys and registers a GenericRest connector with IBM Cloud Data Platform or
on-premises CP4D in a single request.

Required properties (in properties file):
  Authentication (choose one):
    - apikey (for IBM Cloud)
    OR
    - username AND password (for on-premises CP4D)

  auth_uri
  datasource_types_uri
  dsl_file   (relative paths are resolved against the repository root)

Optional:
  ca_certificate_path   (CA certificate in PEM format to trust, for private/self-signed CA)
"@
    exit 0
}

# ============================================
# Main
# ============================================

$REPO_ROOT = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent

Write-Host ""
Write-Host "=========================================="
Write-Host "GenericRest Connector Deployment Script"
Write-Host "=========================================="
Write-Host ""

if (-not (Test-Path $PropertiesFile)) {
    throw "Properties file not found: $PropertiesFile"
}

Write-Host "Found properties file: $PropertiesFile"

# ============================================
# Read properties
# ============================================

Write-Host "Reading configuration..."

$props = @{}

Get-Content $PropertiesFile | ForEach-Object {
    if ($_ -match "^\s*([^#][^=]*)=(.*)$") {
        $key = $matches[1].Trim()
        $value = $matches[2].Trim()
        $props[$key] = $value
    }
}

$APIKEY = $props["apikey"]
$USERNAME = $props["username"]
$PASSWORD = $props["password"]
$AUTH_URI = $props["auth_uri"]
$DATASOURCE_TYPES_URI = $props["datasource_types_uri"]
$DSL_FILE = $props["dsl_file"]
$CA_CERT_PATH = $props["ca_certificate_path"]

# ============================================
# Validate
# ============================================

Write-Host ""
Write-Host "[1/3] Validating required properties..."

$missing = @()

# Check authentication credentials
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

# Check other required properties
foreach ($key in @("auth_uri","datasource_types_uri","dsl_file")) {
    if (-not $props[$key]) {
        $missing += $key
    }
}

if ($missing.Count -gt 0) {
    throw "Missing required properties: $($missing -join ', ')"
}

# Resolve DSL path (relative paths are resolved against the repository root)
if (-not [System.IO.Path]::IsPathRooted($DSL_FILE)) {
    $DSL_FILE = Join-Path $REPO_ROOT $DSL_FILE
}

if (-not (Test-Path $DSL_FILE)) {
    throw "DSL file not found: $DSL_FILE"
}

if ($CA_CERT_PATH -and -not (Test-Path $CA_CERT_PATH)) {
    throw "CA certificate file not found: $CA_CERT_PATH"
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

if ($CA_CERT_PATH) {
    Write-Host "  CA Certificate:      $CA_CERT_PATH"
}

# ============================================
# Configure TLS (certificate validation is always enabled)
# ============================================

[System.Net.ServicePointManager]::SecurityProtocol = [System.Net.SecurityProtocolType]::Tls12

if ($CA_CERT_PATH) {
    # Trust a private CA: the server chain must build and end at the supplied CA certificate
    if (-not ("GenericRestCaValidator" -as [type])) {
        Add-Type -TypeDefinition @"
using System.Net.Security;
using System.Security.Cryptography.X509Certificates;
public static class GenericRestCaValidator {
    public static X509Certificate2 Ca;
    public static RemoteCertificateValidationCallback Callback = Validate;
    public static bool Validate(object sender, X509Certificate cert, X509Chain chain, SslPolicyErrors errors) {
        if (errors == SslPolicyErrors.None) { return true; }
        if (cert == null || Ca == null) { return false; }
        if ((errors & ~SslPolicyErrors.RemoteCertificateChainErrors) != 0) { return false; }
        using (var custom = new X509Chain()) {
            custom.ChainPolicy.RevocationMode = X509RevocationMode.NoCheck;
            custom.ChainPolicy.VerificationFlags = X509VerificationFlags.AllowUnknownCertificateAuthority;
            custom.ChainPolicy.ExtraStore.Add(Ca);
            if (!custom.Build(new X509Certificate2(cert))) { return false; }
            var root = custom.ChainElements[custom.ChainElements.Count - 1].Certificate;
            return root.Thumbprint == Ca.Thumbprint;
        }
    }
}
"@
    }
    [GenericRestCaValidator]::Ca = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2((Resolve-Path $CA_CERT_PATH).Path)
    [System.Net.ServicePointManager]::ServerCertificateValidationCallback = [GenericRestCaValidator]::Callback
}

# ============================================
# Get Bearer Token
# ============================================

Write-Host ""
Write-Host "[2/3] Obtaining Bearer Token..."

# Build authentication request based on method
if ($APIKEY) {
    Write-Host "Using API Key authentication"
    $tokenBody = @{
        grant_type = "urn:ibm:params:oauth:grant-type:apikey"
        apikey     = $APIKEY
    }
    $contentType = "application/x-www-form-urlencoded"
} else {
    Write-Host "Using Username/Password authentication"
    $tokenBody = @{
        username = $USERNAME
        password = $PASSWORD
    } | ConvertTo-Json
    $contentType = "application/json"
}

try {
    $tokenResponse = Invoke-RestMethod `
        -Method Post `
        -Uri $AUTH_URI `
        -ContentType $contentType `
        -Body $tokenBody
} catch {
    Write-Host "ERROR: Failed to obtain bearer token"
    if (-not $_.Exception.Response) {
        Write-Host "Could not connect to $AUTH_URI"
        Write-Host "If the server uses a private/self-signed CA, set 'ca_certificate_path' in the properties file"
    } elseif ($APIKEY) {
        Write-Host "Please verify your API key is correct"
    } else {
        Write-Host "Please verify your username and password are correct"
    }
    throw $_
}

# Try to extract token (different field names for Cloud vs on-premises)
$BEARER_TOKEN = $tokenResponse.access_token
if (-not $BEARER_TOKEN) {
    $BEARER_TOKEN = $tokenResponse.token
}

if (-not $BEARER_TOKEN) {
    throw "Failed to extract access token from response"
}

Write-Host "Bearer token obtained"

# ============================================
# Deploy and register connector
# ============================================

Write-Host ""
Write-Host "[3/3] Deploying and registering connector..."

# The DSL is embedded as-is under "dsl_configuration"
$dslContent = Get-Content $DSL_FILE -Raw -Encoding UTF8
$payload = '{"dsl_configuration": ' + $dslContent + '}'

Write-Host "Sending deployment request..."
Write-Host "Endpoint: $DATASOURCE_TYPES_URI"

try {
    $response = Invoke-WebRequest `
        -Method Post `
        -Uri $DATASOURCE_TYPES_URI `
        -Headers @{
            Authorization = "Bearer $BEARER_TOKEN"
            Accept        = "application/json"
        } `
        -ContentType "application/json" `
        -Body ([System.Text.Encoding]::UTF8.GetBytes($payload)) `
        -UseBasicParsing

    $status = $response.StatusCode
} catch {
    if ($_.Exception.Response) {
        $status = $_.Exception.Response.StatusCode.value__
        # PowerShell 5.1 exposes the error body via ErrorDetails; fall back to the response stream
        $errorBody = $_.ErrorDetails.Message
        if (-not $errorBody) {
            try {
                $stream = $_.Exception.Response.GetResponseStream()
                if ($stream.CanSeek) { $stream.Position = 0 }
                $errorBody = (New-Object System.IO.StreamReader($stream)).ReadToEnd()
            } catch {
                $errorBody = ""
            }
        }
        Write-Host "Response:"
        Write-Host $errorBody
    } else {
        throw $_
    }
}

if ($status -in 200,201) {
    Write-Host ""
    Write-Host "=========================================="
    Write-Host "Deployment and Registration Successful!"
    Write-Host "=========================================="
    Write-Host "HTTP $status"
}
else {
    throw "Deployment failed (HTTP $status)"
}
