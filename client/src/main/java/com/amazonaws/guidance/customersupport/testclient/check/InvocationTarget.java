package com.amazonaws.guidance.customersupport.testclient.check;

/**
 * Where to invoke an agent and as whom: what every check that exercises a deployed runtime
 * resolves out of the harvested configuration before it can ask the runtime anything.
 *
 * @param runtimeArn the runtime to invoke
 * @param region the region it is deployed in
 * @param token the signed-in customer's access token
 * @param customerId the customer to ask as
 */
public record InvocationTarget(String runtimeArn, String region, String token, String customerId) {

    /**
     * @param runtimeArn a runtime ARN, as the configuration records it
     * @return the runtime name its log group is named after: the segment after the last slash,
     * which is the whole value when there is none
     */
    public static String runtimeNameIn(String runtimeArn) {
        return runtimeArn.substring(runtimeArn.lastIndexOf('/') + 1);
    }
}
