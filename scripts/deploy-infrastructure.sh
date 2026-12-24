#!/bin/bash
set -e

# Complete System Deployment Script
# This script deploys all stacks in the correct order and verifies outputs

# Color codes for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Usage
usage() {
    echo "Usage: ./deploy-infrastructure.sh [--profile PROFILE] [--region REGION] [--tag APPLICATION_TAG] [--model MODEL_ID]"
    echo ""
    echo "This script deploys the complete Customer Support Assistant system:"
    echo "  1. Build CDK infrastructure"
    echo "  2. Bootstrap CDK (if needed)"
    echo "  3. Deploy all stacks (CDK handles dependencies and parallelizes)"
    echo "  4. Verify all stack outputs"
    echo "  5. Configure runtime authorization headers"
    echo ""
    echo "Options:"
    echo "  --profile PROFILE  AWS profile to deploy with. Required unless AWS_PROFILE is set"
    echo "                     in the environment; the flag wins when both are given."
    echo "  --region REGION    AWS region (optional). Falls back to AWS_REGION, then"
    echo "                     AWS_DEFAULT_REGION, then the profile's configured region,"
    echo "                     then eu-west-1. The banner prints which one was used."
    echo "  --tag APPLICATION_TAG  Value for the 'application' tag applied to every resource"
    echo "                     (optional, defaults to spring-ai-aws-agentcore-exemplar)"
    echo "  --model MODEL_ID   Bedrock model id or inference profile id for all six agents"
    echo "                     (optional). Overrides BEDROCK_SUPERVISOR_MODEL_ID and"
    echo "                     BEDROCK_AGENT_MODEL_ID. Pass it on every deploy: one without it"
    echo "                     goes back to those variables, or to the default model."
    echo "  -h, --help         Show this help"
    echo ""
    echo "Environment:"
    echo "  AWS_PROFILE      The profile to deploy with when --profile is not given. One of"
    echo "                   the two must be present: this script names an account's worth of"
    echo "                   resources, so which account is never left to the CLI's default."
    echo "  BEDROCK_SUPERVISOR_MODEL_ID, BEDROCK_AGENT_MODEL_ID"
    echo "                   The supervisor's model and the five specialists' model, for running"
    echo "                   them on different ones. Ignored when --model is given."
    echo "  NATIVE_IMAGE     Set to 'true' to build the six agents as GraalVM native images"
    echo "                   instead of layered JVM images, and the seven gateway tool Lambdas"
    echo "                   as native container images instead of jars on the managed Java"
    echo "                   runtime. Cold start drops sharply; the build takes roughly 30-60"
    echo "                   minutes and needs 8-16 GB free in Docker. Defaults to false."
    echo ""
    echo "Examples:"
    echo "  export AWS_PROFILE=my-profile && ./deploy-infrastructure.sh   # Profile from the environment"
    echo "  ./deploy-infrastructure.sh --profile my-profile               # Profile as a flag"
    echo "  ./deploy-infrastructure.sh --profile my-profile --region eu-west-1"
    echo "  ./deploy-infrastructure.sh --profile my-profile --tag my-app  # Custom application tag"
    echo "  ./deploy-infrastructure.sh --profile my-profile --model eu.amazon.nova-pro-v1:0   # Model for every agent"
    echo "  NATIVE_IMAGE=true ./deploy-infrastructure.sh --profile my-profile   # GraalVM native agent images"
}

# Arguments. The profile defaults to whatever the environment already selected, so an exported
# AWS_PROFILE and an explicit --profile are interchangeable, and the flag overrides the export.
PROFILE="${AWS_PROFILE:-}"
PROFILE_SOURCE="AWS_PROFILE"
REGION=""
APPLICATION_TAG="spring-ai-aws-agentcore-exemplar"
MODEL=""

# Each of these takes a value. Checked here rather than left to `shift 2`, which fails when
# the flag is last on the line and, under `set -e`, ends the run printing nothing at all.
require_value() {
    if [ -z "${2:-}" ]; then
        echo -e "${RED}Error: $1 needs a value.${NC}"
        echo ""
        usage
        exit 1
    fi
}

