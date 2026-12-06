# Camunda 7 → 8 w praktyce: przeniesienie procesu razem z działającymi instancjami

*Grudzień 2026 · [English](camunda-7-to-8-in-practice.md) · [Polski]*

Camunda 7 Community Edition miała ostatnie wydanie w październiku 2025. Klienci Enterprise mają wsparcie do
kwietnia 2030, a płatne wsparcie rozszerzone do 2032. Większość zespołów na Camundzie 7 musi więc podjąć
decyzję, a potem zaplanować migrację. Plan prawie zawsze rozbija się o to samo pytanie: co z procesami, które
działają właśnie teraz? Szkoda czeka trzy tygodnie na rzeczoznawcę, wypłata czeka na akceptację.

Żeby odpowiedzieć na to czymś więcej niż slajdami, zbudowałem tę sytuację od początku do końca. Repozytorium to
system likwidacji szkód komunikacyjnych na Camundzie 8.10, a obok niego proces wypłaty na **Camundzie 7.24**.
Wypłata jest napisana tak, jak zwykle pisze się aplikacje na Camundzie 7: delegaty Javy, wyrażenia JUEL
wywołujące beany Springa, generowane formularze, `asyncBefore` z cyklem ponowień, błąd BPMN i kompensacja. Oba
silniki działały obok siebie, a potem przeniosłem wypłatę na Camundę 8 oficjalnymi narzędziami Camundy. W
chwili przełączenia czekało siedem wypłat.

Ten artykuł opisuje, co było do zrobienia i co sprawdziłbym najpierw w prawdziwym systemie.

## 1. Najpierw zdecyduj, dokąd idziesz

Dziś są trzy poważne opcje. Stan na grudzień 2026.

| | Camunda 8 | CIB seven | Operaton |
|---|---|---|---|
| Czym jest | Nowy silnik (Zeebe), zdalny klaster, job workery | Fork Camundy 7 od CIB software | Społecznościowy fork Camunda 7 CE |
| Najnowsza wersja | 8.10 | 3.0 (listopad 2026) | 2.2 (październik 2026; poprawka 2.2.2 w listopadzie) |
| Stos | Dowolny język przez REST/gRPC; Spring SDK | Java 17–25, Spring Boot 4.1 | Java 17–25, Spring Boot 4.1 |
| Twój kod z Camundy 7 | Do przepisania: delegaty na job workery, JUEL na FEEL | Działa w dużej mierze bez zmian | Działa w dużej mierze bez zmian; pakiety `org.camunda` → `org.operaton` (zmienia je przepis OpenRewrite) |
| Działające instancje | Data Migrator (oficjalny) | Aktualizacja z Camundy 7 (ten sam rodowód silnika) | Ten sam schemat bazy co Camunda 7 CE |
| Licencja | Produkcja self-managed wymaga licencji Enterprise; poza produkcją za darmo | Apache 2.0; płatne edycje z LTS | Apache 2.0; wsparcie od niezależnych firm |

Czwarta opcja to zostać na Camundzie 7 Enterprise do 2030. Dla części systemów to rozsądny wybór.

Jak bym wybierał:

- **Fork kupuje czas bez przepisywania.** Jeśli procesy działają, a głównym problemem jest brak poprawek, fork to
  najtańszy następny krok. Zostaje silnik osadzony w aplikacji, a więc aplikacja i silnik nadal dzielą jedną
  transakcję bazodanową. Sprawdź, kto i jak długo będzie cię wspierał. Operaton wspiera każde wydanie minor
  około pół roku. CIB seven daje 18 miesięcy w płatnych edycjach.
- **Camunda 8 to inna architektura, a nie nowa wersja.** Dostajesz skalowanie poziome, silnik poza aplikacją,
  Operate i Tasklist oraz roadmapę Camundy (z orkiestracją agentów AI). Tracisz wspólną transakcję i to w niej
  jest prawdziwa praca (punkt 4). Licencja na produkcję self-managed to pozycja w budżecie od pierwszego dnia.
- **To nie musi być jeden ruch.** Dwa silniki działające obok siebie to normalny stan, który może trwać
  miesiącami. Tak zbudowałem ten projekt.

## 2. Współistnienie: silniki spotykają się tylko na kontrakcie

Szkoda na Camundzie 8 publikuje `ClaimSettled` do Kafki i czeka w receive tasku. Serwis na Camundzie 7 odbiera
zdarzenie, wypłaca i publikuje `PaymentCompleted` albo `PaymentCancelled`. Po stronie szkód zamieniają się one
w komunikaty Camundy 8: klucz korelacji to numer szkody, a id komunikatu to id zdarzenia, więc ponownie
dostarczone zdarzenie nic nie robi.

Dwa szczegóły okazały się ważniejsze, niż zakładałem:

