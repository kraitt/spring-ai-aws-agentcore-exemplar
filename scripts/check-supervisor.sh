#!/bin/bash
set -euo pipefail

# Supervisor Scenario Script
# Runs the Spring Boot test client in its default mode -- the one no flag selects. Without a
# mode flag the client is the scenario harness: it signs a test customer in through Cognito
# and invokes the deployed supervisor once per scenario, streaming each response back.
#
# The scenarios are the ones AgentScenario declares:
#
#   personalization   "Give me some personalized product recommendations?"
#   order             "What is the status of my recent orders?"
#   product           "Can you recommend some products for me?"
#   troubleshooting   "What is the status of my recent orders?"
#   browser           a web address to open and describe
#   multi             an order question and a recommendation request in one prompt
#
# This is the check that asks whether the supervisor answers a real customer, end to end. It
# reads no logs and names no sub-agent: ./scripts/check-supervisor-delegation.sh is the one
# that establishes which sub-agent the supervisor handed a question to.

# Color codes for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# The scenario keys the client accepts, plus the "all" that means every one of them. Checked
# here as well as in the client so a typo fails before a JVM starts and before a login.
ALL_AGENTS=(personalization order product troubleshooting browser multi all)

# Where the client writes one event log per invocation unless told otherwise. Named here so
# the summary below can point at it.
DEFAULT_LOG_DIR="logs"

usage() {
    echo "Usage: ./scripts/check-supervisor.sh [--agent KEY] [--customer VALUE] [--config PATH]"
    echo "                                     [--log-dir PATH] [--region REGION]"
    echo ""
    echo "Invokes the deployed supervisor with the Spring Boot test client's default mode. With"
    echo "no options it runs every scenario against the first test customer, which is the client's"
    echo "own default."
    echo ""
    echo "Options:"
    echo "  --agent KEY        Scenario to run: personalization, order, product, troubleshooting,"
    echo "                     browser, multi, or all (default: all)"
    echo "  --customer VALUE   Test customer by index (0), list (0,2,5), or all (default: 0)"
    echo "  --config PATH      Test user credentials file to sign in with"
    echo "                     (default: scripts/test-users-config-REGION.json, which is"
    echo "                     what ./scripts/setup-users.sh writes)"
    echo "  --log-dir PATH     Where per-invocation event logs are written"
    echo "                     (default: $DEFAULT_LOG_DIR)"
    echo "  --region REGION    AWS region, used only to name the default credentials file"
    echo "                     (optional, uses AWS_REGION, else eu-west-1)"
    echo "  -h, --help         Show this help"
    echo ""
    echo "Every scenario is a real invocation of the deployed supervisor, so expect a model round"
    echo "trip apiece and a five second pause between them to stay under the throttles. The AWS"
    echo "profile is not an option: the credentials file names the profile to sign in with, as"
    echo "./scripts/setup-users.sh recorded it."
    echo ""
    echo "The browser scenario is the slow one -- a managed browser session has to start and a page"
    echo "load before the supervisor has anything to answer with -- and the only one that writes"
    echo "more than an event log: the page it captured is decoded to a PNG in the log directory."
    echo ""
    echo "Examples:"
    echo "  ./scripts/check-supervisor.sh                              # every scenario, first customer"
    echo "  ./scripts/check-supervisor.sh --agent order                # one scenario"
    echo "  ./scripts/check-supervisor.sh --agent browser              # open a page and describe it"
    echo "  ./scripts/check-supervisor.sh --agent all --customer all   # the whole roster"
}

# Arguments
AGENT=""
CUSTOMER=""
CONFIG=""
LOG_DIR=""
REGION=""

while [ $# -gt 0 ]; do
    case "$1" in
        --agent)
            AGENT="${2:-}"
            shift 2
            ;;
        --customer)
            CUSTOMER="${2:-}"
            shift 2
            ;;
        --config)
            CONFIG="${2:-}"
            shift 2
            ;;
        --log-dir)
            LOG_DIR="${2:-}"
            shift 2
            ;;
        --region)
            REGION="${2:-}"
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

# The jar, the credentials and the log directory are all named by paths relative to the
# repository root, so run from there whatever directory the caller invoked this from.
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

