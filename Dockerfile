FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml settings.xml ./
ENV MAVEN_OPTS="-Dmaven.wagon.http.retryHandler.count=5 -Dmaven.wagon.http.retryHandler.requestSentEnabled=true -Dmaven.wagon.httpconnectionManager.ttlSeconds=120"
COPY src ./src
RUN set -e; \
    attempt=1; \
    while [ "$attempt" -le 5 ]; do \
      echo "Maven build attempt $attempt of 5"; \
      if mvn --batch-mode --no-transfer-progress --settings settings.xml -DskipTests package; then \
        exit 0; \
      fi; \
      if [ "$attempt" -lt 5 ]; then \
        delay=$((attempt * 30)); \
        echo "Maven Central was unavailable; retrying in ${delay}s"; \
        sleep "$delay"; \
      fi; \
      attempt=$((attempt + 1)); \
    done; \
    exit 1
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 appuser
COPY --from=build /app/target/vyaparsetu-backend-0.0.1-SNAPSHOT.jar app.jar
USER appuser
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-jar","/app/app.jar"]
