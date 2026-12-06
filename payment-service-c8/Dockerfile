# Build context: the repository root (the parent pom is needed).
#   docker build -f payment-service-c8/Dockerfile .
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /src
COPY pom.xml .
COPY claims-service/pom.xml claims-service/
COPY fraud-service/pom.xml fraud-service/
COPY payment-service/pom.xml payment-service/
COPY payment-service-c8/pom.xml payment-service-c8/
RUN mvn -B -q -pl payment-service-c8 dependency:go-offline
COPY payment-service-c8/src payment-service-c8/src
RUN mvn -B -q -pl payment-service-c8 -DskipTests package

FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S payments && adduser -S payments -G payments
USER payments
WORKDIR /app
COPY --from=build /src/payment-service-c8/target/payment-service-c8-*.jar app.jar
EXPOSE 8093
HEALTHCHECK --interval=5s --timeout=3s --start-period=30s --retries=20 \
  CMD wget -qO- http://localhost:8093/actuator/health | grep -q UP || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
