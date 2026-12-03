#!/bin/bash

# Deploy GenericRest Connector Script
# Reads configuration from PROPERTIES_FILE and deploys + registers a GenericRest connector
# with IBM Cloud Data Platform / Cloud Pak for Data in a single REST API request

set -e  # Exit on error

# ============================================
# Configuration
# ============================================

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
PROPERTIES_FILE="${SCRIPT_DIR}/deploy-generic-rest.properties"

# ============================================
# Helper Functions
# ============================================

log() {
    echo "$1"
}

log_error() {
    echo "ERROR: $1" >&2
}

log_step() {
    echo ""
    echo "[$1] $2"
}

show_help() {
    cat << EOF
Usage: $0 [OPTIONS]

Deploys and registers a GenericRest connector with IBM Cloud Data Platform
or on-premises Cloud Pak for Data in a single request.
Reads all configuration from deploy-generic-rest.properties file.

OPTIONS:
    --help, -h          Show this help message

REQUIRED PROPERTIES (in deploy-generic-rest.properties):
    apikey              IBM Cloud API key (OR username + password for on-premises)
    auth_uri            Authentication endpoint
    datasource_types_uri    Datasource types API endpoint
    dsl_file            Path to the DSL .json file (relative paths are resolved
                        against the repository root)

OPTIONAL PROPERTIES:
    ca_certificate_path     Path to a CA certificate (PEM) to trust (private/self-signed CA)

EXAMPLE:
    $0

EOF
}

# ============================================
# Parse Command Line Arguments
# ============================================

if [[ "$1" == "--help" ]] || [[ "$1" == "-h" ]]; then
    show_help
    exit 0
fi

# ============================================
# Check Properties File Exists
# ============================================

echo ""
echo "=========================================="
echo "GenericRest Connector Deployment Script"
echo "=========================================="
echo ""

if [ ! -f "$PROPERTIES_FILE" ]; then
    log_error "Properties file not found: $PROPERTIES_FILE"
    echo ""
    echo "Please create $PROPERTIES_FILE with required configuration."
    echo "Run '$0 --help' for more information."
    exit 1
fi

log "Found properties file: $PROPERTIES_FILE"

# ============================================
# Parse Properties File
# ============================================

log "Reading configuration from properties file..."

# Function to read property value
get_property() {
    local key=$1
    local value=$(grep -v '^[[:space:]]*#' "$PROPERTIES_FILE" | grep "^${key}=" | cut -d'=' -f2- | sed 's/^[[:space:]]*//;s/[[:space:]]*$//' | tr -d '\r')
    echo "$value"
}

# Read all properties
APIKEY=$(get_property "apikey")
USERNAME=$(get_property "username")
PASSWORD=$(get_property "password")
AUTH_URI=$(get_property "auth_uri")
DATASOURCE_TYPES_URI=$(get_property "datasource_types_uri")
DSL_FILE=$(get_property "dsl_file")
CA_CERT_PATH=$(get_property "ca_certificate_path")

# ============================================
# Validate Required Properties
# ============================================

log_step "1/3" "Validating required properties..."

VALIDATION_FAILED=false

# Check that either apikey OR username+password is provided
if [ -z "$APIKEY" ] && { [ -z "$USERNAME" ] || [ -z "$PASSWORD" ]; }; then
    log_error "Missing authentication credentials"
    log_error "Provide either 'apikey' OR both 'username' and 'password'"
    VALIDATION_FAILED=true
fi

if [ -n "$APIKEY" ] && { [ -n "$USERNAME" ] || [ -n "$PASSWORD" ]; }; then
    log_error "Conflicting authentication methods"
    log_error "Provide either 'apikey' OR 'username'+'password', not both"
    VALIDATION_FAILED=true
fi

if [ -z "$AUTH_URI" ]; then
    log_error "Missing required property: auth_uri"
    VALIDATION_FAILED=true
fi

if [ -z "$DATASOURCE_TYPES_URI" ]; then
    log_error "Missing required property: datasource_types_uri"
    VALIDATION_FAILED=true
fi

if [ -z "$DSL_FILE" ]; then
    log_error "Missing required property: dsl_file"
    VALIDATION_FAILED=true
fi

if [ "$VALIDATION_FAILED" = true ]; then
    echo ""
    log_error "Validation failed. Please update $PROPERTIES_FILE with required values."
    echo ""
    echo "Required properties:"
    echo "  Authentication (choose one):"
    echo "    - apikey=<your-ibm-cloud-api-key>  (for IBM Cloud)"
    echo "    OR"
    echo "    - username=<your-username>  (for on-premises CP4D)"
    echo "    - password=<your-password>  (for on-premises CP4D)"
    echo "  DSL:"
    echo "    - dsl_file=<path-to-dsl.json>"
    exit 1
fi

