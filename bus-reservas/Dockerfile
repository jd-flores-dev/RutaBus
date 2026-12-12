# syntax=docker/dockerfile:1
# RutaBus - servicio de reservas. Imagen en dos etapas: quien clone el repositorio
# solo necesita Docker (no un JDK ni Maven en su PC).

# 1) Compilar con el JDK 17 y el Maven Wrapper del proyecto.
FROM eclipse-temurin:17-jdk AS construccion
WORKDIR /fuente
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/ src/
# El cache de ~/.m2 sobrevive entre construcciones: las dependencias se descargan una vez.
# Las pruebas se ejecutan fuera de Docker (mvnw verify); aqui solo se empaqueta.
RUN --mount=type=cache,target=/root/.m2 \
    sh ./mvnw -B -q -Dmaven.test.skip=true package \
 && cp target/bus-reservas-*.jar /aplicacion.jar

# 2) Ejecutar solo con la JRE 17, sin herramientas de compilacion ni codigo fuente.
FROM eclipse-temurin:17-jre
RUN groupadd --system rutabus && useradd --system --gid rutabus --no-create-home rutabus
WORKDIR /app
COPY --from=construccion /aplicacion.jar app.jar
USER rutabus
# La JVM respeta el limite de memoria del contenedor (mem_limit en docker-compose.yml).
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError" \
    APP_BIND=0.0.0.0
# 8080: web y API REST; 5000: sockets TCP (Nginx los reparte entre las instancias).
EXPOSE 8080 5000
# Forma exec: java es el PID 1 y recibe SIGTERM para el apagado ordenado.
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