while [ $# -gt 0 ]; do
    case "$1" in
        --profile)
            require_value "$1" "${2:-}"
            PROFILE="$2"
            PROFILE_SOURCE="--profile"
            shift 2
            ;;
        --region)
            require_value "$1" "${2:-}"
            REGION="$2"
            shift 2
            ;;
        --tag)
            require_value "$1" "${2:-}"
            APPLICATION_TAG="$2"
            shift 2
            ;;
        --model)
            require_value "$1" "${2:-}"
            MODEL="$2"
            shift 2
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo -e "${RED}Unknown argument: '$1'${NC}"
            echo ""
            echo "The profile, region, tag and model are named flags now, not positions:"
            echo -e "  ${YELLOW}./scripts/deploy-infrastructure.sh --profile my-profile --region eu-west-1${NC}"
            echo ""
            usage
            exit 1
            ;;
    esac
done

# Checked before the CDK build rather than at the first AWS call: this deploys seven stacks
# into whichever account the credentials resolve to, and falling back to the CLI's default
# profile makes that account an accident of the caller's ~/.aws/config.
if [ -z "$PROFILE" ]; then
    echo -e "${RED}Error: no AWS profile given.${NC}"
    echo ""
    echo "Pass one, or export it:"
    echo -e "  ${YELLOW}./scripts/deploy-infrastructure.sh --profile my-profile${NC}"
    echo -e "  ${YELLOW}export AWS_PROFILE=my-profile${NC}"
    echo ""
    usage
    exit 1
fi

# Compiles ahead of time rather than shipping bytecode: Dockerfile.native over Dockerfile for
# all six agents, and a native container image over a jar for all seven tool Lambdas. An
# environment variable rather than a flag: it is rarely set, and it selects a build mode for the
# whole run rather than naming a target, the way NATIVE_IMAGE reads at the front of the command.
NATIVE_IMAGE_FLAG=""
if [ "${NATIVE_IMAGE:-false}" == "true" ]; then
    NATIVE_IMAGE_FLAG="--context nativeImage=true"
fi

# The CDK app reads both of these when it synthesizes (see BedrockModels), so exporting them is
# what carries the flag into the templates. Without the flag, whatever the caller exported stands.
if [ -n "$MODEL" ]; then
    export BEDROCK_SUPERVISOR_MODEL_ID="$MODEL"
    export BEDROCK_AGENT_MODEL_ID="$MODEL"
fi

# The directory this script lives in, resolved before anything changes directory, so the
# deployment outputs land beside the scripts that read them however the script was invoked
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# Always set, since the profile is now required. Exported as well as passed, so the CDK CLI and
# anything else further down that reads the environment rather than the flag agrees with it.
PROFILE_FLAG="--profile $PROFILE"
export AWS_PROFILE=$PROFILE

# Region precedence, matching the AWS CLI's own: the explicit argument, then AWS_REGION, then
# AWS_DEFAULT_REGION, then the profile's configured region, then this guidance's home region.
# The environment used to be skipped entirely and then overwritten by the export below, so
# `AWS_REGION=eu-west-1 ./deploy-infrastructure.sh` deployed to whatever `aws configure get
# region` happened to return, and the stacks landed somewhere nobody went looking for them.
REGION_SOURCE="--region"
if [ -z "$REGION" ]; then
    if [ -n "$AWS_REGION" ]; then
        REGION="$AWS_REGION"
        REGION_SOURCE="AWS_REGION"
    elif [ -n "$AWS_DEFAULT_REGION" ]; then
        REGION="$AWS_DEFAULT_REGION"
        REGION_SOURCE="AWS_DEFAULT_REGION"
    else
        # Prints nothing and exits non-zero when the profile has no region configured
        REGION=$(aws configure get region $PROFILE_FLAG 2>/dev/null || true)
        REGION_SOURCE="aws configure get region"
    fi
