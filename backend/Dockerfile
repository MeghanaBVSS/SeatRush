# syntax=docker/dockerfile:1
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q -B dependency:go-offline
COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q -B package -DskipUnitTests \
 && java -Djarmode=tools -jar target/seatrush.jar extract --layers --launcher --destination /layers

# Dependencies change far less often than code, so they get their own image layers.
FROM eclipse-temurin:21-jre-alpine
# Security fixes that came out after the base image did. PATCH=false builds without internet access to Alpine.
ARG PATCH=true
RUN if [ "$PATCH" = true ]; then apk upgrade --no-cache; fi
RUN addgroup -S app && adduser -S -G app -u 10001 app
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER 10001
EXPOSE 8080 8081
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
