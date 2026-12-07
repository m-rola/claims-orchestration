# Migracja z Camundy 7 do 8. Co z wypłatami, które są już w toku?

*Czego się nauczyłem, przechodząc ją naprawdę, na realistycznym systemie · [English](camunda-7-to-8-in-practice.md)*

Camunda 7 Community Edition dostała ostatnie wydanie w październiku 2025. Klienci Enterprise mają wsparcie do
kwietnia 2030. Prawie każdy zespół z Camundą 7 zadaje sobie więc te same pytania. Dokąd idziemy? I co z procesami,
które trwają właśnie teraz: szkodą, która od dwóch tygodni czeka na rzeczoznawcę, albo wypłatą czekającą na
czyjąś akceptację?

Na slajdach tej odpowiedzi nie ma, więc zbudowałem taką sytuację i przez nią przeszedłem.

## Układ w jednym akapicie

Zbudowałem mały, ale realistyczny system likwidacji szkód komunikacyjnych. Szkody obsługuje **Camunda 8**. Ostatni
krok, wypłatę odszkodowania, robi osobna, starsza aplikacja na **Camundzie 7**, napisana tak, jak pisze się wiele
takich aplikacji w bankach i u ubezpieczycieli. To częsty stan w prawdziwych firmach: dwa silniki obok siebie.
Rozmawiają wyłącznie przez komunikaty w Kafce. Szkoda wysyła „rozliczona, proszę wypłacić”, aplikacja płatności
odpowiada „wypłacono” albo „anulowano”, a szkoda się zamyka.

Potem przeniosłem proces wypłaty na Camundę 8, **kiedy w toku było siedem wypłat**. Część czekała na akceptację
dużej kwoty przez skarbnika. Inne czekały na poprawiony numer konta klienta. W jednej bank zdążył już odrzucić
przelew.

**Wynik:** wszystkie siedem działało dalej w Camundzie 8, dokładnie w kroku, w którym się zatrzymały, ze wszystkimi
danymi. Skarbnik dokończył je w nowej liście zadań, klienci dostali pieniądze, szkody się zamknęły. Nic nie
zginęło, nic nie wypłacono dwa razy i nikt nie musiał niczego robić od nowa.

Oto, czego to wymagało.

## 1. Najpierw zdecyduj, dokąd idziesz, dopiero potem jak

Realnie są trzy kierunki, plus zostanie na miejscu:

- **Camunda 8.** Nowy silnik działający jako osobny klaster, nie wewnątrz aplikacji. Dostajesz skalowalność,
  nowoczesne narzędzia do obsługi procesów i zadań oraz rozwój produktu, łącznie z agentami AI. Kod wokół procesów
  piszesz od nowa. Produkcja we własnej infrastrukturze wymaga licencji Enterprise.
- **Fork Camundy 7: Operaton (społecznościowy) lub CIB seven (rozwijany przez CIB software).** Oba na licencji
  Apache, już na Javie 25 i Spring Boot 4, uruchamiają kod z Camundy 7 prawie bez zmian. To najtańszy sposób, żeby
  dalej dostawać poprawki bezpieczeństwa. Sprawdź, kto i jak długo cię wspiera: Operaton wspiera każde wydanie
  przez około pół roku, płatne wersje CIB seven przez 18 miesięcy.
- **Camunda 7 Enterprise do 2030.** Rozsądne, jeśli system jest stabilny i i tak zostanie wymieniony.

Fork kupuje czas. Camunda 8 to zmiana architektury, a reszta tekstu jest o tym, co ta zmiana naprawdę oznacza.

## 2. Oficjalny konwerter daje listę zadań, a nie migrację

Camunda dostarcza Diagram Converter, który przepisuje modele procesów z Camundy 7 na format Camundy 8. Dla mojego
procesu wypłaty zgłosił 18 uwag. Trzy były informacyjne, dziesięć mówiło „przekonwertowane, sprawdź”, a pięć „to
musisz zrobić sam”. Mechaniczną część zrobił dobrze: formaty, proste warunki, ustawienia ponowień.

Zostawił wszystko tam, gdzie Camunda 7 wołała kod Javy prosto z modelu: warunek, który pytał komponent Springa
„czy ta kwota wymaga akceptacji?”, formularze generowane z modelu i komunikat błędu zapisywany do zmiennej. Dwa
różne wywołania dostały ten sam typ zadania, więc różnica między nimi po cichu zniknęła.

**Wniosek:** puść konwerter na wszystkich modelach wcześnie i traktuj jego raport jak backlog. Nie widzi kodu wokół
modeli, a tam jest większość pracy.

## 3. Największej zmiany nie widać na diagramach: znika wspólna transakcja

W Camundzie 7 silnik zwykle siedzi w aplikacji i dzieli z nią transakcję bazodanową. Kiedy mój proces księgował
wypłatę, wpis w księdze, wychodzący komunikat i stan procesu zapisywały się razem albo wcale. Dużo poprawności
było za darmo i nikt tego nie zauważał.

W Camundzie 8 silnik jest osobnym serwerem. Przekazuje krok twojemu kodowi, kod wykonuje pracę i melduje wynik.
Jeśli meldunek zginie, krok zostanie wydany ponownie. Dlatego każdy krok, który zmienia coś poza silnikiem, musi
rozpoznać powtórkę. Inaczej dostajesz podwójne księgowanie, zdublowany komunikat albo drugi przelew.

Każdy krok zrobiłem idempotentnym: każdy zapis jest powiązany z tożsamością kroku, więc powtórka znajduje
wcześniejszy wynik, a przelew niesie referencję, którą bank rozpoznaje. Jedną lukę trudniej domknąć: odebranie
komunikatu „proszę wypłacić” i uruchomienie wypłaty dokładnie raz. Opisałem ją, zamiast udawać, że jej nie ma.

