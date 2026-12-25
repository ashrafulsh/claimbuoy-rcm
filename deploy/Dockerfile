ARG JRE_IMAGE
FROM ${JRE_IMAGE} AS layers
ARG SERVICE
WORKDIR /layers
COPY services/${SERVICE}/target/${SERVICE}.jar service.jar
RUN java -Djarmode=tools -jar service.jar extract --layers --launcher --destination extracted

FROM ${JRE_IMAGE}
RUN apk upgrade --no-cache
RUN addgroup -S -g 10001 claimbuoy && adduser -S -D -H -u 10001 -G claimbuoy claimbuoy
RUN install -d -o 10001 -g 10001 /anchors
WORKDIR /service
COPY --from=layers /layers/extracted/dependencies/ ./
COPY --from=layers /layers/extracted/spring-boot-loader/ ./
COPY --from=layers /layers/extracted/snapshot-dependencies/ ./
COPY --from=layers /layers/extracted/application/ ./
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
USER 10001:10001
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