fi
if [ -z "$REGION" ]; then
    REGION="eu-west-1"
    REGION_SOURCE="default"
fi

export AWS_REGION=$REGION

# Fail here, with an instruction, rather than partway through a deploy: an expired session
# otherwise surfaces as a raw ValidationException from whichever call happens to run first.
if ! ACCOUNT=$(aws sts get-caller-identity $PROFILE_FLAG --query Account --output text 2>&1); then
    echo -e "${RED}❌ Unable to authenticate to AWS${NC}"
    echo "$ACCOUNT"
    echo ""
    echo "Your session has most likely expired. Refresh it and re-run:"
    echo "  aws login $PROFILE_FLAG"
    exit 1
fi

echo -e "${BLUE}========================================================================"
echo "Customer Support Assistant - Complete System Deployment"
echo "========================================================================${NC}"
echo -e "Profile: ${YELLOW}$PROFILE${NC} (from $PROFILE_SOURCE)"
echo -e "Region: ${YELLOW}$REGION${NC} (from $REGION_SOURCE)"
echo -e "Account: ${YELLOW}$ACCOUNT${NC}"
echo -e "Application tag: ${YELLOW}$APPLICATION_TAG${NC}"
echo -e "Supervisor model: ${YELLOW}${BEDROCK_SUPERVISOR_MODEL_ID:-default}${NC}"
echo -e "Specialist model: ${YELLOW}${BEDROCK_AGENT_MODEL_ID:-default}${NC}"
if [ -n "$NATIVE_IMAGE_FLAG" ]; then
    echo -e "Build mode: ${YELLOW}native (GraalVM) - agents and tool Lambdas${NC}"
else
    echo -e "Build mode: ${YELLOW}jvm (default)${NC}"
fi
echo ""

# Function to print section headers
print_section() {
    echo ""
    echo -e "${BLUE}========================================================================"
    echo "$1"
    echo -e "========================================================================${NC}"
}

# Function to check if stack exists
stack_exists() {
    local stack_name=$1
    aws cloudformation describe-stacks \
        $PROFILE_FLAG \
        --region $REGION \
        --stack-name "$stack_name" \
        --query 'Stacks[0].StackStatus' \
        --output text 2>/dev/null
}

# Function to get stack output
#
# Lets the real AWS error through rather than discarding it, and always succeeds so that
# `set -e` cannot abort the script on the assignment itself. A missing stack, an expired
# session or a throttled call therefore leaves the caller's variable empty and reaches the
# `-z` guards below, which say which stack and which output are missing. Suppressing stderr
# and letting the assignment fail meant the script vanished mid-run printing nothing at all.
get_stack_output() {
    local stack_name=$1
    local output_key=$2
    local region=${3:-$REGION}  # Use provided region or default to $REGION
    aws cloudformation describe-stacks \
        $PROFILE_FLAG \
        --region $region \
        --stack-name "$stack_name" \
        --query "Stacks[0].Outputs[?OutputKey=='$output_key'].OutputValue" \
        --output text || true
}

# Build CDK infrastructure
print_section "📦 Step 1: Building CDK Infrastructure"
cd "$(dirname "$0")"

echo "Building CDK app (downloads Maven dependencies on first run)..."
cd ../cdk
# Tested inline: under `set -e` a separate `if [ $? -ne 0 ]` never runs, because the failing
# command has already exited the script and the message never prints.
if ! mvn -B -q clean compile; then
    echo -e "${RED}❌ CDK build failed${NC}"
    exit 1
fi
echo -e "${GREEN}✅ CDK build complete${NC}"

# Bootstrap CDK if needed
print_section "🚀 Step 2: Checking CDK Bootstrap"
if ! aws cloudformation describe-stacks $PROFILE_FLAG --region $REGION --stack-name CDKToolkit &>/dev/null; then
    echo "CDK not bootstrapped in this region. Bootstrapping..."
    cdk bootstrap $PROFILE_FLAG --region $REGION
    echo -e "${GREEN}✅ CDK bootstrap complete${NC}"
