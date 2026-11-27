# syntax=docker/dockerfile:1
# RutaBus - worker de notificaciones. Mismo esquema que bus-reservas/Dockerfile.

FROM eclipse-temurin:17-jdk AS construccion
WORKDIR /fuente
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 \
    sh ./mvnw -B -q -Dmaven.test.skip=true package \
 && cp target/notificaciones-worker-*.jar /aplicacion.jar

FROM eclipse-temurin:17-jre
RUN groupadd --system rutabus && useradd --system --gid rutabus --no-create-home rutabus
WORKDIR /app
COPY --from=construccion /aplicacion.jar app.jar
USER rutabus
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError" \
    APP_BIND=0.0.0.0
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
