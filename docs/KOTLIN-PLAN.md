# IVIDS naar Kotlin – eerst de gegevens en het afspelen

**Voortgang.** De [architectuur en het fysieke schema](ARCHITECTURE.md) beschrijven de SQLite-import, de regionale catalogus en de Android-proxy. De JVM-test met de 46 meegeleverde bronnen leverde eerst 2.265 en uiteindelijk 15.158 unieke adressen op. Deze aantallen veranderen met de bronnen. De test heropende de database, las de favoriet en herstelde de zoekopdracht en selectie uit het geheugen. De Android-parser verwerkte op de JVM 47 rijen uit een Belgische lijst. Controle op toestellen, beeld en geluid en de overstap met bestaande installaties staan nog open.

**Eerste oplevering.** Open de bijgewerkte app met een bestaand profiel. De eigen Live TV-bronnen laden automatisch. Markeer een zender als favoriet, sluit de app volledig en open haar opnieuw. De favoriet staat er nog. Speel zender A af, zap naar B en ga terug. De gids toont B met dezelfde zoekopdracht, categorie en focus. Herhaal dit op Android mobiel, Android TV en Windows.

Dit is het uitvoeringsvoorstel bij het [EERD](EERD.md). Het beschrijft de gedeelde Kotlin-logica, de koppeling met bestaande diensten en de opslag op het toestel. Uitgangspunt is behoud van de bestaande Firebase-accounts en externe diensten. Een eigen gehoste server zou een afzonderlijk besluit over hosting, gegevensbeheer en migratie vragen.

## Wat er nu werkt en wat nog ontbreekt

De normale Windows-start opent de Kotlin-catalogus. De controle met een afzonderlijk profiel leverde 28 Home-rijen, 34 filmrijen en 22 serierijen op. De zoekfilters kregen 27 genres, 251 landen en 6 classificaties. De test met actuele TMDb-data omvatte zoeken, filmdetails, aanbevelingen en afleveringen. De Compose-test controleerde de terugkeer naar de geselecteerde kaart. De vier schermformaten zijn met de desktoprenderer beoordeeld. De Android-toestelcontrole en de beoordeling van de Live TV-speler blijven open.

| Onderdeel | Code die al bestaat | Nodig voor ingebruikname |
|---|---|---|
| Profielen en bibliotheek | Kotlin leest en wijzigt lijsten, geschiedenis en zoekopdrachten. De bestaande app beheert sessies en instellingen. | Cloudfuncties en profielbeheer overzetten en de update op bestaande installaties verifiëren |
| Home | Kotlin laadt de echte TMDb-catalogus en de geconfigureerde genre- en regiocategorieën. Details, aanbevelingen, seizoenen en afleveringen zijn gekoppeld. | Visuele controle op de drie apparaten en verificatie van terugkeer uit de speler |
| Live TV | De normale route opent Compose. Beide platforms delen fullscreen afspelen en zappen. Windows laadt sport, EPG en persoonlijke lijsten en ververst de gids. | Android-bronbeheer en EPG verder overzetten. Echte Xtream-uitzending, zappen en focus testen |
| Video | Kotlin beheert bronpogingen. Media3 en JavaFX voeren videowerk uit. De bestaande resolver levert kandidaten en de browser opent ingebedde webspelers. | Volledige afspeelcontrole en Windows-trackkeuze |
| Beeldcontrole | De normale app en native gids kunnen met dezelfde catalogus worden geopend. | Dezelfde echte inhoud in de bestaande app en de geïnstalleerde Kotlin-app vergelijken |

## Ontwerp en eigenaarschap

Eén Kotlin Multiplatform-project levert de Android-app en Windows-app. De objecten in onderstaande indeling hebben op beide platforms dezelfde verantwoordelijkheid. De namen van de nieuwe onderdelen zijn voorstellen.

