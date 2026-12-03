FROM gradle:8.14.4-jdk21 AS build
USER gradle
WORKDIR /home/gradle/project
COPY --chown=gradle:gradle . .
RUN --mount=type=cache,target=/home/gradle/.gradle,uid=1000,gid=1000,sharing=locked \
    gradle --no-daemon :catalog:bootJar :circulation:bootJar

FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/service.jar"]

FROM runtime AS catalog
COPY --from=build /home/gradle/project/catalog/build/libs/catalog-1.0.0.jar /app/service.jar

FROM runtime AS circulation
COPY --from=build /home/gradle/project/circulation/build/libs/circulation-1.0.0.jar /app/service.jar
