FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /src
COPY gradlew build.gradle settings.gradle ./
COPY gradle ./gradle
RUN sed -i 's/\r$//' gradlew && sh ./gradlew --no-daemon --version
COPY src/main ./src/main
RUN sh ./gradlew --no-daemon bootJar

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S dayflow && adduser -S -G dayflow dayflow
WORKDIR /app
COPY --from=build /src/build/libs/dayflow-backend-*.jar /app/dayflow.jar
USER dayflow
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/dayflow.jar"]
