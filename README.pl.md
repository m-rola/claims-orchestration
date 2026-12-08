# Claims Orchestration

[English](README.md) · **Polski**

Wieloprocesowy system likwidacji szkód komunikacyjnych na **Camunda 8** oraz praktyczny przykład migracji
z **Camunda 7** bez zatrzymywania działających procesów.

[![CI](https://github.com/m-rola/claims-orchestration/actions/workflows/ci.yml/badge.svg)](https://github.com/m-rola/claims-orchestration/actions/workflows/ci.yml)

Status: **etapy 1–3 gotowe** — cztery procesy: trzy na klastrze Camunda 8.10 i wypłata, która startuje na
**Camundzie 7.24** obok nich (przez Kafkę), a potem jest **migrowana na Camundę 8 razem z działającymi
instancjami** oficjalnymi narzędziami Camundy — [opis migracji](docs/migration/payment.md). Każdy etap
uruchamiany jednym poleceniem. Artykuł: [Camunda 7 → 8 w praktyce](docs/article/camunda-7-to-8-in-practice.pl.md).
Plan: [docs/spec.md](docs/spec.md).

Dokumentacja techniczna (ADR, architektura, kontrakt zdarzeń, przewodnik demo) jest po angielsku.

![proces claim-handling](docs/images/claim-handling.svg)

## Co pokazuje projekt

| | Gdzie |
|---|---|
| BPMN na Camundzie 8: call activity, receive task, timery brzegowe i cykliczne, podprocesy zdarzeniowe, terminate end events | [`claim-handling`](docs/images/claim-handling.svg), [`expert-appraisal`](docs/images/expert-appraisal.svg) |
| DMN z politykami FIRST (kierowanie, ochrona) i COLLECT (scoring fraudu) | `claims-service/src/main/resources/dmn`, `fraud-service/src/main/resources/dmn` |
| Reguły, których nie da się obejść: zasada czterech oczu i „najpierw przypisz” jako **task listenery** | [ADR 0003](docs/adr/0003-four-eyes-with-task-listeners.md) |
| Zdarzenia domenowe z **execution listenerów** przez transakcyjny outbox do Kafki | [ADR 0005](docs/adr/0005-domain-events-execution-listeners-and-outbox.md), [kontrakt zdarzeń](docs/events.md) |
| Komunikacja proces–proces między serwisami: Kafka na wejściu, komunikaty Camundy na wyjściu, idempotentnie w obie strony | [ADR 0007](docs/adr/0007-fraud-check-through-kafka-and-messages.md) |
| **Camunda 7 i Camunda 8 obok siebie**: wypłata na Camundzie 7.24 (delegaty, JUEL, kompensacja) uruchamiana przez Camundę 8 i raportująca do niej przez Kafkę; inbox i outbox w transakcji silnika | [ADR 0008](docs/adr/0008-payment-on-camunda-7-alongside-camunda-8.md), [`payment`](docs/images/payment.svg) |
| **Migracja Camunda 7 → 8 z działającymi instancjami**: przerobione uwagi Diagram Convertera, delegaty i JUEL na job workery i FEEL, wspólna transakcja zastąpiona idempotencją, a potem Data Migrator przenoszący czekające wypłaty na to samo zadanie w Camundzie 8 | [opis migracji](docs/migration/payment.md), [ADR 0009](docs/adr/0009-migrating-payment-to-camunda-8.md), `scripts/migrate-payments.sh` |
| Termin ustawowy (art. 817 KC) nad całą szkodą, testowany przesuwaniem zegara silnika | [ADR 0004](docs/adr/0004-statutory-deadline-and-terminate-end-events.md) |
| AI, które czyta dokumenty, ale tylko rekomenduje; deterministyczne odtwarzanie w testach i demo | [ADR 0002](docs/adr/0002-ai-recommends-replay-by-default.md) |
| Camunda Process Test: każdy element i przepływ każdego procesu na Camundzie 8 pokryty testami na prawdziwym silniku; camunda-bpm-assert dla Camundy 7 | `mvn verify` |

Architektura: [docs/architecture.md](docs/architecture.md) · demo: [docs/demo.md](docs/demo.md) · [Migration Cockpit](cockpit/README.md)

## Co dzieje się ze szkodą

1. **Zgłoszenie szkody** przez REST API, opcjonalnie z kosztorysem warsztatu (PDF/PNG/JPEG).
2. **Ochrona (DMN)** — polisa istnieje, była aktywna w dniu zdarzenia, obejmuje rodzaj szkody, kwota przekracza
   udział własny.
3. **AI czyta kosztorys** — model wyciąga warsztat, pozycje i sumę; kod porównuje je ze zgłoszoną kwotą.
   AI tylko rekomenduje ([ADR 0002](docs/adr/0002-ai-recommends-replay-by-default.md)).
4. **Kierowanie (DMN)** — szkody z sygnałami ostrzegawczymi (kradzież, podejrzenie przerobionego kosztorysu,
   zdarzenie w ciągu 30 dni od startu polisy) najpierw idą do **kontroli fraudu**; małe szkody bez sygnałów AI
   są wypłacane automatycznie; powyżej 30 000 zł pojazd najpierw ogląda **niezależny rzeczoznawca**; reszta
   trafia do likwidatora.
5. **Likwidator** zatwierdza albo odmawia w Tasklist. Powyżej 10 000 zł decyzję potwierdza **drugi likwidator** —
   wymusza to task listener, więc nie da się tego obejść przez API
   ([ADR 0003](docs/adr/0003-four-eyes-with-task-listeners.md)).
6. **Brakujące dokumenty** — zamiast decyzji likwidator może poprosić o dokumenty. Szkoda na nie czeka
   (przychodzą przez API), co 7 dni wysyła przypomnienie, po 30 dniach jest zamykana.
7. **Termin ustawowy** — 30 dni od zgłoszenia (art. 817 KC). Każde zadanie ma termin na ten dzień; w 21. dniu
   szkoda trafia do kierownika zespołu, w 30. dniu zapisywane jest przekroczenie terminu
   ([ADR 0004](docs/adr/0004-statutory-deadline-and-terminate-end-events.md)).
8. **Rozliczenie** — zatwierdzony koszt minus udział własny. Kwoty w groszach
   ([ADR 0001](docs/adr/0001-money-in-minor-units.md)).
9. **Wypłata** — na Camundzie 7 (niżej). Szkoda czeka na wynik i zamyka się jako wypłacona albo z anulowaną
   wypłatą.

**Wycena rzeczoznawcy** (`expert-appraisal`, wywoływany ze szkody): zlecenie trafia do biura z panelu, raport
(PDF i kwota) przychodzi przez API; biuro, które nie zdąży w 7 dni, jest zastępowane, a po dwóch takich szkoda
wraca do likwidatora bez wyceny. Likwidator widzi kwotę z wyceny i jej odchylenie od zgłoszonej
([ADR 0006](docs/adr/0006-expert-appraisal-as-called-process.md)).

**Kontrola fraudu** (`fraud-service`, osobna aplikacja): odbiera `FraudCheckRequested` z Kafki, liczy wskaźniki
(DMN, polityka COLLECT) i od 50 punktów przekazuje sprawę śledczemu w Tasklist. Wynik wraca do szkody jako
komunikat: potwierdzony fraud kończy się odmową, wyjaśniona sprawa idzie do likwidatora
([ADR 0007](docs/adr/0007-fraud-check-through-kafka-and-messages.md)).

**Wypłata** (`payment-service`, Camunda 7.24): odbiera `ClaimSettled` z Kafki i wypłaca odszkodowanie —
sprawdza IBAN (brakujący albo błędny trafia do skarbu w Tasklist Camundy 7), wypłaty powyżej 20 000 zł daje do
akceptacji skarbowi, księguje wypłatę i zleca przelew. Gdy bank go odrzuci, księgowanie jest wycofywane
**kompensacją**, a skarb prosi o inne konto. Wynik wraca przez `payments.events`
([ADR 0008](docs/adr/0008-payment-on-camunda-7-alongside-camunda-8.md)).

![proces payment na Camundzie 7](docs/images/payment.svg)

Każdy krok publikuje **zdarzenie domenowe** do Kafki (`claims.events`, klucz = numer szkody) przez outbox —
19 typów, opisanych w [kontrakcie zdarzeń](docs/events.md)
([ADR 0005](docs/adr/0005-domain-events-execution-listeners-and-outbox.md)).

## Demo jednym poleceniem

Wymagania: Docker.

```bash
scripts/demo.sh
```

Uruchamia Camundę 8, PostgreSQL, Kafkę i trzy serwisy, zgłasza dziewięć przykładowych szkód i pokazuje ich
zdarzenia. Potem `scripts/migrate-payments.sh` przenosi wypłaty, także te w toku, na Camundę 8.
Dalej według [przewodnika demo](docs/demo.md): Operate, likwidator i zasada czterech oczu
w Tasklist, brakujące dokumenty, wycena rzeczoznawcy, kontrola fraudu, wypłata w Cockpicie i Tasklist
Camundy 7, Kafka i ścieżki zależne od czasu.

## Migration Cockpit

Przełączenie odtworzone w przeglądarce z prawdziwego przebiegu: wypłaty czekające w Camundzie 7 przechodzą na to
samo zadanie w Camundzie 8, skarbowość kończy je już tam, celowo wstrzyknięte są zduplikowane zdarzenie i awaria
workera po wywołaniu banku, a licznik podwójnych wypłat zostaje na zerze. Rejestrator raz przeprowadza prawdziwy
system; strona to statyczny odtwarzacz tego zapisu (po angielsku). [cockpit/README.md](cockpit/README.md)

```bash
cd cockpit && npm install && npm run dev
```

## Uruchomienie do developmentu

Wymagania: Java 25, Maven, Docker. (`payment-service` jest kompilowany pod Javę 21 ze względu na Camundę 7
i działa też na 25.)

```bash
docker compose up -d --wait                  # Camunda 8.10, PostgreSQL 18, Kafka
mvn -f claims-service spring-boot:run        # wdraża procesy, decyzje i formularze; uruchamia workery
mvn -f fraud-service spring-boot:run         # drugi terminal: kontrola fraudu (port 8091)
mvn -f payment-service spring-boot:run       # trzeci terminal: wypłaty na Camundzie 7 (port 8092)
```

Baza `payments` powstaje przy pierwszym starcie kontenera PostgreSQL (`infra/postgres/init.sql`); kontener
utworzony przed etapem 3 potrzebuje jej jednorazowo:
`docker compose exec postgres psql -U postgres -c "CREATE USER payments PASSWORD 'payments'" -c "CREATE DATABASE payments OWNER payments"`.

Zgłoszenie szkody z kosztorysem:

```bash
curl -X POST localhost:8090/api/claims \
  -F 'claim={"policyNumber":"POL-300-400","incidentDate":"2026-11-21","damageType":"COLLISION",
             "description":"Rear-ended at traffic lights","estimatedAmount":18500,
             "bankAccount":"PL48109010140000000123456789"};type=application/json' \
  -F 'estimate=@samples/estimates/estimate-collision.pdf;type=application/pdf'
# {"claimNumber":"CLM-2026-47835674","processInstanceKey":2251799813685552}
```

albo bez niego (sam JSON — szkoda trafia wtedy do likwidatora z sygnałem `MISSING_ESTIMATE`):

```bash
curl -X POST localhost:8090/api/claims -H 'Content-Type: application/json' -d '{
  "policyNumber": "POL-100-200", "incidentDate": "2026-11-20", "damageType": "GLASS",
  "description": "Windscreen cracked by a stone on the motorway", "estimatedAmount": 1450.00 }'
```

### Do wypróbowania

| Szkoda | Kosztorys | Co się dzieje |
|---|---|---|
| `POL-100-200`, `GLASS`, 1450 | `estimate-glass.pdf` | Szybka ścieżka: 950 zł (1450 minus 500 udziału własnego), wypłacone przez Camundę 7 |
| to samo, `bankAccount` `PL02124010000000000000000000` | `estimate-glass.pdf` | Rozliczona; fikcyjny bank odrzuca przelew (zamknięte konto) → księgowanie wycofane, skarb wpisuje inne konto |
| `POL-300-400`, `COLLISION`, 18500 | `estimate-collision.pdf` | Likwidator, potem potwierdzenie drugiej osoby |
| `POL-100-200`, `GLASS`, 1450 | `estimate-mismatch.pdf` | Likwidator: `TOTAL_MISMATCH`, `DAMAGE_INCONSISTENT` |
| `POL-300-400`, `COLLISION`, 42000 | — | Wycena rzeczoznawcy: wyślij raport (niżej), potem likwidator |
| `POL-300-400`, `THEFT`, 60000 | — | Kontrola fraudu, 50 punktów → śledczy (`tomasz`) w Tasklist |
| `POL-700-800`, `GLASS`, 1200 | — | Kontrola fraudu (19 dni od startu polisy), 40 punktów → wyjaśniona, likwidator |
| `POL-100-200`, `THEFT`, dowolna | — | Odmowa: `DAMAGE_NOT_COVERED` (AI nie jest wywoływane) |
| `POL-500-600`, dowolna | — | Odmowa: `POLICY_NOT_ACTIVE` |

Fikcyjne polisy:

| Polisa | Zakres | Udział własny | Okres |
|---|---|---|---|
| `POL-100-200` | kolizja, szyby, wandalizm | 500 zł | 2026-03-01 – 2027-02-28 |
| `POL-300-400` | kolizja, szyby, kradzież, wandalizm, żywioły | brak | 2026-06-01 – 2027-05-31 |
| `POL-500-600` | wszystko | 300 zł | wygasła 2025-12-31 |
| `POL-700-800` | wszystko | 500 zł | 2026-11-01 – 2027-10-31 (nowa: szkody z listopada są „wczesne”) |

### Praca w Tasklist

**Tasklist**: http://localhost:8088/tasklist. Użytkownicy: `anna` i `piotr` (likwidatorzy), `ewa` (kierownik
zespołu), `tomasz` (śledczy ds. fraudów), `demo` (admin); hasło = nazwa użytkownika.

1. Zaloguj się jako `anna`, przypisz sobie *Assess claim*, zatwierdź 18 500 zł.
2. Pojawia się *Confirm assessment (four-eyes)*. Jako `anna` zakończenie zostaje odrzucone:
   „Four-eyes: the assessment must be confirmed by someone other than anna.”
3. Zaloguj się jako `piotr`, przypisz zadanie sobie i potwierdź. Szkoda zostaje rozliczona i idzie do wypłaty.

Brakujące dokumenty: w *Assess claim* wybierz *Request documents*. Szkoda czeka; wyślij dokument z numerem
szkody, a wróci do likwidatora z linkiem do pliku w formularzu:

```bash
curl -X POST localhost:8090/api/claims/CLM-2026-47835674/documents \
  -F 'document=@samples/estimates/estimate-glass.pdf;type=application/pdf'
# 202 Accepted — albo 409, jeśli szkoda nie czeka na dokumenty
```

Wycena rzeczoznawcy: biuro wysyła raport dla szkody powyżej 30 000 zł:

```bash
curl -X POST localhost:8090/api/claims/CLM-2026-47772605/appraisal \
  -F 'result={"assessedCost":39000,"totalLoss":false,"comment":"Rear door and sill"};type=application/json' \
  -F 'report=@samples/estimates/estimate-collision.pdf;type=application/pdf'
# 202 Accepted — albo 409, jeśli żadna wycena nie czeka na raport
```

Wypłaty: Cockpit i Tasklist **Camundy 7** pod http://localhost:8092/camunda — `demo` / `demo` (admin),
`marta` / `marta` (skarb: dane konta, akceptacje). Przykładowe IBAN-y (fikcyjne, z poprawną sumą kontrolną):
`PL48109010140000000123456789`, `PL47114020040000340298765432`.

**Operate** (http://localhost:8088/operate) pokazuje wszystkie szkody; szukaj po numerze szkody — to business id
instancji procesu.

### AI: odtwarzanie albo na żywo

Domyślnie krok AI **odtwarza nagrane odpowiedzi** (`claims-service/src/main/resources/ai-replay/`, kluczem jest
SHA-256 dokumentu): bez klucza API, deterministycznie, za darmo. Dokument bez nagrania dostaje sygnał
`AI_UNAVAILABLE` i trafia do likwidatora.

Nagrania dla trzech przykładowych kosztorysów to **ręcznie napisane fixture'y** (mówi o tym pole `model`),
a nie prawdziwe odpowiedzi modelu. Żeby użyć prawdziwego modelu vision i nagrać jego odpowiedzi:

```bash
CLAIMS_AI_MODE=live CLAIMS_AI_PROVIDER=openai OPENAI_API_KEY=... \
CLAIMS_AI_RECORD_DIRECTORY=claims-service/src/main/resources/ai-replay \
mvn -f claims-service spring-boot:run
```

Prompt: [`prompts/estimate-review-v1.md`](claims-service/src/main/resources/prompts/estimate-review-v1.md).

| Usługa | Adres |
|---|---|
| Camunda REST API, Operate, Tasklist | http://localhost:8088 |
| Camunda gRPC (job workery) | localhost:26500 |
| claims-service | http://localhost:8090 |
| fraud-service | http://localhost:8091 (bez API; Kafka na wejściu, komunikaty Camundy na wyjściu) |
| payment-service — Cockpit, Tasklist, REST Camundy 7 | http://localhost:8092/camunda, http://localhost:8092/engine-rest |
| payment-service-c8 — po migracji (job workery; zadania w Tasklist Camundy 8) | http://localhost:8093 |
| PostgreSQL | localhost:5434 |
| Kafka | localhost:29094 |

Secondary storage Camundy (z którego czytają Operate i Tasklist) to PostgreSQL, nie Elasticsearch. Własne bazy
serwisów są w tym samym PostgreSQL: `claims` (outbox) i `payments` (tabele silnika Camundy 7, księga, outbox
i inbox — jedna transakcja). Przesłane dokumenty trafiają do
`claims-service/data/documents` (w Dockerze: wolumen).

## Zakres bezpieczeństwa

To lokalne demo na fikcyjnych danych, a nie utwardzone wdrożenie. Świadomie pominięte:

- **REST API usług nie ma uwierzytelniania.** W produkcji zgłoszenie szkody, wysyłka dokumentów, a przede
  wszystkim wynik wyceny (`POST /api/claims/{numer}/appraisal`, rola rzeczoznawcy) wymagałyby logowania
  przez OIDC i sprawdzenia roli.
- **Camunda działa z `unprotectedApi: true` i wyłączonymi uprawnieniami**, a każdy użytkownik demo jest
  administratorem. Zasada czterech oczu ufa więc przypisanej osobie
  ([ADR 0003](docs/adr/0003-four-eyes-with-task-listeners.md)); w produkcji potrzebne są uprawnienia Camundy,
  żeby przypisaną osobą był zalogowany użytkownik.
- **Kafka działa bez szyfrowania i uwierzytelniania.** W produkcji potrzebne są TLS i SASL z ACL na topiki:
  kto może zapisać `ClaimSettled`, ten może wywołać wypłatę.
- **Hasła są demonstracyjne** (`postgres/postgres`, użytkownicy z hasłem równym nazwie).
- **AI w trybie na żywo czyta dokumenty od klienta**, więc dokument może próbować sterować modelem (prompt
  injection). Model tylko rekomenduje: sumy i walutę sprawdza kod, każdy sygnał kieruje szkodę do człowieka, a
  automatycznie rozliczane są tylko małe szkody bez sygnałów. Tryb replay (domyślny) nie używa modelu.

Wszystkie porty są wystawione tylko na `127.0.0.1`, więc stos nie jest dostępny z sieci lokalnej.

## Decyzje architektoniczne

| ADR | |
|---|---|
| [0001](docs/adr/0001-money-in-minor-units.md) | Kwoty w groszach |
| [0002](docs/adr/0002-ai-recommends-replay-by-default.md) | AI rekomenduje, nie decyduje; domyślnie odtwarzanie |
| [0003](docs/adr/0003-four-eyes-with-task-listeners.md) | Zasada czterech oczu wymuszona task listenerami |
| [0004](docs/adr/0004-statutory-deadline-and-terminate-end-events.md) | Termin ustawowy jako podprocesy zdarzeniowe; terminate end events |
| [0005](docs/adr/0005-domain-events-execution-listeners-and-outbox.md) | Zdarzenia domenowe: execution listenery, outbox, Kafka |
| [0006](docs/adr/0006-expert-appraisal-as-called-process.md) | Wycena rzeczoznawcy jako wywoływany proces z jawnym kontraktem |
| [0007](docs/adr/0007-fraud-check-through-kafka-and-messages.md) | Kontrola fraudu: osobny serwis, start z Kafki, odpowiedź komunikatem |
| [0008](docs/adr/0008-payment-on-camunda-7-alongside-camunda-8.md) | Wypłaty na Camundzie 7, obok Camundy 8, przez Kafkę |
| [0009](docs/adr/0009-migrating-payment-to-camunda-8.md) | Migracja wypłaty na Camundę 8 razem z działającymi instancjami |

## Testy

```bash
mvn verify
```

Camunda Process Test uruchamia Camundę w kontenerze, a Testcontainers PostgreSQL i Kafkę (wymagany Docker).

- `claims-service` pokrywa każdy element i przepływ obu swoich procesów: szybką ścieżkę, każdy powód odmowy,
  każdą ścieżkę sygnałów AI, decyzje likwidatora, odrzucone zakończenia zadań, zasadę czterech oczu, wycenę
  rzeczoznawcy (dostarczona, zastąpione spóźnione biuro, niedostarczona), ścieżkę fraudu z obiema odpowiedziami;
  z przesuniętym zegarem silnika: przypomnienia, zamknięcie po 30 dniach, eskalację w 21. dniu i przekroczenie
  terminu w 30.; oraz zdarzenia domenowe od kroku do tematu w Kafce, sprawdzane z [kontraktem](docs/events.md).
- `fraud-service`: scoring, automatyczne wyjaśnienie i śledztwo, zduplikowane zlecenia, odpowiedź, która
  przychodzi, zanim szkoda zacznie czekać, i listener Kafki od początku do końca.
- `payment-service` (Camunda 7, camunda-bpm-assert, job executor sterowany z testów): wypłata bez przeszkód,
  brakujący i błędny IBAN, akceptacja i odmowa, przypomnienie po 48 godzinach, odrzucony przelew z kompensacją
  i śladem w księdze; `ClaimSettled` dostarczony dwa razy uruchamia jedną wypłatę; `PaymentCompleted` trafia
  do `payments.events`. `claims-service` pokrywa swoją stronę: wynik wypłaty dostarczony dwa razy zamyka szkodę
  raz.
- `payment-service-c8`: te same przypadki na zmigrowanym modelu, każdy element i przepływ pokryty; wypłata
  postawiona tam, gdzie czekała przeniesiona instancja, idzie dalej bez drugiej akceptacji; instancja z
  `legacyId` czeka na migrator; ponowiony job księguje i przelewa raz, także gdy worker padł po wywołaniu banku;
  kontrakt Kafki bez zmian.
- `cockpit` (`npm test`): stan odtworzenia w dowolnej chwili, podwójne wypłaty według księgi i banku, dowody
  wstrzykniętych awarii.

Raporty pokrycia: `claims-service/target/coverage-report/`, `fraud-service/target/coverage-report/`, `payment-service-c8/target/coverage-report/`.