# Resolve DSL path (relative paths are resolved against the repository root)
case "$DSL_FILE" in
    /*) ;;
    *)  DSL_FILE="${REPO_ROOT}/${DSL_FILE}" ;;
esac

if [ ! -f "$DSL_FILE" ]; then
    log_error "DSL file not found: $DSL_FILE"
    exit 1
fi

if [ -n "$CA_CERT_PATH" ] && [ ! -f "$CA_CERT_PATH" ]; then
    log_error "CA certificate file not found: $CA_CERT_PATH"
    exit 1
fi

log "All required properties are present"

# ============================================
# Display Configuration
# ============================================

echo ""
log "Configuration:"
echo "  Auth Method:         $([ -n "$APIKEY" ] && echo "API Key" || echo "Username/Password")"
echo "  Auth URI:            $AUTH_URI"
echo "  Datasource API:      $DATASOURCE_TYPES_URI"
echo "  DSL File:            $DSL_FILE"
if [ -n "$CA_CERT_PATH" ]; then
    echo "  CA Certificate:      $CA_CERT_PATH"
fi
echo ""

# TLS certificate validation is always enabled; optionally trust a private CA
CURL_TLS_OPTS=()
if [ -n "$CA_CERT_PATH" ]; then
    CURL_TLS_OPTS+=(--cacert "$CA_CERT_PATH")
fi

# ============================================
# Step 1: Get Bearer Token
# ============================================

log_step "2/3" "Obtaining Bearer Token..."

# Build authentication request based on method
if [ -n "$APIKEY" ]; then
    log "Using API Key authentication"
    TOKEN_RESPONSE=$(curl "${CURL_TLS_OPTS[@]}" -s -w "\n%{http_code}" -X POST "$AUTH_URI" \
        -H "Content-Type: application/x-www-form-urlencoded" \
        -d "grant_type=urn:ibm:params:oauth:grant-type:apikey" \
        -d "apikey=$APIKEY") || true
else
    log "Using Username/Password authentication"
    # Create JSON payload for username/password
    JSON_PAYLOAD=$(cat <<EOF
{"username":"$USERNAME","password":"$PASSWORD"}
EOF
)
    TOKEN_RESPONSE=$(curl "${CURL_TLS_OPTS[@]}" -s -w "\n%{http_code}" -X POST "$AUTH_URI" \
        -H "Content-Type: application/json" \
        -d "$JSON_PAYLOAD") || true
fi

HTTP_CODE=$(echo "$TOKEN_RESPONSE" | tail -n1)
TOKEN_BODY=$(echo "$TOKEN_RESPONSE" | sed '$d')

if [ "$HTTP_CODE" != "200" ]; then
    log_error "Failed to obtain bearer token (HTTP ${HTTP_CODE:-000})"
    echo ""
    if [ -z "$HTTP_CODE" ] || [ "$HTTP_CODE" = "000" ]; then
        log_error "Could not connect to $AUTH_URI"
        log_error "If the server uses a private/self-signed CA, set 'ca_certificate_path' in $PROPERTIES_FILE"
    elif [ -n "$APIKEY" ]; then
        log_error "Please verify your API key is correct in $PROPERTIES_FILE"
    else
        log_error "Please verify your username and password are correct in $PROPERTIES_FILE"
    fi
    exit 1
fi

BEARER_TOKEN=$(echo "$TOKEN_BODY" | grep -o '"access_token":"[^"]*"' | cut -d'"' -f4)
if [ -z "$BEARER_TOKEN" ] || [ "$BEARER_TOKEN" = "null" ]; then
    # Try alternative token field name (for on-premises CP4D)
    BEARER_TOKEN=$(echo "$TOKEN_BODY" | grep -o '"token":"[^"]*"' | cut -d'"' -f4)
fi

if [ -z "$BEARER_TOKEN" ] || [ "$BEARER_TOKEN" = "null" ]; then
    log_error "Failed to extract access token from response"
    log_error "The authentication response did not contain a valid token"
    exit 1
fi

log "Bearer token obtained successfully"

# ============================================
# Step 2: Build Deployment Payload
# ============================================

log_step "3/3" "Deploying and registering connector..."

# The DSL is embedded as-is under "dsl_configuration"
DSL_CONTENT=$(sed '1s/^\xEF\xBB\xBF//' "$DSL_FILE")
PAYLOAD=$(printf '{"dsl_configuration": %s}' "$DSL_CONTENT")

log "Sending deployment request..."
log "Endpoint: $DATASOURCE_TYPES_URI"

REGISTER_RESPONSE=$(curl "${CURL_TLS_OPTS[@]}" -s -w "\n%{http_code}" -X POST "$DATASOURCE_TYPES_URI" \
    -H "Accept: application/json" \
    -H "Authorization: Bearer $BEARER_TOKEN" \
    -H "Content-Type: application/json" \
    -d "$PAYLOAD") || true

HTTP_CODE=$(echo "$REGISTER_RESPONSE" | tail -n1)
RESPONSE_BODY=$(echo "$REGISTER_RESPONSE" | sed '$d')

# ============================================
# Handle Response
# ============================================

if [ "$HTTP_CODE" = "200" ] || [ "$HTTP_CODE" = "201" ]; then
    echo ""
    echo "=========================================="
    echo "Deployment and Registration Successful!"
    echo "=========================================="
    log "Connector deployed and registered successfully (HTTP $HTTP_CODE)"
    echo ""
    echo "=========================================="
    exit 0
else
    echo ""
    echo "=========================================="
    echo "Deployment and Registration Failed"
    echo "=========================================="
    log_error "Deployment failed (HTTP ${HTTP_CODE:-000})"
    echo ""
    echo "Response:"
    echo "$RESPONSE_BODY"
    exit 1
fi

# Made with Bob
