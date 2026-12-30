# IVIDS – uitgebreid entiteit-relatiediagram (EERD)

Dit is het logische ontwerp (inclusief voorgestelde onderdelen). Zie de [gegenereerde Kotlin-broninventaris](EERD-GENERATED.md) voor wat in de productiecode staat.

De gepubliceerde v0.6.8 bevat de geverifieerde lokale Windows-gastflow en Android TV-emulatorupgrade. De nieuwe fullscreen Live TV-bron kent een tijdelijke `LivePlayback` met een `LiveChannelSequence` (0..* gekozen zenders), één `LiveHudController` (0..1 actueel programma) en maximaal één `PlayerSession`. Tijdens zappen is die sessie afwezig; een volgende generatie mag pas na 250 ms starten. De actuele EPG en zap-HUD zijn tijdelijke toestand, geen opslagentiteiten. Deze bronwijziging is nog niet uitgebracht; de automatisch gegenereerde inventaris wordt bij de volgende goedgekeurde build bijgewerkt.

Dit document beschrijft de gegevens die IVIDS gebruikt voor profielen, instellingen, films, series, afspeellijsten, geschiedenis, zoeken, Live TV en afspelen. Het model geldt voor Android, Android TV en Windows. De diagrammen delen dezelfde entiteitsnamen. Lees ze samen als één model.

## Leeswijzer

De [actuele architectuur](ARCHITECTURE.md) toont de geïmplementeerde klassen, attributen, relaties en het fysieke SQLite-schema. De domeinmodellen hieronder beschrijven ook toekomstige onderdelen.

Het [uitvoeringsplan voor Kotlin](KOTLIN-PLAN.md) koppelt de gegevens aan de implementatiestappen en praktijktests. De eerste vier diagrammen beschrijven het domein. Sectie 5 beschrijft de bestaande opslag. Sectie 6 voegt de voorgestelde opslag voor de overstap en bronverversing toe.

- **Huidig** beschrijft de JavaScript-app in WebView en Electron. De app bewaart voornamelijk JSON-objecten en lijsten. Catalogi en streams komen van diensten of uit meegeleverde bestanden.
- **Kotlin** beschrijft de objecten van de migratie. Het gedeelde spelermodel staat in [SourceSelection.kt](../composeApp/src/commonMain/kotlin/com/kenjigames/ivids/player/SourceSelection.kt) en [VideoEngine.kt](../composeApp/src/commonMain/kotlin/com/kenjigames/ivids/player/VideoEngine.kt). Het bibliotheekmodel staat in [IvidsLibrary.kt](../composeApp/src/commonMain/kotlin/com/kenjigames/ivids/data/IvidsLibrary.kt), [Playlist.kt](../composeApp/src/commonMain/kotlin/com/kenjigames/ivids/data/Playlist.kt) en [Settings.kt](../composeApp/src/commonMain/kotlin/com/kenjigames/ivids/data/Settings.kt). De diagrammen omvatten ook het beoogde domein voor catalogusdetails, Live TV en beveiligde opslag.
- **Logische sleutels** beschrijven identiteit en verbanden. `PK` is de primaire sleutel, `FK` een verwijzing en `UK` een unieke waarde. Meerdere velden met `PK` vormen samen één sleutel. Namen als `profileId` en `position` maken impliciete relaties in JSON expliciet. De diagrammen schrijven geen SQL-schema voor.
- **Cardinaliteiten** staan aan beide uiteinden. `||` betekent precies één, `o|` nul of één, `o{` nul of meer en `|{` één of meer. Een doorgetrokken lijn geeft een identificerende relatie aan. Een stippellijn geeft een verwijzing of afleiding aan.
- Tijden in de lokale geschiedenis en afspeellijsten zijn Unix-tijdstempels in milliseconden. De EPG gebruikt datums met tijdzone. Een positie in een lijst volgt de opgeslagen volgorde. Gevoelige waarden staan uitsluitend als veldnaam of verwijzing in dit document.

## 1. Installatie, profielen en instellingen

De installatie bezit de bibliotheek. De gast gebruikt de sleutel `anon`. Een aangemeld profiel krijgt zijn eigen opslagruimte. De actieve gebruiker bepaalt welke afspeellijsten, geschiedenis en persoonlijke instellingen zichtbaar zijn. Recente zoekopdrachten zijn gedeeld binnen de installatie. De app bewaart maximaal vijf zoektermen met minstens twee tekens. Ze vergelijkt ze zonder onderscheid tussen hoofdletters en kleine letters.