- **Rozjazd wersji jest realny.** Camunda 7.24 działa na Spring Boot 3 i Javie 21. Reszta systemu jest na Spring
  Boot 4 i Javie 25. To dwa parenty w jednym reaktorze Mavena i dwa obrazy uruchomieniowe. Drobiazg, ale
  właśnie taki, który blokuje pomysł „po prostu dodajmy silnik do istniejącej aplikacji”.
- **To kontrakt umożliwia późniejszą migrację.** Serwis szkód nigdy nie wiedział, który silnik wypłaca. Gdy
  wypłata się przeniosła, po stronie szkód nic się nie zmieniło. Jeśli twoje procesy na Camundzie 7 wywołują się
  nawzajem przez call activity albo dzielą zmienne, warto to rozplątać *przed* migracją.

## 3. Co robi Diagram Converter, a co zostawia tobie

`camunda-7-to-8-diagram-converter-cli local payment.bpmn --add-data-migration-execution-listener --md` daje
przekonwertowany model i raport. Na tym procesie:

- **Zrobione automatycznie:** przestrzenie nazw, `${accountValid}` → `=accountValid`, cykl ponowień `R3/PT10S` →
  trzy ponowienia (z uwagą, że 10 sekund między nimi to teraz zadanie workera), listener `migrator` na
  zdarzeniu startowym.
- **Przekonwertowane, ale do przejrzenia:** każde wyrażenie delegata stało się typem joba (`${bookPayout}` →
  `bookPayout`). `${paymentEvents.publish(execution, 'PaymentCompleted')}` i wariant z `'PaymentCancelled'`
  dostały ten sam typ joba, więc zniknął argument, który je rozróżniał. Użyłem jednego workera z typem
  zdarzenia w nagłówku zadania.
- **Zostawione tobie:** warunek JUEL wywołujący beana (`${paymentPolicy.needsApproval(amountMinor) and ...}`:
  „method invocation is not possible in FEEL”), wyrażenie execution listenera, generowane formularze
  (`camunda:formData`) i `camunda:errorMessageVariable` („not supported”).

Raport to dobra lista zadań, ale nie migracja. Wszystko, co oznacza, dotyczy samego modelu, a trudniejsze zmiany
są w kodzie wokół niego.

## 4. Prawdziwa praca: transakcja, którą tracisz

Na Camundzie 7 z silnikiem osadzonym krok działa w twojej transakcji bazodanowej. Moja wypłata zapisywała wpis
w księdze, zdarzenie w outboxie i stan silnika jednym commitem. Odebrane zdarzenie z Kafki trafiało do tabeli
inbox, a proces startował w tym samym commicie. Wiele poprawności dostawało się za darmo.

Camunda 8 to zdalny klaster. Job worker wykonuje pracę, a potem zgłasza zakończenie, a joby są dostarczane
**co najmniej raz**. Każdy efekt uboczny musi więc być idempotentny sam z siebie:

- **Wiersze księgi i outboxu z kluczem joba** (`ON CONFLICT (job_key) DO NOTHING`), a id zdarzenia w outboxie
  wyliczane z klucza joba. Ponowiony job znajduje swój wiersz.
- **Wywołanie banku idempotentne po referencji.** Referencja przelewu to `paymentId-jobKey`. Ponowienie używa jej
  ponownie, a nowa próba po odrzuceniu dostaje nową. Ściśle biorąc, to ryzyko było też na Camundzie 7, bo
  rollback po wywołaniu powtórzyłby je. Camunda 8 po prostu nie pozwala go zignorować.
- **Inbox jest słabszy.** Wiersz inboxu jest commitowany dopiero, gdy Camunda przyjmie start. Jeśli ten commit się
  nie uda, ponownie dostarczone zdarzenie uruchomi drugą wypłatę. Domknięcie tej luki wymaga albo startu
  komunikatem z id zdarzenia jako id komunikatu, albo kontroli unikalności business id. Opisałem to w ADR,
  zamiast to ukrywać.

Jeśli przed migracją inwentaryzujesz jedną rzecz, niech to będzie ta: **które delegaty piszą do twojej bazy
albo wołają system zewnętrzny i co się stanie, gdy wykonają się dwa razy.**

## 5. Drobne szczegóły modelu, które gryzą

- **Zmienne z błędu są lokalne.** Na Camundzie 8 zmienne wysłane z błędem BPMN należą do przechwytującego
  zdarzenia brzegowego. `errorMessageVariable` wymaga tam jawnego mapowania wyjścia, inaczej następne zadanie
  nigdy nie zobaczy komunikatu banku.
- **Konfiguracja, od której zależy działająca instancja, musi być w modelu.** Próg akceptacji był ustawieniem
  Springa czytanym przez beana. Jako zmienna ustawiana przy starcie nie istniałby w przeniesionych instancjach:
  wystartowała je Camunda 7 i nigdy go nie miały. Teraz jest stałą FEEL.
