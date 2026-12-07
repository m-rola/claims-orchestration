# LinkedIn post

Two versions of the short post shared with the article. Each is under 3,000 characters. The article card is
attached by LinkedIn; the repository link goes in the first comment. The video gets its own post later.

## English

I migrated an insurance payout workflow from Camunda 7 to Camunda 8 with seven payouts in flight. All seven resumed where they had stopped and completed without duplicate payments.

In this reference project, Camunda 8 handled insurance claims, and an embedded Camunda 7 engine handled payouts. The two applications communicated only through Kafka. At cutover, the payouts were waiting for treasury approval or corrected bank details.

Three things I'd check before a migration:

1. What the Diagram Converter leaves for you. It flagged 18 findings in one BPMN model. Five needed manual work. I also had to change how the workflow invoked Java code.

2. What happens when a worker retries. In my Camunda 7 setup, the ledger entry, the outbox record and the process state shared a database transaction. In Camunda 8, a worker can receive the same job again after it has already done the work. I started by checking what a retry would do to each ledger entry, message and bank transfer.

3. Which states can move safely. Position and variables moved as expected. The 48-hour reminder restarted. I excluded payouts that might still need a ledger reversal, because I hadn't verified that the pending compensation would survive migration.

Both engines were already running side by side using the same Kafka message contract. The claims workflow needed no changes when I switched payouts to Camunda 8.

Full write-up in the article below. The code and the cutover script are linked in the first comment.

If you're planning a Camunda 7 migration, I'm happy to compare notes.

#Camunda #BPMN #ProcessAutomation #Java #Migration

First comment: Code and the cutover script: https://github.com/m-rola/claims-orchestration

## Polski

Przeniosłem proces wypłat odszkodowań z Camundy 7 na Camundę 8, kiedy w toku było siedem wypłat. Wszystkie siedem ruszyło dalej tam, gdzie się zatrzymały, i zakończyło się bez podwójnych wypłat.

W tym projekcie referencyjnym szkody obsługiwała Camunda 8, a wypłaty aplikacja z osadzoną Camundą 7. Obie aplikacje komunikowały się wyłącznie przez Kafkę. W chwili przełączenia wypłaty czekały na akceptację skarbnika albo na poprawiony numer konta.

Trzy rzeczy, które sprawdziłbym przed migracją:

1. Co zostawia ci Diagram Converter. Na jednym modelu BPMN zgłosił 18 uwag, z czego pięć wymagało ręcznej pracy. Musiałem też zmienić sposób, w jaki proces wywoływał kod Javy.

2. Co się dzieje, gdy worker ponawia krok. W mojej aplikacji na Camundzie 7 wpis w księdze, rekord w outboksie i stan procesu dzieliły jedną transakcję bazodanową. W Camundzie 8 worker może dostać to samo zadanie ponownie, choć już wykonał pracę. Zacząłem od sprawdzenia, co ponowienie zrobi z każdym wpisem w księdze, komunikatem i przelewem.

3. Które stany można bezpiecznie przenieść. Miejsce w procesie i zmienne przeszły zgodnie z oczekiwaniami. Przypomnienie po 48 godzinach liczyło od nowa. Wykluczyłem wypłaty, którym mogło jeszcze trzeba cofnąć księgowanie, bo nie sprawdziłem, czy oczekująca kompensacja przetrwa migrację.

Oba silniki działały już obok siebie na tym samym kontrakcie komunikatów w Kafce. Kiedy przełączyłem wypłaty na Camundę 8, proces szkód nie wymagał żadnych zmian.

Pełny opis w artykule poniżej. Link do kodu i skryptu przełączenia w pierwszym komentarzu.

Jeśli planujesz migrację z Camundy 7, chętnie porównam doświadczenia.

#Camunda #BPMN #AutomatyzacjaProcesów #Java #Migracja

Pierwszy komentarz: Kod i skrypt przełączenia: https://github.com/m-rola/claims-orchestration
