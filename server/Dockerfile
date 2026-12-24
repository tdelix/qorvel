# The image of the server: the jars of `./gradlew :server:serverJars` (server/build/outputs/server) and the list of their
# sources, nothing else. Built from that directory, on the Beelink SER5:
#   gradle-ser5 :server:serverJars
#   docker buildx build --platform linux/amd64,linux/arm64 -f server/Dockerfile -t qorvel-server server/build/outputs/server
# The base is the JRE of Temurin 21, which ships amd64 and arm64. Pin it by digest when the image is published.
FROM eclipse-temurin:21-jre-noble

# No root: a user of its own, with no shell and no home, owner of /data and of nothing else.
RUN groupadd --gid 10001 qorvel \
 && useradd --uid 10001 --gid qorvel --no-create-home --shell /usr/sbin/nologin qorvel \
 && mkdir /data \
 && chown qorvel:qorvel /data

COPY --chown=root:root . /app

# The sync module only: the site goes into the image with its own story. Data in one volume, the one place written to.
ENV QORVEL_MODULES=sync \
    QORVEL_DATA=/data \
    QORVEL_PORT=8080 \
    # A heap that stays small beside the rest of a JVM (metaspace, threads, the SQLite library): a NAS has little memory.
    JDK_JAVA_OPTIONS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -Xss512k -XX:MaxMetaspaceSize=128m -XX:+ExitOnOutOfMemoryError"
VOLUME /data
USER qorvel
WORKDIR /data
EXPOSE 8080

# Any answer of the server is a living one (a 404 for a path of a module that is off included): no tool but bash, no JVM to start.
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/${QORVEL_PORT:-8080} && printf 'GET / HTTP/1.1\\r\\nHost: localhost\\r\\nConnection: close\\r\\n\\r\\n' >&3 && read -r -t 4 line <&3 && [[ $line == HTTP/* ]]"]

# Java itself is process 1: SIGTERM from `docker stop` reaches the shutdown hook of the server.
STOPSIGNAL SIGTERM
ENTRYPOINT ["java", "-cp", "/app/*", "io.github.zimbrel.qorvel.server.MainKt"]
