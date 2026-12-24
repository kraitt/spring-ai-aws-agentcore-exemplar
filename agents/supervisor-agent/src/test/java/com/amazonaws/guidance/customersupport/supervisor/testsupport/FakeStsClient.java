package com.amazonaws.guidance.customersupport.supervisor.testsupport;

import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityRequest;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * STS stand-in that answers with a fixed account and counts the calls, so tests can assert
 * the account lookup is cached rather than repeated per invocation.
 */
public class FakeStsClient implements StsClient {

    private final String accountId;

    private final AtomicInteger callCount = new AtomicInteger();

    private RuntimeException failure;

    public FakeStsClient(String accountId) {
        this.accountId = accountId;
    }

    /** Makes every subsequent lookup fail with {@code failure}. */
    public FakeStsClient failingWith(RuntimeException failure) {
        this.failure = failure;
        return this;
    }

    /** @return how many times the caller identity has been asked for */
    public int callCount() {
        return callCount.get();
    }

    @Override
    public GetCallerIdentityResponse getCallerIdentity(GetCallerIdentityRequest request) {
        callCount.incrementAndGet();
        if (failure != null) {
            throw failure;
        }
        return GetCallerIdentityResponse.builder().account(accountId).build();
    }

    @Override
    public String serviceName() {
        return StsClient.SERVICE_NAME;
    }

    @Override
    public void close() {
    }

}
