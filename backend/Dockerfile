FROM eclipse-temurin:21-jdk-alpine AS build
ENV HOME=/tmp/builder GRADLE_USER_HOME=/tmp/builder/.gradle
USER 10001:10001
COPY --chown=10001:10001 . /workspace/
WORKDIR /workspace
RUN --mount=type=cache,target=/tmp/builder/.gradle,uid=10001,gid=10001 \
    sh gradlew --no-daemon bootJar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build --chown=0:0 --chmod=0444 /workspace/build/libs/*.jar app.jar
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --start-period=40s --interval=15s --timeout=4s --retries=3 CMD wget -q -O /dev/null "http://127.0.0.1:${SERVER_PORT:-8080}/actuator/health" || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
