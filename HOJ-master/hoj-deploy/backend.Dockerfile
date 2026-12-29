FROM maven:3.9-eclipse-temurin-8 AS builder

WORKDIR /build

# Keep the single Maven compiler within a predictable Java heap budget.
ARG MAVEN_OPTS="-Xms64m -Xmx768m"
ARG MAVEN_MIRROR_URL=""
COPY hoj-springboot/ ./

RUN --mount=type=cache,id=hoj-java8-maven,target=/root/.m2,sharing=locked \
    if [ -n "${MAVEN_MIRROR_URL}" ]; then \
        printf '<settings><mirrors><mirror><id>custom</id><mirrorOf>*</mirrorOf><url>%s</url></mirror></mirrors></settings>\n' "${MAVEN_MIRROR_URL}" > /tmp/maven-settings.xml && \
        mvn -B -s /tmp/maven-settings.xml -pl DataBackup -am package -DskipTests && \
        rm -f /tmp/maven-settings.xml; \
    else \
        mvn -B -pl DataBackup -am package -DskipTests; \
    fi

FROM eclipse-temurin:8-jre

WORKDIR /app

COPY --from=builder /build/DataBackup/target/hoj-backend-4.6.jar /app/app.jar

EXPOSE 6688

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