```mermaid
flowchart TD
    UI[Compose op mobiel, tv en pc] --> VM[Schermmodel met acties en schermstatus]
    VM --> Domain[Profiel, gids, catalogus en afspeelsessie]
    Domain --> Repo[Repositories per domein]
    Repo --> DB[(Lokale SQLite-opslag)]
    Repo --> Clients[Clients voor Firebase, catalogus, Live TV en VOD]
    Clients --> Vault[Beveiligde platformopslag]
    Domain --> Player[Spelerinterface]
    Player --> Android[Media3]
    Player --> Windows[Windows-videospeler]
    Player --> Web[Ingebouwde browser voor webspelers]
    Legacy[Eenmalige import uit de oude app] --> DB
```

- **Domein.** Klassen bewaken hun eigen regels. `LiveGuide` beheert selectie en filters. `PlayerSession` beheert de afspeelsessie. `SourceSelection` beslist welke poging volgt. Compose toont de toestand en stuurt gebruikersacties door.
- **Gegevens.** Een repository per domein combineert lokale opslag en diensten. De schermen ontvangen waarneembare toestand via `StateFlow`. Een profielwissel annuleert oude verzoeken. Alleen de actuele eigenaar mag resultaten opslaan.
- **Platform.** Android en Windows leveren elk de speler, beveiligde opslag, browser, updatefunctie en toegang tot de oude installatie. Externe webspelers blijven ingebed. Het laden van Home, de gids en de resolver wordt onafhankelijk van de WebView.
- **Testgegevens.** Alleen een expliciete test mag voorbeeldinhoud aanleveren. Bij een storing ziet de gebruiker de laatste geldige gegevens met de ophaaltijd of een duidelijke fout met een herstelactie. Een lege eigen lijst blijft leeg.

## Volgorde en bewijs per stap

### 1. Gegevens behouden bij een update

Inventariseer alle sleutels uit het EERD voor gast en elk profiel. Lees op Android de huidige instellingenbrug en WebView-opslag. Laat Electron op Windows vóór vervanging een versiegebonden overdracht maken. Houd sessies en geheimen in de beveiligde platformopslag. Importeer instellingen, bronvolgorde, lijsten, geschiedenis, zoekopdrachten en favorieten in één transactie per eigenaar. Controleer aantallen, identiteit en volgorde vóór omschakeling.

**Geslaagd als** een afgebroken import opnieuw kan starten, een tweede import niets verdubbelt en een profielwissel geen gegevens van de vorige gebruiker toont. Bij fouten blijft de oude opslag bruikbaar. Test met een gast en twee bestaande profielen.

### 2. Live TV van bron tot beeld

**Windows-buildcontract.** Test de distributie met `gradlew.bat :composeApp:verifyDesktopDistribution`. De opdracht verifieert de native launcher, meegeleverde Java-runtime en de first-party bytecode die de launcher werkelijk laadt. Ga pas na die controle naar de gewone Electron-ingang. Open Live TV met de bestaande knop, controleer dat het native venster echt opent en bronnen toont, sluit het, controleer herstel van Home/focus en open opnieuw. Test Instellingen via hetzelfde pad. Geen debugtoets of los commandovenster telt als eindcontrole.

**Windows-overdracht getest.** Een afzonderlijk Electron-testprofiel met een eigen lijst en Xtream-configuratie leverde een DPAPI-bestand op. Kotlin kon het bij twee keer openen lezen. De test controleerde dat een ander profiel niets kreeg en dat de testwaarden in geen van de drie bestanden leesbaar waren. De Xtream-aanmelding en fallback-URL zijn met gesimuleerde antwoorden gecontroleerd. Een echte Xtream-uitzending en een update van een bestaande installatie blijven te testen.

Laat `LiveRepository` de ingestelde M3U-, Xtream-, regionale en sportbronnen ophalen. Verwerk kenmerken, landen, groepen, logo’s, headers, meerdere URL’s en bronprioriteit. Koppel programmagegevens via gids-ID en tijdzone. Toon beschikbare bronnen terwijl tragere bronnen laden. Bewaar bij een gedeeltelijke storing de laatste geldige lijst van de getroffen bron.

