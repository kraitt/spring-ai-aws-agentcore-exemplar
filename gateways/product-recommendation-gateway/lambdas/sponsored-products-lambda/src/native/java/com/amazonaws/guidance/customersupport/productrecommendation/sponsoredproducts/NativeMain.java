package com.amazonaws.guidance.customersupport.productrecommendation.sponsoredproducts;

import com.amazonaws.guidance.customersupport.lambdaruntime.NativeLambdaRuntime;

/**
 * Entry point of the natively compiled sponsored products target.
 *
 * <p>The managed Java runtime is handed a handler and brings the invocation loop with it. A
 * native binary <em>is</em> the runtime, so it starts here instead: the handler is constructed
 * once and every invocation is served against that instance, which is the lifetime the managed
 * runtime gives it too.
 *
 * <p>This sits under {@code src/native/java}, a source root only the {@code native} Maven
 * profile adds. The default build never compiles it and so never needs the runtime module on
 * its classpath, leaving the jar that {@code cdk deploy} produces exactly what it was.
 */
public final class NativeMain {

  private NativeMain() {
  }

  public static void main(final String[] args) {
    NativeLambdaRuntime.run(new SponsoredProductsHandler());
  }
}
