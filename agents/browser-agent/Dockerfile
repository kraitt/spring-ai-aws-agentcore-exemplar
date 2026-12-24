# check=skip=FromPlatformFlagConstDisallowed
# Stage 1: compile the Spring Boot browser agent
FROM --platform=linux/arm64 maven:3.9-amazoncorretto-25 AS build

WORKDIR /build

# Resolve dependencies before copying sources so they stay cached across code changes
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q package -DskipTests && mv target/browser-agent-*.jar target/application.jar

# Stage 2: split the fat jar into layers so redeploys only push what changed
FROM --platform=linux/arm64 amazoncorretto:25 AS extract

WORKDIR /extract
COPY --from=build /build/target/application.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

# Stage 3: runtime
#
# The other agents run on amazoncorretto:25-alpine. This one cannot. The AgentCore Browser
# module drives the remote browser with Playwright, and Playwright ships its driver as a Node
# binary linked against glibc -- Alpine is musl, and Playwright does not support it. Connecting
# over CDP rather than launching a browser locally does not get around it, because
# Playwright.create() still spawns that driver process before any connection is made. So this
# image is the glibc Amazon Linux 2023 variant, at the cost of roughly 150MB over the others.
FROM --platform=linux/arm64 amazoncorretto:25

# Create non-root user (security requirement). The Alpine variant the other agents use has
# addgroup/adduser built into busybox; this one is Amazon Linux 2023 minimal, which ships
# neither, so shadow-utils is installed for the two commands and then removed again rather
# than left in the runtime image.
RUN dnf install -y shadow-utils \
    && groupadd -r appgroup \
    && useradd -r -g appgroup appuser \
    && dnf remove -y shadow-utils \
    && dnf clean all \
    && rm -rf /var/cache/dnf

WORKDIR /app

# Ordered least- to most-frequently changing so Docker reuses the heavy layers
COPY --from=extract --chown=appuser:appgroup /extract/extracted/dependencies/ ./
COPY --from=extract --chown=appuser:appgroup /extract/extracted/spring-boot-loader/ ./
COPY --from=extract --chown=appuser:appgroup /extract/extracted/snapshot-dependencies/ ./
COPY --from=extract --chown=appuser:appgroup /extract/extracted/application/ ./

# Playwright installs a local Chromium on first use by default. This agent never launches one
# -- it connects over CDP to the browser AgentCore runs -- so the download is a few hundred
# megabytes fetched at startup and then ignored, on a runtime with no reason to reach a CDN.
ENV PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1

USER appuser

# Expose AgentCore Runtime port
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "application.jar"]
