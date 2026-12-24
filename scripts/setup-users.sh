#!/bin/bash
set -euo pipefail

# Setup Script
# Runs the two setup modes of the Spring Boot test client, in the order they depend on:
#   1. --setup-test-users  puts the roster of test customers in the deployed Cognito user
#                          pool and writes scripts/test-users-config-REGION.json
#   2. --setup             harvests the deployed stacks' outputs, pins the test user from the
#                          file written above, and writes scripts/test-config.json
#
# Together these are what a fresh deployment needs before any check will run.

# Color codes for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

usage() {
    echo "Usage: ./scripts/setup-users.sh --password PASSWORD [--profile PROFILE] [--region REGION]"
    echo "       ./scripts/setup-users.sh --config-only [--profile PROFILE] [--region REGION]"
    echo ""
    echo "Prepares a deployed system for testing, using the Spring Boot test client:"
    echo "  1. Create the test customers in the Cognito user pool and write their credentials"
    echo "  2. Harvest the deployed stacks into scripts/test-config.json"
    echo ""
    echo "Options:"
    echo "  --password PASSWORD  Password every test customer is left with. Must meet the"
    echo "                       pool's policy (8+ characters, mixed case, a number)."
    echo "                       May also be given as TEST_USER_PASSWORD in the environment."
    echo "  --config-only        Rewrite the configuration from the current stack outputs"
    echo "                       without touching the user pool. No password needed."
    echo "  --profile PROFILE    AWS profile name (optional, uses the AWS CLI default)"
    echo "  --region REGION      AWS region (optional, uses AWS_REGION, else eu-west-1)"
    echo "  -h, --help           Show this help"
    echo ""
    echo "Step 1 writes to the deployed user pool. Step 2 only reads. Both need AWS credentials"
    echo "with cloudformation:DescribeStacks; step 1 additionally needs cognito-idp:"
    echo "AdminGetUser, AdminCreateUser and AdminSetUserPassword on the pool. --config-only"
    echo "writes to neither."
    echo ""
    echo "Examples:"
    echo "  ./scripts/setup-users.sh --password 'TestPassword123!'"
    echo "  ./scripts/setup-users.sh --config-only --region eu-west-1"
    echo "  ./scripts/setup-users.sh --password 'TestPassword123!' --profile my-profile"
}

# Arguments
PASSWORD="${TEST_USER_PASSWORD:-}"
PROFILE=""
REGION=""
CONFIG_ONLY=false

while [ $# -gt 0 ]; do
    case "$1" in
        --password)
            PASSWORD="${2:-}"
            shift 2
            ;;
        --profile)
            PROFILE="${2:-}"
            shift 2
            ;;
        --region)
            REGION="${2:-}"
            shift 2
            ;;
        --config-only)
            CONFIG_ONLY=true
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

# Both modes write their output to paths relative to the repository root, so run from there
# whatever directory the caller invoked this from.
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

# The client reads AWS_REGION and falls back to eu-west-1; resolved here as well so both steps
# agree on the region and the messages below name the right one.
if [ -z "$REGION" ]; then
    REGION="${AWS_REGION:-eu-west-1}"
fi

if [ "$CONFIG_ONLY" = false ] && [ -z "$PASSWORD" ]; then
    # Checked before anything runs: creating half the roster and only then finding out there
    # is no password would leave a pool nobody has the credentials for.
    echo -e "${RED}Error: --password is required unless --config-only is given.${NC}"
    echo ""
    usage
    exit 1
fi

# The Spring Boot jar the two modes live in. Matched by extension rather than by
# artifact name, so renaming the artifact does not strand this; Maven's .jar.original is
# not matched, and sources/javadoc jars are filtered out.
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

# Where step 1 writes the credentials and step 2 reads them back from. Named explicitly so
# the two steps cannot disagree about it.
USERS_CONFIG="scripts/test-users-config-${REGION}.json"

# Optional flags, empty when not given so the client applies its own defaults.
PROFILE_FLAG=""
if [ -n "$PROFILE" ]; then
    PROFILE_FLAG="--profile=$PROFILE"
fi

echo -e "${BLUE}Setting up the deployed system for testing${NC}"
echo "  Region:  $REGION"
echo "  Profile: ${PROFILE:-<default>}"
echo "  Client:  $JAR"
echo ""

echo -e "${BLUE}Step 1/2: test users${NC}"
if [ "$CONFIG_ONLY" = true ]; then
    java -jar "$JAR" --setup-test-users --config-only \
        --region="$REGION" ${PROFILE_FLAG:+"$PROFILE_FLAG"} --output="$USERS_CONFIG"
else
    java -jar "$JAR" --setup-test-users --password="$PASSWORD" \
        --region="$REGION" ${PROFILE_FLAG:+"$PROFILE_FLAG"} --output="$USERS_CONFIG"
fi
echo ""

echo -e "${BLUE}Step 2/2: test configuration${NC}"
# --config points at the file step 1 just wrote. That is also where the setup mode looks by
# default; naming it keeps the two steps pinned to the same file even if one is given a
# --region the other was not.
java -jar "$JAR" --setup \
    --region="$REGION" ${PROFILE_FLAG:+"$PROFILE_FLAG"} --config="file:$USERS_CONFIG"
echo ""

echo -e "${GREEN}Setup complete.${NC}"
echo "  Test users:    $USERS_CONFIG"
echo "  Test config:   scripts/test-config.json"
echo ""
echo -e "${YELLOW}Note:${NC} the file above holds every test customer's password. It is the one"
echo "copy the other client modes read, so no rebuild is needed -- and it is gitignored,"
echo "which is worth keeping that way."