Laat de gedempte preview en de speler op volledig scherm dezelfde bronkeuze gebruiken. Stop achterhaalde verzoeken bij snel zappen. Bewaar favorieten per profiel. Gebruik de identiteit van de laatst afgespeelde zender om de gids te herstellen. Gebruik bij een verdwenen zender de dichtstbijzijnde geldige rij.

**Geslaagd als** de eerste oplevering hierboven werkt via de normale appstart zonder F8, handmatige JSON-export of herhaalde bestandskeuze. Controleer ook een defecte primaire bron met werkend alternatief, ontbrekende EPG, netwerkuitval, herstel en een gewijzigde bronlijst.

### 3. Films, series, HTTP en webspelers

Verplaats het ophalen van metadata, kandidaatselectie, providerinstellingen en bronverversing naar Kotlin. Vergelijk per aanvraag de aantallen ontvangen, afgewezen, unieke en werkelijk geprobeerde links. Leg de afwijzingsreden vast zonder volledige stream-URL’s of tokens. Een fout van een oude poging mag de nieuwe poging niet afbreken.

**Geslaagd als** bij vijf unieke HTTP-links de vijfde speelt wanneer de eerste vier falen. Toon telkens de huidige poging en het bekende totaal. Neem later ontdekte links mee. Open VidLink binnen IVIDS zodra alle beschikbare HTTP-links falen. Bij handmatig gekozen HTTP 2 gaat de gebruiker met foutreden en focus terug naar HTTP 2. Controleer dit bij de resolver én in de speler. Gebruik eigen testmedia voor geforceerde fouten en een werkelijke geconfigureerde bron voor de eindcontrole.

Kies de Windows-videospeler na controle van eerste beeld, geluid, HLS, MP4, redirects, headers, ondertitels, audiokeuze, kwaliteitskeuze en hervatten. Controleer de ingebouwde browser op beide platforms inclusief Terug en serverwissel.

### 4. Catalogus, account en alle overige pagina’s

Koppel Home, zoeken, films, series, details, seizoenen en afleveringen aan dezelfde catalogus. Verbind playlists en geschiedenis met de opslag. Implementeer aanmelden, registreren, verificatie, wachtwoordherstel, sessievernieuwing, afmelden en bestaande cloudgegevens. Behoud taal, profielkleur, instellingen en updategedrag. Test lege resultaten, verlopen sessies en terugkeer naar de juiste kaart.

**Geslaagd als** de normale route van Home via details naar de speler en terug werkt, een bekeken aflevering na herstart terugkomt en elke actie haar echte bestemming bereikt. Controleer bij cloudherstel dat ontbrekende velden lokale gegevens behouden.

### 5. Beoordeling en distributie

Hercontroleer Home, speler en Live TV zodra ze hun eigen gegevens laden. Werk vervolgens per pagina. Vergelijk na elke wijziging de oude WebView met Kotlin op Android mobiel in portret en landschap en op Android TV. Vergelijk Electron met Kotlin op Windows. Gebruik dezelfde inhoud, afmetingen, focus en dialoogtoestand. Toon de beelden naast elkaar en wacht op goedkeuring per pagina.

Controleer aanraking, muis, pijlen, OK, Enter, terugkeer na scrollen en focus binnen dialogen. De terugpijl en titel van Stream Options delen één gecentreerde rij met ruimte voor de systeemstatusbalk. Plan de Android-controle op echte toestellen of één emulator tegelijk vanwege de eerdere belasting.

**Geslaagd als** Android Studio normaal start, de APK met dezelfde app-ID en hetzelfde certificaat over de bestaande installatie werkt en de EXE de bestaande Windows-gegevens terugvindt. Start beide opnieuw en herhaal de controles met echte gegevens. Verwijder tijdelijke schermkoppelingen pas na bewezen vervanging.

## Controleerbare voortgang

Rapporteer per platform en functie de bron van de gegevens, wat na herstart bewaard bleef, het afspeelresultaat, de navigatietest en de screenshotgoedkeuring. Noteer afzonderlijk wat alleen in een testopstelling is gecontroleerd. De praktijktest van stap 2 blijft open totdat normale appstart en echte afspeelresultaten zijn bevestigd.
