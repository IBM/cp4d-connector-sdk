#!/bin/bash

# Deploy GenericRest Connector Script
# Reads configuration from deploy-generic-rest.properties and, in a single request,
# deploys AND registers a GenericRest connector in IBM Cloud Pak for Data
# (IBM Cloud or on-premises) by POSTing the DSL to /v2/datasource_types.

set -e  # Exit on error

# ============================================
# Configuration
# ============================================

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROPERTIES_FILE="${SCRIPT_DIR}/deploy-generic-rest.properties"
DSL_FILE_OVERRIDE=""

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

Deploys and registers a GenericRest connector in a single request.
Reads all configuration from deploy-generic-rest.properties file.

OPTIONS:
    --dsl-file <path>   DSL file to deploy (overrides 'dsl_file' property)
    --help, -h          Show this help message

REQUIRED PROPERTIES (in deploy-generic-rest.properties):
    Authentication (choose one):
      apikey            IBM Cloud API key
      OR
      username, password    On-premises CP4D credentials
    auth_uri            Authentication endpoint
    datasource_types_uri    Datasource types API endpoint
    dsl_file            Path to the connector DSL (.json) file

OPTIONAL PROPERTIES:
    ca_certificate_path Path to a CA certificate (PEM) to trust (private/self-signed CA)
    request_timeout     Request timeout in seconds (default: 120)

EXAMPLE:
    $0
    $0 --dsl-file ../my-connector.json

EOF
}

# ============================================
# Parse Command Line Arguments
# ============================================

while [ $# -gt 0 ]; do
    case "$1" in
        --help|-h)
            show_help
            exit 0
            ;;
        --dsl-file)
            if [ -z "$2" ]; then
                log_error "--dsl-file requires a value"
                exit 1
            fi
            DSL_FILE_OVERRIDE="$2"
            shift 2
            ;;
        *)
            log_error "Unknown option: $1"
            echo "Run '$0 --help' for more information."
            exit 1
            ;;
    esac
done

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
    echo "Copy deploy-generic-rest.properties.template to deploy-generic-rest.properties"
    echo "and fill in the values. Run '$0 --help' for more information."
    exit 1
fi

log "Found properties file: $PROPERTIES_FILE"

# ============================================
# Parse Properties File
# ============================================

log "Reading configuration from properties file..."

get_property() {
    local key=$1
    grep -v '^[[:space:]]*#' "$PROPERTIES_FILE" | grep "^${key}=" | head -n1 | cut -d'=' -f2- | sed 's/^[[:space:]]*//;s/[[:space:]]*$//' | tr -d '\r'
}

APIKEY=$(get_property "apikey")
USERNAME=$(get_property "username")
PASSWORD=$(get_property "password")
AUTH_URI=$(get_property "auth_uri")
DATASOURCE_TYPES_URI=$(get_property "datasource_types_uri")
DSL_FILE=$(get_property "dsl_file")
CA_CERT_PATH=$(get_property "ca_certificate_path")
REQUEST_TIMEOUT=$(get_property "request_timeout")

if [ -n "$DSL_FILE_OVERRIDE" ]; then
    DSL_FILE="$DSL_FILE_OVERRIDE"
fi

if [ -z "$REQUEST_TIMEOUT" ]; then
    REQUEST_TIMEOUT="120"
fi

# ============================================
# Validate Required Properties
# ============================================

log_step "1/3" "Validating required properties..."

VALIDATION_FAILED=false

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

