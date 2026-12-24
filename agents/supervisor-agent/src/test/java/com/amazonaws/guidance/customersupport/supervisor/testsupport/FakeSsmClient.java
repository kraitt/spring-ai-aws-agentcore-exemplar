package com.amazonaws.guidance.customersupport.supervisor.testsupport;

import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.GetParameterRequest;
import software.amazon.awssdk.services.ssm.model.GetParameterResponse;
import software.amazon.awssdk.services.ssm.model.Parameter;
import software.amazon.awssdk.services.ssm.model.ParameterNotFoundException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Parameter Store stand-in that answers from a map and records every name it was asked for,
 * so tests can assert on how often the real client would have been called.
 */
public class FakeSsmClient implements SsmClient {

    private final Map<String, String> parameters = new HashMap<>();

    private final List<String> requestedNames = new ArrayList<>();

    private RuntimeException failure;

    /** Registers the value {@code getParameter} should answer with for {@code name}. */
    public FakeSsmClient withParameter(String name, String value) {
        parameters.put(name, value);
        return this;
    }

    /** Makes every subsequent read fail with {@code failure}. */
    public FakeSsmClient failingWith(RuntimeException failure) {
        this.failure = failure;
        return this;
    }

    /** @return the parameter names read so far, in order, including repeats */
    public List<String> requestedNames() {
        return List.copyOf(requestedNames);
    }

    @Override
    public GetParameterResponse getParameter(GetParameterRequest request) {
        requestedNames.add(request.name());
        if (failure != null) {
            throw failure;
        }
        String value = parameters.get(request.name());
        if (value == null) {
            throw ParameterNotFoundException.builder().message("Parameter " + request.name() + " not found").build();
        }
        return GetParameterResponse.builder().parameter(Parameter.builder().name(request.name()).value(value).build())
                .build();
    }

    @Override
    public String serviceName() {
        return SsmClient.SERVICE_NAME;
    }

    @Override
    public void close() {
    }

}