else
    # Check bootstrap version
    BOOTSTRAP_VERSION=$(aws cloudformation describe-stacks $PROFILE_FLAG --region $REGION --stack-name CDKToolkit --query 'Stacks[0].Outputs[?OutputKey==`BootstrapVersion`].OutputValue' --output text 2>/dev/null || echo "0")
    REQUIRED_VERSION=21
    
    if [ "$BOOTSTRAP_VERSION" -lt "$REQUIRED_VERSION" ]; then
        echo -e "${YELLOW}⚠️  CDK bootstrap stack is outdated${NC}"
        echo "   Current version: $BOOTSTRAP_VERSION"
        echo "   Required version: $REQUIRED_VERSION"
        echo ""
        echo "The bootstrap stack needs to be upgraded. This is safe and backward compatible,"
        echo "but may affect other CDK applications in this account/region."
        echo ""
        read -p "Upgrade bootstrap stack? (y/n): " -n 1 -r
        echo
        if [[ $REPLY =~ ^[Yy]$ ]]; then
            echo "Upgrading CDK bootstrap..."
            cdk bootstrap $PROFILE_FLAG --region $REGION
            echo -e "${GREEN}✅ CDK bootstrap upgraded${NC}"
        else
            echo -e "${RED}❌ Deployment cannot proceed with outdated bootstrap${NC}"
            exit 1
        fi
    else
        echo -e "${GREEN}✅ CDK bootstrap is up to date (version $BOOTSTRAP_VERSION)${NC}"
    fi
fi

# Deploy all stacks
print_section "📦 Step 3: Deploying All Stacks"
echo "Deploying all stacks (CDK will handle dependencies and parallelize where possible):"
echo "  - CustomerSupportAssistantStack (Supervisor + Cognito + Memory)"
echo "  - KnowledgeBaseStack (Knowledge Bases)"
echo "  - PersonalizationAgentStack"
echo "  - OrderManagementAgentStack"
echo "  - ProductRecommendationAgentStack"
echo "  - TroubleshootingAgentStack"
echo ""

if ! cdk deploy --all \
    $PROFILE_FLAG \
    --context "application=$APPLICATION_TAG" \
    $NATIVE_IMAGE_FLAG \
    --require-approval never; then
    echo -e "${RED}❌ Stack deployment failed${NC}"
    exit 1
fi
echo -e "${GREEN}✅ All stacks deployed${NC}"

# Verify all stack outputs
print_section "🔍 Step 4: Verifying Stack Outputs"

echo ""
echo "Checking CustomerSupportAssistantStack outputs..."
SUPERVISOR_ARN=$(get_stack_output "CustomerSupportAssistantStack" "SupervisorAgentRuntimeArn")
USER_POOL_ID=$(get_stack_output "CustomerSupportAssistantStack" "UserPoolId")
USER_POOL_CLIENT_ID=$(get_stack_output "CustomerSupportAssistantStack" "UserPoolClientId")
MEMORY_ID=$(get_stack_output "CustomerSupportAssistantStack" "MemoryId")
SUPERVISOR_MODEL_ID=$(get_stack_output "CustomerSupportAssistantStack" "SupervisorModelId")
AGENT_MODEL_ID=$(get_stack_output "CustomerSupportAssistantStack" "AgentModelId")

if [ -z "$SUPERVISOR_ARN" ] || [ -z "$USER_POOL_ID" ] || [ -z "$USER_POOL_CLIENT_ID" ]; then
    echo -e "${RED}❌ Missing required outputs from CustomerSupportAssistantStack in $REGION${NC}"
    [ -n "$SUPERVISOR_ARN" ]      || echo "   - SupervisorAgentRuntimeArn"
    [ -n "$USER_POOL_ID" ]        || echo "   - UserPoolId"
    [ -n "$USER_POOL_CLIENT_ID" ] || echo "   - UserPoolClientId"
    echo ""
    echo "Any AWS error printed above explains why. If the stack lives in another region,"
    echo "name it: ./deploy-infrastructure.sh --profile $PROFILE --region eu-west-1"
    exit 1
