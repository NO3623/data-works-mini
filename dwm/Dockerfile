FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY pom.xml .
RUN mvn -B -q -DskipTests dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:17-jre-alpine
ENV TZ=Asia/Shanghai
ENV DWM_HIVE_DRIVER_JAR_PATH=/app/hive-driver/hive-jdbc-3.1.3-standalone.jar
RUN addgroup -S dwm && adduser -S dwm -G dwm \
    && mkdir -p /data/dwm/logs /app/hive-driver && chown -R dwm:dwm /data/dwm /app/hive-driver
WORKDIR /app
COPY --from=build /workspace/target/dwm-0.1.0-SNAPSHOT.jar /app/dwm.jar
COPY --from=build /workspace/target/hive-driver/hive-jdbc-3.1.3-standalone.jar /app/hive-driver/hive-jdbc-3.1.3-standalone.jar
USER dwm
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/dwm.jar"]