for uri in "$AUTH_URI" "$DATASOURCE_TYPES_URI"; do
    if [ -n "$uri" ] && [[ "$uri" != https://* ]]; then
        log_error "Only HTTPS endpoints are allowed: $uri"
        VALIDATION_FAILED=true
    fi
done

if ! [[ "$REQUEST_TIMEOUT" =~ ^[0-9]+$ ]] || [ "$REQUEST_TIMEOUT" -eq 0 ]; then
    log_error "request_timeout must be a positive integer"
    VALIDATION_FAILED=true
fi

if [ "$VALIDATION_FAILED" = true ]; then
    echo ""
    log_error "Validation failed. Please update $PROPERTIES_FILE with required values."
    exit 1
fi

# Resolve DSL path (relative paths are resolved against the script directory)
case "$DSL_FILE" in
    /*) ;;
    *)  DSL_FILE="${SCRIPT_DIR}/${DSL_FILE}" ;;
esac

if [ ! -f "$DSL_FILE" ]; then
    log_error "DSL file not found: $DSL_FILE"
    exit 1
fi

if [ -n "$CA_CERT_PATH" ] && [ ! -f "$CA_CERT_PATH" ]; then
    log_error "CA certificate file not found: $CA_CERT_PATH"
    exit 1
fi

# Temp workspace (credentials never appear on the command line); removed on exit
WORK_DIR=$(mktemp -d)
chmod 700 "$WORK_DIR"
trap 'rm -rf "$WORK_DIR"' EXIT

# Strip optional UTF-8 BOM and verify the DSL is JSON
DSL_CLEAN="${WORK_DIR}/dsl.json"
sed '1s/^\xEF\xBB\xBF//' "$DSL_FILE" > "$DSL_CLEAN"

if command -v jq >/dev/null 2>&1; then
    if ! jq empty "$DSL_CLEAN" >/dev/null 2>&1; then
        log_error "DSL file is not valid JSON: $DSL_FILE"
        exit 1
    fi
elif ! grep -q '^[[:space:]]*{' "$DSL_CLEAN"; then
    log_error "DSL file does not look like a JSON object: $DSL_FILE"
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
echo "  Request Timeout:     ${REQUEST_TIMEOUT}s"
if [ -n "$CA_CERT_PATH" ]; then
    echo "  CA Certificate:      $CA_CERT_PATH"
fi
echo ""

# Common curl options (TLS validation always on)
CURL_OPTS=(-s --max-time "$REQUEST_TIMEOUT" --proto '=https' --tlsv1.2)
if [ -n "$CA_CERT_PATH" ]; then
    CURL_OPTS+=(--cacert "$CA_CERT_PATH")
fi

json_escape() {
    printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'
}

# ============================================
# Step 2: Get Bearer Token
# ============================================

log_step "2/3" "Obtaining Bearer Token..."

TOKEN_BODY_FILE="${WORK_DIR}/token-response.json"
TOKEN_REQ_FILE="${WORK_DIR}/token-request"

if [ -n "$APIKEY" ]; then
    log "Using API Key authentication"
    printf '%s' "$APIKEY" > "$TOKEN_REQ_FILE"
    HTTP_CODE=$(curl "${CURL_OPTS[@]}" -o "$TOKEN_BODY_FILE" -w "%{http_code}" -X POST "$AUTH_URI" \
        -H "Content-Type: application/x-www-form-urlencoded" \
        --data-urlencode "grant_type=urn:ibm:params:oauth:grant-type:apikey" \
        --data-urlencode "apikey@${TOKEN_REQ_FILE}") || HTTP_CODE="000"
else
    log "Using Username/Password authentication"
    printf '{"username":"%s","password":"%s"}' "$(json_escape "$USERNAME")" "$(json_escape "$PASSWORD")" > "$TOKEN_REQ_FILE"
    HTTP_CODE=$(curl "${CURL_OPTS[@]}" -o "$TOKEN_BODY_FILE" -w "%{http_code}" -X POST "$AUTH_URI" \
        -H "Content-Type: application/json" \
        --data-binary "@${TOKEN_REQ_FILE}") || HTTP_CODE="000"
fi

if [ "$HTTP_CODE" != "200" ]; then
    log_error "Failed to obtain bearer token (HTTP $HTTP_CODE)"
    if [ "$HTTP_CODE" = "000" ]; then
        log_error "Could not connect to $AUTH_URI (check URL, network and TLS certificate trust)"
    elif [ -n "$APIKEY" ]; then
        log_error "Please verify your API key is correct in $PROPERTIES_FILE"
    else
        log_error "Please verify your username and password are correct in $PROPERTIES_FILE"
    fi
    exit 1
fi

extract_json_string() {
    grep -o "\"$1\"[[:space:]]*:[[:space:]]*\"[^\"]*\"" "$TOKEN_BODY_FILE" | head -n1 | cut -d'"' -f4
}

BEARER_TOKEN=$(extract_json_string "access_token")
if [ -z "$BEARER_TOKEN" ]; then
    # Alternative token field name (on-premises CP4D)
    BEARER_TOKEN=$(extract_json_string "token")
fi

if [ -z "$BEARER_TOKEN" ]; then
    log_error "Failed to extract access token from response"
    exit 1
fi

log "Bearer token obtained successfully"

# ============================================
# Step 3: Deploy + Register Connector
# ============================================

log_step "3/3" "Deploying and registering connector..."

PAYLOAD_FILE="${WORK_DIR}/payload.json"
{
    printf '{"dsl_configuration": '
    cat "$DSL_CLEAN"
    printf '}'
} > "$PAYLOAD_FILE"

# Authorization header passed via file so the token is not visible in the process list
HEADER_FILE="${WORK_DIR}/headers.txt"
printf 'Authorization: Bearer %s\n' "$BEARER_TOKEN" > "$HEADER_FILE"
chmod 600 "$HEADER_FILE"

RESPONSE_FILE="${WORK_DIR}/response.json"

log "Sending request..."
log "Endpoint: $DATASOURCE_TYPES_URI"

HTTP_CODE=$(curl "${CURL_OPTS[@]}" -o "$RESPONSE_FILE" -w "%{http_code}" -X POST "$DATASOURCE_TYPES_URI" \
    -H "Accept: application/json" \
    -H "@${HEADER_FILE}" \
    -H "Content-Type: application/json" \
    --data-binary "@${PAYLOAD_FILE}") || HTTP_CODE="000"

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
    echo "Response:"
    cat "$RESPONSE_FILE"
    echo ""
    exit 0
else
    echo ""
    echo "=========================================="
    echo "Deployment and Registration Failed"
    echo "=========================================="
    log_error "Request failed (HTTP $HTTP_CODE)"
    if [ "$HTTP_CODE" = "000" ]; then
        log_error "Could not connect to $DATASOURCE_TYPES_URI (check URL, network and TLS certificate trust)"
    elif [ -s "$RESPONSE_FILE" ]; then
        echo ""
        echo "Response:"
        cat "$RESPONSE_FILE"
        echo ""
    fi
    exit 1
fi

# Made with Bob
