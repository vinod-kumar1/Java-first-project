# Build the Java API with Maven and Java 25
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app

COPY pom.xml .
COPY src ./src
RUN mvn -B -DskipTests package dependency:copy-dependencies

# Run the API
FROM eclipse-temurin:25-jre
WORKDIR /app

COPY --from=build /app/target/classes ./classes
COPY --from=build /app/target/dependency ./dependency

EXPOSE 9090
CMD ["java", "-cp", "classes:dependency/*", "API.Main"]