# The client reads AWS_REGION and falls back to eu-west-1; resolved here as well so the
# default credentials file this looks for is the one the setup script wrote.
if [ -z "$REGION" ]; then
    REGION="${AWS_REGION:-eu-west-1}"
fi

if [ -n "$AGENT" ]; then
    MATCHED=false
    for KNOWN in "${ALL_AGENTS[@]}"; do
        if [ "$AGENT" = "$KNOWN" ]; then
            MATCHED=true
            break
        fi
    done
    if [ "$MATCHED" = false ]; then
        echo -e "${RED}Error: unknown agent '$AGENT'.${NC}"
        echo ""
        echo "Expected one of: ${ALL_AGENTS[*]}"
        exit 1
    fi
fi

# The Spring Boot jar the scenario harness lives in. Matched by extension rather than by
# artifact name, so renaming the artifact does not strand this; Maven's .jar.original is not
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

# What --setup-test-users writes, and so where the credentials to sign in with live. This is
# also the client's own default, so the flag below is only needed when --region names a region
# the client would not have resolved to itself. An explicit --config always wins.
USERS_CONFIG="scripts/test-users-config-${REGION}.json"
CONFIG_FLAG=""
CONFIG_SHOWN="<the client's default>"

if [ -n "$CONFIG" ]; then
    if [ ! -f "$CONFIG" ]; then
        echo -e "${RED}Error: the test user credentials file was not found.${NC}"
        echo ""
        echo "No file at:"
        echo "  $CONFIG"
        exit 1
    fi
    # A Spring resource location, so file: is what makes it read from disk rather than the
    # classpath.
    CONFIG_FLAG="--config=file:$CONFIG"
    CONFIG_SHOWN="$CONFIG"
elif [ -f "$USERS_CONFIG" ]; then
    CONFIG_FLAG="--config=file:$USERS_CONFIG"
    CONFIG_SHOWN="$USERS_CONFIG"
fi

# Optional flags, left empty when not given so the client applies its own defaults rather
# than this script restating them.
AGENT_FLAG=""
if [ -n "$AGENT" ]; then
    AGENT_FLAG="--agent=$AGENT"
fi

CUSTOMER_FLAG=""
if [ -n "$CUSTOMER" ]; then
    CUSTOMER_FLAG="--customer=$CUSTOMER"
fi

LOG_DIR_FLAG=""
if [ -n "$LOG_DIR" ]; then
    LOG_DIR_FLAG="--log-dir=$LOG_DIR"
fi

echo -e "${BLUE}Invoking the deployed supervisor${NC}"
echo "  Config:   $CONFIG_SHOWN"
echo "  Agent:    ${AGENT:-all}"
echo "  Customer: ${CUSTOMER:-0 (first)}"
echo "  Logs:     ${LOG_DIR:-$DEFAULT_LOG_DIR}"
echo ""
echo -e "${YELLOW}Each scenario is a real model round trip, with a pause between them, so this takes a while.${NC}"
echo ""

# No mode flag, which is the whole point: that is what selects the scenario harness. The
# client reports its own per-scenario summary and exits non-zero when any scenario failed,
# so this passes that status straight through rather than re-deciding it.
if java -jar "$JAR" ${AGENT_FLAG:+"$AGENT_FLAG"} ${CUSTOMER_FLAG:+"$CUSTOMER_FLAG"} \
    ${CONFIG_FLAG:+"$CONFIG_FLAG"} ${LOG_DIR_FLAG:+"$LOG_DIR_FLAG"}; then
    echo ""
    echo -e "${GREEN}The supervisor answered every scenario.${NC}"
    exit 0
fi

echo ""
echo -e "${RED}The supervisor failed at least one scenario.${NC}"
echo ""
echo "The per-scenario summary above says which. The event logs of each invocation are in:"
echo "  ${LOG_DIR:-$DEFAULT_LOG_DIR}/"
echo ""
echo "When every scenario failed the same way, the deployment is the likelier cause than the"
echo "scenarios. These narrow it down:"
echo -e "  ${YELLOW}./scripts/check-infrastructure.sh${NC}              # is everything deployed and healthy?"
echo -e "  ${YELLOW}./scripts/check-supervisor-delegation.sh --verify-supervisor-basic${NC}"
exit 1
