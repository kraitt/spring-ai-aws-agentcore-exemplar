#!/bin/bash
set -euo pipefail

# Gateway Tools Script
# Lists the MCP tools every AgentCore Gateway publishes, by asking the gateways themselves: one
# MCP tools/list call per gateway, signed in as the test customer ./scripts/setup-users.sh pinned
# in the harvested configuration.
#
# The names printed are the ones an agent is handed -- <target>___<tool> -- after the gateway has
# applied its policy engine, rather than the definitions the targets were deployed with. The agent
# then shows them to its model with underscores for hyphens, which Amazon Nova cannot call.
#
# It needs no AWS credentials and no AWS CLI. The gateways authorize a Cognito access token, and
# Cognito's password sign-in is an unsigned call, so curl and jq are all it uses. The password is
# piped from the configuration file to curl, never placed on a command line, and neither it nor
# the token is printed.

# Color codes for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
DIM='\033[2m'
NC='\033[0m' # No Color

# Where the setup mode writes the configuration, and so where this looks for it unless told
# otherwise.
DEFAULT_TEST_CONFIG="scripts/test-config.json"

usage() {
    echo "Usage: ./scripts/list-gateway-tools.sh [--gateway NAME]... [--json] [--test-config PATH]"
    echo ""
    echo "Lists the MCP tools each deployed AgentCore Gateway publishes, by calling tools/list on"
    echo "it as the test customer. Read-only, and it invokes no tool."
    echo ""
    echo "Options:"
    echo "  --gateway NAME       Only this gateway; repeatable. NAME is the label printed for it"
    echo "                       (order_mgmt, personalization, product_recommendation_organic,"
    echo "                       product_recommendation_sponsored, troubleshooting) or its id."
    echo "                       Default: every gateway the configuration records."
    echo "  --json               Print the full tool definitions, input schemas included, as JSON"
    echo "                       on stdout. Progress and errors go to stderr."
    echo "  --test-config PATH   Harvested configuration to read the gateways and test user from"
    echo "                       (default: $DEFAULT_TEST_CONFIG, written by ./scripts/setup-users.sh)"
    echo "  -h, --help           Show this help"
    echo ""
    echo "Needs curl and jq. No AWS credentials: the gateways take a Cognito access token, and"
    echo "signing in for one is an unsigned call. The region is the one the configuration records."
    echo ""
    echo "Examples:"
    echo "  ./scripts/list-gateway-tools.sh                              # every gateway"
    echo "  ./scripts/list-gateway-tools.sh --gateway troubleshooting    # just one"
    echo "  ./scripts/list-gateway-tools.sh --json | jq '.gateways[].tools[].name'"
}

# Arguments
SELECTED=()
TEST_CONFIG=""
FORMAT="text"

# Stops with a usage error when an option that takes a value is the last argument.
require_value() {
    if [ "$2" -lt 2 ]; then
        echo -e "${RED}$1 needs a value.${NC}" >&2
        echo "" >&2
        usage >&2
        exit 1
    fi
}

while [ $# -gt 0 ]; do
    case "$1" in
        --gateway)
            require_value "$1" $#
            SELECTED+=("$2")
            shift 2
            ;;
        --json)
            FORMAT="json"
            shift
            ;;
        --test-config)
            require_value "$1" $#
            TEST_CONFIG="$2"
            shift 2
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo -e "${RED}Unknown argument: $1${NC}" >&2
            echo "" >&2
            usage >&2
            exit 1
            ;;
    esac
done

# The configuration is named by a path relative to the repository root, so run from there
# whatever directory the caller invoked this from. A path given on the command line is resolved
# first, so it stays relative to the caller's working directory.
if [ -n "$TEST_CONFIG" ] && [ -f "$TEST_CONFIG" ]; then
    TEST_CONFIG="$(cd "$(dirname "$TEST_CONFIG")" && pwd)/$(basename "$TEST_CONFIG")"
fi
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

if [ -z "$TEST_CONFIG" ]; then
    TEST_CONFIG="$DEFAULT_TEST_CONFIG"
fi

for TOOL in curl jq; do
    if ! command -v "$TOOL" >/dev/null 2>&1; then
        echo -e "${RED}Error: $TOOL was not found on PATH.${NC}" >&2
        exit 1
    fi
