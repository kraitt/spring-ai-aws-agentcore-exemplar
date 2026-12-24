#!/bin/bash
set -euo pipefail

# Agent Log Script
# Runs the agent log mode of the Spring Boot test client -- --show-agent-logs.
#
# It reads one agent's CloudWatch log group and prints the conversation it finds there: what the
# agent reasoned, which tools it called with which arguments, what came back, and which long-term
# memories AgentCore Memory had handed it before it started. It judges none of it, which makes it
# the thing to reach for once a check has failed and the question is what the agent was thinking.
#
# It takes the runtime from the configuration ./scripts/setup-users.sh harvested rather than querying
# CloudFormation itself, and the region comes from that file rather than from a flag -- reading
# logs in a region other than the one the deployment was harvested from would be reading a
# different deployment.

# Color codes for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# The agents that have a runtime of their own.
ALL_AGENTS=(supervisor personalization order-management product-recommendation troubleshooting)

# Where the setup mode writes the configuration this reads, and so where it looks for it unless
# told otherwise.
DEFAULT_TEST_CONFIG="scripts/test-config.json"

# The client's own defaults, repeated here only so the help can name them.
DEFAULT_AGENT="supervisor"
DEFAULT_MINUTES=30
DEFAULT_LOG_DIR="logs"

usage() {
    echo "Usage: ./scripts/show-agent-logs.sh [AGENT] [--minutes N] [--log-dir PATH]"
    echo "                                    [--test-config PATH] [--profile PROFILE]"
    echo ""
    echo "Prints one agent's conversation as its runtime logged it, using the Spring Boot test"
    echo "client's --show-agent-logs mode."
    echo ""
    echo "Agents (default: $DEFAULT_AGENT):"
    echo "  supervisor              the whole conversation, delegations included"
    echo "  personalization         one leg of it"
    echo "  order-management        one leg of it"
    echo "  product-recommendation  one leg of it"
    echo "  troubleshooting         one leg of it"
    echo ""
    echo "Options:"
    echo "  --minutes N          How far back to read (default: $DEFAULT_MINUTES)"
    echo "  --log-dir PATH       Where to archive the events read"
    echo "                       (default: $DEFAULT_LOG_DIR, alongside the scenario harness's logs)"
    echo "  --test-config PATH   Harvested configuration naming the runtimes"
    echo "                       (default: $DEFAULT_TEST_CONFIG, written by ./scripts/setup-users.sh)"
    echo "  --profile PROFILE    AWS profile name (optional, uses the AWS CLI default)"
    echo "  -h, --help           Show this help"
    echo ""
    echo "This only reads CloudWatch -- it invokes no agent, so it shows what the last run left"
    echo "behind rather than provoking a new one. Run a scenario or a check first if the window"
    echo "comes back empty. The region is not an option: it is the one the configuration records."
    echo ""
    echo "Examples:"
    echo "  ./scripts/show-agent-logs.sh                                  # the supervisor, last 30 min"
    echo "  ./scripts/show-agent-logs.sh troubleshooting --minutes 60"
    echo "  ./scripts/show-agent-logs.sh order-management --profile my-profile"
}

# Arguments
AGENT=""
MINUTES=""
LOG_DIR=""
TEST_CONFIG=""
PROFILE=""

while [ $# -gt 0 ]; do
    case "$1" in
        --minutes)
            MINUTES="${2:-}"
            shift 2
            ;;
        --log-dir)
            LOG_DIR="${2:-}"
            shift 2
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
        -*)
            echo -e "${RED}Unknown argument: $1${NC}"
            echo ""
            usage
            exit 1
            ;;
        *)
            # Bare word: the agent, taken positionally. Checked here rather than left to the
            # client so a typo costs nothing and names the alternatives.
            if [ -n "$AGENT" ]; then
                echo -e "${RED}Only one agent can be shown at a time: already given '$AGENT'${NC}"
                echo ""
                usage
                exit 1
            fi
            KNOWN=false
            for CANDIDATE in "${ALL_AGENTS[@]}"; do
                if [ "$CANDIDATE" = "$1" ]; then
                    KNOWN=true
                fi
            done
            if [ "$KNOWN" = false ]; then
                echo -e "${RED}Unknown agent: $1${NC}"
                echo ""
                echo "Choose one of: ${ALL_AGENTS[*]}"
                exit 1
            fi
            AGENT="$1"
            shift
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

if [ -z "$AGENT" ]; then
    AGENT="$DEFAULT_AGENT"
fi

# The Spring Boot jar this mode lives in. Matched by extension rather than by artifact name, so
# renaming the artifact does not strand this; Maven's .jar.original is not matched, and
# sources/javadoc jars are filtered out.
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
    # Checked here rather than left to the client: without this file there is no runtime ARN to
    # turn into a log group, and the failure says nothing about what to do about it.
    echo -e "${RED}Error: the harvested configuration was not found.${NC}"
    echo ""
    echo "No configuration at:"
    echo "  $REPO_ROOT/$TEST_CONFIG"
    echo ""
    echo "Harvest it from the deployed stacks first:"
    echo -e "  ${YELLOW}./scripts/setup-users.sh --config-only${NC}"
    exit 1
fi

# Optional flags, left out when not given so the client applies its own defaults.
ARGS=(--test-config="$TEST_CONFIG" --agent="$AGENT")
if [ -n "$MINUTES" ]; then
    ARGS+=(--minutes="$MINUTES")
fi
if [ -n "$LOG_DIR" ]; then
    ARGS+=(--log-dir="$LOG_DIR")
fi
if [ -n "$PROFILE" ]; then
    ARGS+=(--profile="$PROFILE")
fi

echo -e "${BLUE}Showing the $AGENT agent's conversation${NC}"
echo "  Config:  $TEST_CONFIG"
echo "  Profile: ${PROFILE:-<default>}"
echo "  Window:  last ${MINUTES:-$DEFAULT_MINUTES} minutes"
echo "  Log dir: ${LOG_DIR:-$DEFAULT_LOG_DIR}"
echo ""

if java -jar "$JAR" --show-agent-logs "${ARGS[@]}"; then
    echo ""
    echo -e "${GREEN}Done.${NC}"
else
    echo ""
    echo -e "${RED}The $AGENT agent's logs could not be shown.${NC}"
    echo ""
    echo "An empty window is the usual reason. This mode reads CloudWatch and invokes nothing,"
    echo "so there is only something to show once the agent has been asked something:"
    echo -e "  ${YELLOW}./scripts/check-supervisor.sh${NC}                        # then try again"
    echo -e "  ${YELLOW}./scripts/show-agent-logs.sh $AGENT --minutes 120${NC}"
    exit 1
fi
