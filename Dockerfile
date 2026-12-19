FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY . .
RUN mvn -q -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /src/deepseek-harness-java-app/target/deepseek-harness-java-app.jar /app/app.jar
COPY --from=build /src/skills /app/skills
COPY --from=build /src/scripts /app/scripts
COPY --from=build /src/plugins /app/plugins
EXPOSE 8090
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