done

if [ ! -f "$TEST_CONFIG" ]; then
    echo -e "${RED}Error: the harvested configuration was not found.${NC}" >&2
    echo "" >&2
    echo "No configuration at:" >&2
    echo "  $TEST_CONFIG" >&2
    echo "" >&2
    echo "Harvest it from the deployed stacks first:" >&2
    echo -e "  ${YELLOW}./scripts/setup-users.sh --config-only${NC}" >&2
    exit 1
fi

# Every field this needs, named individually when missing, so a stale configuration says which
# part of it is stale. The password is checked for presence here and read nowhere else but the
# sign-in request.
MISSING=$(jq -r '
    [ (if (.aws_region // "") == "" then "aws_region" else empty end),
      (if (.cognito_client_id // "") == "" then "cognito_client_id" else empty end),
      (if (.test_user.username // "") == "" then "test_user.username" else empty end),
      (if (.test_user.password // "") == "" then "test_user.password" else empty end),
      (if ([to_entries[] | select((.key | endswith("_gateway_id")) and (.value // "") != "")]
           | length) == 0 then "*_gateway_id" else empty end)
    ] | join(", ")' "$TEST_CONFIG")

if [ -n "$MISSING" ]; then
    echo -e "${RED}Error: the configuration is missing: $MISSING${NC}" >&2
    echo "" >&2
    echo "Regenerate it from the deployed stacks:" >&2
    echo -e "  ${YELLOW}./scripts/setup-users.sh --config-only${NC}" >&2
    exit 1
fi

REGION=$(jq -r '.aws_region' "$TEST_CONFIG")
USERNAME=$(jq -r '.test_user.username' "$TEST_CONFIG")

# The gateways, as parallel arrays of label and id. The label is the configuration key without
# its _gateway_id suffix. Read with a loop rather than mapfile, which macOS's bash 3.2 lacks.
LABELS=()
IDS=()
while IFS=$'\t' read -r LABEL ID; do
    LABELS+=("$LABEL")
    IDS+=("$ID")
done < <(jq -r '
    to_entries[]
    | select((.key | endswith("_gateway_id")) and (.value // "") != "")
    | "\(.key | sub("_gateway_id$"; ""))\t\(.value)"' "$TEST_CONFIG")

# Narrow to the gateways named, refusing a name that matches none of them rather than quietly
# listing nothing.
if [ ${#SELECTED[@]} -gt 0 ]; then
    KEPT_LABELS=()
    KEPT_IDS=()
    for NAME in "${SELECTED[@]}"; do
        FOUND=""
        for INDEX in "${!LABELS[@]}"; do
            if [ "$NAME" = "${LABELS[$INDEX]}" ] || [ "$NAME" = "${IDS[$INDEX]}" ]; then
                KEPT_LABELS+=("${LABELS[$INDEX]}")
                KEPT_IDS+=("${IDS[$INDEX]}")
                FOUND="yes"
            fi
        done
        if [ -z "$FOUND" ]; then
            echo -e "${RED}Error: no gateway is called '$NAME'.${NC}" >&2
            echo "" >&2
            echo "The configuration records:" >&2
            for INDEX in "${!LABELS[@]}"; do
                echo "  ${LABELS[$INDEX]}  (${IDS[$INDEX]})" >&2
            done
            exit 1
        fi
    done
    LABELS=("${KEPT_LABELS[@]}")
    IDS=("${KEPT_IDS[@]}")
fi

# Everything but the tool listing itself goes to stderr in JSON mode, so stdout stays parseable.
if [ "$FORMAT" = "json" ]; then
    exec 3>&2
else
    exec 3>&1
fi

echo -e "${BLUE}Listing the MCP tools on the deployed gateways${NC}" >&3
echo "  Config:   $TEST_CONFIG" >&3
echo "  Region:   $REGION" >&3
echo "  User:     $USERNAME" >&3
echo "  Gateways: ${#IDS[@]}" >&3
echo "" >&3

# Sign in. The request body is built from the configuration file by jq and piped to curl, so the
# password never appears in any process's arguments. USER_PASSWORD_AUTH is unsigned: no AWS
# credentials are involved. The gateways want the access token; the id token is refused with
# insufficient_scope.
SIGN_IN=$(jq '{
        ClientId: .cognito_client_id,
        AuthFlow: "USER_PASSWORD_AUTH",
        AuthParameters: {USERNAME: .test_user.username, PASSWORD: .test_user.password}
    }' "$TEST_CONFIG" \
    | curl -sS --max-time 30 -X POST "https://cognito-idp.$REGION.amazonaws.com/" \
        -H 'Content-Type: application/x-amz-json-1.1' \
        -H 'X-Amz-Target: AWSCognitoIdentityProviderService.InitiateAuth' \
        --data-binary @- 2>&1) || {
    echo -e "${RED}Error: could not reach Cognito in $REGION.${NC}" >&2
    echo "  $SIGN_IN" >&2
    exit 1
}

TOKEN=$(printf '%s\n' "$SIGN_IN" | jq -r '.AuthenticationResult.AccessToken // empty' 2>/dev/null || true)

if [ -z "$TOKEN" ]; then
    echo -e "${RED}Error: the test customer could not sign in.${NC}" >&2
    echo "" >&2
    # Either an error (__type, message) or a challenge such as NEW_PASSWORD_REQUIRED. Only those
    # fields are shown: the raw response is never printed, since a successful one carries tokens.
    REASON=$(printf '%s\n' "$SIGN_IN" | jq -r '
        ((.__type // .ChallengeName // "unexpected response") | sub(".*#"; ""))
        + (if .message then ": " + .message else "" end)' 2>/dev/null || true)
    echo "  ${REASON:-the response from Cognito could not be read}" >&2
    echo "" >&2
    echo "If the password has changed, reset the test users and harvest the configuration again:" >&2
    echo -e "  ${YELLOW}./scripts/setup-users.sh --password 'NEW_PASSWORD'${NC}" >&2
    exit 1
fi

# Calls tools/list on one gateway, following nextCursor until the listing ends, and prints the
# combined JSON array of tools. On failure prints the reason instead and returns non-zero.
#
# The token is passed to curl on stdin as a header file, so it stays out of the process list.
list_tools() {
    local URL="$1"
    local CURSOR="" ALL='[]' REQUEST RESPONSE CODE BODY MESSAGE

    while :; do
        REQUEST=$(jq -cn --arg cursor "$CURSOR" '
            {jsonrpc: "2.0", id: 1, method: "tools/list"}
            + (if $cursor == "" then {} else {params: {cursor: $cursor}} end)')

        RESPONSE=$(printf 'Authorization: Bearer %s\n' "$TOKEN" \
            | curl -sS --max-time 60 -X POST "$URL" \
                -H @- \
                -H 'Content-Type: application/json' \
                -H 'Accept: application/json, text/event-stream' \
                --data "$REQUEST" \
                -w '\n%{http_code}' 2>&1) || {
            echo "request failed: $RESPONSE"
            return 1
        }

        CODE="${RESPONSE##*$'\n'}"
        BODY="${RESPONSE%$'\n'*}"

        # Streamable HTTP may answer with an event stream, whose last data line carries the
        # JSON-RPC response; a plain JSON answer is used as it is.
        case "$BODY" in
            \{*) ;;
            *) BODY=$(printf '%s\n' "$BODY" | sed -n 's/^data: *//p' | tail -1) ;;
        esac

        if [ "$CODE" != "200" ] || ! printf '%s\n' "$BODY" | jq -e '.result.tools | type == "array"' >/dev/null 2>&1; then
            MESSAGE=$(printf '%s\n' "$BODY" | jq -r '.error.message // .message // empty' 2>/dev/null || true)
            echo "HTTP $CODE${MESSAGE:+: $MESSAGE}"
            return 1
        fi

        ALL=$(printf '%s\n%s\n' "$ALL" "$BODY" | jq -cs '.[0] + .[1].result.tools')
        CURSOR=$(printf '%s\n' "$BODY" | jq -r '.result.nextCursor // empty')
        if [ -z "$CURSOR" ]; then
            break
        fi
    done

    printf '%s\n' "$ALL"
}

# One tool per entry: its name, the description folded onto one line and cut to fit, and its
# parameters with their types, required ones marked with *.
render_text() {
    # The colour codes are escape sequences to echo -e; jq needs the bytes themselves.
    jq -r --arg dim "$(printf '%b' "$DIM")" --arg nc "$(printf '%b' "$NC")" '
        sort_by(.name)[]
        | "  \(.name)",
          "      \($dim)\((.description // "(no description)") | gsub("\\s+"; " ")
                 | if length > 110 then .[0:107] + "..." else . end)\($nc)",
          "      " + ((.inputSchema.required // []) as $required
                 | (.inputSchema.properties // {}) | to_entries
                 | map(.key + (if (.key as $k | $required | index($k)) then "*" else "" end)
                       + ": " + (.value.type // "any" | tostring))
                 | if length == 0 then "(no parameters)" else join(", ") end)'
}

STATUSES=()
COUNTS=()
RESULTS='[]'
FAILED=0
TOTAL=0

for INDEX in "${!IDS[@]}"; do
    LABEL="${LABELS[$INDEX]}"
    ID="${IDS[$INDEX]}"
    # The documented form of a gateway's MCP endpoint, which saves a control-plane call -- and
    # with it the need for AWS credentials -- to look it up.
    URL="https://$ID.gateway.bedrock-agentcore.$REGION.amazonaws.com/mcp"

    if TOOLS=$(list_tools "$URL"); then
        ERROR=""
    else
        ERROR="$TOOLS"
        TOOLS='[]'
    fi

    COUNT=$(printf '%s\n' "$TOOLS" | jq 'length')

    if [ -z "$ERROR" ]; then
        STATUSES+=("pass")
        TOTAL=$((TOTAL + COUNT))
    else
        STATUSES+=("fail")
        FAILED=$((FAILED + 1))
    fi
    COUNTS+=("$COUNT")

    if [ "$FORMAT" = "json" ]; then
        if [ -z "$ERROR" ]; then
            echo -e "  ${GREEN}$LABEL${NC}: $COUNT tools" >&3
        else
            echo -e "  ${RED}$LABEL${NC}: $ERROR" >&3
        fi
        RESULTS=$(printf '%s\n%s\n' "$RESULTS" "$TOOLS" | jq -cs \
            --arg label "$LABEL" --arg id "$ID" --arg url "$URL" --arg error "$ERROR" '
            .[0] + [{label: $label, gatewayId: $id, url: $url}
                    + (if $error == "" then {tools: .[1]} else {error: $error} end)]')
    else
        if [ -z "$ERROR" ]; then
            echo -e "${BLUE}$LABEL${NC} -- $COUNT tools"
            echo -e "  ${DIM}$URL${NC}"
            printf '%s\n' "$TOOLS" | render_text
        else
            echo -e "${RED}$LABEL${NC} -- tools/list failed"
            echo -e "  ${DIM}$URL${NC}"
            echo -e "  ${RED}$ERROR${NC}"
        fi
        echo ""
    fi
done

if [ "$FORMAT" = "json" ]; then
    jq -n --arg region "$REGION" --argjson gateways "$RESULTS" '{region: $region, gateways: $gateways}'
    echo "" >&3
elif [ "$TOTAL" -gt 0 ]; then
    echo "  * required parameter"
    echo ""
fi

echo "============================================================" >&3
echo "Gateway Tools Summary" >&3
echo "============================================================" >&3
for INDEX in "${!IDS[@]}"; do
    if [ "${STATUSES[$INDEX]}" = "pass" ]; then
        printf "  ${GREEN}%4s${NC}  %s\n" "${COUNTS[$INDEX]}" "${LABELS[$INDEX]}" >&3
    else
        printf "  ${RED}%4s${NC}  %s\n" "FAIL" "${LABELS[$INDEX]}" >&3
    fi
done
echo "" >&3

if [ "$FAILED" -gt 0 ]; then
    echo -e "${RED}$FAILED of ${#IDS[@]} gateways could not be listed.${NC}" >&3
    echo "" >&3
    echo "A 401 or 403 means the token was refused: check the gateway's allowed clients with" >&3
    echo -e "  ${YELLOW}./scripts/check-infrastructure.sh --verify-gateways${NC}" >&3
    exit 1
fi

echo -e "${GREEN}$TOTAL tools across ${#IDS[@]} gateways.${NC}" >&3