```mermaid
erDiagram
    IvidsLibrary ||--|{ Profile : bevat
    IvidsLibrary o|..|| Profile : activeert
    IvidsLibrary ||--|| GlobalSettings : gebruikt
    IvidsLibrary ||--o{ RecentSearch : bewaart
    Profile ||--|| ProfileSettings : personaliseert
    Profile ||..o| CloudSession : heeft
    ProfileSettings ||--o{ PlayerProvider : rangschikt
    ProfileSettings ||--o{ M3uPlaylist : rangschikt
    ProfileSettings ||--o{ SourceOrder : ordent
    ProfileSettings ||--|| DebridConfig : configureert
    ProfileSettings ||..o| XtreamConfig : ondersteunt
    ProfileSettings o|..o| PlayerProvider : selecteert

    IvidsLibrary {
        string installationId PK
        string activeProfileId FK
    }
    Profile {
        string id PK
        string name
        string color "optioneel"
    }
    CloudSession {
        string pushId PK,FK
        int version
        string username
        string email
        string refreshTokenRef "beveiligde opslag"
        string idToken "alleen geheugen"
        long expiresAt "alleen geheugen"
    }
    GlobalSettings {
        string installationId PK,FK
        string language
        string updateMode
        string uiScale
        int delayAction
    }
    RecentSearch {
        string installationId PK,FK
        string query PK
        int position
    }
    ProfileSettings {
        string profileId PK,FK
        string uiScale
        string accentColor
        string m3uUrl "oude enkelvoudige bron"
        string playerProvider "server-ID of custom"
        string playerBaseUrl
        boolean hasCustomSourceOrder
        boolean includeAdult
        boolean dataSaver
    }
    PlayerProvider {
        string profileId PK,FK
        string id PK
        string name
        string url
        boolean isCustom
        int position
    }
    M3uPlaylist {
        string profileId PK,FK
        string id PK
        string name
        string url
        boolean isCustom
        int position
    }
    SourceOrder {
        string profileId PK,FK
        string tierId PK
        int position
    }
    DebridConfig {
        string profileId PK,FK
        string primaryAddonUrl
        string httpAddonUrl
        string apiKeyRef "beveiligde opslag"
    }
    XtreamConfig {
        string profileId PK,FK
        string xtreamServer
        string xtreamUser
        string xtreamPasswordRef "beveiligde opslag"
    }
```

**Huidig.** Het actieve profiel volgt eerst uit een geldige cloudsessie met `pushId` en `username`, vervolgens uit `ivids-current-profile`. Bij een ontbrekend profiel of gastaccount gebruikt de app `anon`. De cloudgegevens kunnen bij login een profiel met naam en kleur, afspeellijsten, geschiedenis en een deel van de instellingen aanleveren. Alleen `accentColor`, `includeAdult` en `dataSaver` worden uit de externe instellingen overgenomen. Ontbrekende collecties blijven lokaal behouden.

De app combineert globale en persoonlijke instellingen. Een persoonlijke `uiScale` heeft voorrang. De volgorde van de afspeelbronnen bestaat uit `direct_http`, `embed_servers` en `debrid_primary`. Een ontbrekende categorie wordt aangevuld. De app vertaalt de oude waarde `debrid_backup` naar `direct_http`. Bij een oude `m3uUrl` zonder lijst maakt de app één aangepaste M3U-bron. Xtream vereist server, gebruikersnaam en wachtwoord. De Live TV-logica leest deze velden wanneer ze aanwezig zijn.

**Kotlin.** `IvidsLibrary` groepeert `activeProfileId`, `globalSettings`, `profiles` en `recentSearches`. De twee geordende lijsten `playerProviders` en `m3uPlaylists` gebruiken hetzelfde type `Source`. De relatie `SourceOrder` is een geordende lijst van categorie-ID’s. Het ontwerp voorziet in afzonderlijke beveiligde opslag voor sessiegegevens en geheime sleutels. De bibliotheek bevat geen sessie, API-sleutel of Xtream-wachtwoord. De optionele XtreamClient houdt configuratie in het geheugen tijdens het laden. `installationId` is de impliciete eigenaar van de lokale bibliotheek.

Bronnen [profielkeuze](../app/src/main/assets/main/logic/account-helper.js), [cloudsessie](../app/src/main/assets/main/logic/crypto.js), [login](../app/src/main/assets/main/gui/pages/login.js), [instellingen](../app/src/main/assets/main/gui/pages/settings.js), [bronconfiguratie](../app/src/main/assets/main/logic/api.js) en [zoeken](../app/src/main/assets/main/gui/pages/search.js).

## 2. Media, afspeellijsten en kijkgeschiedenis

De [Kotlin-catalogus](CATALOG-KOTLIN.md) gebruikt de samengestelde identiteit `type + id` voor de koppeling met Media. Een profiel levert één CatalogProfile met de eigen lijsten en geschiedenis en de installatiebrede zoektermen. CatalogDetails voegt de paden poster en backdrop, de cast, de aanbevelingen en een optionele trailer toe. Een CatalogRecipe beschrijft een rij via id, name, path en filters. De rijen en details worden tijdens het gebruik opgehaald.

Een film en een serie kunnen hetzelfde numerieke TMDb-ID hebben. De combinatie van `mediaType` en `id` identificeert de titel. Een afspeellijst bevat geordende verwijzingen naar titels. De geschiedenis bevat per profiel één vermelding per titel en bewaart bij series de laatst gekozen aflevering.

