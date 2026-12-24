#!/bin/bash
set -euo pipefail

# Sub-Agent Check Script
# Runs the sub-agent checks of the Spring Boot test client -- one per specialized agent:
#
#   --verify-order-management
#   --verify-personalization
#   --verify-product-recommendation
#   --verify-troubleshooting
#   --verify-browser
#
# Each check finds the agent's runtime in the configuration ./scripts/setup-users.sh harvested,
# signs the test customer in, invokes the agent and reads its logs back. Unlike the
# infrastructure checks these cost a model round trip and ten to twenty seconds of waiting
# apiece, since CloudWatch has to catch up before there is anything to read.

# Color codes for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# The checks, in the order they run when none is named.
ALL_CHECKS=(verify-order-management verify-personalization verify-product-recommendation verify-troubleshooting
            verify-browser)

# Where the setup mode writes the configuration every check reads, and so where they look for
# it unless told otherwise.
DEFAULT_TEST_CONFIG="scripts/test-config.json"

usage() {
    echo "Usage: ./scripts/check-subagents.sh [CHECK...] [--test-config PATH] [--profile PROFILE]"
    echo ""
    echo "Exercises the deployed sub-agents end to end with the Spring Boot test client. With"
    echo "no CHECK given, all of them run."
    echo ""
    echo "Checks:"
    echo "  --verify-order-management       orders, inventory and returns"
    echo "  --verify-personalization        the customer's own history and preferences"
    echo "  --verify-product-recommendation product search and recommendations"
    echo "  --verify-troubleshooting        the troubleshooting knowledge base"
    echo "  --verify-browser                a web page opened in an AgentCore Browser session"
    echo ""
    echo "Options:"
    echo "  --test-config PATH   Harvested configuration to check against"
    echo "                       (default: $DEFAULT_TEST_CONFIG, written by ./scripts/setup-users.sh)"
    echo "  --profile PROFILE    AWS profile name (optional, uses the AWS CLI default)"
    echo "  -h, --help           Show this help"
    echo ""
    echo "Each check invokes its agent for real, so expect a model round trip and ten to"
    echo "twenty seconds of log propagation per check. The region is not an option: it is the"
    echo "one the configuration records."
    echo ""
    echo "Examples:"
    echo "  ./scripts/check-subagents.sh                             # every agent"
    echo "  ./scripts/check-subagents.sh --verify-troubleshooting    # just the one"
    echo "  ./scripts/check-subagents.sh --profile my-profile"
}

# Arguments
SELECTED=()
TEST_CONFIG=""
PROFILE=""

while [ $# -gt 0 ]; do
    case "$1" in
        --verify-order-management|--verify-personalization|--verify-product-recommendation|\
--verify-troubleshooting|--verify-browser)
            SELECTED+=("${1#--}")
            shift
            ;;
        --test-config)
            TEST_CONFIG="${2:-}"
            shift 2
            ;;
        --profile)
            PROFILE="${2:-}"
            shift 2
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo -e "${RED}Unknown argument: $1${NC}"
            echo ""
            usage
            exit 1
            ;;
    esac
done

# The configuration is named by a path relative to the repository root, so run from there
# whatever directory the caller invoked this from.
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

if [ -z "$TEST_CONFIG" ]; then
    TEST_CONFIG="$DEFAULT_TEST_CONFIG"
fi

# No check named means every check, which is what the directory of test files amounts to.
if [ ${#SELECTED[@]} -eq 0 ]; then
    SELECTED=("${ALL_CHECKS[@]}")
fi

# The Spring Boot jar every check lives in. Matched by extension rather than by artifact
# name, so renaming the artifact does not strand this; Maven's .jar.original is not
# matched, and sources/javadoc jars are filtered out.
JAR=$(ls client/target/*.jar 2>/dev/null | grep -v -- '-sources\.jar$\|-javadoc\.jar$' | head -1 || true)

if [ -z "$JAR" ]; then
    echo -e "${RED}Error: the Spring Boot test client has not been built.${NC}"
    echo ""
    echo "No runnable jar was found at:"
    echo "  $REPO_ROOT/client/target/*.jar"
    echo ""
    echo "Build it first, from the repository root:"
    echo -e "  ${YELLOW}mvn -f client/pom.xml clean package${NC}"
    echo ""
    echo "Then run this script again. Add -DskipTests to skip the unit tests."
    exit 1
fi

if ! command -v java >/dev/null 2>&1; then
    echo -e "${RED}Error: java was not found on PATH.${NC}"
    echo ""
    echo "The test client is built for Java 25. Install a JDK 25 or later and try again."
    exit 1
fi

if [ ! -f "$TEST_CONFIG" ]; then
    # Checked once here rather than left to each check: without this file every one of them
    # fails the same way, which says nothing about what to do about it.
    echo -e "${RED}Error: the harvested configuration was not found.${NC}"
    echo ""
    echo "No configuration at:"
    echo "  $REPO_ROOT/$TEST_CONFIG"
    echo ""
    echo "Harvest it from the deployed stacks first:"
    echo -e "  ${YELLOW}./scripts/setup-users.sh --config-only${NC}"
    exit 1
fi

# Optional flag, empty when not given so the client applies its own default.
PROFILE_FLAG=""
if [ -n "$PROFILE" ]; then
    PROFILE_FLAG="--profile=$PROFILE"
fi

echo -e "${BLUE}Checking the deployed sub-agents${NC}"
echo "  Config:  $TEST_CONFIG"
echo "  Profile: ${PROFILE:-<default>}"
echo "  Checks:  ${#SELECTED[@]}"
echo ""
echo -e "${YELLOW}Each check invokes its agent and waits for CloudWatch, so this takes a while.${NC}"
echo ""

# One JVM per check, so each reports on its own and one failure neither hides the checks after
# it nor is hidden by them. Failures are collected rather than exited on, which is why the
# invocation is guarded despite set -e.
STATUSES=()
FAILED=0

for CHECK in "${SELECTED[@]}"; do
    if java -jar "$JAR" "--$CHECK" \
        --test-config="$TEST_CONFIG" ${PROFILE_FLAG:+"$PROFILE_FLAG"}; then
        STATUSES+=("pass")
    else
        STATUSES+=("fail")
        FAILED=$((FAILED + 1))
    fi
    echo ""
done

echo "============================================================"
echo "Sub-Agent Check Summary"
echo "============================================================"
for INDEX in "${!SELECTED[@]}"; do
    if [ "${STATUSES[$INDEX]}" = "pass" ]; then
        echo -e "  ${GREEN}PASS${NC}  --${SELECTED[$INDEX]}"
    else
        echo -e "  ${RED}FAIL${NC}  --${SELECTED[$INDEX]}"
    fi
done
echo ""

if [ "$FAILED" -gt 0 ]; then
    echo -e "${RED}$FAILED of ${#SELECTED[@]} checks failed.${NC}"
    exit 1
fi

echo -e "${GREEN}All ${#SELECTED[@]} checks passed.${NC}"
