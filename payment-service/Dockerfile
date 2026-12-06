# Build context: the repository root (the reactor pom lists every module).
#   docker build -f payment-service/Dockerfile .
# Camunda 7.24 runs on Spring Boot 3 and Java 21, so this image differs from the other two.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY claims-service/pom.xml claims-service/
COPY fraud-service/pom.xml fraud-service/
COPY payment-service/pom.xml payment-service/
COPY payment-service-c8/pom.xml payment-service-c8/
RUN mvn -B -q -f payment-service/pom.xml dependency:go-offline
COPY payment-service/src payment-service/src
RUN mvn -B -q -f payment-service/pom.xml -DskipTests package

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S payments && adduser -S payments -G payments
USER payments
WORKDIR /app
COPY --from=build /src/payment-service/target/payment-service-*.jar app.jar
EXPOSE 8092
HEALTHCHECK --interval=5s --timeout=3s --start-period=40s --retries=20 \
  CMD wget -qO- http://localhost:8092/actuator/health | grep -q UP || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