```mermaid
erDiagram
    Profile ||--o{ Playlist : beheert
    Playlist ||--o{ PlaylistItem : bevat
    Media ||..o{ PlaylistItem : verschijnt_in
    Profile ||--o{ HistoryEntry : bekijkt
    Media ||..o{ HistoryEntry : wordt_bekeken
    HistoryEntry }o..o| Episode : verwijst_naar
    Profile ||..|| HistoryView : toont
    HistoryView ||..o{ HistoryEntry : projecteert
    Media ||--o| Movie : specialiseert
    Media ||--o| Series : specialiseert
    Series ||--o{ Season : heeft
    Season ||--o{ Episode : bevat
    Media ||--o{ MediaGenre : krijgt
    Genre ||--o{ MediaGenre : classificeert
    Media ||--o{ Credit : vermeldt
    Person ||..o{ Credit : speelt
    Media ||--o{ ExtraVideo : heeft
    Media ||--o{ Artwork : illustreert
    Media ||--o{ Rating : krijgt

    Playlist {
        string profileId PK,FK
        string id PK
        string name
        long createdAt
        int position
    }
    PlaylistItem {
        string profileId PK,FK
        string playlistId PK,FK
        string mediaType PK,FK
        string mediaId PK,FK
        int position
        long addedAt
        int season "optioneel"
        int episode "optioneel"
    }
    HistoryEntry {
        string profileId PK,FK
        string mediaType PK,FK
        string mediaId PK,FK
        long timestamp
        int position
        int season FK "optioneel"
        int episode FK "optioneel"
    }
    HistoryView {
        string profileId PK,FK
        string id "history"
        string name
        boolean isSystem
        long createdAt "0"
    }
    Media {
        string mediaType PK "movie of tv"
        string id PK
        string title
        string name
        string posterPath
        string backdropPath
        string overview
        string imdbId "optioneel"
        string originalLanguage
        float voteAverage
    }
    Movie {
        string id PK,FK
        date releaseDate
        int runtime
    }
    Series {
        string id PK,FK
        date firstAirDate
        int numberOfSeasons
    }
    Season {
        string seriesId PK,FK
        int seasonNumber PK
        string name
        int episodeCount
        string posterPath
    }
    Episode {
        string seriesId PK,FK
        int seasonNumber PK,FK
        int episodeNumber PK
        string id
        string name
        string overview
        string stillPath
        int runtime
        date airDate
    }
    Genre {
        int id PK
        string name
    }
    MediaGenre {
        string mediaType PK,FK
        string mediaId PK,FK
        int genreId PK,FK
    }
    Person {
        string id PK
        string name
        string profilePath
    }
    Credit {
        string mediaType PK,FK
        string mediaId PK,FK
        string personId PK,FK
        string character
        int position
    }
    ExtraVideo {
        string mediaType PK,FK
        string mediaId PK,FK
        string site PK
        string key PK
        string name
        string type
    }
    Artwork {
        string mediaType PK,FK
        string mediaId PK,FK
        string filePath PK
        string kind
        string language
    }
    Rating {
        string mediaType PK,FK
        string mediaId PK,FK
        string country PK
        string certification
    }
```

**Specialisatie.** Binnen de catalogus is de opsplitsing van `Media` volledig en exclusief. Een titel van type `movie` is een `Movie`, een titel van type `tv` een `Series`. De typen liggen vast in de subtypesleutels. De lokale kopie van een titel kan bestaan zonder dat de detailgegevens geladen zijn. Een seizoen kan nummer 0 hebben. Een afleveringsnummer is alleen uniek binnen een seizoen van een serie.

**Huidig.** De app bewaart de titelvelden als kopie in elk afspeellijstitem en elke geschiedenisvermelding. De lokale kopie gebruikt `poster_path`, `backdrop_path` en `media_type`. De extra catalogusvelden komen uit TMDb. De app beperkt een profiel tot 50 eigen lijsten, 200 titels per lijst en 20 geschiedenisvermeldingen. Bij opslaggebrek kan de geschiedenis tot 10 vermeldingen worden ingekort. De systeemlijst `history` is een afgeleide weergave van dezelfde geschiedenis en staat altijd vooraan. Titels van het type muziek worden bij het laden uitgefilterd.

**Kotlin.** `PlaylistItem.media` en `HistoryEntry.media` bevatten een `Media`-object. De afgeleide geschiedenisplaylist gebruikt de optionele velden `season` en `episode` van `PlaylistItem`. De catalogusmetadata blijft aanvullend. Bij een herhaalde kijkbeurt vervangt de nieuwe vermelding de vorige voor dezelfde titel. De huidige geschiedenis slaat seizoen en aflevering op. De afspeelpositie in seconden bestaat alleen tijdens het afspelen.

Bronnen [afspeellijsten](../app/src/main/assets/main/logic/playlists.js), [geschiedenis](../app/src/main/assets/main/logic/recentlyWatched.js), [catalogus](../app/src/main/assets/main/logic/api.js) en [details](../app/src/main/assets/main/gui/pages/details.js).

## 3. Live TV en programmagids

