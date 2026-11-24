# Pociąg do Łodzi — rozszerzenie Hammerhead Karoo

Rozszerzenie [karoo-ext](https://github.com/hammerheadnav/karoo-ext) na **awaryjny powrót
pociągiem z treningu**. Bez trasy, z bieżącej pozycji: szuka stacji w promieniu 20 km i pokazuje
najbliższe pociągi ŁKA / POLREGIO do **Łodzi Kaliskiej, Fabrycznej i Widzewa** — do każdej
w dwóch wariantach: 🚲 rowerem (30 km/h) i 🚶 pieszo z rowerem (5 km/h), razem 6 opcji.
Wybiera najwcześniejszy przyjazd, a nie zawsze najbliższą stację. Bez PKP Intercity (rower tylko
z rezerwacją) i bez autobusów zastępczych. Opóźnienia i odwołania na żywo z API PKP PLK.

Powstało z [„Pociąg do Warszawy”](https://github.com/jach00lczyk/karoo-kolejka) (ten sam kod;
`NEARBY_MODE = false` i `--region warszawa` dają wersję warszawską). Projekt na własny użytek
(sideload). Szczegóły: [SPEC.md](SPEC.md), sekcja 6.10; historia: [CHANGELOG.md](CHANGELOG.md).

## Co robi

**Kafelek „Pociąg do Łodzi”** (pole danych na stronie profilu jazdy):

- dla każdej stacji docelowej: stacja odjazdu, odjazd (z opóźnieniem „+N” na czerwono),
  przyjazd, dystans po drogach, peron — osobno rowerem i pieszo; „—”, gdy nic nie jedzie;
- odwołane pociągi wypadają, a „zdążę?” liczy się od faktycznego odjazdu;
- OSTATNI — po nim z tej stacji do tego celu nic już dziś nie jedzie; „jutro” — dziś już nic;
- „⏱ N'” w rogu: ile minut temu sprawdzono opóźnienia.

**Aplikacja** (dotknięcie kafelka lub ikona): *Stacje* — rozkład dowolnej stacji na dziś
i jutro; *Opcje* — stacje docelowe i zapas na peronie (zakładki *Finisz* i *Po drodze* działają
tylko z trasą — wersja warszawska).

## Instalacja na Karoo

1. APK: artefakt `apk` z ostatniego przebiegu workflow *Android* (plik `app-release.apk`).
2. `adb install -r app-release.apk`. **Po każdej aktualizacji zrestartuj Karoo.**
3. Dodaj pole „Pociąg do Łodzi” do strony profilu jazdy (najlepiej całą stronę — 6 opcji
   z peronami).

Release podpisuje stały klucz z sekretów repo (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`,
`KEY_ALIAS`), więc aktualizacja nie wymaga odinstalowania.

Rozkład aplikacja pobiera sama przy starcie Karoo (codziennie nowy na `gh-pages`).

### Opóźnienia na żywo (klucz API)

Klucza nie ma w APK (repo jest publiczne). Wgraj go raz na Karoo:

```bash
printf '%s' 'TWÓJ_KLUCZ' > /tmp/pdp_api_key.txt
adb push /tmp/pdp_api_key.txt /sdcard/Android/data/pl.kolejka.karoo.lodz/files/ && rm /tmp/pdp_api_key.txt
```

Aplikacja przy najbliższym sprawdzeniu przenosi klucz do pamięci prywatnej i usuwa plik
(w logu: „Zaimportowano klucz API PDP”). Bez klucza wszystko działa na rozkładzie planowym.
Pociągi z kafelka sprawdzane są tym częściej, im bliżej odjazdu (co 30 / 10 / 5 min).

### Log

```bash
adb pull /sdcard/Android/data/pl.kolejka.karoo.lodz/files/logs/
```

Ostatnie wpisy widać też w aplikacji, w ekranie „O danych”.

## Budowanie

Wymaga JDK 17 i Android SDK (`local.properties` → `sdk.dir=…`). karoo-ext 1.1.9 bierze się z
`mavenLocal`, gdzie trafia po zbudowaniu ze źródeł:

```bash
git clone --depth 1 --branch 1.1.9 https://github.com/hammerheadnav/karoo-ext.git /tmp/karoo-ext
(cd /tmp/karoo-ext && ./gradlew :lib:publishToMavenLocal -Pgpr.user=x -Pgpr.key=x)
./gradlew test :app:assembleDebug
```

Drugie źródło to GitHub Packages z tokenem `read:packages`. Token wpisz w
`~/.gradle/gradle.properties` jako `gpr.user` / `gpr.key`, nigdy w repo.

Kod: `domain/` — czysty Kotlin (planer, geometria trasy, ETA, opóźnienia) z testami;
`app/` — rozszerzenie Karoo, kafelek (Glance), aplikacja (Compose); `pipeline/` — rozkład.

## Pipeline

```bash
cd pipeline
uv run --python 3.12 --with-requirements requirements.txt pytest
PDP_API_KEY=… uv run --python 3.12 python build_timetable.py --out dist                    # region lodz
PDP_API_KEY=… uv run --python 3.12 python build_timetable.py --out dist --region warszawa
```

Workflow *timetable* robi to codziennie i publikuje SQLite z manifestem na `gh-pages`.

Klucz API PDP PLK leży wyłącznie u właściciela i w sekrecie repo `PDP_API_KEY` (workflow).
Regulamin API zabrania udostępniania klucza, a repo i APK są publiczne — nigdy nie wpisuj go do
plików. Gdy Python nie ufa certyfikatowi (proxy z własnym CA), dodaj
`SSL_CERT_FILE=<eksport certyfikatów systemowych>`.

## Dane

Rozkład i opóźnienia Łódzkiej Kolei Aglomeracyjnej i POLREGIO: PKP Polskie Linie Kolejowe S.A.,
[Otwarte Dane Kolejowe](https://pdp-api.plk-sa.pl) (do 24.11.2026: GTFS
[Mikołaja Kuranowskiego](https://mkuran.pl/gtfs/)).
