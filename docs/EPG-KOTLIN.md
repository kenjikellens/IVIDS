# Gedeelde Android- en Windows-programmagids in Kotlin

De gids gebruikt de openbare XMLTV-bestanden uit de [bestaande EPG-manager](../app/src/main/assets/main/logic/livetv/epg-manager.js). De landcode van `tvgId` kiest de regionale gids. Als die geen uitzendingen voor de zender bevat, probeert de client de bestaande algemene of regionale EPGTalk-feed. Het Windows-pad leest rechtstreeks uit XMLTV. De metadata van iptv-org bevatte bij de controle 181.158 vermeldingen en was 25.939.865 bytes groot.

```mermaid
classDiagram
    class NativeEpg {
        -GuideDownload download
        -Map cache
        -Map failures
        -Map countryCodes
        -String daily
        +programs(tvgId) List~LiveProgram~
        -feeds(id) List~String~
    }
    class GuideDownload {
        -OkHttpClient http
        +fetch(url) GuideSchedule
    }
    class GuideInput {
        -Int remaining
        +read() Int
        +read(buffer, offset, length) Int
    }
    class XmlTvGuide {
        +read(input, now, active) GuideSchedule
    }
    class GuideHandler {
        -SimpleDateFormat date
        -Regex timestamp
        -time(value) Long
    }
    class GuideSchedule {
        -Map rows
        -Map aliases
        +programs(id, now) List~LiveProgram~
        -canonical(key) String
    }
    class Broadcast {
        +String title
        +Long start
        +Long end
    }
    class LiveProgram {
        +String title
        +String start
        +String end
        +Float progress
    }
    DesktopLive *-- NativeEpg
    AndroidLiveGuide *-- NativeEpg
    NativeEpg --> GuideDownload
    NativeEpg "1" o-- "0..2" GuideSchedule : cache
    GuideDownload ..> XmlTvGuide
    XmlTvGuide ..> GuideInput : begrenst invoer
    XmlTvGuide ..> GuideHandler : verwerkt SAX-events
    XmlTvGuide ..> GuideSchedule : bouwt
    GuideSchedule "1" *-- "0..*" Broadcast : per zender
    GuideSchedule ..> LiveProgram : lokale tijd
    LiveChannel "1" --> "0..6" LiveProgram
```

De cache gebruikt de bron-URL als sleutel en bewaart de vervaltijd en de bijbehorende GuideSchedule. De twee meest recent gebruikte gidsen blijven maximaal twee uur geldig. Na een mislukte aanvraag wacht NativeEpg dertig minuten voor dezelfde URL. Het scherm bewaart deze gegevens in het geheugen. Een zender zonder gids-ID start geen native aanvraag; Android houdt de bestaande naamzoeker als terugval bij geen ID, geen resultaat of een trage bron.

De HTTP-aanvraag heeft een limiet van twintig seconden. GuideInput beperkt de gecomprimeerde invoer tot 16 MiB en de uitgepakte invoer tot 128 MiB. XmlTvGuide verwerkt de XML als stroom zonder externe entiteiten of DTD-verwerking. Per gids zijn maximaal 16.000 zender-ID’s toegestaan. Per ID bewaart de parser de eerste acht nog lopende of toekomstige uitzendingen, met maximaal 512 tekens per titel.

De lookup gebruikt eerst de volledige ID en daarna de ID zonder feed. Een unieke variant met afwijkende leestekens mag ook overeenkomen. De tijdstippen bevatten de tijdzone uit de gids, met UTC als standaard. Het scherm toont maximaal zes uitzendingen in lokale tijd en een voortgangswaarde tussen 0 en 1 voor de huidige uitzending.

```mermaid
sequenceDiagram
    participant View as DesktopLive
    participant EPG as NativeEpg
    participant HTTP as GuideDownload
    participant XML as XmlTvGuide
    participant Guide as LiveGuide
    View->>View: Selectie 300 ms stabiel
    View->>EPG: programs(tvgId)
    alt Gids ontbreekt of is verlopen
        EPG->>HTTP: fetch(url)
        HTTP->>XML: read(input, now, active)
        XML-->>EPG: GuideSchedule
    end
    EPG-->>View: maximaal zes programma's
    View->>Guide: updatePrograms bij actuele selectie
    Note over View,HTTP: Zenderwissel of verlaten van de gids annuleert de aanvraag
    Note over View,Guide: Elke minuut worden tijden en voortgang vernieuwd
```

De JVM-controle leverde op 29 december 2026 zes programma’s per zender voor NPO1.nl, 100%.NL.TV.nl en 13EME.RUE.be. De tests controleren ook tijdzones, volgorde, XML-entiteiten, de invoerlimiet, annulering en dubbelzinnige ID’s.
