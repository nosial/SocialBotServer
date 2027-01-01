MVN ?= mvn -B -ntp
SOCIALBOX_IMAGE = ghcr.io/nosial/socialbox:master
SERVER_JAR = target/socialbox-server.jar

.DEFAULT_GOAL := jar
.PHONY: server jar test integration docker-up docker-down docker-logs clean

server:
	docker pull $(SOCIALBOX_IMAGE)
	mkdir -p target
	container=$$(docker create $(SOCIALBOX_IMAGE)) && \
		docker cp $$container:/opt/socialbox/socialbox-server.jar $(SERVER_JAR); \
		status=$$?; docker rm $$container > /dev/null; exit $$status
	$(MVN) install:install-file -Dfile=$(SERVER_JAR) -DgroupId=net.nosial -DartifactId=socialbox-server -Dversion=master -Dpackaging=jar

jar:
	$(MVN) -DskipTests package

test:
	$(MVN) test

integration:
	$(MVN) -P integration test

docker-up:
	docker compose build --pull
	docker compose up -d --wait --force-recreate --renew-anon-volumes

docker-down:
	docker compose down -v

docker-logs:
	docker compose logs -f

clean:
	$(MVN) clean
