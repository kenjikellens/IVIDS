# Live TV: desktopcontrole en resterende toesteltests

Uitgevoerd op 19 december 2026 in de IVIDS-hoofdapp, bovenop `a94e937`. Dit is een lokale bronwijziging. Er is geen APK, draagbare EXE of webrelease gepubliceerd.

## Wat deze ronde veranderde

- De XMLTV-gids bouwt eenmaal per gecachte bron een index van aaneengesloten programmablokken per kanaal. Meerdere zenders delen dezelfde download en index. Indexeren onderbreekt regelmatig de main thread; bij overschrijding van de indexlimieten blijft de bestaande stapsgewijze parser beschikbaar. Hoogstens één gidsdownload op low-RAM/Android en twee op desktop; een achterhaalde wachtende aanvraag opent geen verbinding.
- De geaccepteerde D-pad-focus telt ook wanneer het platform geen native `focusin` verstuurt. Zendernaam en geselecteerde rij volgen onmiddellijk; alleen afspelen zelf markeert de rij als huidig. Een vertaalronde kan een actieve zendernaam niet meer overschrijven.
- Terug uit fullscreen herstelt het laatst gespeelde kanaal. Een nieuw provideradres met hetzelfde kanaal-ID behoudt de selectie. Als het kanaal werkelijk verdwijnt uit de complete lijst, krijgt de dichtstbijzijnde bestaande rij focus.
- Het algemene rimpel-effect overschreef de absolute positie van virtuele rijen. Ze kwamen daardoor op desktop ongeveer 90 px uit elkaar bij een bedoelde rijafstand van 48 px. Dat is gecorrigeerd en de werkelijke afstand wordt voor alle schermmaten gemeten.
- De mobiele gids trekt de onderste navigatiehoogte niet twee keer af. Voorheen bleven op 375×812 bij 200% zoom **0 px** over voor zenders. De gids reserveert nu hoogte voor een selecteerbare rij, kan op hoog zoomniveau scrollen, en zet op smalle liggende schermen de preview naast de lijst.
- De twee meegeleverde gezondheidslijsten bevatten uitsluitend versieerbare SHA-256-status-ID's: 5.525 offline-ID's en 13.936 unieke eerder werkende ID's (13.952 oude vermeldingen; 16 samenvallende sleutels na de bestaande URL-normalisatie). Scanner en Python-server lezen bestaande data compatibel en schrijven geen adressen meer weg. De app berekent de sleutels in kleine batches; een verdwenen providerselectie kan geen latere resultaten publiceren. In een niet-beveiligde browsercontext zonder WebCrypto blijft afspelen beschikbaar, maar vervalt de adviserende offlinefilter.
- Het lege migratiescherm van Electron krijgt een eigen beperkend CSP en `no-store`. Bestaande main-framecontrole, browserisolatie, beperkte native bridge, Windows-/Android-voorkeurenopslag, controle van officiële release-asset en digest, en gepinde Electron 45.8.2, builder 26.18.0, hls.js 1.7.5 waren **al aanwezig**. Deze ronde is geen onafhankelijke certificering daarvan.

## Herhaalbare controles zonder providers of accounts

1. `node --test tests/epg-work.test.mjs tests/channel-health.test.mjs`: vijf EPG-tests (bereiken per kanaal/feed, fallback, annulering/hergebruik, beide downloadbudgetten, UI-API) en drie tests voor catalogus, filter en status-ID.
2. `python -B tests/channel_health_test.py`: vijf tests. Scanner, compatibele opslag en ID-normalisatie gebruiken synthetische waarden en tijdelijke bestanden. De echte Python-webingang serveert startpagina en gidsmodule via een tijdelijke loopbackpoort; de proxy sluit een vervangen upstream zodra de kijker vertrekt. Geen externe verbinding.
3. `node tests/desktop-smoke.cjs`: echte Electron-shell, aparte tijdelijke profielen. Een eigen blauw HLS-fragment (160×90, vier seconden, gegenereerd met ffmpeg) doorloopt de gebundelde HLS-decoder; videoafmetingen en voortschrijdende afspeeltijd worden gecontroleerd. De testcase verifieert dat de engine na stop geen actieve zender of HLS-instantie houdt.
4. Afzonderlijke navigatietest: de echte gids/player bedienen, enkel de decoder vervangen om precies te tellen welke aanvragen worden gestart. **1.000, 10.000 en 50.000** zenders, 120 D-pad-acties, 90 gemonteerde rijen. Bij 25 invoeracties/s één eindpreview, OK annuleert de volgende preview, één fullscreencommit na zes snelle zaps. Vastgehouden Back slaat geen instellingslaag over; verborgen overlay en providerwijzigingen herstellen de juiste rij.
5. Electron-layoutmeting: 1280×720, 1920×1080, 2560×1080, 375×812 en 812×375; telkens 80%, 100%, 200%. Controle op bereikbare kanaalrij, werkelijk gemeten rijafstand en paneelbreedte. Dit zijn géén prestatieresultaten van een televisie.

## Openstaande releasechecks

| Prioriteit | Nog nodig | Reden |
| --- | --- | --- |
| P0 | Echte Android TV: fysieke Back, D-pad, 10–30 acties/s, p95 input-tot-beeld, heap, dropped frames, decoder en native upstream na exit/netwerkverlies. | Desktopemulatie meet dit niet; de geconfigureerde Android SDK heeft hier geen adb. |
| P0 | Windows portable/APK release op schone machine installeren; terug/vooruit, offline en echte onderbreking op een toegestaan testkanaal verifiëren. | Geen release gebouwd of gepubliceerd, geen externe provider gebruikt. |
| P1 | Actieve productie-Firebase-regels door de eigenaar laten bevestigen vóór een UID/accountmigratie; rotatie van werkelijk gevoelige oude waarden alleen met eigenaar. | Historische commits, backups en vroegere distributies zijn niet aangepast. Er is geen productieaccount benaderd. Een status-ID is geen authenticatie of versleuteling. |
| P1 | Doelapparaat: secure-storage-migratie, LAN-opt-in, native proxy-annulering, echte ondertekende update en dependency-advisories voor de uiteindelijke release. | Brongebaseerde aanwezigheid is geen volledige end-to-end-verificatie. |
| P2 | Fysieke touch, controller, lange vertalingen, 720p TV en bediening met de afstandsbediening; subjectieve leesbaarheid en werkelijke videoprestaties beoordelen. | Automatische geometrie en fixturebeeld vervangen deze checks niet. |