**Wniosek:** zanim zrobisz cokolwiek innego, wypisz każdy krok procesu, który zapisuje do bazy albo woła inny
system, i zapytaj: „co się stanie, jeśli wykona się dwa razy?”. Ta lista to twój prawdziwy koszt migracji.

## 4. Trwające procesy: co się przenosi, co startuje od nowa, a co nie przechodzi

Data Migrator od Camundy czyta bazę Camundy 7 i odtwarza każdy trwający proces w Camundzie 8, w tym samym kroku i
z tymi samymi danymi. Warunek: kroki w nowym modelu muszą mieć te same identyfikatory co w starym. W tych granicach
zadziałał dokładnie tak, jak obiecuje dokumentacja. Trzy rzeczy wymagają uwagi:

- **Timery liczą od nowa.** Przypomnienie „po 48 godzinach” liczyło się od chwili migracji. Dla przypomnienia to
  bez znaczenia, dla terminu ustawowego to błąd; tam trzeba przenieść pozostały czas.
- **Ustawienia, od których zależą trwające procesy, muszą trafić do modelu.** Próg akceptacji był ustawieniem
  aplikacji. Gdybym przeniósł go do zmiennej ustawianej przy starcie, procesom zaczętym w Camundzie 7 po prostu by
  jej brakowało. Stał się częścią modelu.
- **Pamięć o „cofnięciu” nie przechodzi.** To spowodowałoby prawdziwy błąd. Między „zaksięguj wypłatę” a „wykonaj
  przelew” Camunda 7 pamięta, że księgowanie można odwrócić, jeśli bank odrzuci przelew. Ta pamięć nie jest
  migrowana. Wypłata przeniesiona w tym momencie zostawiłaby po odrzuceniu zaksięgowane pieniądze, których nikt
  nie wypłacił. Rozwiązanie jest proste, kiedy się o tym wie: migruj tylko wtedy, gdy żadna wypłata nie jest w tym
  oknie.

**Wniosek:** przeczytaj ograniczenia migratora w kontekście swoich modeli i dopisz własne warunki do przełączenia.
Narzędzie nie wie, które stany są niebezpieczne dla twojego biznesu.

## 5. Najpierw uruchom oba silniki obok siebie, wtedy przełączenie jest nudne

Ponieważ silniki wymieniały tylko komunikaty, po stronie szkód nie zmieniło się nic, kiedy wypłaty się przeniosły.
Samo przełączenie to krótki skrypt:

1. Zatrzymaj starą aplikację płatności. Nowe „proszę wypłacić” czekają w Kafce.
2. Sprawdź warunki: nic w niebezpiecznym oknie, żadnych nierozwiązanych błędów.
3. Uruchom nową aplikację. Czyta Kafkę dokładnie od miejsca, w którym skończyła stara.
4. Uruchom Data Migrator. Czekające wypłaty pojawiają się w Camundzie 8.

Wypłata zgłoszona po przełączeniu przeszła przez nową aplikację bez opóźnienia. Księga wypłaty z odrzuconym
przelewem opowiada jedną ciągłą historię: zaksięgowana i odwrócona przez Camundę 7, zaksięgowana ponownie przez
Camundę 8.

**Wniosek:** jeśli twoje procesy w Camundzie 7 dzielą zmienne albo wołają się nawzajem bezpośrednio, zastąp to
jasnym kontraktem (komunikaty, zdarzenia) *przed* migracją. Wtedy możesz przenosić jeden proces naraz.

## Czego ten przykład nie obejmuje

To jeden proces i kilka trwających wypłat. Wystarczy, żeby pokazać mechanikę, ale nie najtrudniejsze części
dużego środowiska na Camundzie 7:

- Setki wersji procesów i wiele procesów, które wywołują się nawzajem.
- Delegaty Javy, skrypty Groovy albo JavaScript i własne pluginy silnika rozsiane po modelach.
- Lata historii. Tutaj przeniosłem tylko trwające instancje (tryb runtime Data Migratora). Historia z Camundy 7
  została w starej bazie, a o nią audytor w firmie regulowanej na pewno zapyta.
- Skala: ile trwa migracja dziesiątek tysięcy instancji i co po drodze się wysypie.
- Incydenty i nieudane zadania w chwili przełączenia.

Tam idzie większość pracy. Metoda zostaje ta sama: raport konwertera jako lista zadań, efekty uboczne bezpieczne
przy dwukrotnym wykonaniu, warunki przełączenia i próba na kopii danych produkcyjnych. Plan i wycenę trzeba
jednak zbudować na własnej inwentaryzacji.

## Krótka lista kontrolna

- Wybierz kierunek (Camunda 8, fork albo zostajesz) z kosztami licencji i wsparcia na stole.
- Wprowadź kontrakty między procesami, zanim przeniesiesz którykolwiek.
- Puść konwerter na wszystkim; raport to backlog.
- Spraw, żeby każdy krok ze skutkami ubocznymi można było bezpiecznie wykonać dwa razy.
- Znajdź ustawienia i stany, od których zależą trwające procesy; dopisz warunki do przełączenia.
- Napisz skrypt przełączenia i przećwicz go na kopii danych produkcyjnych.

Cały system uruchamia się lokalnie jednym poleceniem: oba silniki obok siebie, potem migracja. Krótkie wideo
pokazuje przełączenie od początku do końca. Jeśli planujesz migrację z Camundy 7 i chcesz porównać doświadczenia,
odezwij się.

*Michal Rola*
