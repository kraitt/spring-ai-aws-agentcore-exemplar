package com.amazonaws.guidance.customersupport.lambdaruntime;

import com.amazonaws.services.lambda.runtime.LambdaLogger;

import java.nio.charset.StandardCharsets;

/**
 * Writes handler logs to standard output, which Lambda forwards to the function's CloudWatch log
 * stream. The managed runtime can address the log stream directly over a socket; a custom runtime
 * cannot, and does not need to - stdout ends up in the same place.
 */
final class StandardOutputLogger implements LambdaLogger {

  @Override
  public void log(final String message) {
    System.out.println(message);
  }

  @Override
  public void log(final byte[] message) {
    log(new String(message, StandardCharsets.UTF_8));
  }
}
