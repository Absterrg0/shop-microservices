# syntax=docker/dockerfile:1.7
# One Dockerfile for every service. Pick the module with --build-arg SERVICE=<module>.
#   docker build --build-arg SERVICE=order-service -t shop/order-service .

FROM maven:3.9.16-eclipse-temurin-25-noble AS build
WORKDIR /workspace

# Copy only the POMs first so the dependency download is cached until a POM changes.
COPY pom.xml ./
COPY common/pom.xml common/
COPY discovery-server/pom.xml discovery-server/
COPY api-gateway/pom.xml api-gateway/
COPY auth-service/pom.xml auth-service/
COPY product-service/pom.xml product-service/
COPY inventory-service/pom.xml inventory-service/
COPY order-service/pom.xml order-service/
COPY notification-service/pom.xml notification-service/
COPY ops-service/pom.xml ops-service/

ARG SERVICE
RUN test -n "$SERVICE" || (echo "Pass --build-arg SERVICE=<module>" && exit 1)
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl "$SERVICE" -am dependency:go-offline -DexcludeGroupIds=com.example.shop || true

COPY common/src common/src
COPY ${SERVICE}/src ${SERVICE}/src
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -pl "$SERVICE" -am package -DskipTests \
 && cp "$SERVICE/target/$SERVICE-1.0.0-SNAPSHOT.jar" /workspace/app.jar \
 && java -Djarmode=tools -jar /workspace/app.jar extract --layers --launcher --destination /workspace/extracted

FROM eclipse-temurin:25-jre-noble
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 --home-dir /app spring
WORKDIR /app

# Least-changing layers first, so a code change only rebuilds the small application layer.
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./

USER 10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
