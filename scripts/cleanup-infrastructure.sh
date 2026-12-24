#!/bin/bash
set -e

# Customer Support Assistant Cleanup Script
#
# Removes AWS resources and local files created by this guidance.
# Provides multiple cleanup options to preserve Knowledge Base data if desired.
#
# USAGE:
#   ./cleanup-infrastructure.sh [PROFILE] [REGION]
#
# Can be run from any directory; all paths resolve relative to the repo.
#
# ARGUMENTS:
#   PROFILE  AWS CLI profile name (optional, falls back to AWS_PROFILE, then the
#            AWS CLI's own default credential resolution)
#   REGION   AWS region (optional). Falls back to AWS_REGION, then
#            AWS_DEFAULT_REGION, then the profile's configured region, then
#            eu-west-1. Resolved exactly as deploy-infrastructure.sh resolves
#            its --region, so the two agree on where the stacks are; taken
#            positionally here, and unlike deploy the profile is optional.
#
# OPTIONS:
#   1-3: Clean local files only (preserves AWS resources)
#   4:   Destroy all stacks except Knowledge Base + clean local files
#   5:   Destroy all stacks including Knowledge Base + clean local files
#
# NOTE: Options 4-5 handle region-specific cleanup

if [ "$1" == "-h" ] || [ "$1" == "--help" ]; then
    echo "Usage: ./cleanup-infrastructure.sh [PROFILE] [REGION]"
    echo ""
    echo "Removes AWS resources and local files created by this guidance."
    echo "Takes the same profile and region as deploy-infrastructure.sh, positionally"
    echo "rather than as flags, and resolves them the same way."
    echo ""
    echo "Arguments:"
    echo "  PROFILE  AWS profile name (optional, uses AWS CLI default if not specified)"
    echo "  REGION   AWS region (optional). Falls back to AWS_REGION, then"
    echo "           AWS_DEFAULT_REGION, then the profile's configured region,"
    echo "           then eu-west-1. The banner prints which one was used."
    echo ""
    echo "Examples:"
    echo "  ./cleanup-infrastructure.sh                       # Use AWS CLI defaults"
    echo "  ./cleanup-infrastructure.sh my-profile            # Custom profile"
    echo "  ./cleanup-infrastructure.sh my-profile eu-west-1  # Custom profile and region"
    exit 0
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

# The argument wins over the environment, so a profile can be named for one run
# without touching AWS_PROFILE. Left empty when neither is set: passing an
# explicit `--profile default` breaks the setups that have no profile of that
# name and authenticate from the environment or an SSO session instead.
PROFILE="${1:-$AWS_PROFILE}"
REGION="$2"
PROFILE_FLAG=""
if [ -n "$PROFILE" ]; then
    PROFILE_FLAG="--profile $PROFILE"
    # Exported as well as passed, so the tooling cdk shells out to during a
    # destroy resolves the same credentials as the aws calls below.
    export AWS_PROFILE="$PROFILE"
fi

# Region precedence, matching deploy-infrastructure.sh exactly: the explicit region, then
# AWS_REGION, then AWS_DEFAULT_REGION, then the profile's configured region, then this
# guidance's home region. Cleanup has to resolve the region the same way the deploy did, or
# it goes looking for stacks in one region while they sit in another and reports nothing to
# destroy - and it deletes test-users-config-${REGION}.json, so a wrong region silently
# leaves the real file behind.
REGION_SOURCE="argument"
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

echo "=== Customer Support Assistant Cleanup ==="
echo "Profile: ${PROFILE:-<AWS CLI default>}"
echo "Region: $REGION (from $REGION_SOURCE)"
echo ""

# Function to delete test user config file
cleanup_test_users() {
    echo "Deleting test user config file..."
    rm -f "$SCRIPT_DIR/test-users-config-${REGION}.json"
    rm -f "$SCRIPT_DIR/test-config.json"
    echo "✓ Test user config files removed"
    echo ""
    echo "ℹ️  Note: Cognito users still exist in AWS."
    echo "   To update passwords and regenerate config:"
    echo "   - Run deployment script (generates new random password)"
    echo "   - Or manually: $SCRIPT_DIR/setup-users.sh --password '<NewPassword>'"
}

# Function to delete deployment outputs
cleanup_deployment_outputs() {
    echo "Cleaning up deployment outputs..."
    rm -f "$SCRIPT_DIR/deployment-outputs.json"
    rm -rf "$REPO_ROOT/cdk/cdk.out"
    rm -rf "$REPO_ROOT/cdk/target"
    echo "✓ Deployment outputs removed"
}

# The specialist agent stacks, dependents first. Every one of them imports
# exports from CustomerSupportAssistantStack, so they all have to go before it.
# Keep in sync with the stacks CustomerSupportAssistantApp.java creates.
AGENT_STACKS=(
    PersonalizationAgentStack
    OrderManagementAgentStack
    ProductRecommendationAgentStack
    TroubleshootingAgentStack
    BrowserAgentStack
)

# An AgentCore runtime takes longer to tear down than the CloudFormation
# resource handler is willing to wait: the handler abandons its stabilisation
# poll after roughly five minutes and reports NotStabilized, which leaves the
# stack in DELETE_FAILED even though the runtime itself was deleted. Re-issuing
# the delete then finds nothing left to remove and completes, so retry a failed
# destroy instead of making the operator finish the job in the console.
MAX_DESTROY_ATTEMPTS=3