fi
echo -e "${GREEN}✅ CustomerSupportAssistantStack outputs verified${NC}"

echo ""
echo "Checking KnowledgeBaseStack outputs..."
PERSONALIZATION_KB=$(get_stack_output "KnowledgeBaseStack" "PersonalizationKnowledgeBaseId")
TROUBLESHOOTING_KB=$(get_stack_output "KnowledgeBaseStack" "TroubleshootingKnowledgeBaseId")

if [ -z "$PERSONALIZATION_KB" ] || [ -z "$TROUBLESHOOTING_KB" ]; then
    echo -e "${RED}❌ Missing required outputs from KnowledgeBaseStack in $REGION${NC}"
    [ -n "$PERSONALIZATION_KB" ] || echo "   - PersonalizationKnowledgeBaseId"
    [ -n "$TROUBLESHOOTING_KB" ] || echo "   - TroubleshootingKnowledgeBaseId"
    exit 1
fi
echo -e "${GREEN}✅ KnowledgeBaseStack outputs verified${NC}"

echo ""
echo "Checking agent stack outputs..."
PERSONALIZATION_ARN=$(get_stack_output "PersonalizationAgentStack" "PersonalizationAgentRuntimeArn")
ORDER_MGMT_ARN=$(get_stack_output "OrderManagementAgentStack" "OrderManagementAgentRuntimeArn")
PRODUCT_REC_ARN=$(get_stack_output "ProductRecommendationAgentStack" "ProductRecommendationAgentRuntimeArn")
TROUBLESHOOTING_ARN=$(get_stack_output "TroubleshootingAgentStack" "TroubleshootingAgentRuntimeArn")

if [ -z "$PERSONALIZATION_ARN" ] || [ -z "$ORDER_MGMT_ARN" ] || [ -z "$PRODUCT_REC_ARN" ] || [ -z "$TROUBLESHOOTING_ARN" ]; then
    echo -e "${RED}❌ Missing required outputs from agent stacks in $REGION${NC}"
    [ -n "$PERSONALIZATION_ARN" ] || echo "   - PersonalizationAgentStack/PersonalizationAgentRuntimeArn"
    [ -n "$ORDER_MGMT_ARN" ]      || echo "   - OrderManagementAgentStack/OrderManagementAgentRuntimeArn"
    [ -n "$PRODUCT_REC_ARN" ]     || echo "   - ProductRecommendationAgentStack/ProductRecommendationAgentRuntimeArn"
    [ -n "$TROUBLESHOOTING_ARN" ] || echo "   - TroubleshootingAgentStack/TroubleshootingAgentRuntimeArn"
    exit 1
fi
echo -e "${GREEN}✅ All agent stack outputs verified${NC}"

# Display deployment summary
print_section "📋 Deployment Summary"

echo ""
echo -e "${GREEN}✅ All stacks deployed successfully!${NC}"
echo ""
echo "Stack Outputs:"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo ""
echo "CustomerSupportAssistantStack:"
echo "  Supervisor Runtime ARN: $SUPERVISOR_ARN"
echo "  User Pool ID: $USER_POOL_ID"
echo "  User Pool Client ID: $USER_POOL_CLIENT_ID"
echo "  Memory ID: $MEMORY_ID"
echo "  Supervisor Model ID: $SUPERVISOR_MODEL_ID"
echo "  Specialist Model ID: $AGENT_MODEL_ID"
echo ""
echo "KnowledgeBaseStack:"
echo "  Personalization KB ID: $PERSONALIZATION_KB"
echo "  Troubleshooting KB ID: $TROUBLESHOOTING_KB"
echo ""
echo "Agent Stacks:"
echo "  Personalization Agent: $PERSONALIZATION_ARN"
echo "  Order Management Agent: $ORDER_MGMT_ARN"
echo "  Product Recommendation Agent: $PRODUCT_REC_ARN"
echo "  Troubleshooting Agent: $TROUBLESHOOTING_ARN"
echo ""
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"

