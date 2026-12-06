# Build context: the repository root (the parent pom is needed).
#   docker build -f claims-service/Dockerfile .
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /src
COPY pom.xml .
COPY claims-service/pom.xml claims-service/
COPY fraud-service/pom.xml fraud-service/
COPY payment-service/pom.xml payment-service/
COPY payment-service-c8/pom.xml payment-service-c8/
RUN mvn -B -q -pl claims-service dependency:go-offline
COPY claims-service/src claims-service/src
RUN mvn -B -q -pl claims-service -DskipTests package

FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S claims && adduser -S claims -G claims \
    && mkdir -p /data/documents && chown claims:claims /data/documents
USER claims
WORKDIR /app
COPY --from=build /src/claims-service/target/claims-service-*.jar app.jar
ENV CLAIMS_DOCUMENTS_DIRECTORY=/data/documents
EXPOSE 8090
HEALTHCHECK --interval=5s --timeout=3s --start-period=30s --retries=20 \
  CMD wget -qO- http://localhost:8090/actuator/health | grep -q UP || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