# Re-issues delete-stack for whichever of the named stacks are sitting in
# DELETE_FAILED, one at a time so a stack never goes before something that
# still imports its exports. Returns non-zero when none of them is in that
# state, which means the destroy failed for some other reason and retrying it
# would just fail the same way.
retry_failed_deletes() {
    local stuck=()
    local stack status

    for stack in "$@"; do
        status=$(aws cloudformation describe-stacks --stack-name "$stack" \
            $PROFILE_FLAG --region "$REGION" \
            --query 'Stacks[0].StackStatus' --output text 2>/dev/null || true)
        if [ "$status" = "DELETE_FAILED" ]; then
            stuck+=("$stack")
        fi
    done

    if [ ${#stuck[@]} -eq 0 ]; then
        return 1
    fi

    for stack in "${stuck[@]}"; do
        echo "  ${stack} is DELETE_FAILED - re-issuing delete..."
        aws cloudformation delete-stack --stack-name "$stack" \
            $PROFILE_FLAG --region "$REGION" || true
        aws cloudformation wait stack-delete-complete --stack-name "$stack" \
            $PROFILE_FLAG --region "$REGION" 2>/dev/null || true
    done
}

# Destroys the named stacks, retrying the ones CloudFormation leaves in
# DELETE_FAILED. Returns non-zero if they are still failing after
# MAX_DESTROY_ATTEMPTS.
destroy_cdk_stacks() {
    local attempt=1

    while :; do
        if cdk destroy "$@" $PROFILE_FLAG --region "$REGION" --force; then
            return 0
        fi

        if [ "$attempt" -ge "$MAX_DESTROY_ATTEMPTS" ]; then
            echo "  Still failing after ${MAX_DESTROY_ATTEMPTS} attempts."
            return 1
        fi

        echo ""
        echo "Destroy failed (attempt ${attempt}/${MAX_DESTROY_ATTEMPTS}). Looking for stacks stuck in DELETE_FAILED..."
        if ! retry_failed_deletes "$@"; then
            echo "  Nothing is in DELETE_FAILED, so this was not a stabilisation timeout."
            return 1
        fi

        attempt=$((attempt + 1))
    done
}

# Function to destroy CDK stacks
destroy_stacks() {
    local skip_kb=$1
    local stacks=("${AGENT_STACKS[@]}" CustomerSupportAssistantStack)

    echo ""
    echo "Destroying CDK stacks..."
    if [ "$skip_kb" = "true" ]; then
        echo "Knowledge Base will be preserved."
    else
        stacks+=(KnowledgeBaseStack)
    fi
    echo "This will delete deployed resources."
    read -p "Continue? (yes/no): " confirm

    if [ "$confirm" != "yes" ]; then
        echo "Stack destruction cancelled"
        return
    fi

    if [ "$skip_kb" = "true" ]; then
        echo "Destroying backend stacks in ${REGION} (preserving KnowledgeBaseStack)..."
    else
        echo "Destroying all backend stacks in ${REGION}..."
    fi
    # cdk resolves its app from cdk.json in the working directory, so run it from
    # the cdk module - in a subshell, to leave our own cwd untouched.
    if ! (cd "$REPO_ROOT/cdk" && destroy_cdk_stacks "${stacks[@]}"); then
        echo ""
        echo "❌ Some stacks could not be destroyed. Re-run this script to try again,"
        echo "   or inspect them with:"
        echo "     aws cloudformation describe-stack-events --stack-name <name>${PROFILE_FLAG:+ $PROFILE_FLAG} --region ${REGION}"
        return 1
    fi
    echo "✓ Stacks destroyed"
    echo ""
    echo "Note: Docker images and layers are not automatically cleaned up."
    echo "To reclaim disk space, you can manually run:"
    echo "  docker system prune -a  # Removes all unused images (affects all projects)"
}

# Main menu
echo "What would you like to clean up?"
echo ""
echo "Local Files Only:"
echo "  1) Test user config (new password generated and pushed to users on next deploy)"
echo "  2) CDK build artifacts (cdk.out/, target/, deployment-outputs.json)"
echo "  3) All local files (options 1-2)"
echo ""
echo "AWS Stacks + Local Files:"
echo "  4) Destroy all stacks except Knowledge Base"
echo "  5) Destroy all stacks including Knowledge Base"
echo ""
echo "  6) Cancel"
echo ""
read -p "Select option (1-6): " option

case $option in
    1)
        cleanup_test_users
        ;;
    2)
        cleanup_deployment_outputs
        ;;
    3)
        cleanup_test_users        
        cleanup_deployment_outputs
        echo "✓ All generated files cleaned"
        ;;
    4)
        cleanup_test_users        
        cleanup_deployment_outputs
        destroy_stacks true
        echo "✓ Cleanup complete (Knowledge Base preserved)"
        ;;
    5)
        cleanup_test_users
        cleanup_deployment_outputs
        destroy_stacks false
        echo "✓ Complete cleanup finished"
        ;;
    6)
        echo "Cleanup cancelled"
        exit 0
        ;;
    *)
        echo "Invalid option"
        exit 1
        ;;
esac

echo ""
echo "=== Cleanup Complete ==="