- **Listener migratora blokuje nowe instancje**, jeśli tego nie zaplanujesz. Konwerter dodaje
  `type="migrator"`. Użyłem `=if legacyId != null then "migrator" else "noop"` i małego workera `noop`, więc
  wypłaty startowane na Camundzie 8 w trakcie i po przełączeniu przechodzą od razu.
- **Timery startują od nowa.** 48-godzinne przypomnienie o akceptacji liczy się od migracji. Dla przypomnienia
  to bez znaczenia. Prawdziwy termin wymaga przeniesienia pozostałego czasu w zmiennej.
- **Kompensacja się nie przenosi.** To jedyna rzecz, która spowodowałaby prawdziwy błąd. Wypłata czekająca
  między *Book payout* a *Execute transfer* ma na Camundzie 7 subskrypcję kompensacji. Na Camundzie 8
  księgowania nigdy nie było, więc nie ma czego kompensować. Odrzucony przelew zostawiłby niecofnięte
  księgowanie. Rozwiązaniem jest warunek wstępny: w chwili migracji żadna instancja nie może być w tym oknie.

## 6. Przełączenie

[Data Migrator](https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/data-migrator/)
czyta bazę Camundy 7. Dla każdej aktywnej instancji tworzy instancję na Camundzie 8 ze zmiennymi i `legacyId`,
a potem przesuwa ją na element o **tym samym id**. Dlatego trzymaj stałe id elementów. Mój skrypt:

1. Zatrzymuje serwis na Camundzie 7. Nic nie startuje ani się nie przesuwa; nowe `ClaimSettled` czekają w Kafce.
2. Sprawdza: brak jobów asynchronicznych (wypłat między dwoma krokami) i brak incydentów. Jeśli są joby
   asynchroniczne, na chwilę uruchamia Camundę 7, żeby je dokończyła, i sprawdza ponownie.
3. Uruchamia serwis na Camundzie 8. Wdraża on model i formularze oraz dołącza do **tej samej grupy konsumentów
   Kafki**, więc kontynuuje dokładnie od offsetu, na którym zatrzymała się Camunda 7.
4. Uruchamia `start.sh --runtime`, a potem `--list-skipped`.

Wynik: **7 z 7 wypłat przeniesionych, żadna pominięta**. Sześć było przy *Collect bank details*; jedna z nich
przeszła już odrzucony przelew i kompensację, i zachowała komunikat banku. Wypłata na 39 000 zł była przy
*Approve payout*. W Tasklist Camundy 8 skarb zaakceptował ją, wpisał konta dla dwóch innych, a szkody zamknęły
się jako wypłacone. Księga wypłaty z odrzuconym przelewem pokazuje teraz `BOOKING`, `REVERSAL` (zapisane przez
Camundę 7) i `BOOKING` (zapisane przez Camundę 8): jedna historia na dwóch silnikach. Szkoda zgłoszona po
przełączeniu została wypłacona przez Camundę 8, a grupa konsumentów miała zerowy lag.

Czego migracja runtime nie robi: historii (osobne uruchomienie `--history`, wymaga Camundy 8 na relacyjnej
bazie), usunięcia listenera migratora i usunięcia tabel Camundy 7. Do tego czasu stary serwis nie może już
nigdy wystartować, bo w jego bazie przeniesione instancje nadal wyglądają na aktywne.

## 7. Lista kontrolna, której bym użył

- [ ] Wybierz między Camundą 8, forkiem a pozostaniem, z warunkami licencji i wsparcia na stole.
- [ ] Spisz każdą interakcję między procesami; zastąp wspólne zmienne i call activity między silnikami
      kontraktem (zdarzenia, komunikaty).
- [ ] Puść Diagram Converter na wszystkich modelach; traktuj jego raport jako backlog pracy nad modelami.
- [ ] Spisz delegaty z efektami ubocznymi; każdy uczyń idempotentnym, zanim zaczniesz polegać na jobach „co
      najmniej raz”.
- [ ] Znajdź konfigurację, od której zależą działające instancje; przenieś ją do modelu albo do zmiennych,
      które stare instancje już mają.
- [ ] Trzymaj stałe id elementów; sprawdź zdarzenia brzegowe, kompensację, multi-instance, kontynuacje
      asynchroniczne i timery względem ograniczeń migratora.
- [ ] Zapisz przełączenie jako skrypt z warunkami wstępnymi i przećwicz je na kopii danych produkcyjnych.
- [ ] Zaplanuj „potem”: historię, usunięcie listenera migratora, wyłączenie starego silnika.

Kod, surowy wynik konwertera, opis migracji i ADR-y są w repozytorium. Całość uruchamia się lokalnie jednym
poleceniem: `scripts/demo.sh` dla dwóch silników obok siebie, a potem `scripts/migrate-payments.sh` dla
przełączenia.

*Michal Rola*
