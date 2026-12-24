#!/bin/bash
set -euo pipefail

# Utility Mode Script
# Runs the supporting modes of the Spring Boot test client:
#
#   --verify-authentication      sign the test customer in
#   --describe-resources         print what AWS says, unjudged
#   --verify-config              check the harvested configuration
#   --verify-context-propagation the caller's context reaches the sub-agent
#
# These sit below the checks in check-infrastructure.sh, check-subagents.sh and check-supervisor.sh: they are the
# machinery those checks are built on, each exercised on its own so a failure up there can be
# narrowed down to the piece that broke.

# Color codes for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# The modes, in the order they run when none is named.
ALL_CHECKS=(verify-authentication describe-resources verify-config verify-context-propagation)

# Where the setup mode writes the configuration these read, and so where they look for it
# unless told otherwise.
DEFAULT_TEST_CONFIG="scripts/test-config.json"

usage() {
    echo "Usage: ./scripts/check-utils.sh [MODE...] [--test-config PATH] [--profile PROFILE]"
    echo "                          [--agent NAME] [--create-test-user]"
    echo ""
    echo "Runs the utility modes of the Spring Boot test client. With no MODE given, all of"
    echo "them run."
    echo ""
    echo "Modes:"
    echo "  --verify-authentication      sign the test customer in through Cognito's"
    echo "                               administrator flow"
    echo "  --describe-resources         print what AWS says about every deployed resource,"
    echo "                               unjudged"
    echo "  --verify-config              report which required fields the configuration is"
    echo "                               missing"
    echo "  --verify-context-propagation check the caller's context survives the hop to a"
    echo "                               sub-agent"
    echo ""
    echo "Options:"
    echo "  --test-config PATH   Harvested configuration to work from"
    echo "                       (default: $DEFAULT_TEST_CONFIG, written by ./scripts/setup-users.sh)"
    echo "  --profile PROFILE    AWS profile name (optional, uses the AWS CLI default)"
    echo "  --agent NAME         Which delegation --verify-context-propagation provokes:"
    echo "                       order, personalization, product or troubleshooting"
    echo "  --create-test-user   Let --verify-authentication create the user before signing in."
    echo "                       Off by default: it writes to the deployed user pool, and needs"
    echo "                       cognito-idp:AdminCreateUser."
    echo "  -h, --help           Show this help"
    echo ""
    echo "--verify-config talks to nothing -- no AWS call, no credentials, no region -- which"
    echo "makes it the cheapest thing to run when another check complains about its"
    echo "configuration. Left to itself it searches the older deployment_validation location"
    echo "too, so this script passes --test-config on to it only when you name one."
    echo ""
    echo "Two pieces have no flag of their own, because every mode above already exercises"
    echo "them: LogEvidence, which reads a runtime's logs back, and RuntimeInvoker, which"
    echo "invokes one."
    echo ""
    echo "Examples:"
    echo "  ./scripts/check-utils.sh                                  # every mode"
    echo "  ./scripts/check-utils.sh --verify-config                  # no AWS call at all"
    echo "  ./scripts/check-utils.sh --describe-resources             # why did a check say missing?"
    echo "  ./scripts/check-utils.sh --verify-context-propagation --agent troubleshooting"
}

# Arguments
SELECTED=()
TEST_CONFIG=""
PROFILE=""
AGENT=""
CREATE_TEST_USER=false

while [ $# -gt 0 ]; do
    case "$1" in
        --verify-authentication \
        | --describe-resources \
        | --verify-config \
        | --verify-context-propagation)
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
        --agent)
            AGENT="${2:-}"
            shift 2
            ;;
        --create-test-user)
            CREATE_TEST_USER=true
            shift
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

# Remembered, because --verify-config is passed one only when it was asked for: unasked, it
# searches both the current and the older location itself, and naming the default here would
# quietly take that away.
TEST_CONFIG_GIVEN=true
if [ -z "$TEST_CONFIG" ]; then
    TEST_CONFIG="$DEFAULT_TEST_CONFIG"
    TEST_CONFIG_GIVEN=false
