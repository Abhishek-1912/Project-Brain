# Builds the Spring backend and runs it. Start command: java -jar app.jar. Listens on 8080.
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
RUN mvn -B -q -Dmaven.test.skip=true package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/target/backend-*.jar app.jar
RUN useradd --create-home app
USER app
CMD ["java", "-jar", "app.jar"]
