# Gateway Shared

The one piece of Java every gateway target can share: `lambda-native-runtime`, the Lambda Runtime
API loop a natively compiled tool Lambda runs as its entry point.

**Nothing here ships by default.** A `cdk deploy` with no flags packages each of the seven gateway
Lambdas as a shaded jar on the managed Java runtime, which brings its own invocation loop — this
module is neither compiled into it nor on its classpath. It exists only for
`cdk deploy -c nativeImage=true`, where a Lambda becomes a GraalVM binary on `provided.al2023` and
*is* its own runtime, so it has to poll the Runtime API itself.

```mermaid
flowchart LR
    subgraph LAMBDA["Lambda execution environment · provided.al2023"]
        API["Runtime API<br/>AWS_LAMBDA_RUNTIME_API"]

        subgraph BIN["bootstrap · one GraalVM binary"]
            MAIN["NativeMain<br/>src/native/java, per module"]
            LOOP["NativeLambdaRuntime.run"]
            CTX["RuntimeContext<br/>RuntimeClientContext"]
            H["OrdersHandler / KbQueryHandler / …<br/>RequestHandler&lt;Map, Map&gt;"]
            MAIN --> LOOP
            LOOP --> CTX
            LOOP --> H
        end
    end

    GW["AgentCore Gateway"] -->|"invoke · tool name in client context"| API
    API -->|"GET /invocation/next"| LOOP
    LOOP -->|"POST /invocation/{id}/response<br/>POST /invocation/{id}/error"| API
    H -->|"println"| CW[("CloudWatch<br/>via stdout")]
```

## What each class is for

| Class | Role |
| --- | --- |
| `NativeLambdaRuntime` | The loop. `run(handler)` blocks on the next invocation forever; `serveOne` is one pass, package-private so a test can drive it. |
| `RuntimeContext` | The `Context` for one invocation, assembled from the response headers plus `AWS_LAMBDA_*` environment variables. |
| `RuntimeClientContext` | The `Lambda-Runtime-Client-Context` header parsed — this is where the invoked tool name arrives. |
| `StandardOutputLogger` | `LambdaLogger` over `System.out`, which Lambda forwards to the function's log stream. |
| `ToolPayloadFeature` | A native-image build-time `Feature`, not runtime code. Registers the *consuming* module's classes for reflection so Jackson can serialize a tool response. |

### The loop

Three of the Runtime API's four endpoints, over plain `HttpClient` against loopback:

1. `GET /2018-06-01/runtime/invocation/next` — blocks until Lambda has work. **Deliberately no
   timeout**: the next invocation may be hours away, and a timeout here would be a bug.
2. `POST …/{requestId}/response` — the handler's map, serialized.
3. `POST …/{requestId}/error` — on any `Throwable` from the handler, with `errorMessage`,
   `errorType` and `stackTrace`.

`/runtime/init/error` is unused; a failure before the first poll kills the process, which is the
same signal.

Two choices in there are load-bearing:

