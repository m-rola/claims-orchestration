#!/usr/bin/env bash
# One-command demo: starts everything in Docker, reports the sample claims and shows their domain events.
# Requirements: Docker (with compose), curl. The first run builds the service image (a few minutes).
set -euo pipefail
cd "$(dirname "$0")/.."

API=${API:-http://localhost:8090}

echo "▶ Starting Camunda 8, PostgreSQL, Kafka, claims-service, fraud-service and payment-service (Camunda 7)…"
if [[ -n $(docker compose ps -a -q payment-service-c8 2>/dev/null) ]]; then
  # payouts were migrated to Camunda 8 (scripts/migrate-payments.sh): never start the Camunda 7 service again
  docker compose --profile app --profile migrated up -d --build --wait --scale payment-service=0
else
  docker compose --profile app up -d --build --wait
fi

report() {  # policy damage amount description [estimate.pdf] [bank account]
  local claim="{\"policyNumber\":\"$1\",\"incidentDate\":\"2026-11-20\",\"damageType\":\"$2\",\"description\":\"$4\",\"estimatedAmount\":$3${6:+,\"bankAccount\":\"$6\"}}"
  local args=(-s -X POST "$API/api/claims" -F "claim=$claim;type=application/json")
  [[ -n "${5:-}" ]] && args+=(-F "estimate=@samples/estimates/$5;type=application/pdf")
  local response
  response=$(curl "${args[@]}")
  if [[ $response =~ \"claimNumber\":\"([^\"]+)\" ]]; then
    echo "${BASH_REMATCH[1]}"
  else
    echo "claim rejected by the API: $response" >&2
    exit 1
  fi
}

echo
echo "▶ Reporting sample claims"
declare -A claims
# fictional IBANs; the second one is a "closed account" the fake bank rejects
claims[fast]=$(report POL-100-200 GLASS 1450 "Windscreen cracked by a stone" estimate-glass.pdf PL48109010140000000123456789)
claims[rjct]=$(report POL-100-200 GLASS 1450 "Windscreen cracked by a stone" estimate-glass.pdf PL02124010000000000000000000)
claims[four]=$(report POL-300-400 COLLISION 18500 "Rear-ended at traffic lights" estimate-collision.pdf)
claims[mism]=$(report POL-100-200 GLASS 1450 "Windscreen cracked by a stone" estimate-mismatch.pdf)
claims[theft]=$(report POL-100-200 THEFT 30000 "Car stolen from a car park")
claims[expd]=$(report POL-500-600 COLLISION 5000 "Scratched bumper")
claims[appr]=$(report POL-300-400 COLLISION 42000 "Side impact at a junction")
claims[frau]=$(report POL-300-400 THEFT 60000 "Car stolen from a car park")
claims[erly]=$(report POL-700-800 GLASS 1200 "Windscreen cracked")

printf '  %-18s %s\n' \
  "${claims[fast]}"  "glass 1,450 PLN, clean estimate      → fast track, paid by payment-service (Camunda 7)" \
  "${claims[rjct]}"  "the same, to a closed account        → transfer rejected, booking reversed, treasury (marta)" \
  "${claims[four]}"  "collision 18,500 PLN                 → adjuster, then four-eyes (Tasklist)" \
  "${claims[mism]}"  "estimate does not match the claim    → adjuster with AI signals" \
  "${claims[theft]}" "theft, not covered                   → declined" \
  "${claims[expd]}"  "expired policy                       → declined" \
  "${claims[appr]}"  "collision 42,000 PLN                 → expert appraisal (send the report: docs/demo.md)" \
  "${claims[frau]}"  "theft 60,000 PLN, no estimate        → fraud check, investigator tomasz (Tasklist)" \
  "${claims[erly]}"  "glass, policy started 19 days before → fraud check, cleared automatically → adjuster"

sleep 12   # the fast-track claim goes to Camunda 7 for the payout and back
echo
echo "▶ Domain events on Kafka (topic claims.events, key = claim number)"
docker compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh \
    --bootstrap-server localhost:9092 --topic claims.events --from-beginning \
    --property print.key=true --timeout-ms 5000 2>/dev/null \
  | grep -F -e "${claims[fast]}" -e "${claims[rjct]}" -e "${claims[four]}" -e "${claims[mism]}" -e "${claims[theft]}" -e "${claims[expd]}" -e "${claims[appr]}" -e "${claims[frau]}" -e "${claims[erly]}" \
  | sed -E 's/^([^[:space:]]+).*"eventType": ?"([^"]+)".*/  \1  \2/' | sort -s -k1,1 || true

echo
echo "▶ Payout outcomes from Camunda 7 (topic payments.events)"
docker compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh \
    --bootstrap-server localhost:9092 --topic payments.events --from-beginning \
    --property print.key=true --timeout-ms 5000 2>/dev/null \
  | grep -F -e "${claims[fast]}" -e "${claims[rjct]}" \
  | sed -E 's/^([^[:space:]]+).*"eventType": ?"([^"]+)".*/  \1  \2/' || true

cat <<INFO

▶ Next
  Tasklist   http://localhost:8088/tasklist   anna, piotr (adjusters), ewa (team lead), tomasz (fraud); password = user
  Operate    http://localhost:8088/operate    demo/demo — search by claim number
  Camunda 7  http://localhost:8092/camunda    payouts: Cockpit demo/demo, Tasklist marta/marta (treasury)
  Migrate the payouts to Camunda 8, running ones included: scripts/migrate-payments.sh
  Walkthrough: docs/demo.md · stop: docker compose --profile app down
INFO
