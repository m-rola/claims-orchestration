# Build context: the repository root (the parent pom is needed).
#   docker build -f fraud-service/Dockerfile .
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /src
COPY pom.xml .
COPY claims-service/pom.xml claims-service/
COPY fraud-service/pom.xml fraud-service/
COPY payment-service/pom.xml payment-service/
COPY payment-service-c8/pom.xml payment-service-c8/
RUN mvn -B -q -pl fraud-service dependency:go-offline
COPY fraud-service/src fraud-service/src
RUN mvn -B -q -pl fraud-service -DskipTests package

FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S fraud && adduser -S fraud -G fraud
USER fraud
WORKDIR /app
COPY --from=build /src/fraud-service/target/fraud-service-*.jar app.jar
EXPOSE 8091
HEALTHCHECK --interval=5s --timeout=3s --start-period=30s --retries=20 \
  CMD wget -qO- http://localhost:8091/actuator/health | grep -q UP || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
