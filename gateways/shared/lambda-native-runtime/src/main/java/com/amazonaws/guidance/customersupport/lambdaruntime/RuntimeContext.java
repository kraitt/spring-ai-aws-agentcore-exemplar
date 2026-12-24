package com.amazonaws.guidance.customersupport.lambdaruntime;

import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.CognitoIdentity;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;

import java.net.http.HttpHeaders;

/**
 * The {@link Context} for one invocation, assembled from the Runtime API response headers and
 * the function's own environment - the two places the managed runtime reads it from as well.
 *
 * <p>The gateway targets use two things off it: {@link #getLogger()} and, to tell which tool was
 * called, {@link #getClientContext()}.
 */
final class RuntimeContext implements Context {

  static final String REQUEST_ID_HEADER = "Lambda-Runtime-Aws-Request-Id";

  private static final String DEADLINE_HEADER = "Lambda-Runtime-Deadline-Ms";

  private static final String FUNCTION_ARN_HEADER = "Lambda-Runtime-Invoked-Function-Arn";

  private static final String CLIENT_CONTEXT_HEADER = "Lambda-Runtime-Client-Context";

  private static final LambdaLogger LOGGER = new StandardOutputLogger();

  private final HttpHeaders headers;

  RuntimeContext(final HttpHeaders headers) {
    this.headers = headers;
  }

  /** Returns the first value of a header, or null when it was not sent. */
  static String header(final HttpHeaders headers, final String name) {
    return headers.firstValue(name).orElse(null);
  }

  @Override
  public String getAwsRequestId() {
    return header(headers, REQUEST_ID_HEADER);
  }

  @Override
  public String getLogGroupName() {
    return System.getenv("AWS_LAMBDA_LOG_GROUP_NAME");
  }

  @Override
  public String getLogStreamName() {
    return System.getenv("AWS_LAMBDA_LOG_STREAM_NAME");
  }

  @Override
  public String getFunctionName() {
    return System.getenv("AWS_LAMBDA_FUNCTION_NAME");
  }

  @Override
  public String getFunctionVersion() {
    return System.getenv("AWS_LAMBDA_FUNCTION_VERSION");
  }

  @Override
  public String getInvokedFunctionArn() {
    return header(headers, FUNCTION_ARN_HEADER);
  }

  /**
   * Always null. The identity travels in {@code Lambda-Runtime-Cognito-Identity}, which is only
   * populated for invocations from the mobile SDK; nothing in this system invokes these
   * functions that way, and no handler reads it.
   */
  @Override
  public CognitoIdentity getIdentity() {
    return null;
  }

  @Override
  public ClientContext getClientContext() {
    return RuntimeClientContext.parse(header(headers, CLIENT_CONTEXT_HEADER));
  }

  @Override
  public int getMemoryLimitInMB() {
    String configured = System.getenv("AWS_LAMBDA_FUNCTION_MEMORY_SIZE");
    return configured == null ? 0 : Integer.parseInt(configured);
  }

  /**
   * Time left before Lambda stops the invocation, from the absolute deadline the Runtime API
   * sends. Clamped at zero rather than going negative once the deadline has passed.
   */
  @Override
  public int getRemainingTimeInMillis() {
    String deadline = header(headers, DEADLINE_HEADER);
    if (deadline == null) {
      return 0;
    }
    long remaining = Long.parseLong(deadline) - System.currentTimeMillis();
    return (int) Math.max(0, Math.min(remaining, Integer.MAX_VALUE));
  }

  @Override
  public LambdaLogger getLogger() {
    return LOGGER;
  }
}
