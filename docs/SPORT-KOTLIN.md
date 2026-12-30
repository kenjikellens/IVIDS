# Sportzenders in de Windows-gids

De normale Windows-route vraagt de sportlijst op via de bestaande bron `sports_global` uit [regional-sources.js](../app/src/main/assets/main/logic/livetv/catalogs/regional-sources.js). Het adres komt uit de meegeleverde catalogus. De gids verwerkt deze lijst samen met eigen M3U-lijsten, Xtream en de regionale bronnen. Een expliciet gekozen lokaal bestand blijft een afzonderlijke gids.

```mermaid
classDiagram
    class DesktopSportIds {
        -Regex entry
        +read() Map~String,String~
    }
    class SportsCatalog {
        -Map~String,String~ legacyIds
        +prioritize(sources) List~LiveSource~
        +classify(source, channel) LiveChannel
    }
    class LiveRepository {
        -PlaylistTransport transport
        -M3uReader reader
        +loadWithSports(sources, legacyIds, publish)
        -merge(primary, other) LiveChannel
    }
    class LiveSource {
        +String id
        +String url
        +Int priority
        +String category
        +String country
        +Boolean deferOnLowRam
        +XtreamClient xtream
    }
    class LiveChannel {
        +String id
        +String name
        +String url
        +String logo
        +String group
        +String tvgId
        +Map headers
        +List fallbackUrls
        +Set countries
        +Boolean isSports
        +List programs
    }
    DesktopLive ..> DesktopSportIds : leest eerdere IDs
    DesktopLive ..> LiveRepository : opent de gids
    LiveRepository ..> SportsCatalog : optioneel per laadopdracht
    LiveRepository --> PlaylistTransport
    LiveRepository --> M3uReader
    SportsCatalog ..> LiveSource : prioriteit
    SportsCatalog ..> LiveChannel : classificatie
    LiveSource "1" ..> "0..*" LiveChannel : levert
    LiveGuide "1" --> "0..*" LiveChannel : toont
```

De sportlijst krijgt prioriteit 8, zoals de bestaande sportaanbieder. Alle geldige rijen krijgen `isSports = true`, ook bij een andere groepsnaam. Bij een dubbele URL behoudt de gids naam, afspeelheaders en alternatieven van de eerste bron. Hij combineert landen en sportstatus en vult ontbrekende logo’s, gids-ID’s en algemene groepsnamen aan. Een defecte lijst blokkeert de overige aanbieders niet.

DesktopSportIds leest de bestaande [sportcatalogus](../app/src/main/assets/main/logic/livetv/providers/sports-provider.js) als tekst. Het resultaat is een tijdelijke koppeling van URL naar de oude zender-ID. Alleen een exacte URL uit de actuele sportlijst kan die ID krijgen. Daarmee blijven overeenkomstige favorieten zichtbaar. De oude catalogus voegt zelf geen zenders toe. Als het bestand ontbreekt, gebruikt de gids de gewone URL-ID’s. De relatie tussen profiel en favoriet blijft in SQLite.

De rechtstreekse Kotlin-test leverde 456 unieke sportadressen op, waarvan 65 met een bestaande sport-ID. De aantallen hangen af van de actuele lijst. De test controleerde de selectie van de sportcategorie. Beeld en geluid zijn afzonderlijke controles.