# Save outputs to file
OUTPUT_FILE="$SCRIPT_DIR/deployment-outputs.json"
cat > "$OUTPUT_FILE" << EOF
{
  "timestamp": "$(date -u +"%Y-%m-%dT%H:%M:%SZ")",
  "region": "$REGION",
  "account": "$ACCOUNT",
  "stacks": {
    "CustomerSupportAssistantStack": {
      "supervisorRuntimeArn": "$SUPERVISOR_ARN",
      "userPoolId": "$USER_POOL_ID",
      "userPoolClientId": "$USER_POOL_CLIENT_ID",
      "memoryId": "$MEMORY_ID",
      "supervisorModelId": "$SUPERVISOR_MODEL_ID",
      "agentModelId": "$AGENT_MODEL_ID"
    },
    "KnowledgeBaseStack": {
      "personalizationKnowledgeBaseId": "$PERSONALIZATION_KB",
      "troubleshootingKnowledgeBaseId": "$TROUBLESHOOTING_KB"
    },
    "AgentStacks": {
      "personalizationAgentRuntimeArn": "$PERSONALIZATION_ARN",
      "orderManagementAgentRuntimeArn": "$ORDER_MGMT_ARN",
      "productRecommendationAgentRuntimeArn": "$PRODUCT_REC_ARN",
      "troubleshootingAgentRuntimeArn": "$TROUBLESHOOTING_ARN"
    }
  }
}
EOF

echo ""
echo -e "${GREEN}✅ Deployment outputs saved to: $OUTPUT_FILE${NC}"

# Configure runtime authorization headers
print_section "🔐 Step 5: Configuring Runtime Authorization Headers"

echo ""
echo "Configuring Authorization header pass-through for all agent runtimes..."
echo ""

# Next steps
print_section "🎯 Next Steps"

echo ""
echo "1. Test the system:"
echo "   # Build the test client and seed the test users (from the repository root):"
echo "   mvn -f client/pom.xml package"
echo "   ./scripts/setup-users.sh --password 'TestPassword123!'"
echo ""
echo "   # Check the deployment:"
echo "   ./scripts/check-infrastructure.sh          # every resource is deployed and ready"
echo "   ./scripts/check-subagents.sh               # each specialized agent answers"
echo "   ./scripts/check-supervisor-delegation.sh   # the supervisor delegates correctly"
echo "   ./scripts/check-supervisor.sh              # the supervisor performs correctly"
echo ""
echo "   # Watch streaming events:"
echo "   java -jar client/target/supervisor-test-client-1.0.0.jar --customer=0 --agent=personalization"
echo ""
echo "2. Monitor runtime logs:"
echo "   Supervisor: aws logs tail /aws/bedrock-agentcore/runtimes/$(echo $SUPERVISOR_ARN | cut -d'/' -f2)-DEFAULT $PROFILE_FLAG --follow"
echo "   Personalization: aws logs tail /aws/bedrock-agentcore/runtimes/$(echo $PERSONALIZATION_ARN | cut -d'/' -f2)-DEFAULT $PROFILE_FLAG --follow"
echo "   Order Management: aws logs tail /aws/bedrock-agentcore/runtimes/$(echo $ORDER_MGMT_ARN | cut -d'/' -f2)-DEFAULT $PROFILE_FLAG --follow"
echo "   Product Recommendation: aws logs tail /aws/bedrock-agentcore/runtimes/$(echo $PRODUCT_REC_ARN | cut -d'/' -f2)-DEFAULT $PROFILE_FLAG --follow"
echo "   Troubleshooting: aws logs tail /aws/bedrock-agentcore/runtimes/$(echo $TROUBLESHOOTING_ARN | cut -d'/' -f2)-DEFAULT $PROFILE_FLAG --follow"
echo ""

print_section "✅ Deployment Complete!"
echo ""
