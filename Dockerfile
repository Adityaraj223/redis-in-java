FROM maven:3.9.12-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
COPY jredis-protocol jredis-protocol
COPY jredis-core jredis-core
COPY jredis-persistence jredis-persistence
COPY jredis-client jredis-client
COPY jredis-server jredis-server
COPY jredis-cli jredis-cli
COPY jredis-benchmarks jredis-benchmarks
RUN mvn -B verify

FROM eclipse-temurin:21-jre
RUN groupadd --system jredis && useradd --system --gid jredis --home /app jredis
WORKDIR /app
COPY --from=build /build/jredis-server/target/jredis-server-1.0.0.jar server.jar
COPY --from=build /build/jredis-cli/target/jredis-cli-1.0.0.jar cli.jar
RUN mkdir data && chown -R jredis:jredis /app
USER jredis
ENV JREDIS_BIND=0.0.0.0 JREDIS_ADMIN_PORT=-1 JREDIS_DATA=/app/data
EXPOSE 6380
VOLUME ["/app/data"]
HEALTHCHECK --interval=15s --timeout=5s --start-period=10s CMD java -jar cli.jar PING || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "server.jar"]