**A throwing handler is reported, not rethrown.** The sandbox is still healthy and the caller — a
model deciding what to say next — is owed a response, so the loop reports a function error and
carries on. That is what the managed Java runtime does too. Catching `Throwable` rather than
`Exception` is on purpose: a native image raises `Error`s a JVM never does (a payload type missing
from the image's reflection metadata is one), and letting those exit the process tells Lambda only
that the binary died.

**A Runtime API failure is *not* caught.** It means the execution environment is gone, and dying
is what lets Lambda replace it.

### Why not `aws-lambda-java-runtime-interface-client`

It is the same loop, maintained by AWS. It reaches the Runtime API through a bundled JNI library
and ships no GraalVM reachability metadata, so putting it in a native image means hand-written JNI
configuration and extracting a `.so` into the image. The protocol above is three HTTP calls against
`127.0.0.1`; implementing it directly costs less than configuring around that.

### How a target learns which tool was called

Tool arguments arrive at the root of the event, so a target serving more than one tool cannot tell
them apart from the payload. AgentCore Gateway puts the name in the client context under
`bedrockAgentCoreToolName`, and `RuntimeClientContext` is what makes
`context.getClientContext().getCustom()` return it — the same call the handlers already make on the
managed runtime.

The Runtime API hands the header over as JSON, but it reaches Lambda base64-encoded through
`X-Amz-Client-Context` on the Invoke call, so both encodings are accepted rather than trusting one
side of a decode this module does not own. No client context at all yields `null`, matching the
managed runtime and what the handlers expect.

`getIdentity()` and `ClientContext.getClient()` are always `null` — both carry mobile-SDK detail
that nothing in this system sends and no handler reads.

### `ToolPayloadFeature`

Every tool returns records — an order, an inventory item, a knowledge base result — and Jackson
reads their components reflectively. native-image keeps only what it can prove reachable, and a
reflective read proves nothing, so without this the binary builds cleanly and fails at the first
invocation with *"Unable to serialize response body"*.

Rather than list payload types per Lambda in a metadata file that silently goes stale the first
time a tool gains one, the feature registers **every class the consuming module itself compiled**.
The discriminator is packaging: a module's own output is on the image class path as a *directory*,
its dependencies as *jars*. Dependency metadata comes from the GraalVM reachability repository
instead — which is also why this module's own classes are never registered by it, being a jar.
These are functions of a few dozen classes, so registering all of them costs a negligible amount
of image size and nothing at runtime.

Each type is registered twice over: `registerAll…` makes members visible to a reflective *query*
like `getDeclaredMethods`, which is how a serializer discovers properties, and passing the members
themselves makes them *callable*. Only the first half gets as far as building the serializer and
then fails on the first accessor call.

It is enabled per Lambda with `--features=…ToolPayloadFeature` in the module's `native` profile.
Nothing loads it otherwise, including this module's own tests.

## How a Lambda picks this up

Each of the seven target modules declares the dependency **inside its `native` profile only**:

```xml
<profile>
  <id>native</id>
  <dependencies>
    <dependency>
      <groupId>com.amazonaws.guidance.customersupport</groupId>
      <artifactId>lambda-native-runtime</artifactId>
      <version>1.0.0</version>
    </dependency>
  </dependencies>
  …
</profile>
```

The only code that imports it is `NativeMain`, which lives under `src/native/java` — a source root
`build-helper-maven-plugin` adds in that same profile:

```java
public static void main(final String[] args) {
  NativeLambdaRuntime.run(new OrdersHandler());
}
```

The handler is constructed once and every invocation is served against that instance, which is the
lifetime the managed runtime gives it too. The default build never compiles that directory and so
never needs this module on its classpath, which is what keeps the jar `cdk deploy` produces exactly
what it was.

[`gateways/Dockerfile.native`](../Dockerfile.native) is the exception to the repo's usual rule that
a module builds in isolation. Its build context is the `gateways/` directory rather than the module,
precisely so this module is in reach:

```dockerfile
COPY shared/lambda-native-runtime ./lambda-native-runtime
RUN mvn -B -q -f lambda-native-runtime/pom.xml -DskipTests install
```

It is installed, not built in a reactor — the Lambda then resolves it as an ordinary dependency,
the same way it resolves under `mvn` at the repo root, where this module is listed ahead of the
seven targets for that reason.

### Why the pom has no parent

Same reason as every other module here: each is built twice, once in the root reactor and once in
isolation at deploy time where nothing above the module directory exists. A module inheriting its
Java release or dependency versions from the root pom would build fine under `mvn package` and fail
under `cdk deploy`. The Java 25 release, Jackson version and plugin versions are duplicated on
purpose.

## Building and testing

```bash
mvn -pl gateways/shared/lambda-native-runtime test   # from the repo root
mvn test                                             # or from the module directory
mvn -DskipTests install                              # what Dockerfile.native runs
```

The tests run the real loop against `StubRuntimeApi`, a `com.sun.net.httpserver` stand-in on
loopback that serves one queued invocation and records what gets posted back. No AWS, no mocks.
They cover the response path and its exact JSON, the event arriving as a `Map`, an empty payload
becoming an empty event, a throwing handler *and* a thrown `Error` both landing on the error path,
the tool name surfacing through the client context in both plain and base64 form, a missing client
context staying `null`, and `getRemainingTimeInMillis` clamping an expired deadline to zero.

Nothing here can be tested end to end without the native build. To exercise it for real:

```bash
NATIVE_IMAGE=true ./scripts/deploy-infrastructure.sh --region eu-west-1   # or cdk deploy --all -c nativeImage=true
java -jar client/target/client-1.0.0.jar --verify-gateways               # targets still ACTIVE
./scripts/check-subagents.sh                                             # tools still answer
```

Cold start after that is ~10 ms against a JVM start, and CloudFormation switches a live function's
packaging in place — the function name, its role and the gateway target pointing at it all survive
flipping the flag either way.

## Things worth knowing

**`NativeLambdaRuntime.run` refuses to start outside Lambda.** No `AWS_LAMBDA_RUNTIME_API` means
there is nothing to poll, and it throws saying so rather than looping against a URI built from
`null`. Running `bootstrap` on a laptop is not a supported way to try a tool — use the Lambda
runtime interface emulator the `provided.al2023` base image ships.

**There is no shutdown path, on purpose.** `run` returns only when the process ends. Lambda freezes
the environment between invocations and kills it when reclaiming it, so a handler holding something
that wants closing has no hook here to close it in.

**The event is always a `Map<String, Object>`, never a typed payload.** The handler signature is
fixed at `RequestHandler<Map<String, Object>, Map<String, Object>>`, which is what the gateway
targets already implement. A handler wanting a typed event would need the loop to know its type —
and would then need that type in the image's reflection metadata, which is the failure
`ToolPayloadFeature` exists to prevent.

**An empty body reaches the handler as an empty map, not an error.** That is what keeps a bare
`aws lambda invoke` with no payload useful for checking a deployed binary is alive.

**`getMemoryLimitInMB` returns 0 outside Lambda**, and `getLogGroupName`/`getFunctionName` return
`null` — all three read environment variables Lambda sets and nothing else does. No handler here
depends on them.

**The agents' native builds have nothing to do with this module.** `-c nativeImage=true` switches
both, but an agent is a Spring Boot server whose native image swaps `Dockerfile` for
`Dockerfile.native` and declares its reflection in an `AgentCoreRuntimeHints` class. Only the tool
Lambdas change *packaging* — jar to custom runtime — and only they need an invocation loop.

**The browser agent reaches its tools through the AgentCore Browser module, not a gateway**, so
none of this applies to it. Seven Lambdas across four gateways are the whole consumer set.