Live TV combineert regionale catalogi, sportzenders, eigen M3U-lijsten en eventueel Xtream. Een zender kan via verschillende aanbieders beschikbaar zijn. Een bron kan meerdere zenders leveren. De gids koppelt uitzendingen aan zenders via de gids-ID.

**Geïmplementeerd in Kotlin.** De klasse `LiveSource` gebruikt van LiveProvider de attributen id, url, priority, category, country en deferOnLowRam. De regionale catalogus bevat nul of meer van deze bronnen. Windows verwerkt ook de uitgestelde lijsten. Eén M3U-regel levert hoogstens één afspeelbare variant op met name, url, group, logo, tvgId en headers. De bron kan country en category aanvullen. Meerdere bronnen kunnen dezelfde URL opleveren. De gids combineert dan de landen en behoudt de metadata van de bron met de hoogste voorrang. De huidige koppeling bestaat in het geheugen. SQLite bewaart alleen de profielgebonden favorieten en het gekozen lokale bestand voor dit onderdeel. Zie het [klassendiagram](ARCHITECTURE.md#live-tv-bronnen).

```mermaid
erDiagram
    Profile ||..o| WindowsLiveTransfer : bezit
    WindowsLiveTransfer ||..o{ TransferredPlaylist : bevat
    WindowsLiveTransfer ||..o| XtreamConfig : omvat
    WindowsLiveTransfer {
        string transferId PK "liveTransferId in bibliotheek"
        string owner FK "actief profiel"
    }
    TransferredPlaylist {
        string transferId PK,FK
        int ordinal PK "positie in urls"
        string url "DPAPI"
    }
    M3uPlaylist o|..o| LiveProvider : configureert
    XtreamConfig o|..o| LiveProvider : configureert
    LiveProvider ||--o{ ChannelSource : levert
    Profile ||--o{ FavoriteChannel : bewaart
    Channel ||--o{ FavoriteChannel : markeert
    Profile ||..o| LiveGuideState : onthoudt
    Channel o|..o{ LiveGuideState : selecteert
    Channel ||--|{ ChannelSource : gebruikt
    Channel ||--o{ ChannelTag : krijgt
    Channel ||--o{ ChannelCountry : beschikbaar_in
    Channel }o..o| GuideChannel : koppelt
    GuideFeed ||--o{ GuideChannel : publiceert
    GuideChannel ||--o{ Programme : plant
    ChannelSource ||--o{ StreamHeader : vereist
    ChannelSource ||..o| SourceHealth : bewaakt

    FavoriteChannel {
        string profileId PK,FK
        string channelId PK,FK
    }
    LiveGuideState {
        string profileId PK,FK
        string categoryKey
        string searchQuery
        string selectedId FK "optioneel"
        string selectedUrl "tijdelijk, onderscheidt varianten"
        int selectedIndex
    }
    LiveProvider {
        string id PK
        string name
        string kind "regionaal sport M3U Xtream"
        string url "optioneel"
        string category
        string country
        int priority
        boolean enabled
        int timeoutMs
        boolean deferOnLowRam
    }
    Channel {
        string id PK
        string rawName
        string name
        string logo
        string group
        string tvgId "optioneel"
        string country
        boolean isSports
        boolean isLiveMatch
        string mediaType "live"
    }
    ChannelSource {
        string providerId PK,FK
        string channelId PK,FK
        string normalizedUrl PK
        string url
        string quality
        string sourceName
        int sourcePriority
        int position
        string streamId "optioneel voor Xtream"
    }
    StreamHeader {
        string providerId PK,FK
        string channelId PK,FK
        string normalizedUrl PK,FK
        string name PK
        string value
    }
    ChannelCountry {
        string channelId PK,FK
        string countryCode PK
    }
    ChannelTag {
        string channelId PK,FK
        string tag PK
    }
    GuideFeed {
        string url PK
    }
    GuideChannel {
        string feedUrl PK,FK
        string tvgId PK
    }
    Programme {
        string feedUrl PK,FK
        string tvgId PK,FK
        datetime startDate PK
        datetime endDate
        string title
    }
    SourceHealth {
        string providerId PK,FK
        string channelId PK,FK
        string normalizedUrl PK,FK
        boolean available
        long retryAfter "tijdelijke blokkade"
    }
```

**Huidig.** De klasse `Channel` groepeert de primaire `url`, `fallbackUrls`, `headers`, `groupTags` en `countries` in één object. Ze berekent de kwaliteit, de genormaliseerde URL en de zoekvelden `searchNameLower` en `searchGroupLower`. De bronbeheerder koppelt alternatieven op `tvgId` of, bij afwezigheid daarvan, op land en genormaliseerde zendernaam. Hij voegt bij het koppelen maximaal vier alternatieve URL’s toe. De spelers houden tijdelijk bij welke bron werkte en welke hosts niet bereikbaar waren.

Een M3U-regel kan `User-Agent`, `Referer` en `Origin` vereisen. Xtream levert een `streamId`, twee `streamUrls` voor HLS en TS, een `activeStreamIndex` en de aanduiding `isXtream`. De programmagids zoekt op `tvgId`. De huidige en komende uitzendingen zijn afgeleid van begin- en eindtijden. Een zender kan ook zonder gidsinformatie worden afgespeeld.

**Kotlin-ontwerp.** `ChannelSource` maakt de koppeling tussen aanbieders en zenders expliciet. De volgorde bepaalt welke bron eerst wordt geprobeerd. Elke bron kan eigen headers hebben. `SourceHealth` en gidsgegevens zijn tijdelijke gegevens. De bron-ID en de zender-ID horen bij de actieve catalogus. Na een profielwissel moet de app de persoonlijke bronnen opnieuw laden. De gedeelde `StreamSource` bevat al een URL en headers.

Bronnen [bronbeheer](../app/src/main/assets/main/logic/livetv/core/source-manager.js), [zender](../app/src/main/assets/main/logic/livetv/core/channel.js), [M3U](../app/src/main/assets/main/logic/m3u-parser.js), [Xtream](../app/src/main/assets/main/logic/livetv/xtream-api.js), [programmagids](../app/src/main/assets/main/logic/livetv/epg-manager.js) en [Live TV-speler](../app/src/main/assets/main/logic/livetv/core/live-stream-engine.js).

### Windows-route naar Kotlin

Dit diagram beschrijft het bestaande hostproces en het pakketcontract. Deze tijdelijke relaties voegen geen SQL-tabellen toe. Profiel, favorieten en zenders behouden hun opslagschema uit de andere secties.

```mermaid
classDiagram
    class Router {
        +String currentPage
        +Boolean isLoading
        +loadPage(pageName, params)
    }
    class DesktopLiveHost {
        -Path directory
        -Path executable
        -ChildProcess child
        +open(window)
    }
    class GuideHost {
        -UUID session
        -File marker
        +DesktopLibrary library
        +List~Int~ bounds
        +ready()
        +settings() Boolean
    }
    class DesktopLive {
        -LiveGuide guide
        -String owner
        -LibraryStore storage
        +Content()
    }
    class DesktopLibrary
    class LiveGuide
    class VerifyDesktopDistribution {
        +DirectoryProperty imageDirectory
        +Property~String~ launcherName
        +Property~String~ entryPoint
        +Property~Int~ minimumJava
        +verify()
    }
    Router ..> DesktopLiveHost : vertrouwde preload en IPC
    DesktopLiveHost "1" --> "0..1" GuideHost : actieve sessie in kindproces
    DesktopLive "1" --> "1" GuideHost : sessie en vensternavigatie
    GuideHost "1" *-- "1" DesktopLibrary : profielbibliotheek
    DesktopLive "1" *-- "1" LiveGuide : actuele gids
    VerifyDesktopDistribution ..> GuideHost : controleert de bundel met deze klasse
```

### Live-preview en platformoppervlak

```mermaid
classDiagram
    class PreviewState {
        <<enumeration>>
        Loading
        Playing
        Unavailable
    }
    class PreviewFailure {
        <<enumeration>>
        EngineError
        StartupTimeout
        PlaybackStalled
    }
    class PreviewTiming {
        +Long debounceMs
        +Long pollMs
        +Long startupTimeoutMs
        +Long stallTimeoutMs
    }
    class LivePreview {
        +PreviewState state
        +PreviewFailure failure
        -Boolean ready
        -Boolean failed
        -Long generation
        -PreviewTiming timing
        +ready()
        +failed()
        +detach()
        +show(channel,engine)
    }
    class VideoEngine {
        <<interface>>
        +play(source)
        +stop()
        +Boolean isPlaying
        +positionMs() Long
    }
    class DesktopVideoEngine
    class AndroidVideoEngine
    class DesktopLive
    class AndroidLiveGuide
    class LiveScreen
    class LivePreviewPanel {
        <<composable>>
        +Content(state, keepAttachedDuringLoading, renderVideo)
    }
    LivePreview "1" --> "1" PreviewTiming : deadlinebeleid
    LivePreview --> PreviewState
    LivePreview --> PreviewFailure
    LivePreview "1" ..> "0..1" VideoEngine : actuele poging
    DesktopVideoEngine ..|> VideoEngine
    AndroidVideoEngine ..|> VideoEngine
    DesktopLive "1" *-- "0..1" LivePreview
    AndroidLiveGuide "1" *-- "0..1" LivePreview
    DesktopLive ..> LivePreviewPanel
    AndroidLiveGuide ..> LivePreviewPanel
    LiveScreen ..> LivePreviewPanel : preview slot en focus
    LivePreviewPanel ..> PreviewState
```


### Responsieve UI-layout

```mermaid
classDiagram
    class GuideViewport {
        +Dp width
        +Dp height
        +HomeLayout platform
    }
    class GuideLayoutMode {
        <<enumeration>>
        CompactPortrait
        CompactLandscape
        WideDesktop
        WideTV
    }
    class GuideLayoutMetrics {
        +GuideLayoutMode mode
        +Dp padding
        +Dp gap
        +Dp topPadding
        +Dp rowHeight
        +Dp actionSize
        +Dp logoSize
        +Dp searchHeight
        +Dp railWidth
        +Dp channelWidth
        +Dp previewMaxHeight
        +TextUnit rowLabel
        +TextUnit countLabel
        +TextUnit title
        +TextUnit detailTitle
        +Int epgRows
    }
    class LiveGuideLayoutPolicy {
        +resolve(viewport) GuideLayoutMetrics
    }
    class LiveGuideUiState {
        +LazyListState categoryScroll
        +LazyListState channelScroll
        +ScrollState detailScroll
    }
    class LiveScreen
    class LiveGuide
    class LiveNavigation {
        <<interface>>
    }
    class LiveGuideLayoutHost {
        <<composable>>
        +Content(metrics,uiState,hasDetails,panelColor,panelShape,toolbar,categories,channels,details)
    }
    LiveGuideLayoutPolicy ..> GuideViewport
    LiveGuideLayoutPolicy ..> GuideLayoutMetrics
    GuideLayoutMetrics --> GuideLayoutMode
    LiveScreen "1" *-- "1" LiveGuideLayoutPolicy
    LiveScreen "1" --> "1" LiveGuideUiState : remembered state
    LiveScreen "1" --> "1" LiveGuide
    LiveScreen "1" --> "1" LiveNavigation
    LiveScreen ..> LiveGuideLayoutHost
    LiveGuideLayoutHost ..> GuideLayoutMetrics
    LiveGuideLayoutHost ..> LiveGuideUiState
```

## 4. Afspeelverzoek, bronnen en pogingen

Een afspeelverzoek heeft precies één doel. Dat is een film, een aflevering of een livezender. De speler gebruikt bij elke poging één bron. De tijdelijke toestand van een verzoek verdwijnt wanneer de gebruiker de speler verlaat.

```mermaid
erDiagram
    Profile ||..o{ PlaybackRequest : start
    Movie o|..o{ PlaybackRequest : film
    Episode o|..o{ PlaybackRequest : aflevering
    Channel o|..o{ PlaybackRequest : live
    PlaybackRequest ||--o{ Candidate : verzamelt
    PlaybackRequest ||--o| SourceSelection : beheert
    Candidate ||..o| StreamSource : levert
    StreamSource ||..o{ Attempt : wordt_geprobeerd
    SourceSelection ||..o{ Attempt : start
    SourceSelection ||..o| PlaybackStep : wacht_op
    PlaybackStep ||--o| Attempt : probeert
    PlaybackStep ||--o| ChooseServer : toont
    PlaybackStep ||--o| RefreshLinks : ververst
    PlaybackStep ||--o| OpenWebPlayer : opent
    PlayerProvider o|..o{ OpenWebPlayer : levert
    ChannelSource o|..o{ Candidate : levert

    PlaybackRequest {
        string requestId PK
        string profileId FK
        string type "movie tv live"
        string tmdbId FK "film of serie"
        string imdbId
        int season
        int episode
        string channelId FK "live"
    }
    Candidate {
        string requestId PK,FK
        int number PK
        string tierId
        string providerId
        string providerName
        string rawUrl
        string label
        string rawTitle
        int score
        string infoHash "optioneel"
        int fileIdx "optioneel"
    }
    StreamSource {
        string url
        map headers
    }
    SourceSelection {
        string requestId PK,FK
        list sources
        int refreshes
        boolean manual
        boolean refreshing
        Attempt active "optioneel"
    }
    PlaybackStep {
        string kind
    }
    Attempt {
        StreamSource source
        int number
        int total
    }
    ChooseServer {
        int number
        string reason
    }
    RefreshLinks {
        string kind "geen gegevensvelden"
    }
    OpenWebPlayer {
        string kind "geen gegevensvelden"
    }
```

**Huidig.** De resolver verzamelt metadata en resultaten per broncategorie. Bij HTTP bewaart hij de oorspronkelijke URL en een URL voor de platformproxy. De provider filtert onbruikbare resultaten, verwijdert dubbele URL’s en rangschikt de kandidaten. Een Debrid-kandidaat kan eerst een verwijzing naar een bestand bevatten. De app kiest een ingebouwde webspeler uit de geconfigureerde servers. De standaard is VidLink.

**Kotlin.** `PlaybackStep` is een gesloten type met vier exclusieve varianten. `RefreshLinks` en `OpenWebPlayer` zijn objecten zonder eigen attributen. `kind` geeft hun type in het diagram weer. `SourceSelection` bevat de tijdelijke lijst van `StreamSource`-objecten en maximaal één actieve poging. Het model bewaart geen lijst met historische pogingen. `requestId` en de kandidaatmetadata beschrijven het ontwerp van de koppeling met de resolver.

- **Automatisch.** De speler probeert elke unieke URL in volgorde. `Attempt.number` telt vanaf 1. `Attempt.total` is het actuele aantal bekende links. Na de laatste fout vraagt de selectie maximaal vier keer nieuwe links op. Bij een limietmelding of een antwoord zonder nieuwe links volgt de webspeler.
- **Handmatig.** De huidige JavaScript-speler kan na een fout verdergaan met de volgende link. De Kotlin-selectie geeft `ChooseServer` terug met de gekozen bron en de foutreden. De gebruiker kiest zelf de volgende bron.
- **Nieuwe keuze.** Een foutmelding van een verouderde poging verandert de nieuwe selectie niet. De platformspeler voert de geselecteerde stap uit. De gedeelde code beslist over de volgorde.

Bronnen [resolver](../app/src/main/assets/main/logic/vod/vod-stream-resolver.js), [HTTP](../app/src/main/assets/main/logic/vod/http-stream-provider.js), [Debrid](../app/src/main/assets/main/logic/vod/stremio-debrid-provider.js), [webspeler](../app/src/main/assets/main/gui/pages/player.js) en [Kotlin-selectie](../composeApp/src/commonMain/kotlin/com/kenjigames/ivids/player/SourceSelection.kt).

## 5. Opslag en migratie

De tabel `imported` gebruikt versie 1 voor de oorspronkelijke import en versie 2 voor nog te bevestigen wijzigingen. Een wijziging hoort bij één eigenaar en collectie. Voor zoekopdrachten is de eigenaar leeg. De volgende overdracht met identieke waarden verwijdert de openstaande markering. Een andere inhoud overschrijft een openstaande wijziging niet.

De oude app gebruikt een sleutel per gegevensgroep. In de tabel is `<ns>` gelijk aan `ivids-anon` voor de gast of `ivids-acc-<id>` voor een profiel. De Kotlin-kolom geeft het doel van de migratie aan.

| Huidige sleutel | Huidige waarde | Kotlin-doel |
|---|---|---|
| `ivids-current-profile` | Actief profiel met ID en naam | `IvidsLibrary.activeProfileId` |
| `ivids-profiles` | Oude lijst met profielgegevens | `IvidsLibrary.profiles` |
| `ivids-cloud-session` | Sessie met versie, profiel-ID, gebruikersnaam, e-mail en vernieuwingstoken | Beveiligde sessieopslag en de koppeling met het actieve profiel |
| `ivids-settings` | Taal, updates, schaal en vertraging | `GlobalSettings` |
| `<ns>-settings` | Persoonlijke instellingen, servers, bronvolgorde en Live TV-bronnen | `ProfileSettings` en afzonderlijke beveiligde opslag voor geheime waarden |
| `<ns>-livetv-favorites` | Zender-ID’s per profiel in de Android-gids | `FavoriteChannel` in de SQLite-tabel `favorite` per profiel op Android en Windows |
| `<ns>-user_playlists` | Geordende lijst met eigen afspeellijsten en titelkopieën | `Profile.playlists` |
| `<ns>-recentlyWatched` | Geordende kijkgeschiedenis | `Profile.history` |
| `ivids_recent_searches` | Recente zoektermen voor de hele installatie | `IvidsLibrary.recentSearches` |

De oude migratie kan voor een account ook de sleutel `<ns>-playlists` hebben geschreven. Lees die alleen als de actuele sleutel ontbreekt. Bewaar de volgorde van de lijsten en hun items. Het ID van de gast is altijd `anon`, ook als de oude profielweergave `Guest` gebruikt.

**Android.** Lees de bestaande gegevens via de Android-instellingenbrug en gebruik de WebView-opslag als terugval. De instellingenbrug beheert de versleutelde voorkeuren. De zoektermen staan rechtstreeks in de browseropslag.

**Windows.** Lees de Electron-opslag terwijl de oude app nog toegang heeft. De persoonlijke afspeellijsten, geschiedenis en zoektermen staan in de browseropslag. Instellingen en sessiegegevens gebruiken de beveiligde opslag van Electron. Kopieer gevoelige gegevens uitsluitend via de beveiligde opslag van het platform.

**Controle.** Vergelijk voor en na de migratie de actieve gebruiker, het aantal profielen, de volgorde van afspeellijsten, de identiteit van titels, de laatst gekozen afleveringen en de persoonlijke bronnen. Controleer de gast apart. De geschiedenisplaylist moet dezelfde volgorde tonen als de opgeslagen geschiedenis. Een herhaalde import mag geen dubbele vermeldingen opleveren.

Tijdelijke catalogus- en afbeeldingscaches, updatecontroles, netwerkdiagnostiek, de huidige focus en de afspeelpositie behoren tot de runtime. Deze gegevens hebben geen rol in de identiteit van de bibliotheek.

Bronnen [opslag](../app/src/main/assets/main/logic/persistent-storage.js), [oude migratie](../app/src/main/assets/main/logic/migration.js), [Android-instellingen](../app/src/main/java/com/kenjigames/ivids/SettingsBridge.java) en [Electron](../main.js).

## 6. Voorgesteld opslagmodel voor de Kotlin-backend

De eerste uitvoering gebruikt één database per installatie. De tabel `imported` identificeert een voltooide import via eigenaar, collectie en versie. Een transactie controleert identiteit en volgorde vóór het vastleggen. De uitgebreidere importhistoriek, bronversies en kijkposities hieronder behoren tot het doelmodel.

Elke installatie bezit één bibliotheek. Een import kan de installatie als geheel of één profiel betreffen. Een profiel kan meerdere bronnen inschakelen. Dezelfde aanbieder kan voor verschillende profielen een andere configuratie hebben. De identiteit van een zender blijft bruikbaar als een afspeeladres verandert.

```mermaid
erDiagram
    IvidsLibrary ||--o{ LibraryImport : registreert
    Profile o|..o{ LibraryImport : betreft
    LibraryImport ||--o{ ImportCollection : controleert
    Profile ||--o{ ProfileProvider : configureert
    LiveProvider ||--o{ ProfileProvider : biedt
    ProfileProvider ||--o{ CatalogSnapshot : vernieuwt
    CatalogSnapshot ||--o{ SnapshotChannel : bevat
    Channel ||..o{ SnapshotChannel : identificeert
    ProfileProvider ||--o{ ProviderGuide : leest
    GuideFeed ||--o{ ProviderGuide : voedt
    Profile ||--o{ WatchProgress : hervat
    Media ||..o{ WatchProgress : betreft
    Episode o|..o{ WatchProgress : specificeert

    LibraryImport {
        string installationId PK,FK
        string importId PK
        string profileId FK "leeg voor installatiegegevens"
        string platform "Android of Windows"
        int sourceVersion
        int targetVersion
        string status "started verified committed failed"
        long startedAt
        long completedAt "optioneel"
    }
    ImportCollection {
        string installationId PK,FK
        string importId PK,FK
        string collection PK
        int expectedCount
        int importedCount
        boolean identityMatches
        boolean orderMatches
        string errorCode "optioneel"
    }
    ProfileProvider {
        string profileId PK,FK
        string providerId PK,FK
        boolean enabled
        int priority
        string configurationRef "profielgebonden bronconfiguratie"
        string activeSnapshotId FK "optioneel"
    }
    CatalogSnapshot {
        string profileId PK,FK
        string providerId PK,FK
        string snapshotId PK
        long fetchedAt
        long expiresAt
        string status "loading complete failed"
        string errorCode "optioneel"
    }
    SnapshotChannel {
        string profileId PK,FK
        string providerId PK,FK
        string snapshotId PK,FK
        string channelId PK,FK
        int position
    }
    ProviderGuide {
        string profileId PK,FK
        string providerId PK,FK
        string feedUrl PK,FK
        int priority
        long lastSuccessAt "optioneel"
    }
    WatchProgress {
        string profileId PK,FK
        string mediaType PK,FK
        string mediaId PK,FK
        int season PK "0 bij film"
        int episode PK "0 bij film"
        long positionMs
        long durationMs "optioneel"
        long updatedAt
    }
```

### Regels voor opslag en herstel

- **Import.** Elke import verwerkt één eigenaar en schemaversie. Een voltooide import blokkeert herhaling voor diezelfde combinatie van installatie, eigenaar, platform en versies. Controleer identiteit en volgorde per collectie binnen de schrijftransactie. Na een onderbreking mag een nieuwe poging geen recentere wijzigingen overschrijven.
- **Bronnen.** De samengestelde verwijzing van `ProfileProvider` naar de actieve versie gebruikt profiel-ID, provider-ID en snapshot-ID. Alleen een volledig verwerkte versie van die combinatie mag actief worden. Tijdens verversen blijft de vorige volledige versie leesbaar. Een definitief lege lijst en een mislukte aanvraag zijn verschillende uitkomsten.
- **Zender en stream.** `SnapshotChannel` legt de zender één keer per bronversie vast. De alternatieve afspeeladressen bij die zender staan in `ChannelSource` uit sectie 3. Beperk het ophalen van persoonlijke adressen en headers tot de actieve profielconfiguratie. Bewaar aflopende links en gevoelige headers uitsluitend binnen de actieve sessie. Gebruik een stabiel zender-ID voor favorieten. Controleer bij import ook oude ID’s die van de URL zijn afgeleid.
- **Programmagids.** `ProviderGuide` rangschikt de feeds per profiel en bron. Zoek een programma via de combinatie van feed, gids-ID en begintijd. Bereken de zichtbare voortgang op basis van begin- en eindtijd.
- **Kijkpositie.** `HistoryEntry` bepaalt de volgorde van titels. `WatchProgress` beschrijft de voorgestelde blijvende positie per film of aflevering. Importeer alleen aantoonbaar opgeslagen posities. Gebruik bij series de echte seizoens- en afleveringsnummers, inclusief specials in seizoen 0. De mediasoort onderscheidt die van films. Live TV gebruikt `LiveGuideState`.
- **Tijdelijke toestand.** Een focusobject, spelerinstantie, actieve poging en tijdelijke stream-URL verlopen met de sessie. Profielen, favorieten, lijsten, instellingen en kijkgeschiedenis moeten een volledige herstart overleven. De voorbeeldzenders voor schermafbeeldingen vallen buiten de import.
