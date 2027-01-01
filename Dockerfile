FROM ghcr.io/nosial/socialbox:master AS socialbox

FROM maven:3-eclipse-temurin-27 AS build
WORKDIR /build
COPY --from=socialbox /opt/socialbox/socialbox-server.jar /socialbox-server.jar
RUN mvn -B -q install:install-file -Dfile=/socialbox-server.jar -DgroupId=net.nosial -DartifactId=socialbox-server -Dversion=master -Dpackaging=jar
COPY pom.xml .
COPY src/main src/main
RUN mvn -B -q -Dmaven.test.skip=true package

FROM socialbox
COPY --from=build /build/target/social-bot-server.jar /opt/socialbox/plugins/social-bot-server.jar