fi

# No mode named means every mode, which is what the directory of files amounts to.
if [ ${#SELECTED[@]} -eq 0 ]; then
    SELECTED=("${ALL_CHECKS[@]}")
fi

# Whether anything selected actually needs the file to be where we think it is.
# --verify-config is the one mode that does not: finding out what is wrong with a
# configuration is its whole job, and it looks in the older location too.
NEEDS_CONFIG=false
for CHECK in "${SELECTED[@]}"; do
    if [ "$CHECK" != "verify-config" ]; then
        NEEDS_CONFIG=true
    fi
done

# The Spring Boot jar every mode lives in. Matched by extension rather than by artifact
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

if [ "$NEEDS_CONFIG" = true ] && [ ! -f "$TEST_CONFIG" ]; then
    # Checked once here rather than left to each mode: without this file they fail the same
    # way, which says nothing about what to do about it.
    echo -e "${RED}Error: the harvested configuration was not found.${NC}"
    echo ""
    echo "No configuration at:"
    echo "  $REPO_ROOT/$TEST_CONFIG"
    echo ""
    echo "Harvest it from the deployed stacks first:"
    echo -e "  ${YELLOW}./scripts/setup-users.sh --config-only${NC}"
    echo ""
    echo "To inspect a configuration that does exist, without touching AWS:"
    echo -e "  ${YELLOW}./scripts/check-utils.sh --verify-config${NC}"
    exit 1
fi

# Optional flag, empty when not given so the client applies its own default.
PROFILE_FLAG=""
if [ -n "$PROFILE" ]; then
    PROFILE_FLAG="--profile=$PROFILE"
fi

echo -e "${BLUE}Running the utility modes${NC}"
echo "  Config:  $TEST_CONFIG"
echo "  Profile: ${PROFILE:-<default>}"
echo "  Modes:   ${#SELECTED[@]}"
echo ""

# Warned about only when the mode it applies to is actually running, so the warning always
# describes what this run will do.
if [ "$CREATE_TEST_USER" = true ]; then
    for CHECK in "${SELECTED[@]}"; do
        if [ "$CHECK" = "verify-authentication" ]; then
            echo -e "${YELLOW}--create-test-user is on: --verify-authentication will write to the"
            echo -e "deployed user pool. Every other mode here only reads.${NC}"
            echo ""
        fi
    done
fi

# One JVM per mode, so each reports on its own and one failure neither hides the modes after
# it nor is hidden by them. Failures are collected rather than exited on, which is why the
# invocation is guarded despite set -e.
STATUSES=()
FAILED=0

for CHECK in "${SELECTED[@]}"; do
    # What this mode takes beyond its own flag. They do not all take the same things.
    ARGS=(--test-config="$TEST_CONFIG")
    if [ -n "$PROFILE_FLAG" ]; then
        ARGS+=("$PROFILE_FLAG")
    fi

    case "$CHECK" in
        verify-config)
            # Talks to nothing, so no profile; and no --test-config unless one was named,
            # leaving its search of both locations intact.
            ARGS=()
            if [ "$TEST_CONFIG_GIVEN" = true ]; then
                ARGS+=(--test-config="$TEST_CONFIG")
            fi
            ;;
        verify-authentication)
            if [ "$CREATE_TEST_USER" = true ]; then
                ARGS+=(--create-test-user)
            fi
            ;;
        verify-context-propagation)
            if [ -n "$AGENT" ]; then
                ARGS+=(--agent="$AGENT")
            fi
            ;;
    esac

    if java -jar "$JAR" "--$CHECK" ${ARGS[@]+"${ARGS[@]}"}; then
        STATUSES+=("pass")
    else
        STATUSES+=("fail")
        FAILED=$((FAILED + 1))
    fi
    echo ""
done

echo "============================================================"
echo "Utility Mode Summary"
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
    echo -e "${RED}$FAILED of ${#SELECTED[@]} modes failed.${NC}"
    exit 1
fi

echo -e "${GREEN}All ${#SELECTED[@]} modes passed.${NC}"
