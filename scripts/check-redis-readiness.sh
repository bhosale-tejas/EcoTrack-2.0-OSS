#!/usr/bin/env bash
# Isolated negative probe. Never stop or flush the existing Redis instance.
set -eu
: "${BFF_SECRET:?}" "${REDIS_PASSWORD:?}"
curl -fsS http://127.0.0.1:9080/actuator/health/readiness | grep -q '"UP"'
java -Xmx160m -Dserver.port=18080 -Dmanagement.server.port=19080 \
  -Dspring.data.redis.port=1 -jar services/api-gateway/target/*.jar >/dev/null &
probe=$!
trap 'kill "$probe" 2>/dev/null || true' EXIT
for _ in {1..60}; do
  kill -0 "$probe"
  if curl -fs http://127.0.0.1:19080/actuator/health/liveness | grep -q '"UP"'; then
    test "$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:19080/actuator/health/readiness)" = 503
    echo 'Live gateway without Redis correctly refuses readiness'
    exit 0
  fi
  sleep 1
done
exit 1
