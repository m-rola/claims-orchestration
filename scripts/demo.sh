#!/usr/bin/env bash
# One-command demo: starts everything in Docker, reports the sample claims and shows their domain events.
# Requirements: Docker (with compose), curl. The first run builds the service image (a few minutes).
set -euo pipefail
cd "$(dirname "$0")/.."

API=${API:-http://localhost:8090}

echo "▶ Starting Camunda 8, PostgreSQL, Kafka, claims-service and fraud-service…"
docker compose --profile app up -d --build --wait

report() {  # policy damage amount description [estimate.pdf]
  local claim="{\"policyNumber\":\"$1\",\"incidentDate\":\"2026-11-20\",\"damageType\":\"$2\",\"description\":\"$4\",\"estimatedAmount\":$3}"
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
claims[fast]=$(report POL-100-200 GLASS 1450 "Windscreen cracked by a stone" estimate-glass.pdf)
claims[four]=$(report POL-300-400 COLLISION 18500 "Rear-ended at traffic lights" estimate-collision.pdf)
claims[mism]=$(report POL-100-200 GLASS 1450 "Windscreen cracked by a stone" estimate-mismatch.pdf)
claims[theft]=$(report POL-100-200 THEFT 30000 "Car stolen from a car park")
claims[expd]=$(report POL-500-600 COLLISION 5000 "Scratched bumper")
claims[appr]=$(report POL-300-400 COLLISION 42000 "Side impact at a junction")
claims[frau]=$(report POL-300-400 THEFT 60000 "Car stolen from a car park")
claims[erly]=$(report POL-700-800 GLASS 1200 "Windscreen cracked")

printf '  %-18s %s\n' \
  "${claims[fast]}"  "glass 1,450 PLN, clean estimate      → fast track, 950 PLN paid" \
  "${claims[four]}"  "collision 18,500 PLN                 → adjuster, then four-eyes (Tasklist)" \
  "${claims[mism]}"  "estimate does not match the claim    → adjuster with AI signals" \
  "${claims[theft]}" "theft, not covered                   → declined" \
  "${claims[expd]}"  "expired policy                       → declined" \
  "${claims[appr]}"  "collision 42,000 PLN                 → expert appraisal (send the report: docs/demo.md)" \
  "${claims[frau]}"  "theft 60,000 PLN, no estimate        → fraud check, investigator tomasz (Tasklist)" \
  "${claims[erly]}"  "glass, policy started 19 days before → fraud check, cleared automatically → adjuster"

sleep 8
echo
echo "▶ Domain events on Kafka (topic claims.events, key = claim number)"
docker compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh \
    --bootstrap-server localhost:9092 --topic claims.events --from-beginning \
    --property print.key=true --timeout-ms 5000 2>/dev/null \
  | grep -F -e "${claims[fast]}" -e "${claims[four]}" -e "${claims[mism]}" -e "${claims[theft]}" -e "${claims[expd]}" -e "${claims[appr]}" -e "${claims[frau]}" -e "${claims[erly]}" \
  | sed -E 's/^([^[:space:]]+).*"eventType": ?"([^"]+)".*/  \1  \2/' | sort -s -k1,1 || true

cat <<INFO

▶ Next
  Tasklist   http://localhost:8088/tasklist   anna, piotr (adjusters), ewa (team lead), tomasz (fraud); password = user
  Operate    http://localhost:8088/operate    demo/demo — search by claim number
  Walkthrough: docs/demo.md · stop: docker compose --profile app down
INFO
