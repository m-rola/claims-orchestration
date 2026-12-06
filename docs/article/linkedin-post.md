# LinkedIn post

Two versions of the short post that goes with the article and the video. Each is under 3,000 characters.

## English

I moved a Camunda 7 process to Camunda 8 while seven payments were in progress. None were lost and none were paid twice.

Camunda 7 Community got its last release in October 2025, so most teams on it are planning a move. The hard question is rarely the new engine. It is the processes that are running right now.

So I built a realistic case and went through it. Insurance claims run on Camunda 8. Payouts run in an older Camunda 7 application. The two talk only through Kafka. Then I migrated the payout process with Camunda's official tools, while payments were waiting for a treasury approval or a corrected bank account.

Three things I'd tell any team starting this:

1️⃣ The converter gives you a to-do list, not a migration. On one process: 18 findings, 5 of them "do this yourself". Everything where the model called Java code directly is yours to rewrite.

2️⃣ The real cost is invisible in the diagrams. Camunda 7 shared your database transaction; Camunda 8 doesn't. Every step that books, sends or transfers must be safe to run twice. Make that list first.

3️⃣ Running processes move well, with exceptions you must know. Position and data move. Timers start counting again. "Undo" (compensation) state does not move at all, so the cutover needs your own preconditions.

What made the switch itself boring: both engines ran side by side on a message contract first. When payments moved, the claims side didn't change at all.

Full write-up and a 90-second video of the cutover below. 👇 (The video repeats the same cutover on a fresh setup with four payments.)

If you're planning a Camunda 7 migration, I'm happy to compare notes.

#Camunda #BPMN #ProcessAutomation #Java #Migration

## Polski

Przeniosłem proces z Camundy 7 na Camundę 8, kiedy w toku było siedem wypłat. Żadna nie zginęła, żadnej nie wypłacono dwa razy.

Camunda 7 Community dostała ostatnie wydanie w październiku 2025, więc większość zespołów na niej planuje przejście. Najtrudniejsze pytanie rzadko dotyczy nowego silnika. Dotyczy procesów, które trwają właśnie teraz.

Zbudowałem więc realistyczny przypadek i przez niego przeszedłem. Szkody ubezpieczeniowe działają na Camundzie 8, wypłaty w starszej aplikacji na Camundzie 7, a jedno z drugim rozmawia tylko przez Kafkę. Potem przeniosłem proces wypłaty oficjalnymi narzędziami Camundy, kiedy wypłaty czekały na akceptację skarbnika albo poprawiony numer konta.

Trzy rzeczy, które powiedziałbym każdemu zespołowi na starcie:

1️⃣ Konwerter daje listę zadań, a nie migrację. Na jednym procesie: 18 uwag, w tym 5 „zrób to sam”. Wszystko, gdzie model wołał kod Javy bezpośrednio, przepisujesz ty.

2️⃣ Prawdziwego kosztu nie widać na diagramach. Camunda 7 dzieliła z aplikacją transakcję bazodanową, Camunda 8 nie. Każdy krok, który księguje, wysyła albo robi przelew, musi być bezpieczny przy dwukrotnym wykonaniu. Tę listę zrób najpierw.

3️⃣ Trwające procesy przechodzą dobrze, z wyjątkami, które trzeba znać. Miejsce w procesie i dane przechodzą. Timery liczą od nowa. Stan „cofnięcia” (kompensacji) nie przechodzi wcale, więc przełączenie potrzebuje własnych warunków.

Dlaczego samo przełączenie było nudne: najpierw oba silniki działały obok siebie na kontrakcie komunikatów. Kiedy wypłaty się przeniosły, po stronie szkód nie zmieniło się nic.

Pełny tekst i półtoraminutowe wideo z przełączenia poniżej. 👇 (Wideo powtarza to samo przełączenie na świeżym środowisku, z czterema wypłatami.)

Jeśli planujesz migrację z Camundy 7, chętnie porównam doświadczenia.

#Camunda #BPMN #AutomatyzacjaProcesów #Java #Migracja
