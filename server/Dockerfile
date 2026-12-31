# The image of the server: the jars of `./gradlew :server:serverJars` (server/build/outputs/server), nothing else; the list of
# their sources stays beside them, out of the image. Built from that directory, on the Beelink SER5:
#   gradle-ser5 :server:serverJars
# That is the storage alone, and nothing at `/`. For the site too, `pnpm run build` in web/, then `./gradlew :server:serverWithSite -Pqorvel.withSite`:
# where web/dist is, that `gradle-ser5` does not send.
#   docker buildx build --platform linux/amd64,linux/arm64 -f server/Dockerfile -t qorvel-server server/build/outputs/server
# The base is the JRE of Temurin 21, which ships amd64 and arm64, pinned by the digest of its index: one digest for both.
ARG BASE=eclipse-temurin:21-jre-noble@sha256:24993b031606539deb2743c4623a63285995177fcabbf8f99378a241dddab5f7

# The only commands of the build, run on the machine that builds: the image of another architecture is built without emulating it.
# No root: a user of its own, with no shell and no home, owner of /data and of nothing else.
FROM --platform=$BUILDPLATFORM ${BASE} AS account
RUN groupadd --gid 10001 qorvel \
 && useradd --uid 10001 --gid qorvel --no-create-home --shell /usr/sbin/nologin qorvel \
 && mkdir -p /made/etc /made/data \
 && cp /etc/passwd /etc/group /made/etc/

FROM ${BASE}
COPY --from=account /made/etc/ /etc/
COPY --from=account --chown=10001:10001 /made/data /data
COPY --chown=root:root . /app

# The storage alone unless `web` is asked for, which needs an image built with the site. Data in one volume, the one place written to.
ENV QORVEL_MODULES=sync \
    QORVEL_DATA=/data \
    QORVEL_PORT=8080 \
    # A heap that stays small beside the rest of a JVM (metaspace, threads, the SQLite library): a NAS has little memory.
    JDK_JAVA_OPTIONS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -Xss512k -XX:MaxMetaspaceSize=128m -XX:+ExitOnOutOfMemoryError"
VOLUME /data
USER 10001:10001
WORKDIR /data
EXPOSE 8080

# 204 from the route that reads the database and looks at the free space, 503 when either is wrong. A server without the sync module has
# neither: any answer is a living one. No tool but bash, no JVM to start.
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/${QORVEL_PORT:-8080} && printf 'GET /api/v1/health HTTP/1.1\\r\\nHost: localhost\\r\\nConnection: close\\r\\n\\r\\n' >&3 && read -r -t 4 http status _ <&3 && [[ $http == HTTP/* && ( $status == 204 || ${QORVEL_MODULES,,} != *sync* ) ]]"]

# Java itself is process 1: SIGTERM from `docker stop` reaches the shutdown hook of the server.
STOPSIGNAL SIGTERM
ENTRYPOINT ["java", "-cp", "/app/*", "io.github.zimbrel.qorvel.server.MainKt"]
