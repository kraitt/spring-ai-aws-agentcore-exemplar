# check=skip=FromPlatformFlagConstDisallowed
# Stage 1: compile the Spring Boot product recommendation agent
FROM --platform=linux/arm64 maven:3.9-amazoncorretto-25 AS build

WORKDIR /build

# Resolve dependencies before copying sources so they stay cached across code changes
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q package -DskipTests && mv target/product-recommendation-agent-*.jar target/application.jar

# Stage 2: split the fat jar into layers so redeploys only push what changed
FROM --platform=linux/arm64 amazoncorretto:25-alpine AS extract

WORKDIR /extract
COPY --from=build /build/target/application.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

# Stage 3: runtime
FROM --platform=linux/arm64 amazoncorretto:25-alpine

# Create non-root user (security requirement)
RUN addgroup -S appgroup && adduser -S appuser -G appgroup

WORKDIR /app

# Ordered least- to most-frequently changing so Docker reuses the heavy layers
COPY --from=extract --chown=appuser:appgroup /extract/extracted/dependencies/ ./
COPY --from=extract --chown=appuser:appgroup /extract/extracted/spring-boot-loader/ ./
COPY --from=extract --chown=appuser:appgroup /extract/extracted/snapshot-dependencies/ ./
COPY --from=extract --chown=appuser:appgroup /extract/extracted/application/ ./

USER appuser

# Expose AgentCore Runtime port
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "application.jar"]
