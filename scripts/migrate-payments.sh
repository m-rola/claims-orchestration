#!/usr/bin/env bash
# Cutover of the payout from Camunda 7 (payment-service) to Camunda 8 (payment-service-c8), with the payouts
# that are running. Run it after scripts/demo.sh (or any time payment-service has been running).
#
#   1. stop payment-service (Camunda 7): no new payouts start, nothing moves in its database
#   2. check that no payout is between two steps (an async job) and that there are no incidents
#   3. start payment-service-c8: deploys the Camunda 8 model, continues the Kafka consumer group
#   4. run the official Camunda 7 -> 8 Data Migrator: each waiting payout continues in Camunda 8 at the same task
#
# Requirements: Docker, curl. Downloads the Data Migrator 8.10.3 and the PostgreSQL driver into .tools/.
set -euo pipefail
cd "$(dirname "$0")/.."

MIGRATOR_VERSION=8.10.3
PG_DRIVER_VERSION=42.7.13
TOOLS=.tools/data-migrator-$MIGRATOR_VERSION
NETWORK=$(docker compose ps -q postgres | head -1 | xargs docker inspect -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}}{{end}}')

psql() { docker compose exec -T postgres psql -U payments -d payments -tAc "$1"; }

echo "▶ 1. Stopping payment-service (Camunda 7)"
docker compose stop payment-service >/dev/null

echo "▶ 2. Checking the Camunda 7 payouts"
for attempt in 1 2 3; do
  async=$(psql "SELECT count(*) FROM act_ru_job WHERE type_ = 'message'")
  incidents=$(psql "SELECT count(*) FROM act_ru_incident")
  [[ $async == 0 ]] && break
  echo "  $async payout(s) between two steps: letting Camunda 7 finish them…"
  docker compose --profile app start payment-service >/dev/null && sleep 20
  docker compose stop payment-service >/dev/null
done
if [[ $async != 0 || $incidents != 0 ]]; then
  echo "  Not migrating: $async async job(s), $incidents incident(s) — resolve them in Cockpit first." >&2
  docker compose --profile app start payment-service >/dev/null
  exit 1
fi
psql "SELECT '  waiting at ' || act_id_ || ': ' || count(*) FROM act_ru_execution
      WHERE act_id_ IS NOT NULL GROUP BY act_id_ ORDER BY act_id_"

echo "▶ 3. Starting payment-service-c8 (Camunda 8)"
docker compose --profile migrated up -d --build --wait payment-service-c8

echo "▶ 4. Data Migrator $MIGRATOR_VERSION"
if [[ ! -d $TOOLS ]]; then
  mkdir -p "$TOOLS"
  curl -fsSL "https://github.com/camunda/camunda-7-to-8-migration-tooling/releases/download/$MIGRATOR_VERSION/camunda-7-to-8-data-migrator-$MIGRATOR_VERSION.tar.gz" \
    | tar -xz -C "$TOOLS"
  curl -fsSL -o "$TOOLS/configuration/userlib/postgresql-$PG_DRIVER_VERSION.jar" \
    "https://repo1.maven.org/maven2/org/postgresql/postgresql/$PG_DRIVER_VERSION/postgresql-$PG_DRIVER_VERSION.jar"
fi
cp infra/data-migrator/application.yml "$TOOLS/configuration/application.yml"
migrator() {
  docker run --rm --network "$NETWORK" -v "$PWD/$TOOLS:/migrator" -w /migrator \
    eclipse-temurin:21-jre bash ./start.sh --runtime "$@"
}
migrator
echo "  skipped:"
migrator --list-skipped | sed 's/^/    /'

cat <<INFO

▶ Done. The payouts continue in Camunda 8:
  Operate    http://localhost:8088/operate    process "Claim payout" — variable legacyId = the Camunda 7 instance
  Tasklist   http://localhost:8088/tasklist   marta / marta (treasury)
  Do not start payment-service again: its database still holds the Camunda 7 instances (now migrated).
INFO
